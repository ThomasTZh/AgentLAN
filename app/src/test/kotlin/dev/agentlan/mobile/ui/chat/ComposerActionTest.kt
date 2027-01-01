package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.support.TestCapabilities
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Full primary-button and long-press menu matrix from v1.6.1 section 1.3. */
class ComposerActionTest {

    private fun state(
        text: String = "",
        attachments: List<ComposerAttachment> = emptyList(),
        editing: EditTarget? = null,
        sending: Boolean = false,
        activeRun: ActiveRun? = null,
        stopping: Boolean = false,
        capabilities: Capabilities = TestCapabilities.full,
        connection: ChatConnectionUi = ChatConnectionUi.Online,
        sessionDeleted: Boolean = false,
        followUpMode: FollowUpMode = FollowUpMode.QUEUE,
    ) = ChatUiState(
        sessionId = "s1",
        connectionName = "Desk Host",
        capabilities = capabilities,
        activeRun = activeRun,
        connection = connection,
        sessionDeleted = sessionDeleted,
        composer = ComposerState(
            text = text,
            attachments = attachments,
            editing = editing,
            sending = sending,
        ),
        stopping = stopping,
        followUpMode = followUpMode,
    )

    private fun running(text: String, caps: Capabilities = TestCapabilities.full, mode: FollowUpMode = FollowUpMode.QUEUE) =
        state(text = text, activeRun = ActiveRun("r1", 1), capabilities = caps, followUpMode = mode)

    private fun ready(id: String = "a1") = ComposerAttachment(
        localId = id,
        name = "note.txt",
        mime = "text/plain",
        kind = "file",
        size = 3,
        status = AttachmentStatus.Ready,
        uploadId = "up_$id",
    )

    private fun uploading(id: String = "a1") = ComposerAttachment(
        localId = id,
        name = "note.txt",
        mime = "text/plain",
        kind = "file",
        size = 3,
        status = AttachmentStatus.Uploading,
    )

    private fun failed(id: String = "a1") = ComposerAttachment(
        localId = id,
        name = "note.txt",
        mime = "text/plain",
        kind = "file",
        size = 3,
        status = AttachmentStatus.Failed("File too large."),
    )

    @Test
    fun idlePrimaryIsSendAndFollowsCanSend() {
        val empty = composerButton(state())
        assertEquals(ComposerButtonKind.SEND, empty.kind)
        assertNull(empty.followUpMode)
        assertFalse(empty.enabled)
        assertFalse(empty.busy)

        val text = composerButton(state(text = "hello"))
        assertEquals(ComposerButtonKind.SEND, text.kind)
        assertNull(text.followUpMode)
        assertTrue(text.enabled)

        val attachment = composerButton(state(attachments = listOf(ready())))
        assertEquals(ComposerButtonKind.SEND, attachment.kind)
        assertTrue(attachment.enabled)

        val blocked = composerButton(state(text = "hello", attachments = listOf(uploading())))
        assertFalse(blocked.enabled)
        assertFalse(blocked.busy)
    }

    @Test
    fun runningEmptyDraftShowsStopWhenStopIsAdvertised() {
        val button = composerButton(running(""))
        assertEquals(ComposerButtonKind.STOP, button.kind)
        assertNull(button.followUpMode)
        assertTrue(button.enabled)
        assertFalse(button.busy)

        val stopping = composerButton(
            state(activeRun = ActiveRun("r1", 1), stopping = true),
        )
        assertEquals(ComposerButtonKind.STOP, stopping.kind)
        assertFalse(stopping.enabled)
        assertTrue(stopping.busy)
    }

    @Test
    fun runningEmptyDraftWithoutStopShowsDisabledSend() {
        val caps = TestCapabilities.full.copy(stop = false)
        val button = composerButton(running("", caps))
        assertEquals(ComposerButtonKind.SEND, button.kind)
        assertEquals(FollowUpMode.QUEUE, button.followUpMode)
        assertFalse(button.enabled)
        assertFalse(button.busy)
    }

    @Test
    fun runningNonEmptyDraftShowsSendWithEffectiveMode() {
        val queue = composerButton(running("hello"))
        assertEquals(ComposerButtonKind.SEND, queue.kind)
        assertEquals(FollowUpMode.QUEUE, queue.followUpMode)
        assertTrue(queue.enabled)

        val steer = composerButton(running("hello", mode = FollowUpMode.STEER))
        assertEquals(ComposerButtonKind.SEND, steer.kind)
        assertEquals(FollowUpMode.STEER, steer.followUpMode)
        assertTrue(steer.enabled)

        // Any attachment makes the draft non-empty, even without text.
        val attachment = composerButton(
            state(attachments = listOf(ready()), activeRun = ActiveRun("r1", 1)),
        )
        assertEquals(ComposerButtonKind.SEND, attachment.kind)
        assertTrue(attachment.enabled)
    }

    @Test
    fun effectiveModeFallsBackToSupportedModeAndNeverRewritesPreference() {
        val queueOnly = TestCapabilities.full.copy(steer = false)
        val fallbackQueue = running("hello", caps = queueOnly, mode = FollowUpMode.STEER)
        assertEquals(FollowUpMode.QUEUE, fallbackQueue.effectiveFollowUpMode)
        assertEquals(FollowUpMode.QUEUE, composerButton(fallbackQueue).followUpMode)
        assertEquals(FollowUpMode.STEER, fallbackQueue.followUpMode)
        assertEquals(listOf(FollowUpMode.QUEUE), fallbackQueue.supportedFollowUps)

        val steerOnly = TestCapabilities.full.copy(queue = false)
        val fallbackSteer = running("hello", caps = steerOnly, mode = FollowUpMode.QUEUE)
        assertEquals(FollowUpMode.STEER, fallbackSteer.effectiveFollowUpMode)
        assertEquals(FollowUpMode.STEER, composerButton(fallbackSteer).followUpMode)
        assertEquals(FollowUpMode.QUEUE, fallbackSteer.followUpMode)
        assertEquals(listOf(FollowUpMode.STEER), fallbackSteer.supportedFollowUps)

        val both = running("hello")
        assertEquals(listOf(FollowUpMode.QUEUE, FollowUpMode.STEER), both.supportedFollowUps)
    }

    @Test
    fun blockedRunningDraftsShowDisabledSendNeverStop() {
        val uploading = composerButton(state(text = "hi", attachments = listOf(uploading()), activeRun = ActiveRun("r1", 1)))
        assertEquals(ComposerButtonKind.SEND, uploading.kind)
        assertEquals(FollowUpMode.QUEUE, uploading.followUpMode)
        assertFalse(uploading.enabled)

        val failed = composerButton(state(text = "hi", attachments = listOf(failed()), activeRun = ActiveRun("r1", 1)))
        assertEquals(ComposerButtonKind.SEND, failed.kind)
        assertFalse(failed.enabled)

        val tooLong = composerButton(running("x".repeat(200_001)))
        assertEquals(ComposerButtonKind.SEND, tooLong.kind)
        assertFalse(tooLong.enabled)

        val editing = composerButton(
            state(text = "hi", editing = EditTarget("u1", "old"), activeRun = ActiveRun("r1", 1)),
        )
        assertEquals(ComposerButtonKind.SEND, editing.kind)
        assertFalse(editing.enabled)

        val offline = composerButton(
            state(text = "hi", activeRun = ActiveRun("r1", 1), connection = ChatConnectionUi.Offline("No route")),
        )
        assertEquals(ComposerButtonKind.SEND, offline.kind)
        assertFalse(offline.enabled)
        assertFalse(offline.busy)

        val deleted = composerButton(state(text = "hi", activeRun = ActiveRun("r1", 1), sessionDeleted = true))
        assertEquals(ComposerButtonKind.SEND, deleted.kind)
        assertFalse(deleted.enabled)

        val stopping = composerButton(state(text = "hi", activeRun = ActiveRun("r1", 1), stopping = true))
        assertEquals(ComposerButtonKind.SEND, stopping.kind)
        assertFalse(stopping.enabled)
        assertTrue(stopping.busy)
    }

    @Test
    fun sendingShowsDisabledBusySendNotStop() {
        val sending = composerButton(state(text = "hi", activeRun = ActiveRun("r1", 1), sending = true))
        assertEquals(ComposerButtonKind.SEND, sending.kind)
        assertEquals(FollowUpMode.QUEUE, sending.followUpMode)
        assertFalse(sending.enabled)
        assertTrue(sending.busy)

        // Sending in an idle chat is the existing Send spinner too.
        val idleSending = composerButton(state(text = "hi", sending = true))
        assertEquals(ComposerButtonKind.SEND, idleSending.kind)
        assertFalse(idleSending.enabled)
        assertTrue(idleSending.busy)
    }

    @Test
    fun legacyHostKeepsStopReplacingSendAndTheMenuIsEmpty() {
        val legacy = TestCapabilities.full.copy(queue = false, steer = false)
        val empty = composerButton(running("", legacy))
        assertEquals(ComposerButtonKind.STOP, empty.kind)
        assertTrue(empty.enabled)

        val nonEmpty = composerButton(running("hello", legacy))
        assertEquals(ComposerButtonKind.STOP, nonEmpty.kind)
        assertNull(nonEmpty.followUpMode)
        assertTrue(nonEmpty.enabled)

        val stopping = composerButton(state(activeRun = ActiveRun("r1", 1), stopping = true, capabilities = legacy))
        assertEquals(ComposerButtonKind.STOP, stopping.kind)
        assertFalse(stopping.enabled)
        assertTrue(stopping.busy)

        val noStop = composerButton(running("hello", legacy.copy(stop = false)))
        assertEquals(ComposerButtonKind.SEND, noStop.kind)
        assertFalse(noStop.enabled)

        assertTrue(composerMenu(running("hello", legacy)).isEmpty())
        assertTrue(composerMenu(running("", legacy)).isEmpty())
    }

    @Test
    fun queueOnlyAndSteerOnlyHostsResolveTheirMode() {
        val queueOnly = TestCapabilities.full.copy(steer = false)
        assertEquals(FollowUpMode.QUEUE, composerButton(running("hello", queueOnly)).followUpMode)
        assertEquals(
            listOf("Queue", "Stop"),
            composerMenu(running("hello", queueOnly)).map { it.label },
        )

        val steerOnly = TestCapabilities.full.copy(queue = false)
        assertEquals(FollowUpMode.STEER, composerButton(running("hello", steerOnly)).followUpMode)
        assertEquals(
            listOf("Steer", "Stop"),
            composerMenu(running("hello", steerOnly)).map { it.label },
        )
    }

    @Test
    fun offlineAndDeletedRunningStatesDisableStopAndFollowUps() {
        val offline = state(activeRun = ActiveRun("r1", 1), connection = ChatConnectionUi.Offline("No route"))
        val stop = composerButton(offline)
        assertEquals(ComposerButtonKind.STOP, stop.kind)
        assertFalse(stop.enabled)
        assertFalse(stop.busy)

        val deleted = state(text = "hello", activeRun = ActiveRun("r1", 1), sessionDeleted = true)
        val followUp = composerButton(deleted)
        assertFalse(followUp.enabled)
        assertFalse(deleted.followUpDraftReady)
        assertEquals(false, composerMenu(deleted).first { it.action == ComposerMenuAction.QUEUE }.enabled)
    }

    @Test
    fun menuOrderDescriptionsAndEnabledOnFullHost() {
        val items = composerMenu(running("hello"))
        assertEquals(
            listOf(ComposerMenuAction.QUEUE, ComposerMenuAction.STEER, ComposerMenuAction.STOP),
            items.map { it.action },
        )
        assertEquals(listOf("Queue", "Steer", "Stop"), items.map { it.label })
        assertEquals(
            listOf(
                "Queue. Send after the current reply.",
                "Steer. Redirect the running reply now.",
                "Stop. Stop the running reply.",
            ),
            items.map { it.description },
        )
        assertTrue(items.all { it.enabled })
    }

    @Test
    fun menuDisablesQueueAndSteerUntilTheDraftIsReadyAndStopOnlyWhileStopping() {
        val empty = composerMenu(running(""))
        assertEquals(
            listOf(false, false, true),
            empty.map { it.enabled },
        )

        val blocked = composerMenu(state(text = "hi", attachments = listOf(uploading()), activeRun = ActiveRun("r1", 1)))
        assertEquals(listOf(false, false, true), blocked.map { it.enabled })

        val sending = composerMenu(state(text = "hi", activeRun = ActiveRun("r1", 1), sending = true))
        assertEquals(listOf(false, false, true), sending.map { it.enabled })

        val stopping = composerMenu(state(text = "hi", activeRun = ActiveRun("r1", 1), stopping = true))
        assertEquals(listOf(false, false, false), stopping.map { it.enabled })

        // Stop stays enabled while the draft is blocked.
        val failed = composerMenu(state(text = "hi", attachments = listOf(failed()), activeRun = ActiveRun("r1", 1)))
        assertEquals(listOf(false, false, true), failed.map { it.enabled })
    }

    @Test
    fun menuHidesUnsupportedRowsAndIsEmptyWhenIdle() {
        assertTrue(composerMenu(state(text = "hello")).isEmpty())

        val noStop = TestCapabilities.full.copy(stop = false)
        assertEquals(listOf("Queue", "Steer"), composerMenu(running("hello", noStop)).map { it.label })
        assertEquals(listOf("Queue"), composerMenu(running("hello", TestCapabilities.full.copy(steer = false, stop = false))).map { it.label })
        assertEquals(listOf("Steer"), composerMenu(running("hello", TestCapabilities.full.copy(queue = false, stop = false))).map { it.label })
    }
}
