package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.ui.UiFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for message chrome added in v1.5:
 * - user action rows are right-aligned with the real message time on the left
 *   of Copy/Edit (toward the centre);
 * - assistant action rows are left-aligned with actions on the left and the
 *   time on the right (toward the centre);
 * - settled user/assistant messages without any action buttons still show
 *   their time, a streaming assistant keeps its time beside "Streaming…" even
 *   without Copy/Retry, and a missing createdAt (0) never invents a clock;
 * - a thin 1dp neutral-gray separator (outlineVariant) appears only between a
 *   Work details group and the assistant answer that immediately follows it,
 *   with no separator for answers without work details;
 * - action labels, spacing and the time/action ordering stay intact.
 */
@RunWith(AndroidJUnit4::class)
class MessageChromeUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun px(dp: Dp): Float = with(rule.density) { dp.toPx() }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    // Material3 IconButton exposes its 40dp visual/state-layer node as the
    // semantics bounds; the 48dp touch target (4dp inset on each side) is the
    // actual layout box used for action-row alignment and 8dp time gaps.
    private fun touchBounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot

    // Content uses the full width with 12dp side margins; the floating
    // user-message arrows overlay the chat without reserving a gutter.
    private fun contentStart(): Float = bounds("chat-transcript").left + px(12.dp)
    private fun contentEnd(): Float = bounds("chat-transcript").right - px(12.dp)

    private fun sameDayClock(): Pair<Long, String> {
        val now = System.currentTimeMillis()
        val expected = ChatMessageTime.format(now, now) ?: error("current timestamp must format")
        return now to expected
    }

    @Test
    fun userActionRowIsRightAlignedWithTimeLeftOfCopyAndEdit() {
        val (now, expected) = sameDayClock()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(ChatFixtures.user(id = "u1", text = "Hello there", createdAt = now)),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("time-u1").assertIsDisplayed().assertTextEquals(expected)
        rule.onNodeWithTag("copy-u1").assertExists()
        rule.onNodeWithTag("edit-u1").assertExists()
        rule.onNodeWithTag("time-u1").assertTextEquals(ChatMessageTime.format(now, now)!!)

        val time = bounds("time-u1")
        val copyTouch = touchBounds("copy-u1")
        val editTouch = touchBounds("edit-u1")
        // Use the 48dp touch boxes (not IconButton's 40dp inner semantics node)
        // so the row edges and 8dp gap are tested against the real layout.
        // Copy + Edit sit at the end of the transcript content area; the time
        // sits to their left, toward the centre, with an 8dp gap.
        assertEquals("Edit 48dp touch box must end at the content edge", contentEnd(), editTouch.right, 1.5f)
        assertTrue("Copy touch box must be left of Edit", copyTouch.right <= editTouch.left + 1f)
        assertTrue("time must be left of Copy touch box: time=$time copy=$copyTouch", time.right <= copyTouch.left + 1f)
        assertEquals("time-to-Copy gap", px(8.dp), copyTouch.left - time.right, 1.5f)
        // Labels are unchanged and no icon content is replaced by visible text.
        rule.onNodeWithTag("copy-u1").assertContentDescriptionEquals("Copy message")
        rule.onNodeWithTag("edit-u1").assertContentDescriptionEquals("Edit message")
    }

    @Test
    fun assistantActionRowIsLeftAlignedWithTimeRightOfCopyAndRetry() {
        val (now, expected) = sameDayClock()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(ChatFixtures.assistant(id = "a1", text = "Answer text", createdAt = now)),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("time-a1").assertIsDisplayed().assertTextEquals(expected)
        rule.onNodeWithTag("copy-a1").assertExists()
        rule.onNodeWithTag("retry-a1").assertExists()

        val copyTouch = touchBounds("copy-a1")
        val retryTouch = touchBounds("retry-a1")
        val time = bounds("time-a1")
        // 48dp touch boxes: actions start at the left content edge; time follows
        // them on the right, toward the centre, with an 8dp gap.
        assertEquals("Copy 48dp touch box must start at the content edge", contentStart(), copyTouch.left, 1.5f)
        assertTrue("Copy touch box must be left of Retry", copyTouch.right <= retryTouch.left + 1f)
        assertTrue("time must be right of Retry touch box: retry=$retryTouch time=$time", retryTouch.right <= time.left + 1f)
        assertEquals("Retry-to-time gap", px(8.dp), time.left - retryTouch.right, 1.5f)
        rule.onNodeWithTag("copy-a1").assertContentDescriptionEquals("Copy response")
        rule.onNodeWithTag("retry-a1").assertContentDescriptionEquals("Retry response")
    }

    @Test
    fun messagesWithoutActionButtonsStillShowTheirTime() {
        val (now, expected) = sameDayClock()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    capabilities = UiFixtures.full.copy(retryMessage = false),
                    items = listOf(
                        // Attachments-only/no-text user message: no Copy/Edit.
                        ChatFixtures.user(id = "u1", text = "", createdAt = now),
                        // Empty settled assistant message without retry capability:
                        // no Copy/Retry.
                        ChatFixtures.assistant(id = "a1", text = "", createdAt = now),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("copy-u1").assertDoesNotExist()
        rule.onNodeWithTag("edit-u1").assertDoesNotExist()
        rule.onNodeWithTag("time-u1").assertIsDisplayed().assertTextEquals(expected)
        assertEquals("time-only user row stays end-aligned", contentEnd(), bounds("time-u1").right, 1.5f)

        rule.onNodeWithTag("copy-a1").assertDoesNotExist()
        rule.onNodeWithTag("retry-a1").assertDoesNotExist()
        rule.onNodeWithTag("time-a1").assertIsDisplayed().assertTextEquals(expected)
        assertEquals("time-only assistant row stays start-aligned", contentStart(), bounds("time-a1").left, 1.5f)
    }

    @Test
    fun streamingAssistantShowsItsTimeWithoutCopyOrRetryActions() {
        val (now, expected) = sameDayClock()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.assistant(
                            id = "a1",
                            text = "Working on the answer",
                            createdAt = now,
                            status = "streaming",
                        ),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithText("Streaming…").assertIsDisplayed()
        rule.onNodeWithTag("copy-a1").assertDoesNotExist()
        rule.onNodeWithTag("retry-a1").assertDoesNotExist()
        rule.onNodeWithTag("time-a1").assertIsDisplayed().assertTextEquals(expected)

        val streaming = rule.onNodeWithText("Streaming…").fetchSemanticsNode().boundsInRoot
        val time = bounds("time-a1")
        assertTrue("streaming time must sit right of the status: streaming=$streaming time=$time", streaming.right <= time.left + 1f)
        assertEquals("status-to-time gap", px(8.dp), time.left - streaming.right, 1.5f)
    }

    @Test
    fun missingTimestampsDoNotInventTimesButActionsRemain() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    capabilities = UiFixtures.full.copy(retryMessage = false),
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "No timestamp user", createdAt = 0),
                        ChatFixtures.assistant(id = "a1", text = "No timestamp answer", createdAt = 0),
                        ChatFixtures.user(id = "u2", text = "", createdAt = 0),
                        ChatFixtures.assistant(id = "a2", text = "", createdAt = 0),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        // Real actions still render, but no clock text is invented for missing
        // createdAt values (0).
        rule.onNodeWithTag("copy-u1").assertExists()
        rule.onNodeWithTag("edit-u1").assertExists()
        rule.onNodeWithTag("copy-a1").assertExists()
        for (tag in listOf("time-u1", "time-a1", "time-u2", "time-a2")) {
            rule.onNodeWithTag(tag).assertDoesNotExist()
        }
        rule.onAllNodesWithText("1970", substring = true).assertCountEquals(0)
    }

    @Test
    fun workDetailsSeparatorAppearsOnlyBetweenGroupAndFollowingAssistantAnswer() {
        val (now, _) = sameDayClock()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "First prompt", createdAt = now),
                        ChatFixtures.thinking(id = "th1", text = "Thinking through it", createdAt = now, status = "complete"),
                        ChatFixtures.assistant(id = "a1", text = "Answer after work", createdAt = now),
                        ChatFixtures.user(id = "u2", text = "Second prompt", createdAt = now),
                        ChatFixtures.assistant(id = "a2", text = "Plain answer without work", createdAt = now),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        // Only a1 follows the Work details group; a2 has no work details.
        rule.onAllNodesWithTag("work-details-separator").assertCountEquals(1)
        val separator = bounds("work-details-separator")
        val group = bounds("work-details-group-th1")
        val answer = bounds("item-a1")
        val plainAnswer = bounds("item-a2")

        assertTrue("separator must follow the Work details group: group=$group separator=$separator", separator.top >= group.bottom - 1f)
        assertEquals(
            "line must keep the existing 6dp inter-entry gap below the group",
            px(6.dp),
            separator.top - group.bottom,
            1.5f,
        )
        assertEquals("separator must be a thin 1dp line", px(1.dp), separator.height, 1.5f)
        assertEquals("separator spans the answer content width", answer.width, separator.width, 1.5f)
        assertTrue("separator must be at the top of the following answer", separator.top >= answer.top - 1f)
        assertTrue("separator must be above the answer's actions", separator.bottom <= bounds("copy-a1").top + 1f)
        assertTrue("plain answer starts below the first answer", plainAnswer.top > answer.top)
        // The answer after work still carries its action-row time and actions.
        rule.onNodeWithTag("time-a1").assertIsDisplayed()
        rule.onNodeWithTag("copy-a1").assertExists()
        rule.onNodeWithTag("retry-a1").assertExists()
    }

    @Test
    fun assistantAnswerWithoutWorkDetailsHasNoSeparator() {
        val (now, _) = sameDayClock()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "Prompt", createdAt = now),
                        ChatFixtures.assistant(id = "a1", text = "Plain answer", createdAt = now),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
        rule.onAllNodesWithTag("work-details-separator").assertCountEquals(0)
        rule.onNodeWithTag("time-a1").assertIsDisplayed()
    }
}
