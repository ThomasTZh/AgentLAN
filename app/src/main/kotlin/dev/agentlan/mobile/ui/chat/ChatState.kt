package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.DeliveryEvent
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.ThinkingOption
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.chats.ChatConnectionUi

const val MAX_CHAT_ATTACHMENTS = 8

/** An in-progress edit of a user message; the composer sends `editOf`. */
data class EditTarget(val messageId: String, val originalText: String)

sealed interface AttachmentStatus {
    data object Uploading : AttachmentStatus
    data object Ready : AttachmentStatus
    data class Failed(val message: String) : AttachmentStatus
}

/** One attachment in the composer. [preview] holds image bytes for thumbnails. */
data class ComposerAttachment(
    val localId: String,
    val name: String,
    val mime: String,
    /** `image` or `file`, matching the protocol attachment kind. */
    val kind: String,
    val size: Long,
    val status: AttachmentStatus = AttachmentStatus.Uploading,
    val uploadId: String? = null,
    val progress: Float = 0f,
    val error: String? = null,
    val preview: ByteArray? = null,
)

data class ComposerState(
    val text: String = "",
    val attachments: List<ComposerAttachment> = emptyList(),
    val editing: EditTarget? = null,
    /** The normal draft set aside while a message is being edited. */
    val editDraft: String = "",
    val sending: Boolean = false,
    val draftLoaded: Boolean = false,
)

/** Everything the native chat screen renders, produced by [ChatController]. */
data class ChatUiState(
    val sessionId: String,
    val connectionName: String,
    val session: SessionSummary? = null,
    val capabilities: Capabilities = Capabilities(),
    val models: List<ModelOption> = emptyList(),
    val thinking: List<ThinkingOption> = emptyList(),
    val defaultModel: String? = null,
    val defaultThinking: String? = null,
    val items: List<TranscriptItem> = emptyList(),
    /** Strongest delivery state seen per transcript item (ticks never downgrade). */
    val deliveries: Map<String, DeliveryState> = emptyMap(),
    val pendingInteractions: List<Interaction> = emptyList(),
    val activeRun: ActiveRun? = null,
    val connection: ChatConnectionUi = ChatConnectionUi.Connecting,
    val loading: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val runError: String? = null,
    val sessionDeleted: Boolean = false,
    val composer: ComposerState = ComposerState(),
    val answeringInteractionId: String? = null,
    val interactionError: String? = null,
    val stopping: Boolean = false,
) {
    val online: Boolean get() = connection is ChatConnectionUi.Online
    val running: Boolean get() = activeRun != null
    val canWrite: Boolean get() = online && !sessionDeleted
    val pendingCount: Int get() = pendingInteractions.size
    val activeInteraction: Interaction? get() = pendingInteractions.firstOrNull()

    val title: String
        get() = session?.title?.takeIf { it.isNotBlank() } ?: "Chat"

    val currentModelId: String?
        get() = session?.model?.takeIf { it.isNotBlank() } ?: defaultModel

    val currentModelLabel: String
        get() = models.firstOrNull { it.id == currentModelId }?.label?.takeIf { it.isNotBlank() }
            ?: currentModelId
            ?: "Model"

    val currentThinkingId: String?
        get() = session?.thinking?.takeIf { it.isNotBlank() } ?: defaultThinking

    val currentThinkingLabel: String
        get() = thinking.firstOrNull { it.id == currentThinkingId }?.label?.takeIf { it.isNotBlank() }
            ?: currentThinkingId
            ?: "Thinking"

    val hasUploadingAttachment: Boolean get() = composer.attachments.any { it.status is AttachmentStatus.Uploading }
    val hasFailedAttachment: Boolean get() = composer.attachments.any { it.status is AttachmentStatus.Failed }
    val readyAttachmentIds: List<String>
        get() = composer.attachments.mapNotNull { attachment -> (attachment.status as? AttachmentStatus.Ready)?.let { attachment.uploadId } }

    val canSend: Boolean
        get() = canWrite &&
            !composer.sending &&
            activeRun == null &&
            !hasUploadingAttachment &&
            !hasFailedAttachment &&
            (composer.text.isNotBlank() || composer.attachments.any { it.status is AttachmentStatus.Ready })

    val canStop: Boolean get() = online && activeRun != null && !stopping

    val canAttach: Boolean get() = canWrite && composer.attachments.size < MAX_CHAT_ATTACHMENTS && !composer.sending

    val showModelPicker: Boolean get() = capabilities.modelPicker && models.isNotEmpty()
    val showThinkingPicker: Boolean get() = capabilities.thinkingPicker && thinking.isNotEmpty()
}

/**
 * Strongest delivery state wins: read > failed > sent; nothing ever downgrades.
 * A `sent` that arrives after a failure is ignored (a failed prompt never picks
 * up a tick later); a `read` never loses to failure or sent.
 */
fun mergeDelivery(current: DeliveryState?, incoming: DeliveryState?): DeliveryState? {
    if (current == null) return incoming
    if (incoming == null) return current
    val readAt = current.readAt ?: incoming.readAt
    val sentAt = current.sentAt ?: incoming.sentAt
    if (readAt != null) return DeliveryState(sentAt = sentAt, readAt = readAt)
    val currentFailed = current.failedAt
    val incomingFailed = incoming.failedAt
    if (currentFailed != null || incomingFailed != null) {
        val failedAt = currentFailed ?: incomingFailed!!
        // A sent seen only after a failure is not a real tick; a sent carried by the
        // same state as the failure (or seen before it) is kept for context.
        val effectiveSent = current.sentAt
            ?: incoming.sentAt.takeIf { incomingFailed != null || currentFailed == null }
        return DeliveryState(
            sentAt = effectiveSent,
            failedAt = failedAt,
            error = current.error?.takeIf { it.isNotBlank() } ?: incoming.error,
        )
    }
    return DeliveryState(sentAt = sentAt)
}

fun deliveryFromEvent(event: DeliveryEvent): DeliveryState = when (event.phase) {
    "read" -> DeliveryState(readAt = event.at)
    "sent" -> DeliveryState(sentAt = event.at)
    "failed" -> DeliveryState(failedAt = event.at, error = event.error)
    else -> DeliveryState()
}

/** Delivery for an item combines the snapshot value with the strongest live state seen. */
fun effectiveDelivery(item: TranscriptItem, deliveries: Map<String, DeliveryState>): DeliveryState? =
    mergeDelivery(item.delivery, deliveries[item.id])

/** Transcript ordering: by createdAt, then array order (stable sort). */
fun sortTranscript(items: List<TranscriptItem>): List<TranscriptItem> = items.sortedBy { it.createdAt }

/** Text a message action copies (tool items fall back to their output). */
fun copyableText(item: TranscriptItem): String = item.text.ifBlank { item.tool?.output.orEmpty() }

fun interactionOptions(interaction: Interaction): List<InteractionOption> =
    interaction.options?.takeIf { it.isNotEmpty() }
        ?: if (interaction.kind == "confirm") defaultConfirmOptions() else emptyList()

fun questionOptions(question: InteractionQuestion): List<InteractionOption> =
    question.options?.takeIf { it.isNotEmpty() }
        ?: if (question.kind == "confirm") defaultConfirmOptions() else emptyList()

fun defaultConfirmOptions(): List<InteractionOption> =
    listOf(InteractionOption(id = "yes", label = "Yes"), InteractionOption(id = "no", label = "No"))

fun defaultInteractionTitle(kind: String): String = when (kind) {
    "confirm" -> "Approval needed"
    "choice" -> "Choose an option"
    "text" -> "Enter a value"
    "editor" -> "Edit content"
    "questions" -> "Questions"
    else -> "Request"
}

/** Remaining time shown on approval sheets, e.g. `0:42` or `1:05`. */
fun formatRemaining(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) + 999L) / 1000L
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
