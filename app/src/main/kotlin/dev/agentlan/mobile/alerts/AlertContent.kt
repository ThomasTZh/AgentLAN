package dev.agentlan.mobile.alerts

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.PendingAlert
import dev.agentlan.mobile.proto.RunEvent

/** Notification channels from the product brief. */
enum class AlertChannel { APPROVALS, FINISHED, ERRORS }

/**
 * One alert notification. Title and body always carry the connection name, the
 * chat title, the event kind and a short preview; never a PIN, cookie or full
 * transcript.
 */
data class AlertNotification(
    val key: String,
    val channel: AlertChannel,
    /** Owning connection; the service uses it to withdraw notifications when alerts are turned off. */
    val connectionId: String,
    val connectionName: String,
    val chatTitle: String,
    val eventKind: String,
    val preview: String,
    val deepLink: ChatDeepLink?,
    val notificationId: Int = AlertKeys.notificationId(key),
) {
    val title: String get() = "$connectionName · $chatTitle"
    val body: String get() = if (preview.isBlank()) eventKind else "$eventKind: $preview"

    /** Chat session this alert belongs to; null for host-level errors. */
    val sessionId: String? get() = deepLink?.sessionId

    /** True for approval/question notifications that can be resynced from a snapshot. */
    val isInteraction: Boolean get() = deepLink?.interactionId != null
}

/** Side effects emitted by [AlertSession]/[AlertHub]; applied to NotificationManager by the service. */
sealed interface AlertOp {
    data class Post(val notification: AlertNotification) : AlertOp
    data class Cancel(val notificationId: Int) : AlertOp
}

/** Stable notification identities (pure; no Android ids). */
object AlertKeys {
    const val MAX_PREVIEW_LENGTH = 120
    const val INTERACTION_PREFIX = "interaction:"

    fun interaction(connectionId: String, sessionId: String, interactionId: String): String =
        "$INTERACTION_PREFIX$connectionId:$sessionId:$interactionId"

    /** Prefix shared by every pending-interaction key of one connection. */
    fun interactionPrefix(connectionId: String): String = "$INTERACTION_PREFIX$connectionId:"

    fun isInteractionKey(key: String): Boolean = key.startsWith(INTERACTION_PREFIX)

    fun run(connectionId: String, sessionId: String, runId: String, status: String): String =
        "run:$connectionId:$sessionId:$runId:$status"

    fun error(connectionId: String, sessionId: String?, code: String, message: String): String =
        "error:$connectionId:${sessionId ?: "host"}:$code:${Math.floorMod(message.hashCode(), 1_000_000)}"

    /** Reserved range starts above the fixed foreground-service notification id. */
    fun notificationId(key: String): Int = 2000 + Math.floorMod(key.hashCode(), 1_000_000)
}

/**
 * Pure builder for alert notification text. All input is display metadata
 * (connection name, chat title, interaction prompt/question, run state, short
 * host preview/error); secrets and transcripts are never passed here. Preview
 * text is collapsed to one line and truncated hard so a long message can never
 * become a full transcript in the notification shade.
 */
object AlertContent {
    const val MAX_PREVIEW = AlertKeys.MAX_PREVIEW_LENGTH

    fun preview(raw: String?, max: Int = MAX_PREVIEW): String {
        if (raw.isNullOrBlank()) return ""
        val limit = max.coerceAtLeast(2)
        val builder = StringBuilder()
        var lastWasGap = false
        for (ch in raw) {
            val gap = ch.isWhitespace() || ch.isISOControl()
            if (gap) {
                if (builder.isNotEmpty() && !lastWasGap) {
                    builder.append(' ')
                    lastWasGap = true
                }
            } else {
                builder.append(ch)
                lastWasGap = false
            }
        }
        val cleaned = builder.toString().trim()
        if (cleaned.length <= limit) return cleaned
        return cleaned.take(limit - 1).trimEnd() + "…"
    }

    fun interactionKindLabel(interaction: Interaction): String = when (interaction.kind) {
        "confirm" -> "Approval needed"
        "choice" -> "Choice requested"
        "text" -> "Text requested"
        "editor" -> "Editor requested"
        "questions" -> "Questions waiting"
        else -> "Request waiting"
    }

    fun interactionPreview(interaction: Interaction): String {
        val candidate = listOf(
            interaction.prompt,
            interaction.title,
            interaction.questions?.firstOrNull()?.prompt,
            interaction.options?.firstOrNull()?.label,
        ).firstOrNull { !it.isNullOrBlank() }
        return preview(candidate) .ifBlank { "Open AgentLAN to respond." }
    }

    fun interactionNotification(connection: SavedConnection, pending: PendingAlert): AlertNotification =
        interactionNotification(
            connectionId = connection.id,
            connectionName = connection.name,
            sessionId = pending.session.id,
            chatTitle = pending.session.title,
            interaction = pending.interaction,
        )

    fun interactionNotification(
        connectionId: String,
        connectionName: String,
        sessionId: String,
        chatTitle: String?,
        interaction: Interaction,
    ): AlertNotification = AlertNotification(
        key = AlertKeys.interaction(connectionId, sessionId, interaction.id),
        channel = AlertChannel.APPROVALS,
        connectionId = connectionId,
        connectionName = connectionName,
        chatTitle = chatTitle?.takeIf { it.isNotBlank() } ?: "Untitled chat",
        eventKind = interactionKindLabel(interaction),
        preview = interactionPreview(interaction),
        deepLink = ChatDeepLink(connectionId = connectionId, sessionId = sessionId, interactionId = interaction.id),
    )

    /** Terminal run events only; non-terminal run events produce no notification. */
    fun runNotification(connection: SavedConnection, event: RunEvent): AlertNotification? =
        runNotification(connection.id, connection.name, event)

    fun runNotification(connectionId: String, connectionName: String, event: RunEvent): AlertNotification? {
        val chatTitle = event.session?.title?.takeIf { it.isNotBlank() } ?: "Untitled chat"
        val sessionPreview = preview(event.session?.preview)
        val kind: String
        val channel: AlertChannel
        val text: String
        when (event.status) {
            "finished" -> {
                kind = "Run finished"
                channel = AlertChannel.FINISHED
                text = sessionPreview.ifBlank { "The run finished." }
            }

            "stopped" -> {
                kind = "Run stopped"
                channel = AlertChannel.FINISHED
                text = sessionPreview.ifBlank { "The run was stopped." }
            }

            "error" -> {
                kind = "Run failed"
                channel = AlertChannel.ERRORS
                text = preview(event.error?.message).ifBlank { "The run failed." }
            }

            else -> return null
        }
        return AlertNotification(
            key = AlertKeys.run(connectionId, event.sessionId, event.runId, event.status),
            channel = channel,
            connectionId = connectionId,
            connectionName = connectionName,
            chatTitle = chatTitle,
            eventKind = kind,
            preview = text,
            deepLink = ChatDeepLink(connectionId = connectionId, sessionId = event.sessionId),
        )
    }

    fun errorNotification(connection: SavedConnection, event: ErrorEvent): AlertNotification =
        errorNotification(connection.id, connection.name, event)

    fun errorNotification(connectionId: String, connectionName: String, event: ErrorEvent): AlertNotification {
        val sessionId = event.sessionId?.takeIf { it.isNotBlank() }
        val chatTitle = event.session?.title?.takeIf { it.isNotBlank() }
            ?: if (sessionId == null) "Host alerts" else "Untitled chat"
        return AlertNotification(
            key = AlertKeys.error(connectionId, sessionId, event.code, event.message),
            channel = AlertChannel.ERRORS,
            connectionId = connectionId,
            connectionName = connectionName,
            chatTitle = chatTitle,
            eventKind = if (sessionId == null) "Host error" else "Chat error",
            preview = preview(event.message).ifBlank { "The host reported an error." },
            deepLink = sessionId?.let { ChatDeepLink(connectionId = connectionId, sessionId = it) },
        )
    }
}

/**
 * Alert eligibility rules shared by the service, settings screen and tests.
 * A connection is watched only when the user left alerts on for it and a PIN
 * is saved (without a PIN the service could never authenticate).
 */
object AlertSettings {
    fun alertConnections(connections: List<SavedConnection>): List<SavedConnection> =
        connections.filter { it.alertsEnabled && it.pinSaved }

    fun shouldRunService(connections: List<SavedConnection>): Boolean =
        alertConnections(connections).isNotEmpty()

    fun alertsOnCount(connections: List<SavedConnection>): Int =
        connections.count { it.alertsEnabled }

    fun summary(connections: List<SavedConnection>): String {
        val watching = alertConnections(connections).size
        return when (watching) {
            0 -> "Background alerts are off."
            1 -> "Background alerts are running for 1 connection."
            else -> "Background alerts are running for $watching connections."
        }
    }

    /** Battery-optimization hint is offered when alerts should run and Android may still restrict them. */
    fun needsBatteryHint(connections: List<SavedConnection>, batteryOptimizationIgnored: Boolean): Boolean =
        !batteryOptimizationIgnored && shouldRunService(connections)
}
