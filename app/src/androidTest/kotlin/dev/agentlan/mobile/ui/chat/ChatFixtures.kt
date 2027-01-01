package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.ThinkingOption
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.ToolAttachment
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.TurnTiming
import dev.agentlan.mobile.ui.UiFixtures
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import kotlinx.serialization.json.JsonElement

/** Fixtures for chat-screen Compose UI tests. */
object ChatFixtures {
    val models = listOf(ModelOption("m1", "Model One"), ModelOption("m2", "Model Two"))
    val thinking = listOf(ThinkingOption("low", "Low"), ThinkingOption("high", "High"))

    fun user(
        id: String = "u1",
        text: String = "Hello there",
        createdAt: Long = 10,
        delivery: DeliveryState? = null,
        turn: TurnTiming? = null,
        runId: String? = null,
    ) = TranscriptItem(
        id = id,
        role = "user",
        kind = "message",
        text = text,
        createdAt = createdAt,
        delivery = delivery,
        turn = turn,
        runId = runId,
    )

    fun assistant(
        id: String = "a1",
        text: String = "Hi! I fixed it.",
        createdAt: Long = 20,
        status: String = "complete",
        runId: String? = null,
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "message",
        text = text,
        createdAt = createdAt,
        status = status,
        runId = runId,
    )

    fun thinking(
        id: String = "th1",
        text: String = "Let me check the logs...",
        createdAt: Long = 15,
        status: String = "complete",
        runId: String? = null,
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "thinking",
        text = text,
        createdAt = createdAt,
        status = status,
        runId = runId,
    )

    fun tool(
        id: String = "t1",
        output: String = "file.txt",
        createdAt: Long = 30,
        status: String = "completed",
        name: String = "bash",
        input: JsonElement? = null,
        runId: String? = null,
        itemStatus: String? = status,
        toolStatus: String? = status,
        attachments: List<ToolAttachment> = emptyList(),
        outputTruncated: Boolean = false,
        outputSize: Long? = null,
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = output,
        createdAt = createdAt,
        status = itemStatus,
        runId = runId,
        tool = ToolState(
            callId = "call_1",
            name = name,
            input = input,
            output = output,
            status = toolStatus,
            attachments = attachments,
            outputTruncated = outputTruncated,
            outputSize = outputSize,
        ),
    )

    fun notice(id: String = "n1", text: String = "Session started", createdAt: Long = 5) =
        TranscriptItem(id = id, role = "assistant", kind = "notice", text = text, createdAt = createdAt)

    fun error(id: String = "e1", text: String = "Provider failed", createdAt: Long = 6) =
        TranscriptItem(id = id, role = "assistant", kind = "error", text = text, createdAt = createdAt)

    fun agentUpdate(
        id: String = "update_1",
        text: String = "Full update details",
        update: AgentUpdate = AgentUpdate(
            family = "agentTeam",
            type = "memberMessage",
            title = "Agent Teams message",
            label = "Alice",
            summary = "Plan approved",
            status = "running",
        ),
        createdAt: Long = 15,
        runId: String? = null,
    ) = TranscriptItem(
        id = id,
        role = "system",
        kind = "notice",
        text = text,
        status = "complete",
        createdAt = createdAt,
        runId = runId,
        agentUpdate = update,
    )

    fun interaction(
        id: String = "i1",
        kind: String = "confirm",
        title: String? = "Run command",
        prompt: String? = "Allow bash?",
        options: List<dev.agentlan.mobile.proto.InteractionOption>? = null,
        questions: List<dev.agentlan.mobile.proto.InteractionQuestion>? = null,
        defaultValue: String? = null,
        allowEmpty: Boolean? = null,
        allowCustom: Boolean? = null,
        multiSelect: Boolean? = null,
        expiresAt: Long? = null,
        detail: String? = null,
        detailFormat: String? = null,
    ) = Interaction(
        id = id,
        kind = kind,
        title = title,
        prompt = prompt,
        detail = detail,
        detailFormat = detailFormat,
        options = options,
        questions = questions,
        defaultValue = defaultValue,
        allowEmpty = allowEmpty,
        allowCustom = allowCustom,
        multiSelect = multiSelect,
        expiresAt = expiresAt,
        createdAt = 1,
        status = "pending",
    )

    fun attachment(
        localId: String = "a1",
        name: String = "note.txt",
        mime: String = "text/plain",
        kind: String = "file",
        status: AttachmentStatus = AttachmentStatus.Ready,
        uploadId: String? = "up_1",
        progress: Float = 1f,
        error: String? = null,
    ) = ComposerAttachment(
        localId = localId,
        name = name,
        mime = mime,
        kind = kind,
        size = 3,
        status = status,
        uploadId = uploadId,
        progress = progress,
        error = error,
    )

    fun state(
        capabilities: Capabilities = UiFixtures.full,
        connection: ChatConnectionUi = ChatConnectionUi.Online,
        team: TeamState? = null,
        items: List<TranscriptItem> = emptyList(),
        deliveries: Map<String, DeliveryState> = emptyMap(),
        pending: List<Interaction> = emptyList(),
        activeRun: ActiveRun? = null,
        composer: ComposerState = ComposerState(),
        notice: String? = null,
        runError: String? = null,
        error: String? = null,
        loading: Boolean = false,
        stopping: Boolean = false,
        sessionDeleted: Boolean = false,
        answeringInteractionId: String? = null,
        interactionError: String? = null,
        models: List<ModelOption> = this.models,
        thinking: List<ThinkingOption> = this.thinking,
        workDetailsMode: WorkDetailsMode = WorkDetailsMode.DETAILED,
        collapseTiming: CollapseTiming = CollapseTiming.ON_COMPLETION,
        followUpMode: FollowUpMode = FollowUpMode.QUEUE,
        foldedReplies: FoldedReplies = FoldedReplies.FINAL,
        runOutcomes: Map<String, String> = emptyMap(),
        runTimings: Map<String, RunTiming> = emptyMap(),
        promptSubmitCount: Int = 0,
        download: ChatDownloadUiState? = null,
    ) = ChatUiState(
        sessionId = "s1",
        connectionName = "Desk Host",
        session = SessionSummary(id = "s1", title = "Fix login", model = "m1", thinking = "low", createdAt = 1, updatedAt = 2),
        team = team,
        capabilities = capabilities,
        models = models,
        thinking = thinking,
        defaultModel = "m1",
        defaultThinking = "low",
        items = items,
        deliveries = deliveries,
        pendingInteractions = pending,
        activeRun = activeRun,
        connection = connection,
        loading = loading,
        error = error,
        notice = notice,
        runError = runError,
        sessionDeleted = sessionDeleted,
        composer = composer,
        answeringInteractionId = answeringInteractionId,
        interactionError = interactionError,
        stopping = stopping,
        workDetailsMode = workDetailsMode,
        collapseTiming = collapseTiming,
        followUpMode = followUpMode,
        foldedReplies = foldedReplies,
        runOutcomes = runOutcomes,
        runTimings = runTimings,
        promptSubmitCount = promptSubmitCount,
        download = download,
    )
}
