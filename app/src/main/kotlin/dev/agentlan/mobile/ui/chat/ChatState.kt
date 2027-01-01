package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.DeliveryEvent
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.TeamState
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

/**
 * Exact host run timing observed live from `run` events (`started` startedAt,
 * terminal endedAt). Nullable fields mean the host did not report that
 * boundary; Work details never substitutes a locally guessed timestamp.
 */
data class RunTiming(
    val startedAt: Long? = null,
    val endedAt: Long? = null,
)

/** Everything the native chat screen renders, produced by [ChatController]. */
data class ChatUiState(
    val sessionId: String,
    val connectionName: String,
    val session: SessionSummary? = null,
    /**
     * Read-only built-in Agent Teams state for this chat (protocol 1 additive
     * v1.6). Replaced by `sessions.open.team` and live `team` events; cleared
     * when the host omits it, deletes the chat or stops advertising
     * `capabilities.agentTeams`.
     */
    val team: TeamState? = null,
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
    /** Device-local "Work details" mode; changes apply without restarting the connection. */
    val workDetailsMode: WorkDetailsMode = WorkDetailsMode.DETAILED,
    /** Device-local "When to Collapse Work Details" timing. */
    val collapseTiming: CollapseTiming = CollapseTiming.ON_COMPLETION,
    /** Device-local normal Send while working mode (v1.6.1, default Queue). */
    val followUpMode: FollowUpMode = FollowUpMode.QUEUE,
    /** Device-local Replies After Collapse setting (v1.6.1, default Final answer only). */
    val foldedReplies: FoldedReplies = FoldedReplies.FINAL,
    /** Terminal run outcomes observed live in this view (runId -> finished/stopped/error). */
    val runOutcomes: Map<String, String> = emptyMap(),
    /** Exact live run boundaries observed in this view (runId -> host startedAt/endedAt). */
    val runTimings: Map<String, RunTiming> = emptyMap(),
    /** Incremented when a prompt submission is accepted locally (next-message collapse trigger). */
    val promptSubmitCount: Int = 0,
    /**
     * True after a model-change thinking fallback was rejected and no valid
     * host-backed level is known: the Thinking chip is hidden until the next
     * session summary reconciles (spec 6.3 error recovery).
     */
    val thinkingSelectionSuppressed: Boolean = false,
    /** Active local-file download confirmation/progress/result dialog, if any. */
    val download: ChatDownloadUiState? = null,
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

    val currentModel: ModelOption?
        get() = models.firstOrNull { it.id == currentModelId }

    val currentModelLabel: String
        get() = currentModel?.label?.takeIf { it.isNotBlank() }
            ?: currentModelId
            ?: "Model"

    /** Resolved thinking levels/selection for the current model (spec 6.3). */
    val thinkingResolution: ThinkingResolution
        get() = ThinkingLevels.resolve(
            model = currentModel,
            fallbackThinking = thinking,
            topDefaultThinking = defaultThinking,
            currentThinking = session?.thinking,
        )

    /** Levels shown by the Thinking picker: only the current model's levels, in host order. */
    val thinkingOptions: List<ThinkingOption>
        get() = thinkingResolution.options

    /**
     * The resolved selected thinking id; null when the current model has no
     * levels or a failed fallback is awaiting reconciliation. Never an invalid
     * id for the current model.
     */
    val currentThinkingId: String?
        get() = if (thinkingSelectionSuppressed) null else thinkingResolution.selectedId

    val currentThinkingLabel: String
        get() = if (thinkingSelectionSuppressed) {
            "Thinking"
        } else {
            thinkingResolution.selectedLabel ?: "Thinking"
        }

    val hasUploadingAttachment: Boolean get() = composer.attachments.any { it.status is AttachmentStatus.Uploading }
    val hasFailedAttachment: Boolean get() = composer.attachments.any { it.status is AttachmentStatus.Failed }
    val readyAttachmentIds: List<String>
        get() = composer.attachments.mapNotNull { attachment -> (attachment.status as? AttachmentStatus.Ready)?.let { attachment.uploadId } }

    /** Any non-blank text or any attachment (uploading, failed or ready). */
    val hasDraft: Boolean
        get() = composer.text.isNotBlank() || composer.attachments.isNotEmpty()

    /** Follow-up modes this host advertises, in Queue then Steer order. */
    val supportedFollowUps: List<FollowUpMode>
        get() = buildList {
            if (capabilities.queue) add(FollowUpMode.QUEUE)
            if (capabilities.steer) add(FollowUpMode.STEER)
        }

    /**
     * The mode the normal Send uses while running: the saved preference when
     * supported, otherwise the first supported mode, otherwise null (legacy
     * host without follow-up support). The saved preference is never rewritten.
     */
    val effectiveFollowUpMode: FollowUpMode?
        get() {
            val supported = supportedFollowUps
            return if (followUpMode in supported) followUpMode else supported.firstOrNull()
        }

    /**
     * Whether the current draft can be submitted as a follow-up while a run is
     * active: writable/online, not already sending or stopping, not editing,
     * no uploading or failed attachments, within the text limit, and with
     * non-blank text or a ready attachment.
     */
    val followUpDraftReady: Boolean
        get() = canWrite &&
            !composer.sending &&
            !stopping &&
            composer.editing == null &&
            !hasUploadingAttachment &&
            !hasFailedAttachment &&
            composer.text.length <= 200_000 &&
            (composer.text.isNotBlank() || readyAttachmentIds.isNotEmpty())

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

    /**
     * Whether the Team chip/sheet is available: the host advertises built-in
     * Agent Teams and supplied state that is on, has retained tasks, or reports
     * a projection failure. Older hosts and Pi never show it.
     */
    val showTeam: Boolean
        get() {
            val current = team ?: return false
            return capabilities.agentTeams && TeamBoard.chipVisible(current)
        }

    /**
     * Thinking chip visibility: capability true, a non-empty resolved level
     * list for the current model (per-model or legacy fallback), a resolved
     * selection, and no unresolved fallback failure. A model with no levels
     * hides the chip entirely instead of showing an empty disabled chip.
     */
    val showThinkingPicker: Boolean
        get() = capabilities.thinkingPicker &&
            !thinkingSelectionSuppressed &&
            thinkingResolution.selectedId != null &&
            thinkingResolution.options.isNotEmpty()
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

/**
 * Strongest semantic delivery signal for a user item. Both semantic paths
 * (Pi/local exact prefill boundaries and DSH/cloud approximation) arrive as the
 * same delivery states, so the client never branches on the harness name.
 * [READ] wins over [FAILED], which wins over [SENT], matching [mergeDelivery];
 * null means the host gave no signal. The user bubble always renders the
 * two-indicator [DeliveryTicks] display even when this is null.
 */
enum class DeliveryTickState { SENT, READ, FAILED }

/** Resolves the strongest semantic tick state from a user item's delivery state. */
fun deliveryTickState(delivery: DeliveryState?): DeliveryTickState? = when {
    delivery == null -> null
    delivery.readAt != null -> DeliveryTickState.READ
    delivery.failedAt != null -> DeliveryTickState.FAILED
    delivery.sentAt != null -> DeliveryTickState.SENT
    else -> null
}

/**
 * Always-visible Sent and Read indicators for a user message. Both indicators
 * are drawn at the bottom-right of every bubble; [sent] and [read] turn on
 * independently (Read also implies Sent), while [failed] replaces both with the
 * red exclamation. An absent/empty delivery state, or a host without delivery
 * events, resolves to both indicators off (gray) rather than hiding them.
 */
data class DeliveryTicks(
    val sent: Boolean = false,
    val read: Boolean = false,
    val failed: Boolean = false,
)

/**
 * Resolves the two always-visible delivery indicators from a delivery state.
 * Read wins over failure and implies Sent; a failure without Read replaces the
 * indicators with the failed exclamation; Sent alone turns only Sent on.
 */
fun deliveryTicks(delivery: DeliveryState?): DeliveryTicks = when {
    delivery == null -> DeliveryTicks()
    delivery.readAt != null -> DeliveryTicks(sent = true, read = true)
    delivery.failedAt != null -> DeliveryTicks(failed = true)
    delivery.sentAt != null -> DeliveryTicks(sent = true)
    else -> DeliveryTicks()
}

/**
 * Resolves the indicators shown on a user bubble for the host capability.
 * A host without `deliveryTicks` still shows both indicators, all off (gray):
 * delivery snapshot state is ignored rather than showing blue or a failure
 * exclamation the host cannot provide.
 */
fun userDeliveryTicks(hostSupportsDeliveryTicks: Boolean, delivery: DeliveryState?): DeliveryTicks =
    if (hostSupportsDeliveryTicks) deliveryTicks(delivery) else DeliveryTicks()

/** Transcript ordering: by createdAt, then array order (stable sort). */
fun sortTranscript(items: List<TranscriptItem>): List<TranscriptItem> = items.sortedBy { it.createdAt }

/**
 * Applies one live item update without sorting the whole transcript.
 *
 * Streaming updates target the last item almost always; replacing in place
 * keeps the O(1) fast path there. A new item is inserted at its sorted
 * position (appended when it is newest), matching the stable createdAt order
 * [sortTranscript] produces without the O(n log n) cost on every token.
 */
fun upsertTranscriptItem(items: List<TranscriptItem>, item: TranscriptItem): List<TranscriptItem> {
    if (items.isNotEmpty()) {
        val last = items.last()
        if (last.id == item.id && last.createdAt == item.createdAt) {
            return items.toMutableList().also { it[it.lastIndex] = item }
        }
    }
    val index = items.indexOfFirst { it.id == item.id }
    if (index >= 0) {
        if (items[index].createdAt == item.createdAt) {
            return items.toMutableList().also { it[index] = item }
        }
        val without = items.toMutableList().also { it.removeAt(index) }
        return insertSortedTranscriptItem(without, item)
    }
    return insertSortedTranscriptItem(items, item)
}

private fun insertSortedTranscriptItem(
    items: List<TranscriptItem>,
    item: TranscriptItem,
): List<TranscriptItem> {
    if (items.isEmpty() || items.last().createdAt <= item.createdAt) return items + item
    var low = 0
    var high = items.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (items[mid].createdAt <= item.createdAt) low = mid + 1 else high = mid
    }
    return items.toMutableList().also { it.add(low, item) }
}

/** Text a message action copies (tool items fall back to their output). */
fun copyableText(item: TranscriptItem): String {
    val raw = item.text.ifBlank { item.tool?.output.orEmpty() }
    // Tool output can contain terminal/ANSI control bytes; copies keep the
    // visible text only. Message text is copied verbatim.
    return if (item.kind == "tool") ToolText.sanitizeTerminalText(raw) else raw
}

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
