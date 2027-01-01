package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.UiFixtures
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the native chat screen: transcript item rendering,
 * message action rows and capability gating, thinking/tool/system cards,
 * always-visible Sent/Read delivery indicators inside user bubbles (gray off,
 * blue on, red failed exclamation), composer send/stop, attachments,
 * model/thinking chips, offline read-only state and approval banners.
 */
@RunWith(AndroidJUnit4::class)
class ChatContentTest {

    @get:Rule
    val rule = createComposeRule()

    private fun px(value: Dp): Float = with(rule.density) { value.toPx() }

    private fun stateDescription(tag: String): String? =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun setContent(
        state: ChatUiState,
        actions: ChatActions = ChatActions(),
        approvalVisible: Boolean = false,
    ) {
        rule.setContent {
            ChatContent(state = state, actions = actions, approvalVisible = approvalVisible)
        }
    }

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    @Test
    fun rendersUserBubbleAssistantMarkdownCodeAndActions() {
        var copiedMessage: String? = null
        var copiedCode: String? = null
        val assistant = ChatFixtures.assistant(
            text = "## Summary\n\nI fixed **token parsing**.\n\n```kotlin\nval token = refresh()\n```\n\nDone.",
        )
        val actions = ChatActions(
            onCopyMessage = { copiedMessage = it.id },
            onCopyCode = { copiedCode = it },
        )
        setContent(ChatFixtures.state(items = listOf(ChatFixtures.user(), assistant)), actions)

        rule.onNodeWithTag("chat-title").assertTextEquals("Fix login")
        rule.onNodeWithTag("chat-subtitle").assertTextEquals("Desk Host · Connected")
        rule.onNodeWithText("Hello there").assertExists()
        rule.onNodeWithTag("copy-u1").performClick()
        assertEquals("u1", copiedMessage)

        scrollTo("item-a1")
        rule.onNodeWithText("Summary").assertExists()
        rule.onNodeWithText("I fixed token parsing.").assertExists()
        rule.onNodeWithText("kotlin").assertExists()
        rule.onNodeWithText("val token = refresh()").assertExists()

        rule.onNodeWithTag("code-copy").performClick()
        assertEquals("val token = refresh()", copiedCode)
        rule.onNodeWithTag("copy-a1").performClick()
        assertEquals("a1", copiedMessage)
    }

    @Test
    fun fullCapabilitiesShowEditOnlyOnUserMessagesAndRetryOnlyOnAssistantMessages() {
        var edited: String? = null
        var retried: String? = null
        val actions = ChatActions(
            onEdit = { edited = it.id },
            onRetry = { retried = it.id },
        )
        setContent(ChatFixtures.state(items = listOf(ChatFixtures.user(), ChatFixtures.assistant())), actions)

        rule.onNodeWithTag("edit-u1").assertExists().assertIsEnabled().performClick()
        assertEquals("u1", edited)
        rule.onNodeWithTag("retry-a1").assertExists().assertIsEnabled().performClick()
        assertEquals("a1", retried)
        rule.onNodeWithTag("edit-a1").assertDoesNotExist()
        rule.onNodeWithTag("retry-u1").assertDoesNotExist()
    }

    @Test
    fun piLikeCapabilitiesHideEditAndRetryWhileCopyStaysAvailable() {
        val caps = UiFixtures.piLike.copy(editMessage = false, retryMessage = false)
        setContent(
            ChatFixtures.state(
                capabilities = caps,
                items = listOf(ChatFixtures.user(), ChatFixtures.assistant()),
            ),
        )
        rule.onNodeWithTag("copy-u1").assertExists()
        rule.onNodeWithTag("copy-a1").assertExists()
        rule.onNodeWithTag("edit-u1").assertDoesNotExist()
        rule.onNodeWithTag("edit-a1").assertDoesNotExist()
        rule.onNodeWithTag("retry-u1").assertDoesNotExist()
        rule.onNodeWithTag("retry-a1").assertDoesNotExist()
    }

    @Test
    fun editAndRetryAreDisabledWhileARunIsActive() {
        setContent(
            ChatFixtures.state(
                items = listOf(ChatFixtures.user(), ChatFixtures.assistant()),
                activeRun = ActiveRun("r1", 5),
            ),
        )
        rule.onNodeWithTag("edit-u1").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("retry-a1").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("copy-u1").assertIsEnabled()
    }

    @Test
    fun workDetailsGroupKeepsHistoryCollapsedAndShowsMemberBriefAndThink() {
        setContent(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.thinking(text = "**Let me check** the logs\nsecond line", status = "complete", runId = "r1"),
                ),
            ),
        )
        scrollTo("work-details-group-th1")
        // History turn: one collapsed DSH-style header, no member rows or actions.
        rule.onNodeWithTag("work-details-group-th1").assertExists()
        rule.onNodeWithTag("work-details-toggle-th1")
            .assertContentDescriptionEquals("Work details, Completed, collapsed")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed")
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("thinking-toggle-th1").assertDoesNotExist()
        rule.onNodeWithContentDescription("Copy thought process").assertDoesNotExist()

        // Expand the group: the member row is collapsed with its one-line brief and no Copy.
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("thinking-toggle-th1").assertExists()
        rule.onNodeWithText("Think").assertExists()
        rule.onNodeWithText("Thought Process").assertDoesNotExist()
        rule.onNodeWithText("Let me check the logs", substring = true).assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
        rule.onNodeWithText("second line").assertDoesNotExist()

        // Expand the row: full reasoning text and the Copy thought process symbol.
        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("**Let me check** the logs\nsecond line").assertExists()
        rule.onNodeWithTag("copy-thinking-th1")
            .assertExists()
            .assertContentDescriptionEquals("Copy thought process")
        // Collapsing the group resets the member row; reopening shows the collapsed brief.
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Let me check the logs", substring = true).assertExists()
        rule.onNodeWithText("**Let me check** the logs\nsecond line").assertDoesNotExist()
    }

    @Test
    fun streamingThinkingShowsRunningGroupAndLiveProgressWithoutCopy() {
        setContent(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.thinking(text = "partial thought", status = "streaming", runId = "r1"),
                ),
                activeRun = ActiveRun("r1", 1),
            ),
        )
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-toggle-th1")
            .assertContentDescriptionEquals("Work details, Analyzing the request")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Analyzing the request")
        // Running Detailed: group expanded, member collapsed with brief + thinking…; no Copy.
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("thinking-toggle-th1").assertExists()
        rule.onNodeWithText("thinking…").assertExists()
        rule.onNodeWithText("partial thought", substring = true).assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()

        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("partial thought").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
    }

    @Test
    fun toolMemberShowsBriefArgumentsOutputAndCopyOnlyWhenExpanded() {
        var copied: String? = null
        val input = kotlinx.serialization.json.buildJsonObject {
            put("description", "List files")
            put("command", "ls -la")
        }
        setContent(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user(),
                    ChatFixtures.tool(id = "t1", status = "completed", name = "bash", input = input, output = "file.txt", runId = "r1"),
                ),
            ),
            ChatActions(onCopyMessage = { copied = it.id }),
        )
        scrollTo("work-details-group-t1")
        rule.onNodeWithTag("work-details-group-t1").assertExists()
        rule.onNodeWithText("Tool · bash").assertDoesNotExist()
        rule.onNodeWithTag("item-t1").assertDoesNotExist()
        rule.onNodeWithTag("work-details-toggle-t1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Tool · bash").assertExists()
        rule.onNodeWithTag("tool-toggle-t1").assertExists()
        rule.onNodeWithText("List files", substring = true).assertExists()
        // Collapsed row: no Arguments, no Output, no Copy.
        rule.onNodeWithText("Arguments").assertDoesNotExist()
        rule.onNodeWithText("file.txt").assertDoesNotExist()
        rule.onNodeWithTag("copy-tool-t1").assertDoesNotExist()
        rule.onNodeWithTag("edit-t1").assertDoesNotExist()
        rule.onNodeWithTag("retry-t1").assertDoesNotExist()

        rule.onNodeWithTag("tool-toggle-t1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Arguments").assertExists()
        rule.onNodeWithText("description", substring = true).assertExists()
        rule.onNodeWithText("Output").assertExists()
        rule.onNodeWithText("file.txt").assertExists()
        rule.onNodeWithTag("copy-tool-t1")
            .assertExists()
            .assertContentDescriptionEquals("Copy tool output")
            .performClick()
        assertEquals("t1", copied)
    }

    @Test
    fun noticesAndErrorsRenderAsSystemCardsWithCopy() {
        setContent(
            ChatFixtures.state(
                items = listOf(ChatFixtures.notice(), ChatFixtures.error()),
            ),
        )
        scrollTo("item-n1")
        rule.onNodeWithText("Notice").assertExists()
        rule.onNodeWithText("Session started").assertExists()
        rule.onNodeWithTag("copy-n1").assertExists()
        scrollTo("item-e1")
        rule.onNodeWithText("Error").assertExists()
        rule.onNodeWithText("Provider failed").assertExists()
        rule.onNodeWithTag("copy-e1").assertExists()
    }

    @Test
    fun deliveryTicksShowBothIndicatorsForSentReadNoSignalAndFailureStates() {
        val items: List<TranscriptItem> = listOf(
            ChatFixtures.user(id = "u1", createdAt = 1, delivery = DeliveryState(sentAt = 10)),
            ChatFixtures.user(id = "u2", createdAt = 2, delivery = DeliveryState(sentAt = 10, readAt = 20)),
            ChatFixtures.user(id = "u3", createdAt = 3, delivery = null),
            ChatFixtures.user(id = "u4", createdAt = 4, delivery = DeliveryState(failedAt = 30, error = "lost")),
            ChatFixtures.user(
                id = "u5",
                createdAt = 5,
                delivery = DeliveryState(sentAt = 10, failedAt = 30, error = "lost"),
            ),
            ChatFixtures.user(
                id = "u6",
                createdAt = 6,
                delivery = DeliveryState(sentAt = 10, readAt = 20, failedAt = 30, error = "late"),
            ),
            ChatFixtures.user(id = "u7", createdAt = 7, delivery = DeliveryState(readAt = 20)),
        )
        setContent(ChatFixtures.state(capabilities = UiFixtures.full.copy(deliveryTicks = true), items = items))

        // Sent: both indicators are visible; only Sent is blue/on.
        scrollTo("item-u1")
        rule.onNodeWithTag("sent-tick-u1").assertContentDescriptionEquals("Sent")
        assertEquals("On", stateDescription("sent-tick-u1"))
        rule.onNodeWithTag("read-tick-u1").assertContentDescriptionEquals("Read")
        assertEquals("Off", stateDescription("read-tick-u1"))
        rule.onNodeWithTag("failed-tick-u1").assertDoesNotExist()

        // Read: both indicators are visible and both are blue/on.
        scrollTo("item-u2")
        assertEquals("On", stateDescription("sent-tick-u2"))
        assertEquals("On", stateDescription("read-tick-u2"))
        rule.onNodeWithTag("failed-tick-u2").assertDoesNotExist()

        // No signal: both indicators are still visible, both gray/off.
        scrollTo("item-u3")
        rule.onNodeWithTag("ticks-u3").assertExists()
        assertEquals("Off", stateDescription("sent-tick-u3"))
        assertEquals("Off", stateDescription("read-tick-u3"))
        rule.onNodeWithTag("failed-tick-u3").assertDoesNotExist()

        // Failed send: the red exclamation replaces the two indicators.
        scrollTo("item-u4")
        rule.onNodeWithTag("ticks-u4").assertExists()
        rule.onNodeWithTag("failed-tick-u4").assertContentDescriptionEquals("Delivery failed")
        rule.onNodeWithTag("sent-tick-u4").assertDoesNotExist()
        rule.onNodeWithTag("read-tick-u4").assertDoesNotExist()

        // A failed state that also carries an earlier sent timestamp still
        // replaces both checks with the exclamation.
        scrollTo("item-u5")
        rule.onNodeWithTag("failed-tick-u5").assertContentDescriptionEquals("Delivery failed")
        rule.onNodeWithTag("sent-tick-u5").assertDoesNotExist()
        rule.onNodeWithTag("read-tick-u5").assertDoesNotExist()

        // Read wins over a late failure: both indicators stay blue/on.
        scrollTo("item-u6")
        assertEquals("On", stateDescription("sent-tick-u6"))
        assertEquals("On", stateDescription("read-tick-u6"))
        rule.onNodeWithTag("failed-tick-u6").assertDoesNotExist()

        // A read-only delivery signal still turns both indicators on.
        scrollTo("item-u7")
        assertEquals("On", stateDescription("sent-tick-u7"))
        assertEquals("On", stateDescription("read-tick-u7"))
        rule.onNodeWithTag("failed-tick-u7").assertDoesNotExist()
    }

    @Test
    fun noEventUserMessageShowsBothGrayTicksBeforeDeliverySignals() {
        val state = mutableStateOf(
            ChatFixtures.state(
                capabilities = UiFixtures.piLike,
                items = listOf(ChatFixtures.user(id = "u1", text = "Hello")),
            ),
        )
        rule.setContent { ChatContent(state = state.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("ticks-u1").assertExists()
        rule.onNodeWithTag("sent-tick-u1").assertContentDescriptionEquals("Sent")
        assertEquals("Off", stateDescription("sent-tick-u1"))
        rule.onNodeWithTag("read-tick-u1").assertContentDescriptionEquals("Read")
        assertEquals("Off", stateDescription("read-tick-u1"))
        rule.onNodeWithTag("failed-tick-u1").assertDoesNotExist()
    }

    @Test
    fun deliveryTicksDrawInsideTheUserBubbleAtItsBottomRight() {
        setContent(
            ChatFixtures.state(
                capabilities = UiFixtures.full.copy(deliveryTicks = true),
                items = listOf(
                    ChatFixtures.user(
                        id = "u1",
                        text = "Run the tests",
                        delivery = DeliveryState(sentAt = 10, readAt = 20),
                    ),
                ),
            ),
        )
        val bubble = rule.onNodeWithTag("bubble-u1").fetchSemanticsNode().boundsInRoot
        val ticks = rule.onNodeWithTag("ticks-u1").fetchSemanticsNode().boundsInRoot
        val sent = rule.onNodeWithTag("sent-tick-u1").fetchSemanticsNode().boundsInRoot
        val read = rule.onNodeWithTag("read-tick-u1").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("item-u1").assertExists()
        assertTrue(
            "both indicators must be laid out inside the bubble: bubble=$bubble ticks=$ticks",
            ticks.left >= bubble.left && ticks.right <= bubble.right &&
                ticks.top >= bubble.top && ticks.bottom <= bubble.bottom,
        )
        assertTrue("Sent indicator must be inside the bubble", sent.left >= bubble.left && sent.right <= bubble.right)
        assertTrue("Read indicator must be inside the bubble", read.left >= bubble.left && read.right <= bubble.right)
        assertTrue("indicators must sit on the right side of the bubble", ticks.right > bubble.center.x)
        assertTrue("indicators must sit at the bottom of the bubble", ticks.bottom > bubble.center.y)
        assertTrue("Sent must start before Read left-to-right", sent.left < read.left)
        // WhatsApp-like close pair: Sent and Read overlap slightly instead of
        // sitting apart with a gap; the pair is 19dp for two full 11dp glyphs.
        assertTrue(
            "Sent and Read must overlap slightly: sent=$sent read=$read",
            read.left < sent.right,
        )
        assertEquals("Sent/Read horizontal overlap must be 3dp", px(3.dp), sent.right - read.left, 1.0f)
        assertEquals("tick pair width must be 19dp (11 + 11 - 3 overlap)", px(19.dp), ticks.width, 1.0f)
        assertEquals("Sent glyph width must stay 11dp", px(11.dp), sent.width, 1.0f)
        assertEquals("Read glyph width must stay 11dp", px(11.dp), read.width, 1.0f)
        assertEquals("Sent starts at the pair's left edge", ticks.left, sent.left, 0.5f)
        assertEquals("Read ends at the pair's right edge", ticks.right, read.right, 0.5f)
        assertEquals(sent.bottom, read.bottom, 0.5f)

        // Drawn glyphs do not add visible Sent/Read label text; TalkBack gets
        // each indicator's name and On/Off state.
        rule.onNodeWithText("Sent").assertDoesNotExist()
        rule.onNodeWithText("Read").assertDoesNotExist()
        rule.onNodeWithContentDescription("Sent").assertExists()
        rule.onNodeWithContentDescription("Read").assertExists()
        assertEquals("On", stateDescription("sent-tick-u1"))
        assertEquals("On", stateDescription("read-tick-u1"))

        // Actions stay below the bubble as before.
        rule.onNodeWithTag("copy-u1").assertExists()
        rule.onNodeWithTag("edit-u1").assertExists()
    }

    @Test
    fun deliveryTicksAdvanceOnLiveStateFromNoSignalToSentToReadToFailure() {
        val state = mutableStateOf(
            ChatFixtures.state(
                capabilities = UiFixtures.piLike,
                items = listOf(ChatFixtures.user(id = "u1", text = "Hello")),
            ),
        )
        rule.setContent { ChatContent(state = state.value, actions = ChatActions()) }
        assertEquals("Off", stateDescription("sent-tick-u1"))
        assertEquals("Off", stateDescription("read-tick-u1"))

        state.value = state.value.copy(deliveries = mapOf("u1" to DeliveryState(sentAt = 10)))
        rule.waitForIdle()
        assertEquals("On", stateDescription("sent-tick-u1"))
        assertEquals("Off", stateDescription("read-tick-u1"))
        rule.onNodeWithTag("failed-tick-u1").assertDoesNotExist()

        state.value = state.value.copy(deliveries = mapOf("u1" to DeliveryState(sentAt = 10, readAt = 20)))
        rule.waitForIdle()
        assertEquals("On", stateDescription("sent-tick-u1"))
        assertEquals("On", stateDescription("read-tick-u1"))

        // A late failure never downgrades the read state or replaces the ticks.
        state.value = state.value.copy(
            deliveries = mapOf("u1" to DeliveryState(sentAt = 10, readAt = 20, failedAt = 30, error = "late")),
        )
        rule.waitForIdle()
        assertEquals("On", stateDescription("sent-tick-u1"))
        assertEquals("On", stateDescription("read-tick-u1"))
        rule.onNodeWithTag("failed-tick-u1").assertDoesNotExist()
    }

    @Test
    fun failedSendReplacesBothTicksWithTheRedExclamation() {
        val state = mutableStateOf(
            ChatFixtures.state(
                capabilities = UiFixtures.piLike,
                items = listOf(ChatFixtures.user(id = "u1", text = "Hello")),
            ),
        )
        rule.setContent { ChatContent(state = state.value, actions = ChatActions()) }
        state.value = state.value.copy(
            deliveries = mapOf("u1" to DeliveryState(sentAt = 10, failedAt = 30, error = "lost")),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("ticks-u1").assertExists()
        rule.onNodeWithTag("failed-tick-u1").assertContentDescriptionEquals("Delivery failed")
        rule.onNodeWithTag("sent-tick-u1").assertDoesNotExist()
        rule.onNodeWithTag("read-tick-u1").assertDoesNotExist()
    }

    @Test
    fun hostWithoutDeliveryTicksShowsBothIndicatorsOffInsteadOfHidingThem() {
        val items = listOf(
            ChatFixtures.user(id = "u1", delivery = DeliveryState(sentAt = 10, readAt = 20)),
            ChatFixtures.user(id = "u2", delivery = DeliveryState(failedAt = 30, error = "lost")),
        )
        setContent(ChatFixtures.state(capabilities = UiFixtures.piLike.copy(deliveryTicks = false), items = items))
        scrollTo("item-u1")
        rule.onNodeWithTag("ticks-u1").assertExists()
        rule.onNodeWithTag("sent-tick-u1").assertContentDescriptionEquals("Sent")
        assertEquals("Off", stateDescription("sent-tick-u1"))
        rule.onNodeWithTag("read-tick-u1").assertContentDescriptionEquals("Read")
        assertEquals("Off", stateDescription("read-tick-u1"))
        rule.onNodeWithTag("failed-tick-u1").assertDoesNotExist()
        // Unsupported hosts ignore delivery snapshot state entirely: failure data
        // still renders the two gray off indicators, never an exclamation.
        scrollTo("item-u2")
        assertEquals("Off", stateDescription("sent-tick-u2"))
        assertEquals("Off", stateDescription("read-tick-u2"))
        rule.onNodeWithTag("failed-tick-u2").assertDoesNotExist()
        rule.onNodeWithText("Sent").assertDoesNotExist()
        rule.onNodeWithText("Read").assertDoesNotExist()
    }

    @Test
    fun offlineShowsReadOnlyBannerDisablesSendingButKeepsDraftEditable() {
        var reconnects = 0
        setContent(
            ChatFixtures.state(
                connection = ChatConnectionUi.Offline("Host unreachable."),
                items = listOf(ChatFixtures.assistant()),
                composer = ComposerState(text = "draft text", draftLoaded = true),
            ),
            ChatActions(onReconnect = { reconnects += 1 }),
        )
        rule.onNodeWithText("Offline · read-only").assertExists()
        rule.onNodeWithText("Host unreachable.").assertExists()
        rule.onNodeWithText("Drafts are kept. Nothing is sent until you reconnect.").assertExists()
        rule.onNodeWithTag("send-button").assertIsNotEnabled()
        rule.onNodeWithTag("composer-input").assertIsEnabled().assertTextContains("draft text")
        rule.onNodeWithTag("attach-button").assertIsNotEnabled()
        rule.onNodeWithTag("offline-retry").performClick()
        assertEquals(1, reconnects)
        rule.onNodeWithTag("retry-a1").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("copy-a1").assertIsEnabled()
    }

    @Test
    fun emptyTranscriptExplainsOnlineAndOfflineStates() {
        val holder = mutableStateOf(ChatFixtures.state(items = emptyList()))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.onNodeWithText("No messages yet").assertExists()
        holder.value = ChatFixtures.state(
            connection = ChatConnectionUi.Offline("No route"),
            items = emptyList(),
        )
        rule.waitForIdle()
        rule.onNodeWithText("No saved messages yet").assertExists()
        rule.onNodeWithText("No messages yet").assertDoesNotExist()
    }

    @Test
    fun topBarShowsRunningAndPendingState() {
        val holder = mutableStateOf(ChatFixtures.state(activeRun = ActiveRun("r1", 1)))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.onNodeWithTag("top-working").assertTextEquals("Working")
        rule.onNodeWithTag("chat-subtitle").assertTextEquals("Desk Host · Connected")

        holder.value = ChatFixtures.state(pending = listOf(ChatFixtures.interaction()))
        rule.waitForIdle()
        rule.onNodeWithTag("top-waiting").assertTextEquals("1 waiting")
        rule.onNodeWithTag("top-working").assertDoesNotExist()

        holder.value = ChatFixtures.state(connection = ChatConnectionUi.Offline("No route"))
        rule.waitForIdle()
        rule.onNodeWithTag("chat-subtitle").assertTextEquals("Desk Host · Offline")
    }

    @Test
    fun approvalWaitingBannerReopensAndExplainsOfflineWaiting() {
        var reviews = 0
        val holder = mutableStateOf(ChatFixtures.state(pending = listOf(ChatFixtures.interaction())))
        val approvalVisible = mutableStateOf(false)
        rule.setContent {
            ChatContent(
                state = holder.value,
                actions = ChatActions(onOpenApproval = { reviews += 1 }),
                approvalVisible = approvalVisible.value,
            )
        }
        rule.onNodeWithTag("approval-waiting-banner").assertExists()
        rule.onNodeWithText("1 approval waiting").assertExists()
        rule.onNodeWithText("Review").performClick()
        assertEquals(1, reviews)

        approvalVisible.value = true
        rule.waitForIdle()
        rule.onNodeWithTag("approval-waiting-banner").assertDoesNotExist()

        approvalVisible.value = false
        holder.value = ChatFixtures.state(
            connection = ChatConnectionUi.Offline("No route"),
            pending = listOf(ChatFixtures.interaction()),
        )
        rule.waitForIdle()
        rule.onNodeWithText("1 waiting · reconnect to answer").assertExists()
        rule.onNodeWithText("Review").assertDoesNotExist()
    }

    @Test
    fun sendAndStopFollowTheRunningDraftMatrixAndInvokeCallbacks() {
        var sends = 0
        var stops = 0
        val holder = mutableStateOf(ChatFixtures.state(composer = ComposerState(text = "hello")))
        rule.setContent {
            ChatContent(
                state = holder.value,
                actions = ChatActions(onSend = { sends += 1 }, onStop = { stops += 1 }),
            )
        }
        rule.onNodeWithTag("send-button").assertIsEnabled().performClick()
        rule.onNodeWithTag("stop-button").assertDoesNotExist()
        assertEquals(1, sends)

        // Running with a non-empty draft: Send stays (follow-up mode resolved by
        // the controller from the host capabilities/setting), never Stop.
        holder.value = ChatFixtures.state(
            composer = ComposerState(text = "hello"),
            activeRun = ActiveRun("r1", 1),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("stop-button").assertDoesNotExist()
        rule.onNodeWithTag("send-button")
            .assertIsEnabled()
            .assertContentDescriptionEquals("Send, queue for after the current reply")
            .performClick()
        assertEquals(2, sends)
        assertEquals(0, stops)

        // Running with an empty draft: Stop replaces Send on follow-up hosts.
        holder.value = ChatFixtures.state(
            composer = ComposerState(text = ""),
            activeRun = ActiveRun("r1", 1),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertDoesNotExist()
        rule.onNodeWithTag("stop-button").assertIsEnabled()
            .assertContentDescriptionEquals("Stop response")
            .performClick()
        assertEquals(1, stops)

        // Legacy hosts without queue/steer keep Stop replacing Send while running.
        holder.value = ChatFixtures.state(
            capabilities = dev.agentlan.mobile.ui.UiFixtures.full.copy(queue = false, steer = false),
            composer = ComposerState(text = "hello"),
            activeRun = ActiveRun("r1", 1),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertDoesNotExist()
        rule.onNodeWithTag("stop-button").assertIsEnabled().performClick()
        assertEquals(2, stops)
    }

    @Test
    fun sendIsDisabledForEmptyTextUploadingOrFailedAttachmentsAndOffline() {
        val holder = mutableStateOf(ChatFixtures.state(composer = ComposerState(text = "")))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.onNodeWithTag("send-button").assertIsNotEnabled()

        holder.value = ChatFixtures.state(composer = ComposerState(text = "hi"))
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertIsEnabled()

        holder.value = ChatFixtures.state(
            composer = ComposerState(
                text = "hi",
                attachments = listOf(ChatFixtures.attachment(status = AttachmentStatus.Uploading, uploadId = null, progress = 0.4f)),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertIsNotEnabled()

        holder.value = ChatFixtures.state(
            composer = ComposerState(
                text = "hi",
                attachments = listOf(ChatFixtures.attachment(status = AttachmentStatus.Failed("File too large."), uploadId = null)),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertIsNotEnabled()

        holder.value = ChatFixtures.state(
            connection = ChatConnectionUi.Offline("No route"),
            composer = ComposerState(text = "hi"),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertIsNotEnabled()
    }

    @Test
    fun typingInComposerInvokesOnComposerTextChange() {
        val text = mutableStateOf("")
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(composer = ComposerState(text = text.value)),
                actions = ChatActions(onComposerTextChange = { text.value = it }),
            )
        }
        rule.onNodeWithTag("composer-input").performTextInput("hello")
        rule.waitForIdle()
        assertEquals("hello", text.value)
    }

    @Test
    fun attachMenuShowsOnlyCapabilityApprovedSources() {
        var picked = 0
        var photo = 0
        var file = 0
        val holder = mutableStateOf(ChatFixtures.state())
        rule.setContent {
            ChatContent(
                state = holder.value,
                actions = ChatActions(
                    onPickImage = { picked += 1 },
                    onTakePhoto = { photo += 1 },
                    onPickFile = { file += 1 },
                ),
            )
        }
        rule.onNodeWithTag("attach-button").assertExists().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Photo from gallery").assertExists().performClick()
        assertEquals(1, picked)
        rule.onNodeWithTag("attach-button").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Take photo").assertExists().performClick()
        assertEquals(1, photo)
        rule.onNodeWithTag("attach-button").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Choose file").assertExists().performClick()
        assertEquals(1, file)

        // Files-only host: no photo sources.
        holder.value = ChatFixtures.state(capabilities = UiFixtures.full.copy(images = false))
        rule.waitForIdle()
        rule.onNodeWithTag("attach-button").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Photo from gallery").assertDoesNotExist()
        rule.onNodeWithText("Take photo").assertDoesNotExist()
        rule.onNodeWithText("Choose file").assertExists()
        rule.onNodeWithText("Choose file").performClick()
        assertEquals(2, file)

        // Images-only host: no file source.
        holder.value = ChatFixtures.state(capabilities = UiFixtures.full.copy(files = false))
        rule.waitForIdle()
        rule.onNodeWithTag("attach-button").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Photo from gallery").assertExists()
        rule.onNodeWithText("Take photo").assertExists()
        rule.onNodeWithText("Choose file").assertDoesNotExist()

        // Neither capability: no attach button at all.
        holder.value = ChatFixtures.state(capabilities = UiFixtures.piLike.copy(images = false, files = false))
        rule.waitForIdle()
        rule.onNodeWithTag("attach-button").assertDoesNotExist()
    }

    @Test
    fun attachmentsShowUploadStatesAndInvokeRemoveAndRetry() {
        var removed: String? = null
        var retried: String? = null
        val attachments = listOf(
            ChatFixtures.attachment(localId = "a1", name = "note.txt", status = AttachmentStatus.Ready, uploadId = "up_1"),
            ChatFixtures.attachment(
                localId = "a2",
                name = "big.bin",
                status = AttachmentStatus.Failed("File too large."),
                uploadId = null,
                error = "File too large.",
            ),
            ChatFixtures.attachment(
                localId = "a3",
                name = "slow.pdf",
                mime = "application/pdf",
                status = AttachmentStatus.Uploading,
                uploadId = null,
                progress = 0.42f,
            ),
        )
        setContent(
            ChatFixtures.state(composer = ComposerState(text = "see attached", attachments = attachments)),
            ChatActions(
                onRemoveAttachment = { removed = it },
                onRetryAttachment = { retried = it },
            ),
        )
        rule.onNodeWithTag("attachment-a1").assertExists()
        rule.onNodeWithText("File ready").assertExists()
        rule.onNodeWithTag("attachment-a2").performScrollTo()
        rule.onNodeWithText("File too large.").assertExists()
        rule.onNodeWithTag("retry-attachment-a2").performClick()
        assertEquals("a2", retried)
        rule.onNodeWithTag("attachment-a3").performScrollTo()
        rule.onNodeWithText("Uploading 42%").assertExists()
        rule.onNodeWithTag("remove-attachment-a1").performScrollTo().performClick()
        assertEquals("a1", removed)
    }

    @Test
    fun modelAndThinkingChipsFollowCapabilitiesAndCatalogs() {
        var modelClicks = 0
        var thinkingClicks = 0
        val holder = mutableStateOf(ChatFixtures.state())
        rule.setContent {
            ChatContent(
                state = holder.value,
                actions = ChatActions(
                    onModelClick = { modelClicks += 1 },
                    onThinkingClick = { thinkingClicks += 1 },
                ),
            )
        }
        rule.onNodeWithText("Model: Model One").assertExists()
        rule.onNodeWithText("Thinking: Low").assertExists()
        rule.onNodeWithTag("model-chip").performClick()
        rule.onNodeWithTag("thinking-chip").performClick()
        assertEquals(1, modelClicks)
        assertEquals(1, thinkingClicks)

        holder.value = ChatFixtures.state(capabilities = UiFixtures.full.copy(modelPicker = false))
        rule.waitForIdle()
        rule.onNodeWithTag("model-chip").assertDoesNotExist()
        rule.onNodeWithTag("thinking-chip").assertExists()

        holder.value = ChatFixtures.state(capabilities = UiFixtures.full.copy(thinkingPicker = false))
        rule.waitForIdle()
        rule.onNodeWithTag("model-chip").assertExists()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()

        holder.value = ChatFixtures.state(models = emptyList(), thinking = emptyList())
        rule.waitForIdle()
        rule.onNodeWithTag("model-chip").assertDoesNotExist()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()
    }

    @Test
    fun editModeShowsBannerAndCancelEdit() {
        var cancels = 0
        setContent(
            ChatFixtures.state(
                composer = ComposerState(
                    text = "Old message",
                    editing = EditTarget("u1", "Old message"),
                    editDraft = "normal draft",
                ),
            ),
            ChatActions(onCancelEdit = { cancels += 1 }),
        )
        rule.onNodeWithTag("edit-banner").assertExists()
        rule.onNodeWithText("Editing message").assertExists()
        rule.onNodeWithText("Cancel edit").performClick()
        assertEquals(1, cancels)
        rule.onNodeWithTag("composer-input").assertTextContains("Old message")
    }

    @Test
    fun runErrorNoticeAndOpenErrorBannersAreDismissibleOrRetryable() {
        var dismissedRunError = 0
        var dismissedNotice = 0
        var retries = 0
        setContent(
            ChatFixtures.state(
                notice = "Not supported yet: pinning chats.",
                runError = "Provider failed.",
                error = "Not connected to Desk Host.",
            ),
            ChatActions(
                onDismissRunError = { dismissedRunError += 1 },
                onDismissNotice = { dismissedNotice += 1 },
                onRetryOpen = { retries += 1 },
            ),
        )
        rule.onNodeWithText("Run failed: Provider failed.").assertExists()
        rule.onNodeWithText("Not supported yet: pinning chats.").assertExists()
        rule.onNodeWithText("Not connected to Desk Host.").assertExists()
        rule.onNodeWithTag("dismiss-run-error").performClick()
        rule.onNodeWithTag("dismiss-notice").performClick()
        rule.onNodeWithTag("retry-open").performClick()
        assertEquals(1, dismissedRunError)
        assertEquals(1, dismissedNotice)
        assertEquals(1, retries)
    }

    @Test
    fun authProblemBannerOffersUpdatePinAndRetry() {
        var updates = 0
        var reconnects = 0
        setContent(
            ChatFixtures.state(connection = ChatConnectionUi.AuthProblem("That PIN was not accepted.")),
            ChatActions(onUpdatePin = { updates += 1 }, onReconnect = { reconnects += 1 }),
        )
        rule.onNodeWithText("The host needs attention").assertExists()
        rule.onNodeWithText("That PIN was not accepted.").assertExists()
        rule.onNodeWithTag("auth-update-pin").performClick()
        rule.onNodeWithTag("auth-retry").performClick()
        assertEquals(1, updates)
        assertEquals(1, reconnects)
    }
}
