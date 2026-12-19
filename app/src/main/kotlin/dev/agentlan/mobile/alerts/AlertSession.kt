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
 * Purely in-memory JVM logic; no Android or network types.
 */
class AlertSession(
    val connection: SavedConnection,
) {
    private val pending = LinkedHashMap<String, PendingAlert>()
    private val activeRuns = LinkedHashMap<String, ActiveRunAlert>()

    val pendingCount: Int get() = pending.size
    val activeRunCount: Int get() = activeRuns.size

    /** Reconnect resync from `alerts.watch` (snapshot replaces local alert state). */
    fun onSnapshot(snapshot: AlertsSnapshot): List<AlertOp> {
        val ops = mutableListOf<AlertOp>()
        val incoming = LinkedHashMap<String, PendingAlert>()
        for (alert in snapshot.pending) {
            incoming[pendingKey(alert.session.id, alert.interaction.id)] = alert
        }
        for ((key, old) in pending) {
            if (!incoming.containsKey(key)) {
                ops.add(AlertOp.Cancel(AlertKeys.notificationId(AlertKeys.interaction(connection.id, old.session.id, old.interaction.id))))
            }
        }
        pending.clear()
        pending.putAll(incoming)
        for (alert in incoming.values) {
            ops.add(AlertOp.Post(AlertContent.interactionNotification(connection, alert)))
        }
        activeRuns.clear()
        for (run in snapshot.activeRuns) {
            activeRuns[runKey(run.session.id, run.runId)] = run
        }
        return ops
    }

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
        return listOf(
            AlertOp.Post(
                AlertContent.interactionNotification(
                    connectionId = connection.id,
                    connectionName = connection.name,
                    sessionId = sessionId,
                    chatTitle = session?.title,
                    interaction = interaction,
                ),
            ),
        )
    }

    fun onInteractionResolved(event: InteractionEvent): List<AlertOp> {
        val interactionId = event.interaction?.id ?: return emptyList()
        val key = pendingKey(event.sessionId, interactionId)
        val removed = pending.remove(key)
        if (removed == null && event.action != "resolved") return emptyList()
        return listOf(
            AlertOp.Cancel(AlertKeys.notificationId(AlertKeys.interaction(connection.id, event.sessionId, interactionId))),
        )
    }

    fun onRunEvent(event: RunEvent): List<AlertOp> {
        if (event.status == "finished" || event.status == "stopped" || event.status == "error") {
            activeRuns.remove(runKey(event.sessionId, event.runId))
        }
        val notification = AlertContent.runNotification(connection, event) ?: return emptyList()
        return listOf(AlertOp.Post(notification))
    }

    fun onError(event: ErrorEvent): List<AlertOp> =
        listOf(AlertOp.Post(AlertContent.errorNotification(connection, event)))

    private fun pendingKey(sessionId: String, interactionId: String): String = "$sessionId:$interactionId"

    private fun runKey(sessionId: String, runId: String): String = "$sessionId:$runId"

    private fun emptySession(sessionId: String) = dev.agentlan.mobile.proto.SessionSummary(
        id = sessionId,
        title = "",
        createdAt = 0L,
        updatedAt = 0L,
    )
}
