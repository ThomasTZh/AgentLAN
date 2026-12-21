package dev.agentlan.mobile.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import dev.agentlan.mobile.AgentLanApp
import dev.agentlan.mobile.R
import dev.agentlan.mobile.TaskCloser
import dev.agentlan.mobile.alerts.AlertHub
import dev.agentlan.mobile.alerts.AlertOp
import dev.agentlan.mobile.alerts.AlertSettings
import dev.agentlan.mobile.data.SavedConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * The single AgentLAN foreground service. It watches every saved connection
 * with alerts enabled (and a saved PIN) through [AlertHub], subscribes with
 * `alerts.watch`, resyncs pending interactions after reconnect and posts
 * approvals/questions, finished runs and error notifications.
 *
 * It never sends chat commands: nothing is auto-sent from a notification;
 * answering happens in the chat's approval sheet after the notification opens
 * the exact chat. When no eligible connection remains it stops itself.
 *
 * Swiping AgentLAN away from Recents ([onTaskRemoved]) and the explicit Stop
 * AgentLAN action ([ACTION_STOP], from the notification action or the settings
 * screen) both run the complete stop in [BackgroundShutdown]: alert watchers
 * stop first, pending alerts and the foreground notification are withdrawn,
 * the in-app chat connection ends, the service stops itself and (for the
 * explicit action) the activity task closes. Nothing restarts until the app is
 * opened again, which restores the saved settings.
 */
class AlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var hub: AlertHub? = null
    private var runnerJob: Job? = null
    private var foregroundStarted = false
    private var eligibleIds: Set<String> = emptySet()

    /** True once a complete stop (or destruction) has begun; late alert ops are ignored. */
    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = WeakReference(this)
        AlertNotifications.ensureChannels(this)
        // Foreground promotion happens in onStartCommand so a stop-only intent
        // that starts this service never flashes the ongoing notification.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopEverything(StopTrigger.STOP_ACTION)
            return START_NOT_STICKY
        }
        // A user stop is in effect until the app is opened again: never restart
        // foreground alerts or watchers from a stale start command. Promote and
        // immediately end the service so a startForegroundService() obligation
        // is still satisfied if one ever arrives while stopped.
        if ((application as AgentLanApp).graph.backgroundStopped) {
            startForegroundCompat(AlertNotifications.foregroundNotification(this, getString(R.string.alert_service_connecting)))
            stopForeground(STOP_FOREGROUND_REMOVE)
            AlertNotifications.cancelForeground(this)
            foregroundStarted = false
            stopSelf()
            return START_NOT_STICKY
        }
        AlertNotifications.allowForeground()
        startForegroundCompat(AlertNotifications.foregroundNotification(this, getString(R.string.alert_service_connecting)))
        if (intent?.action == ACTION_RESYNC) {
            hub?.restart()
        }
        ensureRunner()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!TaskCloser.shouldStopOnTaskRemoved()) {
            // Back from the root screen is ordinary leaving: the alert service,
            // its watchers, the ongoing notification and the in-app connection
            // keep running, exactly as when the user presses Home.
            super.onTaskRemoved(rootIntent)
            return
        }
        // The task card was removed (Recents swipe): stop every background part
        // and stay stopped until AgentLAN is opened again.
        stopEverything(StopTrigger.RECENTS_SWIPE)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopping = true
        if (running?.get() === this) running = null
        runnerJob = null
        val graph = (application as AgentLanApp).graph
        val stillEligible = AlertSettings.shouldRunService(graph.connectionStore.state.value.connections)
        hub?.stop()
        hub = null
        scope.cancel()
        if (!stillEligible) {
            AlertNotifications.cancelAllPending(this)
            eligibleIds = emptySet()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        AlertNotifications.cancelForeground(this)
        foregroundStarted = false
        super.onDestroy()
    }

    /**
     * Runs the complete background stop once. Both the Recents swipe and the
     * explicit Stop AgentLAN action execute the same [BackgroundShutdown]
     * sequence; only the explicit action additionally closes the activity task.
     */
    private fun stopEverything(trigger: StopTrigger) {
        if (stopping) return
        stopping = true
        val graph = (application as AgentLanApp).graph
        BackgroundShutdown(object : BackgroundStopHooks {
            override fun stopAlertWatchers() {
                runnerJob?.cancel()
                runnerJob = null
                hub?.stop()
                hub = null
                scope.cancel()
                eligibleIds = emptySet()
            }

            override fun cancelPendingAlerts() {
                // The complete stop closes the task: no chat stays on screen.
                AlertNotifications.chatViews(this@AlertService).clearView()
                AlertNotifications.cancelAllPending(this@AlertService)
            }

            override fun removeForegroundNotification() {
                stopForeground(STOP_FOREGROUND_REMOVE)
                AlertNotifications.cancelForeground(this@AlertService)
                foregroundStarted = false
            }

            override fun stopActiveConnection() {
                graph.stopLocalRuntime()
            }

            override fun closeTask() {
                TaskCloser.finishTask(this@AlertService)
            }

            override fun stopService() {
                stopSelf()
            }
        }).stop(trigger)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (foregroundStarted) return
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                AlertNotifications.FOREGROUND_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(AlertNotifications.FOREGROUND_ID, notification)
        }
        foregroundStarted = true
    }

    private fun ensureRunner() {
        if (runnerJob?.isActive == true) return
        val graph = (application as AgentLanApp).graph
        runnerJob = scope.launch {
            graph.connectionStore.ensureLoaded()
            graph.connectionStore.state
                .map { AlertSettings.alertConnections(it.connections) }
                .distinctUntilChanged { a, b -> signature(a) == signature(b) }
                .collectLatest { eligible ->
                    val newIds = eligible.map { it.id }.toSet()
                    val removedIds = eligibleIds - newIds
                    eligibleIds = newIds
                    hub?.stop()
                    hub = null
                    // Withdraw notifications of connections whose alerts were turned off or that were removed.
                    cancelNotificationsFor(removedIds)
                    if (eligible.isEmpty()) {
                        AlertNotifications.cancelAllPending(this@AlertService)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        AlertNotifications.cancelForeground(this@AlertService)
                        foregroundStarted = false
                        stopSelf()
                        return@collectLatest
                    }
                    val newHub = AlertHub(
                        connections = eligible,
                        pinProvider = { id -> graph.pinVault.get(id) },
                        scope = scope,
                        onOps = { op -> applyOp(op) },
                        chatViews = AlertNotifications.chatViews(this@AlertService),
                    )
                    hub = newHub
                    newHub.start()
                    val statusJob = launch {
                        newHub.status.collect { status ->
                            AlertNotifications.updateForeground(this@AlertService, status.summary)
                        }
                    }
                    try {
                        awaitCancellation()
                    } finally {
                        statusJob.cancel()
                        newHub.stop()
                        if (hub === newHub) hub = null
                    }
                }
        }
    }

    private fun applyOp(op: AlertOp) {
        // A late event from a watcher that was stopped mid-flight must not
        // re-post a notification after the complete stop withdrew them.
        if (stopping) return
        when (op) {
            is AlertOp.Post -> {
                val posted = AlertNotifications.post(this, op.notification)
                // If the stop began while the post was in flight, withdraw it
                // again so no pending alert survives the complete stop.
                if (posted && stopping) AlertNotifications.cancel(this, op.notification.notificationId)
            }

            is AlertOp.Cancel -> AlertNotifications.cancel(this, op.notificationId)
        }
    }

    private fun cancelNotificationsFor(connectionIds: Set<String>) {
        if (connectionIds.isEmpty()) return
        AlertNotifications.cancelForConnections(this, connectionIds)
    }

    /**
     * Called from the foreground UI when a chat becomes visible. The hub removes
     * that chat's pending interactions from its live alert state so a following
     * snapshot or resync cannot repost them; other chats are untouched.
     */
    private fun onChatViewed(connectionId: String, sessionId: String) {
        if (stopping) return
        hub?.onChatViewed(connectionId, sessionId)
    }

    private fun signature(connections: List<SavedConnection>): String = connections.joinToString("|") {
        "${it.id}:${it.name}:${it.baseUrl}:${it.alertsEnabled}:${it.pinSaved}:${it.harness.orEmpty()}"
    }

    companion object {
        const val ACTION_START = "dev.agentlan.mobile.action.ALERT_START"
        const val ACTION_RESYNC = "dev.agentlan.mobile.action.ALERT_RESYNC"

        /** Explicit Stop AgentLAN: runs the same complete stop as the Recents swipe. */
        const val ACTION_STOP = "dev.agentlan.mobile.action.ALERT_STOP"

        /** The running service, if any; weak so a destroyed service is never retained. */
        @Volatile
        private var running: WeakReference<AlertService>? = null

        /** Tells the live alert engine that the foreground app is showing a chat. */
        fun notifyChatViewed(connectionId: String, sessionId: String) {
            running?.get()?.onChatViewed(connectionId, sessionId)
        }
    }
}

/** Starts/stops the alert service from foreground app code. */
object AlertServiceController {
    fun start(context: Context, resync: Boolean = false) {
        val app = context.applicationContext
        val intent = Intent(app, AlertService::class.java).apply {
            action = if (resync) AlertService.ACTION_RESYNC else AlertService.ACTION_START
        }
        runCatching { ContextCompat.startForegroundService(app, intent) }
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        runCatching { app.stopService(Intent(app, AlertService::class.java)) }
    }

    /**
     * Delivers the explicit Stop AgentLAN command to [AlertService]. Starting
     * the service with the stop action (instead of calling stopService) lets
     * the service run the complete stop synchronously, including withdrawing
     * pending alerts and closing the task, and also handles the case where the
     * service was not running. Returns false when the command could not be
     * delivered so the caller can stop the same work directly.
     */
    fun requestStop(context: Context): Boolean {
        val app = context.applicationContext
        val intent = Intent(app, AlertService::class.java).apply { action = AlertService.ACTION_STOP }
        return runCatching { app.startService(intent) != null }.getOrDefault(false)
    }
}
