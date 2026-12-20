package dev.agentlan.mobile.ui.chat

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.TranscriptItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the v1.4 transcript scrolling and Jump to latest arrow:
 * - a chat opens at the true bottom, and new or streamed lines from any source
 *   (message, thinking, tool call, Work details growth, dynamic row heights)
 *   keep a bottom-pinned chat pinned with the arrow absent;
 * - the icon-only downward arrow appears once the reader is roughly half a
 *   visible viewport or more above the bottom, even with no new content, and
 *   hides when closer than half a viewport or at the bottom;
 * - incoming updates while scrolled up leave the viewed content and bounds
 *   unchanged unless the arrow is tapped;
 * - tapping the arrow or sending a prompt scrolls to the bottom, hides the
 *   arrow and pins new content again;
 * - returning to the bottom manually hides the arrow and scrolling up shows it
 *   again;
 * - a newest reply taller than the viewport opens, follows and jumps at its
 *   true bottom end rather than its top, and a keyboard-like viewport shrink
 *   at the bottom keeps the bottom history visible above the composer while a
 *   scrolled-up reader keeps their exact position;
 * - bottom content padding, viewport height changes (keyboard/IME-like),
 *   rotation and reconnect history replacement keep their behavior.
 */
@RunWith(AndroidJUnit4::class)
class ChatScrollUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun notices(start: Int, count: Int): List<TranscriptItem> =
        (start until start + count).map { index ->
            ChatFixtures.notice(
                id = "n$index",
                text = "Notice $index. Transcript content for scroll behaviour checks.",
                createdAt = index.toLong(),
            )
        }

    private fun px(dp: Dp): Float = with(rule.density) { dp.toPx() }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun assertBoundsUnchanged(before: Rect, after: Rect) {
        assertEquals("left must not move", before.left, after.left, 0.5f)
        assertEquals("top must not move", before.top, after.top, 0.5f)
        assertEquals("right must not move", before.right, after.right, 0.5f)
        assertEquals("bottom must not move", before.bottom, after.bottom, 0.5f)
    }

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    /** A single assistant message that is taller than the chat viewport. */
    private fun tallReply(id: String = "a-tall", endMarker: String = "End marker of the tall reply") =
        ChatFixtures.assistant(
            id = id,
            text = buildString {
                append("Start of the tall reply")
                repeat(50) { index ->
                    append("\n\nParagraph ${index + 1} of the long reply that fills more than one chat viewport with text.")
                }
                append("\n\n")
                append(endMarker)
            },
            createdAt = 50,
        )

    /** Scrolls the transcript by a pixel amount; negative delta scrolls up (away from the bottom). */
    private fun scrollByPx(deltaY: Float) {
        rule.onNodeWithTag("chat-transcript")
            .performSemanticsAction(SemanticsActions.ScrollBy) { action -> action(0f, deltaY) }
        rule.waitForIdle()
    }

    /** Asserts the given newest entry ends at the 8dp bottom content padding at the true bottom. */
    private fun assertPinnedToBottom(tag: String) {
        val transcript = bounds("chat-transcript")
        val newest = bounds(tag)
        assertEquals(
            "$tag must sit on the new bottom with the 8dp content padding below it",
            transcript.bottom - px(8.dp),
            newest.bottom,
            1.5f,
        )
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    /** True when matching text has a non-empty semantics node intersecting the visible transcript. */
    private fun isTextVisible(text: String): Boolean {
        val transcript = bounds("chat-transcript")
        return rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().any { node ->
            val nodeBounds = node.boundsInRoot
            nodeBounds.width > 0f &&
                nodeBounds.height > 0f &&
                nodeBounds.bottom > transcript.top &&
                nodeBounds.top < transcript.bottom
        }
    }

    @Test
    fun openingAChatStartsAtTheBottom() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(items = notices(1, 30)),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("item-n1").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun chatLoadedAfterAnEmptyStateStartsAtTheBottom() {
        val holder = mutableStateOf(ChatFixtures.state(items = emptyList(), loading = true))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        holder.value = ChatFixtures.state(items = notices(1, 30))
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun openingAChatWithATallNewestReplyStartsAtItsBottom() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(items = notices(1, 4) + tallReply()),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
        assertTrue(
            "the end of the tall newest reply must be visible at the bottom",
            isTextVisible("End marker of the tall reply"),
        )
        assertFalse(
            "the start of the tall newest reply must be scrolled off the top",
            isTextVisible("Start of the tall reply"),
        )
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun newContentAfterATallNewestReplyStaysPinnedAtTheNewBottom() {
        val initial = notices(1, 4) + tallReply()
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        assertTrue(isTextVisible("End marker of the tall reply"))

        val withMessage = initial + ChatFixtures.assistant(
            id = "a-latest",
            text = "Latest message after the tall reply",
            createdAt = 60,
        )
        holder.value = ChatFixtures.state(items = withMessage)
        rule.waitForIdle()
        assertTrue("new content at the bottom must be visible", isTextVisible("Latest message after the tall reply"))
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // The newest reply grows taller than the viewport while pinned.
        val grown = withMessage.dropLast(1) + tallReply(
            id = "a-latest",
            endMarker = "End of the grown latest reply",
        ).copy(createdAt = 60)
        holder.value = ChatFixtures.state(items = grown)
        rule.waitForIdle()
        assertTrue(
            "the end of the grown latest reply must stay visible",
            isTextVisible("End of the grown latest reply"),
        )
        assertFalse(
            "the start of the grown latest reply must stay above the viewport",
            isTextVisible("Start of the tall reply"),
        )
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun keyboardLikeViewportShrinkAtTheBottomKeepsTheTallReplyEndVisible() {
        val initial = notices(1, 4) + tallReply()
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        val viewportHeight = mutableStateOf(640.dp)
        rule.setContent {
            Box(modifier = Modifier.height(viewportHeight.value)) {
                ChatContent(state = holder.value, actions = ChatActions())
            }
        }
        rule.waitForIdle()
        assertTrue(isTextVisible("End marker of the tall reply"))
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Tapping the composer opens the keyboard: the chat viewport shrinks
        // from the bottom. The bottom history must stay visible above the
        // composer instead of staying put or jumping to the start of the reply.
        viewportHeight.value = 420.dp
        rule.waitForIdle()
        assertTrue(
            "the reply end must stay visible above the composer at the bottom",
            isTextVisible("End marker of the tall reply"),
        )
        assertFalse(
            "the start of the tall reply must not replace the bottom history",
            isTextVisible("Start of the tall reply"),
        )
        val transcript = bounds("chat-transcript")
        val endMarker = rule.onAllNodesWithText("End marker of the tall reply", substring = true)
            .fetchSemanticsNodes()
            .first()
            .boundsInRoot
        assertTrue(
            "the reply end must sit inside the transcript viewport above the composer",
            endMarker.bottom <= transcript.bottom + 0.5f,
        )
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // New content arriving while the keyboard is open stays pinned above
        // the composer.
        val withNew = initial + ChatFixtures.assistant(
            id = "a-keyboard",
            text = "Message while the keyboard is open",
            createdAt = 60,
        )
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()
        assertTrue(
            "new content must stay visible above the composer while the keyboard is open",
            isTextVisible("Message while the keyboard is open"),
        )
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Closing the keyboard keeps the bottom history pinned too.
        viewportHeight.value = 640.dp
        rule.waitForIdle()
        assertTrue(isTextVisible("Message while the keyboard is open"))
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun keyboardLikeViewportShrinkWhileScrolledUpKeepsThePositionAndArrow() {
        val viewportHeight = mutableStateOf(640.dp)
        rule.setContent {
            Box(modifier = Modifier.height(viewportHeight.value)) {
                ChatContent(
                    state = ChatFixtures.state(items = notices(1, 8) + tallReply()),
                    actions = ChatActions(),
                )
            }
        }
        rule.waitForIdle()

        scrollTo("item-n5")
        val before = bounds("item-n5")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // Opening the keyboard while scrolled up keeps the viewed content in
        // place and does not jump to the tall reply's end.
        viewportHeight.value = 420.dp
        rule.waitForIdle()
        val after = bounds("item-n5")
        assertEquals("scrolled-up content must keep its top position", before.top, after.top, 0.5f)
        assertEquals("scrolled-up content must keep its left position", before.left, after.left, 0.5f)
        rule.onNodeWithTag("item-n5").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        assertFalse(
            "the tall reply end must stay below the scrolled-up viewport",
            isTextVisible("End marker of the tall reply"),
        )

        // Closing the keyboard while scrolled up does not jump to the bottom.
        viewportHeight.value = 640.dp
        rule.waitForIdle()
        val restored = bounds("item-n5")
        assertEquals("scrolled-up content must keep its top position", before.top, restored.top, 0.5f)
        rule.onNodeWithTag("item-n5").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        assertFalse(
            "closing the keyboard while scrolled up must not jump to the tall reply end",
            isTextVisible("End marker of the tall reply"),
        )
    }

    @Test
    fun theBottomContentPaddingIsPreservedAtTheBottom() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = notices(1, 30)), actions = ChatActions())
        }
        rule.waitForIdle()
        val transcript = bounds("chat-transcript")
        val newest = bounds("item-n30")
        assertEquals(
            "the 8dp bottom content padding stays between the newest entry and the viewport bottom",
            px(8.dp),
            transcript.bottom - newest.bottom,
            1.5f,
        )
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun newAndStreamedUpdatesKeepAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()

        // A new item appends while the reader is at the bottom.
        val withNew = initial + ChatFixtures.notice(id = "n31", text = "Newest update", createdAt = 31)
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        assertPinnedToBottom("item-n31")

        // The newest item grows while streaming; the bottom stays pinned.
        val streamed = withNew.dropLast(1) + ChatFixtures.notice(
            id = "n31",
            text = "Newest update " + "streamed line ".repeat(30),
            createdAt = 31,
        )
        holder.value = ChatFixtures.state(items = streamed)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        assertPinnedToBottom("item-n31")
    }

    @Test
    fun newThinkingAndToolCallsKeepAnAtBottomChatPinned() {
        val initial = notices(1, 24) + listOf(
            ChatFixtures.user(id = "u1", text = "Investigate the failure", createdAt = 100),
            ChatFixtures.assistant(id = "a1", text = "Starting the run", createdAt = 101, status = "streaming"),
        )
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("item-a1").assertIsDisplayed()

        // A live thinking item creates a Work details group at the bottom.
        val withThinking = initial + ChatFixtures.thinking(
            id = "th1",
            text = "Looking through the transcript for the failure",
            createdAt = 102,
            status = "streaming",
            runId = "r1",
        )
        holder.value = ChatFixtures.state(items = withThinking, activeRun = ActiveRun("r1", 100))
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-group-th1").assertIsDisplayed()
        assertPinnedToBottom("work-details-group-th1")

        // A tool call joins the same live group and the view keeps the group
        // pinned at the new bottom.
        val withTool = withThinking + ChatFixtures.tool(
            id = "t1",
            output = "tool output line ".repeat(40),
            createdAt = 103,
            status = "running",
            runId = "r1",
        )
        holder.value = ChatFixtures.state(items = withTool, activeRun = ActiveRun("r1", 100))
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-group-th1").assertIsDisplayed()
        assertPinnedToBottom("work-details-group-th1")
    }

    @Test
    fun workDetailsGrowthOnOlderItemsKeepsAnAtBottomChatPinned() {
        val base = notices(1, 24) + listOf(
            ChatFixtures.user(id = "u1", text = "Run the check", createdAt = 100),
            ChatFixtures.thinking(id = "th1", text = "Checking the output", createdAt = 101),
            ChatFixtures.tool(id = "t1", output = "first line", createdAt = 102),
            ChatFixtures.assistant(id = "a1", text = "Working on it", createdAt = 103, status = "streaming"),
        )
        val holder = mutableStateOf(
            ChatFixtures.state(items = base, workDetailsMode = WorkDetailsMode.VERBOSE),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("item-a1").assertIsDisplayed()
        assertPinnedToBottom("item-a1")

        // Thinking text and tool output grow on items older than the newest
        // streaming assistant message (Verbose shows both bodies expanded).
        val grown = base.map { item ->
            when (item.id) {
                "th1" -> item.copy(text = "Checking the output " + "still thinking ".repeat(30))
                "t1" -> item.copy(
                    text = "first line\n" + "tool output ".repeat(60),
                    tool = item.tool?.copy(output = "first line\n" + "tool output ".repeat(60)),
                )
                else -> item
            }
        }
        holder.value = ChatFixtures.state(items = grown, workDetailsMode = WorkDetailsMode.VERBOSE)
        rule.waitForIdle()

        // The pinned view followed the Work details growth to the new bottom
        // and the arrow never appeared.
        assertPinnedToBottom("item-a1")
    }

    @Test
    fun workDetailsGrowthWhileScrolledUpDoesNotMoveTheView() {
        val base = notices(1, 24) + listOf(
            ChatFixtures.user(id = "u1", text = "Run the check", createdAt = 100),
            ChatFixtures.thinking(id = "th1", text = "Checking the output", createdAt = 101),
            ChatFixtures.tool(id = "t1", output = "first line", createdAt = 102),
            ChatFixtures.assistant(id = "a1", text = "Working on it", createdAt = 103, status = "streaming"),
        )
        val holder = mutableStateOf(
            ChatFixtures.state(items = base, workDetailsMode = WorkDetailsMode.VERBOSE),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val before = bounds("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // Thinking/tool bodies grow below the scrolled-up viewport, as they do
        // while a live run streams into Work details.
        val grown = base.map { item ->
            when (item.id) {
                "th1" -> item.copy(text = "Checking the output " + "still thinking ".repeat(30))
                "t1" -> item.copy(
                    text = "first line\n" + "tool output ".repeat(60),
                    tool = item.tool?.copy(output = "first line\n" + "tool output ".repeat(60)),
                )
                else -> item
            }
        }
        holder.value = ChatFixtures.state(items = grown, workDetailsMode = WorkDetailsMode.VERBOSE)
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("item-a1").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun jumpToLatestIsAnIconOnlyArrowWithAnAccessibleLabel() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = notices(1, 30)), actions = ChatActions())
        }
        rule.waitForIdle()
        scrollTo("item-n10")

        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertContentDescriptionEquals("Jump to latest")
        // No visible "Jump to latest" text is rendered; only the downward arrow.
        rule.onAllNodesWithText("Jump to latest").assertCountEquals(0)

        val node = rule.onNodeWithTag("jump-to-latest").fetchSemanticsNode()
        val touchTarget = px(ChatActionSizing.TouchTarget)
        assertTrue(
            "arrow touch width ${node.touchBoundsInRoot.width} is below $touchTarget",
            node.touchBoundsInRoot.width >= touchTarget - 1f,
        )
        assertTrue(
            "arrow touch height ${node.touchBoundsInRoot.height} is below $touchTarget",
            node.touchBoundsInRoot.height >= touchTarget - 1f,
        )
    }

    @Test
    fun tappingTheArrowOnATallNewestReplyReachesItsEnd() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(items = notices(1, 8) + tallReply()),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
        scrollTo("item-n5")
        assertFalse(isTextVisible("End marker of the tall reply"))
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // Tapping the arrow scrolls to the true bottom of the tall reply, not
        // to the top of the tall entry.
        rule.onNodeWithTag("jump-to-latest").performClick()
        rule.waitForIdle()
        assertTrue(
            "the arrow must scroll a tall newest reply to its end",
            isTextVisible("End marker of the tall reply"),
        )
        assertFalse(
            "the start of the tall reply must stay above the viewport",
            isTextVisible("Start of the tall reply"),
        )
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun theArrowAppearsAtHalfTheViewportAndHidesCloserToTheBottom() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = notices(1, 40)), actions = ChatActions())
        }
        rule.waitForIdle()
        val viewport = bounds("chat-transcript").height
        val half = viewport / 2f
        val margin = px(24.dp)
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Closer than half a visible viewport: the arrow stays hidden.
        scrollByPx(-(half - margin))
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Roughly half a viewport or more: the arrow appears without any new
        // content arriving.
        scrollByPx(-(margin * 2f))
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // Closer than half again, still without tapping: the arrow hides.
        scrollByPx(margin * 2f)
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // At the true bottom the arrow is hidden.
        scrollByPx(viewport * 3f)
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
        rule.onNodeWithTag("item-n40").assertIsDisplayed()
    }

    @Test
    fun fingerScrollUpShowsTheArrowAndDoesNotSnapBackToTheBottom() {
        val holder = mutableStateOf(ChatFixtures.state(items = notices(1, 40)))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n40").assertIsDisplayed()

        // A real finger drag/fling toward older content must unpin the view;
        // it never snaps back to the bottom behind the reader's back.
        rule.onNodeWithTag("chat-transcript").performTouchInput { swipeDown() }
        rule.waitForIdle()

        rule.onNodeWithTag("item-n40").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun incomingUpdatesDoNotMoveScrolledUpContentAndShowJumpToLatest() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        // Scrolled far up: the arrow is already visible without new content.
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        val before = bounds("item-n10")

        val withNew = initial + ChatFixtures.notice(
            id = "n31",
            text = "Update while reading an older message",
            createdAt = 31,
        )
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("item-n31").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        rule.onNodeWithTag("jump-to-latest").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        assertPinnedToBottom("item-n31")

        // From then on new content stays pinned at the bottom.
        val withLater = withNew + ChatFixtures.notice(
            id = "n32",
            text = "Arrived after tapping the arrow",
            createdAt = 32,
        )
        holder.value = ChatFixtures.state(items = withLater)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n32").assertIsDisplayed()
        assertPinnedToBottom("item-n32")
    }

    @Test
    fun incomingUpdatesWhileTheArrowIsHiddenDoNotMoveTheView() {
        val initial = notices(1, 40)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        val viewport = bounds("chat-transcript").height
        val margin = minOf(px(120.dp), viewport / 4f)

        // Just under half a viewport above the bottom: the arrow stays hidden
        // and the newest entries are already off screen.
        scrollByPx(-(viewport / 2f - margin))
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        val visible = visibleNoticeTag()
        val before = bounds(visible)

        val withNew = initial + ChatFixtures.notice(id = "n41", text = "Short update", createdAt = 41)
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()

        // No jump: the viewed entry keeps its exact position, the new entry is
        // not displayed and the arrow stays hidden (still under half a viewport).
        assertBoundsUnchanged(before, bounds(visible))
        rule.onNodeWithTag("item-n41").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    private fun visibleNoticeTag(): String {
        val transcript = bounds("chat-transcript")
        for (index in 1..40) {
            val nodes = rule.onAllNodesWithTag("item-n$index").fetchSemanticsNodes()
            if (nodes.isEmpty()) continue
            val item = nodes.first().boundsInRoot
            if (item.height > 0f && item.bottom > transcript.top && item.top < transcript.bottom) {
                return "item-n$index"
            }
        }
        error("no visible notice entry found")
    }

    @Test
    fun streamedUpdateToTheNewestItemWhileScrolledUpDoesNotMoveTheView() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val before = bounds("item-n10")
        val streamed = initial.dropLast(1) + ChatFixtures.notice(
            id = "n30",
            text = "Notice 30. " + "more streamed text ".repeat(30),
            createdAt = 30,
        )
        holder.value = ChatFixtures.state(items = streamed)
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun returningToTheBottomHidesTheArrowAndScrollingUpShowsItAgain() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // Scrolling back to the bottom hides the arrow and pins new content again.
        scrollTo("item-n30")
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        val withNew = initial + ChatFixtures.notice(
            id = "n31",
            text = "Arrived after returning to the bottom",
            createdAt = 31,
        )
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        assertPinnedToBottom("item-n31")

        // Scrolling up again shows the arrow even though no further content
        // has arrived since the jump back to the bottom.
        scrollTo("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun acceptedPromptFromScrolledUpJumpsToLatestBeforeTheNewItemArrives() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // The controller increments promptSubmitCount when the host accepts a
        // prompt, before the host echoes the new user item.
        holder.value = holder.value.copy(promptSubmitCount = 1)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun sendingWhileScrolledUpJumpsToLatestAndKeepsTheNewMessageVisible() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = initial,
                composer = ComposerState(text = "send from scrolled up", draftLoaded = true),
            ),
        )
        val actions = ChatActions(
            onSend = {
                val current = holder.value
                val sent = ChatFixtures.user(id = "sent-1", text = "send from scrolled up", createdAt = 100)
                holder.value = current.copy(
                    items = current.items + sent,
                    composer = current.composer.copy(text = "", draftLoaded = true),
                    promptSubmitCount = current.promptSubmitCount + 1,
                )
            },
        )
        rule.setContent { ChatContent(state = holder.value, actions = actions) }
        rule.waitForIdle()

        scrollTo("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        rule.onNodeWithTag("send-button").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("item-sent-1").assertIsDisplayed()
        assertPinnedToBottom("item-sent-1")
    }

    @Test
    fun reconnectHistoryReplacementKeepsAScrolledUpPositionAndShowsJumpToLatest() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val before = bounds("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // A reconnect replaces the transcript with the same history plus newer
        // messages that arrived while the reader was scrolled up.
        val reconnected = initial + notices(31, 2)
        holder.value = ChatFixtures.state(items = reconnected)
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("item-n32").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun reconnectHistoryReplacementKeepsAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        val reconnected = initial + notices(31, 5)
        holder.value = ChatFixtures.state(items = reconnected)
        rule.waitForIdle()

        rule.onNodeWithTag("item-n35").assertIsDisplayed()
        assertPinnedToBottom("item-n35")
    }

    @Test
    fun aBurstOfUpdatesKeepsAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        // Several host updates land between frames, like a burst of tool/run
        // events while the reader sits at the bottom.
        var items = initial
        repeat(8) { offset ->
            val index = 31 + offset
            items = items + ChatFixtures.notice(id = "n$index", text = "Burst update $index", createdAt = index.toLong())
            holder.value = ChatFixtures.state(items = items)
        }
        rule.waitForIdle()

        rule.onNodeWithTag("item-n38").assertIsDisplayed()
        assertPinnedToBottom("item-n38")
    }

    @Test
    fun aBurstOfUpdatesWhileScrolledUpDoesNotMoveTheView() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val before = bounds("item-n10")
        var items = initial
        repeat(8) { offset ->
            val index = 31 + offset
            items = items + ChatFixtures.notice(id = "n$index", text = "Burst update $index", createdAt = index.toLong())
            holder.value = ChatFixtures.state(items = items)
        }
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("item-n38").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun updatesArrivingOnConsecutiveFramesKeepAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent {
            ChatContent(state = holder.value, actions = ChatActions())
            LaunchedEffect(Unit) {
                var items = initial
                repeat(10) { offset ->
                    withFrameNanos { }
                    val index = 31 + offset
                    items = items + ChatFixtures.notice(
                        id = "n$index",
                        text = "Frame update $index",
                        createdAt = index.toLong(),
                    )
                    holder.value = ChatFixtures.state(items = items)
                }
            }
        }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithTag("item-n40").fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n40").assertIsDisplayed()
        assertPinnedToBottom("item-n40")
    }

    @Test
    fun viewportHeightChangesKeepTheBottomPinnedAndKeepScrolledUpContentInPlace() {
        val itemState = ChatFixtures.state(items = notices(1, 30))
        val viewportHeight = mutableStateOf(640.dp)
        rule.setContent {
            Box(modifier = Modifier.height(viewportHeight.value)) {
                ChatContent(state = itemState, actions = ChatActions())
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()

        // A keyboard-like viewport shrink while at the bottom keeps the newest
        // entry pinned above the composer.
        viewportHeight.value = 440.dp
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Restoring the viewport height keeps the bottom pinned too.
        viewportHeight.value = 640.dp
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Scrolled up, a viewport shrink leaves the viewed content exactly in
        // place (the viewport clips the bottom, the row itself does not move)
        // and the arrow remains visible.
        scrollTo("item-n10")
        val before = bounds("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        viewportHeight.value = 440.dp
        rule.waitForIdle()
        val after = bounds("item-n10")
        assertEquals("scrolled-up content must keep its top position", before.top, after.top, 0.5f)
        assertEquals("scrolled-up content must keep its left position", before.left, after.left, 0.5f)
        assertEquals("scrolled-up content must keep its width", before.width, after.width, 0.5f)
        rule.onNodeWithTag("item-n10").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun recreationWhileScrolledUpKeepsThePositionAndShowsTheArrow() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            ChatContent(state = ChatFixtures.state(items = notices(1, 30)), actions = ChatActions())
        }
        rule.waitForIdle()
        scrollTo("item-n10")
        val before = bounds("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // An activity recreation (for example after process death) restores
        // the list position and the unpinned state instead of jumping to the
        // bottom.
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("item-n10").assertIsDisplayed()
        assertEquals("scrolled-up content must keep its top position", before.top, bounds("item-n10").top, 1f)
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun recreationAtTheBottomStaysPinnedAndKeepsTheArrowHidden() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            ChatContent(state = ChatFixtures.state(items = notices(1, 30)), actions = ChatActions())
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun configurationChangeKeepsBottomPinnedAndScrolledUpPosition() {
        val holder = mutableStateOf(ChatFixtures.state(items = notices(1, 30)))
        val config = mutableStateOf(
            Configuration().apply {
                orientation = Configuration.ORIENTATION_PORTRAIT
                screenWidthDp = 400
                screenHeightDp = 800
            },
        )
        val viewportHeight = mutableStateOf(640.dp)
        rule.setContent {
            CompositionLocalProvider(LocalConfiguration provides config.value) {
                Box(modifier = Modifier.height(viewportHeight.value)) {
                    ChatContent(state = holder.value, actions = ChatActions())
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()

        // A rotate-like configuration change: shorter viewport, landscape metrics.
        config.value = Configuration(config.value).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
            screenWidthDp = 800
            screenHeightDp = 400
        }
        viewportHeight.value = 380.dp
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        scrollTo("item-n10")
        val before = bounds("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // Rotating back while scrolled up does not move the viewed content;
        // the arrow stays visible because the reader is still far above the bottom.
        config.value = Configuration(config.value).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 400
            screenHeightDp = 800
        }
        viewportHeight.value = 640.dp
        rule.waitForIdle()
        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }
}
