package dev.agentlan.mobile.alerts

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.proto.ActiveRunAlert
import dev.agentlan.mobile.proto.AlertsSnapshot
import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.InteractionEvent
import dev.agentlan.mobile.proto.PendingAlert
import dev.agentlan.mobile.proto.RunEvent

/**
 * Per-connection alert state machine. It turns `alerts.watch` snapshots and
 * live alert events into [AlertOp]s and, crucially, resyncs pending
 * interactions on every reconnect snapshot:
 *
 * - every pending interaction in a snapshot is (re)posted so nothing missed
 *   while offline is lost;
 * - pending interactions that disappeared from the snapshot are cancelled;
 * - interactions requested/resolved live are posted/cancelled individually.
 *
 * Viewing a chat auto-dismisses its notifications: [onChatViewed] withdraws the
 * chat's pending interactions and marks them seen through [chatViews], so a
 * later snapshot, resync or service restart cannot repost those stale
 * notifications. Live run/error/interaction events of the chat currently on
 * screen are suppressed as well; other chats and host-level alerts are never
 * affected. Once the interaction resolves (or disappears from a snapshot) its
 * dismissal is forgotten, so a later new interaction in that chat notifies
 * again.
 *
 * Purely in-memory JVM logic; no Android or network types.
 */
class AlertSession(
    val connection: SavedConnection,
    private val chatViews: AlertChatViewState = AlertChatViewState(),
) {
    private val pending = LinkedHashMap<String, PendingAlert>()
    private val activeRuns = LinkedHashMap<String, ActiveRunAlert>()

    val pendingCount: Int get() = synchronized(this) { pending.size }
    val activeRunCount: Int get() = synchronized(this) { activeRuns.size }

    /** Reconnect resync from `alerts.watch` (snapshot replaces local alert state). */
    @Synchronized
    fun onSnapshot(snapshot: AlertsSnapshot): List<AlertOp> {
        val ops = mutableListOf<AlertOp>()
        val incoming = LinkedHashMap<String, PendingAlert>()
        for (alert in snapshot.pending) {
            incoming[pendingKey(alert.session.id, alert.interaction.id)] = alert
        }
        if (snapshot.watching) {
            chatViews.retainPending(
                connection.id,
                incoming.values.map { interactionKey(it.session.id, it.interaction.id) }.toSet(),
            )
        }
        for ((key, old) in pending) {
            if (!incoming.containsKey(key)) {
                ops.add(AlertOp.Cancel(AlertKeys.notificationId(interactionKey(old.session.id, old.interaction.id))))
            }
        }
        pending.clear()
        pending.putAll(incoming)
        val notifications = incoming.values.map { alert ->
            alert.session.id to AlertContent.interactionNotification(connection, alert)
        }
        // Pending interactions of a chat that is on screen were seen in the app:
        // dismiss them so a later resync cannot bring the notification back.
        val viewedKeys = notifications
            .filter { (sessionId, _) -> chatViews.isViewed(connection.id, sessionId) }
            .map { (_, notification) -> notification.key }
        if (viewedKeys.isNotEmpty()) chatViews.dismiss(viewedKeys)
        for ((_, notification) in notifications) {
            ops.add(
                if (chatViews.isDismissed(notification.key)) {
                    // Already seen by viewing the chat: withdraw any stale copy
                    // instead of posting it again.
                    AlertOp.Cancel(notification.notificationId)
                } else {
                    AlertOp.Post(notification)
                },
            )
        }
        activeRuns.clear()
        for (run in snapshot.activeRuns) {
            activeRuns[runKey(run.session.id, run.runId)] = run
        }
        return ops
    }

    @Synchronized
    fun onInteractionRequested(event: InteractionEvent): List<AlertOp> {
        val interaction = event.interaction ?: return emptyList()
        val sessionId = event.sessionId
        val session = event.session
        val key = pendingKey(sessionId, interaction.id)
        val alert = PendingAlert(
            session = session ?: emptySession(sessionId),
            interaction = interaction,
        )
        pending[key] = alert
        val notification = AlertContent.interactionNotification(
            connectionId = connection.id,
            connectionName = connection.name,
            sessionId = sessionId,
            chatTitle = session?.title,
            interaction = interaction,
        )
        if (chatViews.isViewed(connection.id, sessionId)) {
            chatViews.dismiss(listOf(notification.key))
        }
        return listOf(
            if (chatViews.isDismissed(notification.key)) {
                AlertOp.Cancel(notification.notificationId)
            } else {
                AlertOp.Post(notification)
            },
        )
    }

    @Synchronized
    fun onInteractionResolved(event: InteractionEvent): List<AlertOp> {
        val interactionId = event.interaction?.id ?: return emptyList()
        val notificationKey = interactionKey(event.sessionId, interactionId)
        // The interaction is settled: a later interaction (even with the same
        // id) must notify normally again.
        chatViews.forget(notificationKey)
        val key = pendingKey(event.sessionId, interactionId)
        val removed = pending.remove(key)
        if (removed == null && event.action != "resolved") return emptyList()
        return listOf(AlertOp.Cancel(AlertKeys.notificationId(notificationKey)))
    }

    @Synchronized
    fun onRunEvent(event: RunEvent): List<AlertOp> {
        if (event.status == "finished" || event.status == "stopped" || event.status == "error") {
            activeRuns.remove(runKey(event.sessionId, event.runId))
        }
        if (chatViews.isViewed(connection.id, event.sessionId)) return emptyList()
        val notification = AlertContent.runNotification(connection, event) ?: return emptyList()
        return listOf(AlertOp.Post(notification))
    }

    @Synchronized
    fun onError(event: ErrorEvent): List<AlertOp> {
        if (chatViews.isViewed(connection.id, event.sessionId)) return emptyList()
        return listOf(AlertOp.Post(AlertContent.errorNotification(connection, event)))
    }

    /**
     * The chat [sessionId] is now on screen: every pending interaction of this
     * connection for that chat is marked seen-by-viewing and its notification
     * is withdrawn. Pending interactions of other chats are left alone.
     */
    @Synchronized
    fun onChatViewed(sessionId: String): List<AlertOp> {
        val ops = mutableListOf<AlertOp>()
        val keys = mutableListOf<String>()
        for (alert in pending.values) {
            if (alert.session.id != sessionId) continue
            val key = interactionKey(alert.session.id, alert.interaction.id)
            keys.add(key)
            ops.add(AlertOp.Cancel(AlertKeys.notificationId(key)))
        }
        if (keys.isNotEmpty()) chatViews.dismiss(keys)
        return ops
    }

    private fun pendingKey(sessionId: String, interactionId: String): String = "$sessionId:$interactionId"

    private fun runKey(sessionId: String, runId: String): String = "$sessionId:$runId"

    private fun interactionKey(sessionId: String, interactionId: String): String =
        AlertKeys.interaction(connection.id, sessionId, interactionId)

    private fun emptySession(sessionId: String) = dev.agentlan.mobile.proto.SessionSummary(
        id = sessionId,
        title = "",
        createdAt = 0L,
        updatedAt = 0L,
    )
}
