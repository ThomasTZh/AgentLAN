package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.TranscriptItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the floating previous/next user-message arrows on the
 * single-chat screen:
 * - Up from a long assistant answer targets the user message that prompted it
 *   and aligns that user bubble's top with the transcript viewport top;
 * - Down targets the next/newer user message with the same top alignment;
 * - the first/last user message, chats without user messages and empty chats
 *   disable the arrow with no target while keeping both arrows visible;
 * - the arrows are background-less black/white glyphs that sit at the right
 *   edge, vertically centred as a pair, keep 48dp touch targets and accessible
 *   labels, and overlay full-width chat content with no reserved end gutter;
 * - navigating leaves the bottom unpinned and shows Jump to latest, incoming
 *   growth does not move the viewed user message, and tapping Jump to latest
 *   still returns to and pins the newest content.
 */
@RunWith(AndroidJUnit4::class)
class UserMessageNavigationUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun px(dp: Dp): Float = with(rule.density) { dp.toPx() }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    // The custom arrow Canvas is a semantics child of the clickable 48dp Box
    // (which merges its descendants for accessibility), so its own test tag is
    // only present in the unmerged tree.
    private fun unmergedBounds(tag: String): Rect =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun longAnswer(id: String, createdAt: Long, endMarker: String = "END-$id"): TranscriptItem =
        ChatFixtures.assistant(
            id = id,
            createdAt = createdAt,
            text = buildString {
                append("Start of $id")
                repeat(50) { index ->
                    append("\n\nParagraph ${index + 1} of $id: a long assistant answer that fills more than one chat viewport with text.")
                }
                append("\n\n$endMarker")
            },
        )

    /** u1 / long a1 / u2 / long a2 / u3 / long a3; opens at the bottom of a3. */
    private fun longConversation(): List<TranscriptItem> = listOf(
        ChatFixtures.user(id = "u1", text = "First prompt", createdAt = 1),
        longAnswer("a1", 2),
        ChatFixtures.user(id = "u2", text = "Second prompt", createdAt = 3),
        longAnswer("a2", 4),
        ChatFixtures.user(id = "u3", text = "Third prompt", createdAt = 5),
        longAnswer("a3", 6),
    )

    private fun notices(start: Int, count: Int): List<TranscriptItem> =
        (start until start + count).map { index ->
            ChatFixtures.notice(
                id = "n$index",
                text = "Notice $index. Transcript content for navigation layout checks.",
                createdAt = index.toLong(),
            )
        }

    private fun assertUserBubbleTopAligned(bubbleTag: String) {
        val transcript = bounds("chat-transcript")
        val bubble = bounds(bubbleTag)
        assertEquals(
            "$bubbleTag must align its top with the transcript viewport top",
            transcript.top,
            bubble.top,
            1.5f,
        )
        assertTrue("$bubbleTag must have a visible bubble", bubble.height > 0f)
    }

    @Test
    fun upFromALongAssistantAnswerGoesToItsPromptUserMessageWithTopAlignment() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = longConversation()), actions = ChatActions())
        }
        rule.waitForIdle()

        // Bottom of the long newest answer: only the older user message exists.
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()
        rule.onNodeWithTag("bubble-u3").assertDoesNotExist()

        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("bubble-u3").assertIsDisplayed()
        assertUserBubbleTopAligned("bubble-u3")
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()
        // The view is now scrolled up over the long answer, so Jump to latest
        // appears while the arrows remain available.
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun freshOpenAtPinnedBottomPreviousJumpsToPromptWithoutSnappingBack() {
        // QA regression: right after opening a chat (pinned to the newest
        // content), tapping Previous must leave the bottom and stay top-aligned
        // on the prompting user message, not re-pin and snap back.
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = longConversation()), actions = ChatActions())
        }
        rule.waitForIdle()

        // Precondition: fresh open is at the pinned bottom.
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
        rule.onNodeWithTag("item-a3").assertIsDisplayed()
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()

        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("bubble-u3").assertIsDisplayed()
        assertUserBubbleTopAligned("bubble-u3")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()

        // Let any delayed pin catch-up/snap-back animation frames run; the view
        // must remain on the older user message.
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("bubble-u3").assertIsDisplayed()
        assertUserBubbleTopAligned("bubble-u3")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun upAndDownMoveBetweenUserMessagesWithTopAlignmentAndBoundaryStates() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = longConversation()), actions = ChatActions())
        }
        rule.waitForIdle()

        // Bottom of a3 -> u3; at u3, Up goes to u2 and Down has no newer user.
        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u3")
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()

        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u2")
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()
        rule.onNodeWithTag("next-user-message").assertIsEnabled()

        // Down from u2 aligns u3's top; u3 is the newest user message so Down
        // becomes disabled and Up returns to u2.
        rule.onNodeWithTag("next-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u3")
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()

        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u2")
    }

    @Test
    fun firstUserMessageDisablesUpAndLastUserMessageDisablesDown() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "First prompt", createdAt = 1),
                        longAnswer("a1", 2),
                        ChatFixtures.user(id = "u2", text = "Second prompt", createdAt = 3),
                        longAnswer("a2", 4),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        // Bottom of a2: u2 is the last user message, so Down is disabled; Up
        // returns to u2.
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()
        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u2")
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()

        // At u2, Up goes to u1; at the first user message Up is disabled.
        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u1")
        rule.onNodeWithTag("previous-user-message").assertIsNotEnabled()
        rule.onNodeWithTag("next-user-message").assertIsEnabled()

        // Down from u1 returns to u2; at u2 Down is disabled again.
        rule.onNodeWithTag("next-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u2")
        rule.onNodeWithTag("next-user-message").assertIsNotEnabled()
        rule.onNodeWithTag("previous-user-message").assertIsEnabled()
    }

    @Test
    fun noUserMessagesKeepsBothArrowsVisibleButDisabled() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = notices(1, 30)), actions = ChatActions())
        }
        rule.waitForIdle()

        rule.onNodeWithTag("previous-user-message").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithTag("next-user-message").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithTag("previous-user-message").assertContentDescriptionEquals("Previous user message")
        rule.onNodeWithTag("next-user-message").assertContentDescriptionEquals("Next user message")
    }

    @Test
    fun emptyChatStillShowsBothArrowsDisabled() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = emptyList()), actions = ChatActions())
        }
        rule.waitForIdle()

        rule.onNodeWithTag("previous-user-message").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithTag("next-user-message").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithText("No messages yet").assertIsDisplayed()
    }

    @Test
    fun layoutIsRightEdgeVerticallyCentredOverlayWithFullWidthContent() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = notices(1, 30)), actions = ChatActions())
        }
        rule.waitForIdle()

        val transcript = bounds("chat-transcript")
        val nav = bounds("user-message-nav")
        val previous = bounds("previous-user-message")
        val next = bounds("next-user-message")
        val content = bounds("item-n30")
        val contentEnd = transcript.right - px(12.dp)

        // Both arrows are at the right edge, 8dp from the transcript edge, and
        // the pair is vertically centred in the transcript viewport.
        assertEquals("previous arrow right edge", transcript.right - px(8.dp), previous.right, 1.5f)
        assertEquals("next arrow right edge", transcript.right - px(8.dp), next.right, 1.5f)
        assertEquals("left edges line up", previous.left, next.left, 1.5f)
        assertEquals(
            "navigation pair vertically centred",
            (transcript.top + transcript.bottom) / 2f,
            (nav.top + nav.bottom) / 2f,
            1.5f,
        )
        assertTrue("Up arrow must sit above Down arrow", previous.bottom <= next.top)
        assertTrue("arrows must have an 8dp gap", next.top - previous.bottom >= px(7.dp))

        // No visible text labels; each arrow is icon-only with an accessible
        // label and a 48dp touch target.
        rule.onAllNodesWithText("Previous user message").assertCountEquals(0)
        rule.onAllNodesWithText("Next user message").assertCountEquals(0)
        rule.onNodeWithTag("previous-user-message").assertContentDescriptionEquals("Previous user message")
        rule.onNodeWithTag("next-user-message").assertContentDescriptionEquals("Next user message")
        val touch = px(ChatActionSizing.TouchTarget)
        for (tag in listOf("previous-user-message", "next-user-message")) {
            val node = rule.onNodeWithTag(tag).fetchSemanticsNode()
            assertTrue("$tag touch width is below 48dp", node.touchBoundsInRoot.width >= touch - 1f)
            assertTrue("$tag touch height is below 48dp", node.touchBoundsInRoot.height >= touch - 1f)
        }

        // No end gutter: full-width content reaches the 12dp side margin and
        // runs underneath the arrow column (44dp horizontal overlap).
        assertEquals("content must use the full width", contentEnd, content.right, 1.5f)
        assertEquals(
            "full-width content must overlap the arrow column without a gutter",
            px(44.dp),
            content.right - previous.left,
            1.5f,
        )
        assertTrue("content must reach past the arrow's left edge", content.right > previous.left)

        // A real visible content row at the arrow column overlaps the buttons:
        // the arrows float over the chat rather than sitting in reserved space.
        var underArrow: Rect? = null
        for (index in 1..30) {
            val item = rule.onAllNodesWithTag("item-n$index").fetchSemanticsNodes()
                .firstOrNull()?.boundsInRoot ?: continue
            val overlaps = item.height > 0f &&
                item.left < previous.right && item.right > previous.left &&
                item.top < next.bottom && item.bottom > previous.top
            if (overlaps) {
                underArrow = item
                break
            }
        }
        val overlapped = underArrow ?: error("no visible chat content overlaps the floating arrows")
        assertTrue(
            "arrow must overlay chat content: item=$overlapped previous=$previous next=$next",
            overlapped.left < previous.right && overlapped.right > previous.left &&
                overlapped.top < next.bottom && overlapped.bottom > previous.top,
        )
        assertTrue("buttons must sit inside the transcript", previous.bottom <= transcript.bottom + 1f)
        assertTrue("buttons must sit inside the transcript", previous.top >= transcript.top - 1f)
    }

    @Test
    fun arrowGlyphsAreThreeTimesWiderUnclippedCentredAndKeepHeight() {
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = longConversation()), actions = ChatActions())
        }
        rule.waitForIdle()

        for ((buttonTag, glyphTag) in listOf(
            "previous-user-message" to "previous-user-message-glyph",
            "next-user-message" to "next-user-message-glyph",
        )) {
            val button = bounds(buttonTag)
            val glyph = unmergedBounds(glyphTag)
            // Former Material keyboard-arrow glyph: ~12dp wide x ~7.4dp high
            // with a ~2dp band. New custom chevron: full visible 36dp width
            // (3x), same ~7.5dp height, 2dp stroke; all within the 48dp box.
            assertEquals("$glyphTag visible width must be 3x the former 12dp glyph", px(36.dp), glyph.width, 1.5f)
            assertEquals("$glyphTag height must stay ~7.4dp", px(7.5.dp), glyph.height, 1.5f)
            assertEquals(
                "$glyphTag must be horizontally centred in its 48dp button",
                button.center.x,
                glyph.center.x,
                1.5f,
            )
            assertEquals(
                "$glyphTag must be vertically centred in its 48dp button",
                button.center.y,
                glyph.center.y,
                1.5f,
            )
            assertTrue(
                "$glyphTag must not be clipped by its button: button=$button glyph=$glyph",
                glyph.left >= button.left - 0.5f && glyph.right <= button.right + 0.5f &&
                    glyph.top >= button.top - 0.5f && glyph.bottom <= button.bottom + 0.5f,
            )
            assertTrue("$glyphTag must stay a wide shallow chevron", glyph.width > glyph.height * 3f)
            rule.onNodeWithTag(glyphTag, useUnmergedTree = true).assertIsDisplayed()
        }

        // Accessibility: the clickable 48dp button and its label/state live in
        // one merged node (the Canvas label is merged into the clickable Box,
        // not exposed as a separate non-clickable description node).
        rule.onNodeWithTag("previous-user-message")
            .assertIsEnabled()
            .assertHasClickAction()
            .assertContentDescriptionEquals("Previous user message")
        rule.onNodeWithTag("next-user-message")
            .assertIsNotEnabled()
            .assertContentDescriptionEquals("Next user message")
        rule.onNodeWithContentDescription("Previous user message")
            .assertIsDisplayed()
            .assertHasClickAction()
        rule.onAllNodesWithContentDescription("Previous user message").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Next user message").assertCountEquals(1)
    }

    @Test
    fun arrowsOverlayUserMessagesAssistantAnswersAndWorkDetailsWithFullWidth() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user(
                            id = "u1",
                            text = "A user message that uses the full width of the chat content area for overlay checks.",
                            createdAt = 1,
                        ),
                        ChatFixtures.thinking(
                            id = "th1",
                            text = "Thinking about the answer",
                            createdAt = 2,
                            status = "complete",
                        ),
                        ChatFixtures.assistant(
                            id = "a1",
                            text = "The assistant answer sits directly below the work details group.",
                            createdAt = 3,
                        ),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        val transcript = bounds("chat-transcript")
        val previousLeft = bounds("previous-user-message").left
        val contentEnd = transcript.right - px(12.dp)
        // User message, Work details group and assistant answer each use the
        // full content width and extend under the floating arrow column.
        for (tag in listOf("item-u1", "work-details-group-th1", "item-a1")) {
            val item = bounds(tag)
            assertEquals("$tag must use the full content width", contentEnd, item.right, 1.5f)
            assertTrue("$tag must extend under the floating arrows", item.right > previousLeft)
        }
    }

    @Test
    fun navigationKeepsJumpToLatestAndScrolledUpPinnedBehaviour() {
        val holder = mutableStateOf(ChatFixtures.state(items = longConversation()))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Navigate to u3's top: the view is now unpinned and Jump to latest is
        // visible over the long answer below.
        rule.onNodeWithTag("previous-user-message").performClick()
        rule.waitForIdle()
        assertUserBubbleTopAligned("bubble-u3")
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        val viewedTop = bounds("bubble-u3").top

        // Incoming content while scrolled up must not move the viewed user
        // message or hide Jump to latest.
        holder.value = holder.value.copy(
            items = holder.value.items + ChatFixtures.assistant(
                id = "a4",
                text = "New answer while reading older messages.",
                createdAt = 7,
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("bubble-u3").assertIsDisplayed()
        assertEquals("incoming content must not move the viewed user message", viewedTop, bounds("bubble-u3").top, 1.5f)
        // Note: the transcript is still scrolled up at u3 top; Jump to latest
        // remains available (the new answer is below the long a3).
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
        rule.onNodeWithTag("item-a4").assertDoesNotExist()

        // Jump to latest still returns to the newest content, hides itself, and
        // pins subsequent incoming content.
        rule.onNodeWithTag("jump-to-latest").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-a4").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        holder.value = holder.value.copy(
            items = holder.value.items + ChatFixtures.assistant(
                id = "a5",
                text = "Another answer while pinned.",
                createdAt = 8,
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("item-a5").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }
}
