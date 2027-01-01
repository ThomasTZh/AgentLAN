package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.DeliveryEvent
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.QuestionAnswer
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TeamTask
import dev.agentlan.mobile.proto.ThinkingOption
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.support.TestCapabilities
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStateTest {

    private fun state(
        capabilities: Capabilities = TestCapabilities.full,
        connection: ChatConnectionUi = ChatConnectionUi.Online,
        composer: ComposerState = ComposerState(),
        activeRun: ActiveRun? = null,
        sessionDeleted: Boolean = false,
        stopping: Boolean = false,
        session: SessionSummary? = null,
        team: TeamState? = null,
        models: List<ModelOption> = emptyList(),
        thinking: List<ThinkingOption> = emptyList(),
        defaultModel: String? = null,
        defaultThinking: String? = null,
        followUpMode: FollowUpMode = FollowUpMode.QUEUE,
        foldedReplies: FoldedReplies = FoldedReplies.FINAL,
    ) = ChatUiState(
        sessionId = "s1",
        connectionName = "Desk Host",
        session = session,
        team = team,
        capabilities = capabilities,
        models = models,
        thinking = thinking,
        defaultModel = defaultModel,
        defaultThinking = defaultThinking,
        connection = connection,
        composer = composer,
        activeRun = activeRun,
        sessionDeleted = sessionDeleted,
        stopping = stopping,
        followUpMode = followUpMode,
        foldedReplies = foldedReplies,
    )

    private fun attachment(
        id: String = "a1",
        status: AttachmentStatus = AttachmentStatus.Ready,
        uploadId: String? = "up_1",
    ) = ComposerAttachment(
        localId = id,
        name = "file.txt",
        mime = "text/plain",
        kind = "file",
        size = 3,
        status = status,
        uploadId = uploadId,
    )

    private fun item(
        id: String,
        text: String = "text",
        role: String = "assistant",
        kind: String = "message",
        createdAt: Long = 1,
        tool: ToolState? = null,
    ) = TranscriptItem(id = id, role = role, kind = kind, text = text, createdAt = createdAt, tool = tool)

    @Test
    fun followUpDraftPropertiesCoverTextAttachmentsAndBlockedStates() {
        val empty = state()
        assertFalse(empty.hasDraft)
        assertFalse(empty.followUpDraftReady)

        val text = state(composer = ComposerState(text = " hello "))
        assertTrue(text.hasDraft)
        assertTrue(text.followUpDraftReady)

        val ready = state(composer = ComposerState(attachments = listOf(attachment())))
        assertTrue(ready.hasDraft)
        assertTrue(ready.followUpDraftReady)

        val uploading = state(
            composer = ComposerState(text = "hi", attachments = listOf(attachment(status = AttachmentStatus.Uploading, uploadId = null))),
        )
        assertTrue(uploading.hasDraft)
        assertFalse(uploading.followUpDraftReady)

        val failed = state(
            composer = ComposerState(text = "hi", attachments = listOf(attachment(status = AttachmentStatus.Failed("no"), uploadId = null))),
        )
        assertTrue(failed.hasDraft)
        assertFalse(failed.followUpDraftReady)

        val tooLong = state(composer = ComposerState(text = "x".repeat(200_001)))
        assertFalse(tooLong.followUpDraftReady)
        val atLimit = state(composer = ComposerState(text = "x".repeat(200_000)))
        assertTrue(atLimit.followUpDraftReady)

        val editing = state(composer = ComposerState(text = "hi", editing = EditTarget("u1", "old")))
        assertFalse(editing.followUpDraftReady)

        val sending = state(composer = ComposerState(text = "hi", sending = true))
        assertFalse(sending.followUpDraftReady)

        val stopping = state(composer = ComposerState(text = "hi"), stopping = true)
        assertFalse(stopping.followUpDraftReady)

        val offline = state(composer = ComposerState(text = "hi"), connection = ChatConnectionUi.Offline("No route"))
        assertFalse(offline.followUpDraftReady)

        val deleted = state(composer = ComposerState(text = "hi"), sessionDeleted = true)
        assertFalse(deleted.followUpDraftReady)
    }

    @Test
    fun followUpModeResolutionFallsBackWithoutRewritingTheSavedPreference() {
        val full = state(followUpMode = FollowUpMode.STEER)
        assertEquals(listOf(FollowUpMode.QUEUE, FollowUpMode.STEER), full.supportedFollowUps)
        assertEquals(FollowUpMode.STEER, full.effectiveFollowUpMode)

        val queueOnly = state(
            capabilities = TestCapabilities.full.copy(steer = false),
            followUpMode = FollowUpMode.STEER,
        )
        assertEquals(listOf(FollowUpMode.QUEUE), queueOnly.supportedFollowUps)
        assertEquals(FollowUpMode.QUEUE, queueOnly.effectiveFollowUpMode)
        assertEquals(FollowUpMode.STEER, queueOnly.followUpMode)

        val steerOnly = state(
            capabilities = TestCapabilities.full.copy(queue = false),
            followUpMode = FollowUpMode.QUEUE,
        )
        assertEquals(listOf(FollowUpMode.STEER), steerOnly.supportedFollowUps)
        assertEquals(FollowUpMode.STEER, steerOnly.effectiveFollowUpMode)
        assertEquals(FollowUpMode.QUEUE, steerOnly.followUpMode)

        val legacy = state(
            capabilities = TestCapabilities.full.copy(queue = false, steer = false),
            followUpMode = FollowUpMode.QUEUE,
        )
        assertTrue(legacy.supportedFollowUps.isEmpty())
        assertNull(legacy.effectiveFollowUpMode)
    }

    @Test
    fun foldedRepliesDefaultsToFinalAnswerOnlyAndCanBeChanged() {
        assertEquals(FoldedReplies.FINAL, state().foldedReplies)
        assertEquals(FoldedReplies.ALL, state(foldedReplies = FoldedReplies.ALL).foldedReplies)
    }

    @Test
    fun deliveryMergesKeepTheStrongestStateAndNeverDowngrade() {
        val sent = DeliveryState(sentAt = 10)
        val read = DeliveryState(readAt = 20)
        val failed = DeliveryState(failedAt = 30, error = "Nope")

        assertEquals(DeliveryState(sentAt = 10, readAt = 20), mergeDelivery(sent, read))
        val sentAfterRead = mergeDelivery(DeliveryState(sentAt = 10, readAt = 20), sent)
        assertEquals(DeliveryState(sentAt = 10, readAt = 20), sentAfterRead)
        assertNull(sentAfterRead!!.failedAt)

        val failedAfterSent = mergeDelivery(sent, failed)
        assertEquals(DeliveryState(sentAt = 10, failedAt = 30, error = "Nope"), failedAfterSent)
        val sentAfterFailed = mergeDelivery(failedAfterSent, sent)
        assertEquals(DeliveryState(sentAt = 10, failedAt = 30, error = "Nope"), sentAfterFailed)

        // A read item stays read even if a failure or another sent arrives later.
        assertEquals(
            DeliveryState(sentAt = 10, readAt = 20),
            mergeDelivery(DeliveryState(sentAt = 10, readAt = 20), failed),
        )
        assertEquals(sent, mergeDelivery(null, sent))
        assertEquals(sent, mergeDelivery(sent, null))
        assertNull(mergeDelivery(null, null))
    }

    @Test
    fun deliveryEventsConvertToDeliveryStates() {
        assertEquals(DeliveryState(sentAt = 5), deliveryFromEvent(DeliveryEvent("s1", "u1", phase = "sent", at = 5)))
        assertEquals(DeliveryState(readAt = 7), deliveryFromEvent(DeliveryEvent("s1", "u1", phase = "read", at = 7)))
        assertEquals(
            DeliveryState(failedAt = 9, error = "lost"),
            deliveryFromEvent(DeliveryEvent("s1", "u1", phase = "failed", at = 9, error = "lost")),
        )
        assertEquals(DeliveryState(), deliveryFromEvent(DeliveryEvent("s1", "u1", phase = "unknown", at = 1)))
    }

    @Test
    fun effectiveDeliveryCombinesTheItemSnapshotWithLiveState() {
        val withSent = item("u1", role = "user").copy(delivery = DeliveryState(sentAt = 1))
        assertEquals(DeliveryState(sentAt = 1), effectiveDelivery(withSent, emptyMap()))
        val liveRead = mapOf("u1" to DeliveryState(readAt = 5))
        assertEquals(DeliveryState(sentAt = 1, readAt = 5), effectiveDelivery(withSent, liveRead))
        val liveFailed = mapOf("u1" to DeliveryState(failedAt = 6, error = "boom"))
        assertEquals(DeliveryState(sentAt = 1, failedAt = 6, error = "boom"), effectiveDelivery(withSent, liveFailed))
        val withNothing = item("u2", role = "user")
        assertNull(effectiveDelivery(withNothing, emptyMap()))
    }

    @Test
    fun deliveryTickStatePicksTheStrongestSignalAndIgnoresEmptyState() {
        assertNull(deliveryTickState(null))
        assertNull(deliveryTickState(DeliveryState()))
        assertEquals(DeliveryTickState.SENT, deliveryTickState(DeliveryState(sentAt = 10)))
        assertEquals(DeliveryTickState.READ, deliveryTickState(DeliveryState(sentAt = 10, readAt = 20)))
        assertEquals(
            DeliveryTickState.FAILED,
            deliveryTickState(DeliveryState(sentAt = 10, failedAt = 30, error = "lost")),
        )
        assertEquals(DeliveryTickState.FAILED, deliveryTickState(DeliveryState(failedAt = 30)))
        // Read is terminal: even a malformed state carrying both read and
        // failed timestamps keeps the read signal, never a failure tick.
        assertEquals(
            DeliveryTickState.READ,
            deliveryTickState(DeliveryState(sentAt = 10, readAt = 20, failedAt = 40)),
        )
    }

    @Test
    fun deliveryTicksAlwaysResolveBothIndicatorsIncludingNoSignalState() {
        // No delivery signal keeps both indicators present and off (gray).
        assertEquals(DeliveryTicks(), deliveryTicks(null))
        assertEquals(DeliveryTicks(), deliveryTicks(DeliveryState()))

        // Sent turns only the Sent indicator on; Read stays off.
        assertEquals(
            DeliveryTicks(sent = true, read = false, failed = false),
            deliveryTicks(DeliveryState(sentAt = 10)),
        )

        // Read turns both indicators on, even if only the read timestamp is present.
        assertEquals(
            DeliveryTicks(sent = true, read = true, failed = false),
            deliveryTicks(DeliveryState(sentAt = 10, readAt = 20)),
        )
        assertEquals(
            DeliveryTicks(sent = true, read = true, failed = false),
            deliveryTicks(DeliveryState(readAt = 20)),
        )

        // A failed send without Read replaces the indicators with the exclamation.
        assertEquals(DeliveryTicks(failed = true), deliveryTicks(DeliveryState(failedAt = 30)))
        assertEquals(
            DeliveryTicks(failed = true),
            deliveryTicks(DeliveryState(sentAt = 10, failedAt = 30, error = "lost")),
        )

        // Read wins over a late failure: both indicators stay on, no exclamation.
        assertEquals(
            DeliveryTicks(sent = true, read = true, failed = false),
            deliveryTicks(DeliveryState(sentAt = 10, readAt = 20, failedAt = 40)),
        )
    }

    @Test
    fun userDeliveryTicksGateSnapshotStateOnHostCapabilityWithoutHidingIndicators() {
        val sent = DeliveryState(sentAt = 10)
        val read = DeliveryState(sentAt = 10, readAt = 20)
        val failed = DeliveryState(sentAt = 10, failedAt = 30, error = "lost")

        // Supported host: indicators follow the resolved delivery state.
        assertEquals(DeliveryTicks(sent = true, read = false, failed = false), userDeliveryTicks(true, sent))
        assertEquals(DeliveryTicks(sent = true, read = true, failed = false), userDeliveryTicks(true, read))
        assertEquals(DeliveryTicks(failed = true), userDeliveryTicks(true, failed))
        assertEquals(DeliveryTicks(), userDeliveryTicks(true, null))

        // Unsupported host: both indicators remain visible but all off, even if
        // the item carries delivery snapshot fields the host cannot provide.
        assertEquals(DeliveryTicks(), userDeliveryTicks(false, null))
        assertEquals(DeliveryTicks(), userDeliveryTicks(false, DeliveryState()))
        assertEquals(DeliveryTicks(), userDeliveryTicks(false, sent))
        assertEquals(DeliveryTicks(), userDeliveryTicks(false, read))
        assertEquals(DeliveryTicks(), userDeliveryTicks(false, failed))
    }

    @Test
    fun deliveryTicksTransitionsFollowBothHostSemanticsWithoutDowngrade() {
        // Pi/local (exact prefill boundaries) and DSH/cloud (approximation) drive
        // the same phases; the two indicators advance monotonically and a late
        // failure never downgrades Read.
        val initial = deliveryTicks(null)
        assertEquals(DeliveryTicks(sent = false, read = false, failed = false), initial)

        val sent = mergeDelivery(null, deliveryFromEvent(DeliveryEvent("s1", "u1", "r1", "sent", 10, null)))
        assertEquals(DeliveryTicks(sent = true, read = false, failed = false), deliveryTicks(sent))

        val read = mergeDelivery(sent, deliveryFromEvent(DeliveryEvent("s1", "u1", "r1", "read", 20, null)))
        assertEquals(DeliveryTicks(sent = true, read = true, failed = false), deliveryTicks(read))

        val readAfterLateFailure = mergeDelivery(
            read,
            deliveryFromEvent(DeliveryEvent("s1", "u1", "r1", "failed", 30, "late")),
        )
        assertEquals(
            DeliveryTicks(sent = true, read = true, failed = false),
            deliveryTicks(readAfterLateFailure),
        )

        val failed = mergeDelivery(
            deliveryFromEvent(DeliveryEvent("s1", "u2", "r2", "sent", 10, null)),
            deliveryFromEvent(DeliveryEvent("s1", "u2", "r2", "failed", 15, "dead")),
        )
        assertEquals(DeliveryTicks(failed = true), deliveryTicks(failed))

        val unknown = mergeDelivery(null, deliveryFromEvent(DeliveryEvent("s1", "u3", phase = "unknown", at = 1)))
        assertEquals(DeliveryTicks(), deliveryTicks(unknown))
        assertEquals(
            DeliveryTicks(),
            deliveryTicks(effectiveDelivery(item("u4", role = "user"), emptyMap())),
        )
    }

    @Test
    fun deliveryTicksCombineSnapshotAndLiveDelivery() {
        val sentSnapshot = item("u1", role = "user").copy(delivery = DeliveryState(sentAt = 10))
        assertEquals(
            DeliveryTicks(sent = true, read = false, failed = false),
            deliveryTicks(effectiveDelivery(sentSnapshot, emptyMap())),
        )
        assertEquals(
            DeliveryTicks(sent = true, read = true, failed = false),
            deliveryTicks(
                effectiveDelivery(sentSnapshot, mapOf("u1" to DeliveryState(sentAt = 10, readAt = 20))),
            ),
        )
        val failedLive = mapOf("u1" to DeliveryState(failedAt = 30, error = "lost"))
        assertEquals(
            DeliveryTicks(failed = true),
            deliveryTicks(effectiveDelivery(sentSnapshot, failedLive)),
        )
    }

    @Test
    fun deliveryTickTransitionsMatchBothHostSemanticsWithoutDowngrade() {
        // Pi/local (exact prefill boundaries) and DSH/cloud (approximation) both
        // drive the same delivery phases once the host advertises deliveryTicks,
        // so the client resolves identical tick transitions with no harness branch.
        val sent = mergeDelivery(null, deliveryFromEvent(DeliveryEvent("s1", "u1", "r1", "sent", 10, null)))
        assertEquals(DeliveryTickState.SENT, deliveryTickState(sent))
        val read = mergeDelivery(sent, deliveryFromEvent(DeliveryEvent("s1", "u1", "r1", "read", 20, null)))
        assertEquals(DeliveryTickState.READ, deliveryTickState(read))
        val readAfterLateFailure = mergeDelivery(
            read,
            deliveryFromEvent(DeliveryEvent("s1", "u1", "r1", "failed", 30, "late")),
        )
        assertEquals(DeliveryTickState.READ, deliveryTickState(readAfterLateFailure))
        val readAfterLateSent = mergeDelivery(
            readAfterLateFailure,
            deliveryFromEvent(DeliveryEvent("s1", "u1", "r1", "sent", 40, null)),
        )
        assertEquals(DeliveryTickState.READ, deliveryTickState(readAfterLateSent))

        val failed = mergeDelivery(
            mergeDelivery(null, deliveryFromEvent(DeliveryEvent("s1", "u2", "r2", "sent", 10, null))),
            deliveryFromEvent(DeliveryEvent("s1", "u2", "r2", "failed", 15, "dead")),
        )
        assertEquals(DeliveryTickState.FAILED, deliveryTickState(failed))
        val failedAfterLateSent = mergeDelivery(
            failed,
            deliveryFromEvent(DeliveryEvent("s1", "u2", "r2", "sent", 16, null)),
        )
        assertEquals(DeliveryTickState.FAILED, deliveryTickState(failedAfterLateSent))

        // A legacy/unknown phase or a host with no signal never invents a semantic tick.
        val unknown = mergeDelivery(null, deliveryFromEvent(DeliveryEvent("s1", "u3", phase = "unknown", at = 1)))
        assertNull(deliveryTickState(unknown))
        assertNull(deliveryTickState(effectiveDelivery(item("u4", role = "user"), emptyMap())))
    }

    @Test
    fun deliveryTickStateCombinesSnapshotAndLiveDelivery() {
        val sentSnapshot = item("u1", role = "user").copy(delivery = DeliveryState(sentAt = 10))
        assertEquals(
            DeliveryTickState.SENT,
            deliveryTickState(effectiveDelivery(sentSnapshot, emptyMap())),
        )
        assertEquals(
            DeliveryTickState.READ,
            deliveryTickState(
                effectiveDelivery(sentSnapshot, mapOf("u1" to DeliveryState(sentAt = 10, readAt = 20))),
            ),
        )
        val failedLive = mapOf("u1" to DeliveryState(failedAt = 30, error = "lost"))
        assertEquals(
            DeliveryTickState.FAILED,
            deliveryTickState(effectiveDelivery(sentSnapshot, failedLive)),
        )
    }

    @Test
    fun transcriptSortIsStableByCreatedAt() {
        val items = listOf(
            item("c", createdAt = 30),
            item("a", createdAt = 10),
            item("b1", createdAt = 20),
            item("b2", createdAt = 20),
        )
        assertEquals(listOf("a", "b1", "b2", "c"), sortTranscript(items).map { it.id })
    }

    @Test
    fun copyableTextFallsBackToToolOutput() {
        assertEquals("hello", copyableText(item("m1", text = "hello")))
        assertEquals(
            "output",
            copyableText(item("m2", text = "  ", kind = "tool", tool = ToolState(name = "bash", output = "output"))),
        )
        assertEquals("", copyableText(item("m3", text = "")))
        // Tool output copies strip terminal control sequences; message text is verbatim.
        assertEquals(
            "ok\ndone",
            copyableText(
                item(
                    "m4",
                    text = "\u001B[32mok\u001B[0m\ndone",
                    kind = "tool",
                    tool = ToolState(name = "terminal_send", output = "\u001B[32mok\u001B[0m\ndone"),
                ),
            ),
        )
    }

    @Test
    fun showTeamGatesOnCapabilityAndHostStateAndKeepsOffWithRetainedTasksVisible() {
        val enabled = TeamState(enabled = true)
        assertTrue(state(team = enabled).showTeam)
        // Capability false hides Team UI even when state is cached.
        assertFalse(state(capabilities = TestCapabilities.full.copy(agentTeams = false), team = enabled).showTeam)
        assertFalse(state(capabilities = TestCapabilities.piLike, team = enabled).showTeam)
        // Team off with no tasks/failure stays uncluttered.
        assertFalse(state(team = TeamState(enabled = false)).showTeam)
        // Team off with retained tasks or failure remains visible.
        assertTrue(
            state(
                team = TeamState(enabled = false, tasks = listOf(TeamTask(id = "t1", subject = "Done", status = "completed"))),
            ).showTeam,
        )
        assertTrue(state(team = TeamState(enabled = false, failure = "bad record")).showTeam)
        // No host Team state -> hidden.
        assertFalse(state(team = null).showTeam)
    }

    @Test
    fun interactionOptionFallbacksAreYesNoForConfirmAndEmptyForChoice() {
        val confirm = Interaction(id = "i1", kind = "confirm")
        assertEquals(listOf("yes", "no"), interactionOptions(confirm).map { it.id })
        assertEquals(listOf("Yes", "No"), interactionOptions(confirm).map { it.label })

        val labeled = Interaction(
            id = "i2",
            kind = "confirm",
            options = listOf(InteractionOption("allow", "Allow"), InteractionOption("deny", "Deny")),
        )
        assertEquals(listOf("allow", "deny"), interactionOptions(labeled).map { it.id })

        assertEquals(emptyList<InteractionOption>(), interactionOptions(Interaction(id = "i3", kind = "choice")))

        val nestedConfirm = InteractionQuestion(id = "q1", prompt = "Ok?", kind = "confirm")
        assertEquals(listOf("yes", "no"), questionOptions(nestedConfirm).map { it.id })
        val nestedChoice = InteractionQuestion(
            id = "q2",
            prompt = "Pick",
            kind = "choice",
            options = listOf(InteractionOption("a", "A")),
        )
        assertEquals(listOf("a"), questionOptions(nestedChoice).map { it.id })
    }

    @Test
    fun defaultInteractionTitlesCoverEveryKind() {
        assertEquals("Approval needed", defaultInteractionTitle("confirm"))
        assertEquals("Choose an option", defaultInteractionTitle("choice"))
        assertEquals("Enter a value", defaultInteractionTitle("text"))
        assertEquals("Edit content", defaultInteractionTitle("editor"))
        assertEquals("Questions", defaultInteractionTitle("questions"))
        assertEquals("Request", defaultInteractionTitle("future-kind"))
    }

    @Test
    fun remainingTimeFormatsAsMinutesAndSeconds() {
        assertEquals("0:00", formatRemaining(0))
        assertEquals("0:00", formatRemaining(-100))
        assertEquals("0:01", formatRemaining(1))
        assertEquals("0:42", formatRemaining(42_000))
        assertEquals("1:00", formatRemaining(60_000))
        assertEquals("1:05", formatRemaining(65_000))
        assertEquals("10:00", formatRemaining(600_000))
    }

    @Test
    fun titleModelAndThinkingSelectionUseSessionThenDefaults() {
        val base = state(
            models = listOf(ModelOption(id = "m1", label = "Model One"), ModelOption(id = "m2", label = "Model Two")),
            thinking = listOf(ThinkingOption(id = "low", label = "Low"), ThinkingOption(id = "high", label = "High")),
            defaultModel = "m1",
            defaultThinking = "low",
        )
        assertEquals("Chat", base.title)
        assertEquals("m1", base.currentModelId)
        assertEquals("Model One", base.currentModelLabel)
        assertEquals("Low", base.currentThinkingLabel)
        assertTrue(base.showModelPicker)
        assertTrue(base.showThinkingPicker)

        val withSession = base.copy(
            session = SessionSummary(id = "s1", title = "Fix login", model = "m2", thinking = "high", createdAt = 1, updatedAt = 2),
        )
        assertEquals("Fix login", withSession.title)
        assertEquals("m2", withSession.currentModelId)
        assertEquals("Model Two", withSession.currentModelLabel)
        assertEquals("High", withSession.currentThinkingLabel)

        // Unknown model ids fall back to the top-level catalog; an invalid
        // session thinking id is resolved to a valid level, never displayed raw.
        val unknown = base.copy(session = SessionSummary(id = "s1", title = "X", model = "zzz", thinking = "zzz", createdAt = 1, updatedAt = 2))
        assertEquals("zzz", unknown.currentModelLabel)
        assertEquals("low", unknown.currentThinkingId)
        assertEquals("Low", unknown.currentThinkingLabel)
        assertTrue(unknown.showThinkingPicker)

        // Pickers require both the capability and a non-empty catalog.
        assertFalse(base.copy(capabilities = TestCapabilities.full.copy(modelPicker = false)).showModelPicker)
        assertFalse(base.copy(capabilities = TestCapabilities.full.copy(thinkingPicker = false)).showThinkingPicker)
        assertFalse(base.copy(models = emptyList()).showModelPicker)
        assertFalse(base.copy(thinking = emptyList()).showThinkingPicker)
    }

    @Test
    fun canSendRequiresOnlineTextOrReadyAttachmentAndNoRunOrUpload() {
        assertTrue(state(composer = ComposerState(text = "hello")).canSend)
        assertFalse(state(composer = ComposerState(text = "   ")).canSend)
        assertTrue(
            state(composer = ComposerState(text = "", attachments = listOf(attachment()))).canSend,
        )
        assertFalse(
            "uploading attachments block send",
            state(composer = ComposerState(text = "hi", attachments = listOf(attachment(status = AttachmentStatus.Uploading)))).canSend,
        )
        assertFalse(
            "failed attachments block send",
            state(composer = ComposerState(text = "hi", attachments = listOf(attachment(status = AttachmentStatus.Failed("boom"), uploadId = null)))).canSend,
        )
        assertFalse(
            "offline disables send",
            state(connection = ChatConnectionUi.Offline("No route"), composer = ComposerState(text = "hi")).canSend,
        )
        assertFalse(
            "an active run disables send (no queue/steer)",
            state(composer = ComposerState(text = "hi"), activeRun = ActiveRun("r1", 1)).canSend,
        )
        assertFalse(
            "a send in flight disables send",
            state(composer = ComposerState(text = "hi", sending = true)).canSend,
        )
        assertFalse(
            "a deleted chat cannot be written to",
            state(composer = ComposerState(text = "hi"), sessionDeleted = true).canSend,
        )
        assertTrue(state(connection = ChatConnectionUi.Connecting, composer = ComposerState(text = "draft")).composer.text == "draft")
    }

    @Test
    fun canStopAndAttachReflectConnectionRunAndCount() {
        assertFalse(state().canStop)
        assertTrue(state(activeRun = ActiveRun("r1", 1)).canStop)
        assertFalse(state(activeRun = ActiveRun("r1", 1), stopping = true).canStop)
        assertFalse(state(connection = ChatConnectionUi.Offline("x"), activeRun = ActiveRun("r1", 1)).canStop)

        assertTrue(state().canAttach)
        assertFalse(state(connection = ChatConnectionUi.Offline("x")).canAttach)
        assertFalse(state(composer = ComposerState(sending = true)).canAttach)
        val full = ComposerState(attachments = (1..MAX_CHAT_ATTACHMENTS).map { attachment("a$it") })
        assertFalse(state(composer = full).canAttach)
    }

    @Test
    fun readyAttachmentIdsSkipUnreadyItems() {
        val composer = ComposerState(
            attachments = listOf(
                attachment("a1", AttachmentStatus.Ready, "up_1"),
                attachment("a2", AttachmentStatus.Uploading, null),
                attachment("a3", AttachmentStatus.Failed("e"), null),
                attachment("a4", AttachmentStatus.Ready, "up_4"),
            ),
        )
        assertEquals(listOf("up_1", "up_4"), state(composer = composer).readyAttachmentIds)
        assertTrue(state(composer = composer).hasUploadingAttachment)
        assertTrue(state(composer = composer).hasFailedAttachment)
    }

    @Test
    fun questionBatchAnswersEnforceRequiredAndOptionalRules() {
        val questions = listOf(
            InteractionQuestion(id = "q1", prompt = "Pick", kind = "choice", options = listOf(InteractionOption("a", "A"), InteractionOption("b", "B"))),
            InteractionQuestion(id = "q2", prompt = "Notes", kind = "text", required = false, allowEmpty = true),
            InteractionQuestion(id = "q3", prompt = "Editor", kind = "editor", allowEmpty = false),
            InteractionQuestion(id = "q4", prompt = "Confirm", kind = "confirm"),
        )

        // Required choice missing.
        assertNull(buildQuestionAnswers(questions, emptyMap(), emptyMap()))
        // Required editor and confirm missing even when choice selected.
        assertNull(buildQuestionAnswers(questions, mapOf("q1" to "a"), emptyMap()))

        val selections = mapOf("q1" to "a", "q4" to "no")
        // Editor still required.
        assertNull(buildQuestionAnswers(questions, selections, emptyMap()))
        // Required editor blank text is invalid.
        assertNull(buildQuestionAnswers(questions, selections, mapOf("q3" to "   ")))

        val answers = buildQuestionAnswers(questions, selections, mapOf("q3" to "content"))
        assertEquals(
            listOf(
                QuestionAnswer(questionId = "q1", optionId = "a"),
                QuestionAnswer(questionId = "q4", optionId = "no"),
                QuestionAnswer(questionId = "q3", text = "content"),
            ).sortedBy { it.questionId },
            answers!!.sortedBy { it.questionId },
        )
        assertNull(answers.firstOrNull { it.questionId == "q2" })

        // Optional answers are included when supplied.
        val withOptional = buildQuestionAnswers(questions, selections, mapOf("q3" to "content", "q2" to "note"))
        assertEquals("note", withOptional!!.first { it.questionId == "q2" }.text)

        // Required empty allowed only with allowEmpty = true.
        val allowEmpty = listOf(InteractionQuestion(id = "q5", prompt = "Empty ok?", kind = "text", allowEmpty = true))
        assertEquals(listOf(QuestionAnswer(questionId = "q5", text = "")), buildQuestionAnswers(allowEmpty, emptyMap(), emptyMap()))

        // No questions yields an empty (valid) answer list.
        assertEquals(emptyList<QuestionAnswer>(), buildQuestionAnswers(emptyList(), emptyMap(), emptyMap()))
    }

    @Test
    fun upsertTranscriptItemMatchesStableSortWithoutFullResort() {
        val original = listOf(
            item("a", createdAt = 1),
            item("b", createdAt = 2),
            item("c", createdAt = 2),
            item("d", createdAt = 3),
        )
        // The streaming fast path: replacing the last item keeps its slot.
        val replaced = upsertTranscriptItem(original, original.last().copy(text = "new"))
        assertEquals(listOf("a", "b", "c", "d"), replaced.map { it.id })
        assertEquals("new", replaced.last().text)
        assertEquals(sortTranscript(original.dropLast(1) + replaced.last()), replaced)

        // A newest item appends; an older new item lands after equal timestamps.
        val appended = upsertTranscriptItem(replaced, item("e", createdAt = 4))
        assertEquals(listOf("a", "b", "c", "d", "e"), appended.map { it.id })
        val inserted = upsertTranscriptItem(appended, item("early", createdAt = 2))
        assertEquals(listOf("a", "b", "c", "early", "d", "e"), inserted.map { it.id })
        assertEquals(sortTranscript(appended + inserted[3]), inserted)

        // A replaced item whose timestamp moved is repositioned like a stable sort.
        val moved = upsertTranscriptItem(inserted, item("b", createdAt = 5, text = "moved"))
        assertEquals(listOf("a", "c", "early", "d", "e", "b"), moved.map { it.id })
        assertEquals(sortTranscript(inserted.filterNot { it.id == "b" } + moved.last()), moved)
    }
}
