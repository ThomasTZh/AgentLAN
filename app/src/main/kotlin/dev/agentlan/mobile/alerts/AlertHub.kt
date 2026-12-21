package dev.agentlan.mobile.alerts

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.net.AgentLanSocket
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.net.ReconnectBackoff
import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.HostEvent
import dev.agentlan.mobile.proto.InteractionEvent
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.session.ConnectionPhase
import dev.agentlan.mobile.session.HostConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Live state of the alert connections, shown in the foreground-service
 * notification. While stopped (the hub was never started or [AlertHub.stop]
 * ended it) the summary says so instead of reporting a connection attempt.
 */
data class AlertHubStatus(
    val total: Int = 0,
    val online: Int = 0,
    val watching: Int = 0,
    val running: Boolean = false,
) {
    val summary: String
        get() = when {
            !running -> "Stopped"
            total == 0 -> "No hosts to watch"
            watching > 0 -> "Watching $watching of $total host${if (total == 1) "" else "s"}"
            online > 0 -> "Connected · subscribing…"
            else -> "Connecting to $total host${if (total == 1) "" else "s"}…"
        }
}

/**
 * Alert-service engine: one [HostConnection] per eligible saved connection,
 * each subscribing with `alerts.watch` after every (re)connect and resyncing
 * pending interactions from the snapshot. Events are turned into [AlertOp]s by
 * [AlertSession]; the Android service applies them to NotificationManager.
 *
 * This class contains no Android notification code, so the subscription,
 * reconnect and resync behavior is covered by JVM tests against fake hosts.
 * It never sends chat commands (no prompts/answers/auto-send) — only
 * `alerts.watch` and read-only event handling.
 */
class AlertHub(
    connections: List<SavedConnection>,
    private val pinProvider: (String) -> String?,
    private val scope: CoroutineScope,
    private val http: AgentLanHttp = AgentLanHttp(),
    private val wsClient: OkHttpClient = AgentLanSocket.defaultClient(),
    private val backoff: ReconnectBackoff = ReconnectBackoff(),
    private val onOps: (AlertOp) -> Unit = {},
    private val chatViews: AlertChatViewState = AlertChatViewState(),
) {
    private val connectionsById = connections.associateBy { it.id }
    private val sessions = LinkedHashMap<String, AlertSession>().apply {
        for (connection in connections) put(connection.id, AlertSession(connection, chatViews))
    }
    private val lock = Any()
    private val online = LinkedHashSet<String>()
    private val onlineEpochs = LinkedHashMap<String, Long>()
    private val watching = LinkedHashSet<String>()
    private val jobs = LinkedHashMap<String, Job>()
    private val watchJobs = LinkedHashMap<String, Job>()
    private val runtimes = LinkedHashMap<String, HostConnection>()
    private var started = false

    private val _status = MutableStateFlow(AlertHubStatus(total = connections.size, running = false))
    val status: StateFlow<AlertHubStatus> = _status.asStateFlow()

    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
            online.clear()
            onlineEpochs.clear()
            watching.clear()
        }
        for (connection in connectionsById.values) startConnection(connection)
        publishStatus()
    }

    /** Re-subscribes every connection (used after notification permission is granted). */
    fun restart() {
        synchronized(lock) {
            if (!started) return
            started = false
        }
        stopConnections()
        synchronized(lock) {
            started = true
            online.clear()
            onlineEpochs.clear()
            watching.clear()
        }
        for (connection in connectionsById.values) startConnection(connection)
        publishStatus()
    }

    fun stop() {
        synchronized(lock) {
            started = false
            online.clear()
            onlineEpochs.clear()
            watching.clear()
        }
        stopConnections()
        publishStatus()
    }

    /**
     * The app is now showing chat [sessionId] of [connectionId]. Pending
     * interactions of that chat are withdrawn and marked seen so a resync cannot
     * repost them; other chats, other connections and host-level alerts keep
     * their notifications.
     */
    fun onChatViewed(connectionId: String, sessionId: String) {
        val session = synchronized(lock) { sessions[connectionId] } ?: return
        session.onChatViewed(sessionId).forEach(onOps)
    }

    private fun startConnection(connection: SavedConnection) {
        val session = sessions.getOrPut(connection.id) { AlertSession(connection, chatViews) }
        val runtime = HostConnection(
            connection = connection,
            pinProvider = { pinProvider(connection.id) },
            http = http,
            scope = scope,
            backoff = backoff,
            wsClient = wsClient,
        )
        val job = scope.launch {
            launch { runtime.events.collect { event -> emitOps(session, event) } }
            launch { runtime.phase.collect { phase -> onPhase(connection, session, runtime, phase) } }
        }
        synchronized(lock) {
            runtimes[connection.id] = runtime
            jobs[connection.id] = job
        }
        runtime.start()
    }

    private fun stopConnections() {
        val toStop: List<Pair<Job?, HostConnection?>> = synchronized(lock) {
            val list = connectionsById.keys.map { id ->
                watchJobs.remove(id)?.cancel()
                jobs.remove(id) to runtimes.remove(id)
            }
            list
        }
        for ((job, runtime) in toStop) {
            runtime?.stop()
            job?.cancel()
        }
    }

    private suspend fun onPhase(
        connection: SavedConnection,
        session: AlertSession,
        runtime: HostConnection,
        phase: ConnectionPhase,
    ) {
        if (phase is ConnectionPhase.Online) {
            val epoch = runtime.connectionEpoch
            val needsSubscription = synchronized(lock) {
                online.add(connection.id)
                val previousEpoch = onlineEpochs.put(connection.id, epoch)
                previousEpoch != epoch
            }
            // A catalog refresh republishes Online with a refreshed hello on the
            // same connection epoch; only a new handshake (re)subscribes alerts.
            if (!needsSubscription) return
            synchronized(lock) { watching.remove(connection.id) }
            publishStatus()
            // Subscribe outside the phase collector so reconnect transitions are never conflated.
            val previous = synchronized(lock) { watchJobs.remove(connection.id) }
            previous?.cancel()
            val watchJob = scope.launch { subscribe(connection, session, runtime) }
            synchronized(lock) { watchJobs[connection.id] = watchJob }
            return
        }
        val previous = synchronized(lock) {
            online.remove(connection.id)
            onlineEpochs.remove(connection.id)
            watching.remove(connection.id)
            watchJobs.remove(connection.id)
        }
        previous?.cancel()
        publishStatus()
    }

    private suspend fun subscribe(
        connection: SavedConnection,
        session: AlertSession,
        runtime: HostConnection,
    ) {
        val result = runtime.commands.alertsWatch(enabled = true)
        val stillOnline = synchronized(lock) { started && online.contains(connection.id) }
        if (result is HostResult.Ok) {
            if (!stillOnline) return
            val ops = session.onSnapshot(result.value)
            synchronized(lock) {
                if (started && online.contains(connection.id)) watching.add(connection.id)
            }
            publishStatus()
            ops.forEach(onOps)
        } else if (stillOnline) {
            synchronized(lock) { watching.remove(connection.id) }
            publishStatus()
        }
    }

    private fun emitOps(session: AlertSession, event: HostEvent) {
        val ops: List<AlertOp> = when (event) {
            is InteractionEvent -> when (event.action) {
                "requested" -> session.onInteractionRequested(event)
                "resolved" -> session.onInteractionResolved(event)
                else -> emptyList()
            }

            is RunEvent -> session.onRunEvent(event)
            is ErrorEvent -> session.onError(event)
            else -> emptyList()
        }
        ops.forEach(onOps)
    }

    private fun publishStatus() {
        val snapshot = synchronized(lock) {
            AlertHubStatus(
                total = connectionsById.size,
                online = online.size,
                watching = watching.size,
                running = started,
            )
        }
        _status.value = snapshot
    }
}
