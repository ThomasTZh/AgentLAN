package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rendered-size checks for the v1.3 chat action symbols and v1.4 text-size
 * scaling. Copy, Edit, Retry and Copy code/member actions draw a 16dp glyph at
 * Small; the composer's attachment, Send, Stop and remove glyphs draw an 18dp
 * glyph at Small. At Normal and Large the drawn glyphs scale with the selected
 * preset so they stay matched to the scaled text. Every action keeps its 48dp
 * IconButton touch target, exact content description and non-overlapping
 * placement, and each glyph stays centered inside its button without clipping.
 */
@RunWith(AndroidJUnit4::class)
class ChatActionSymbolSizeTest {

    @get:Rule
    val rule = createComposeRule()

    private fun px(dp: Dp): Float = with(rule.density) { dp.toPx() }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun glyphBounds(glyphTag: String) =
        rule.onNodeWithTag(glyphTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun assertGlyphSize(buttonTag: String, glyphTag: String, expected: Dp) {
        val buttonNode = rule.onNodeWithTag(buttonTag).fetchSemanticsNode()
        val button = buttonNode.boundsInRoot
        val touchTarget = buttonNode.touchBoundsInRoot
        val glyph = glyphBounds(glyphTag)
        val expectedPx = px(expected)
        assertEquals("$glyphTag width", expectedPx, glyph.width, 1.0f)
        assertEquals("$glyphTag height", expectedPx, glyph.height, 1.0f)

        val minTouch = px(ChatActionSizing.TouchTarget)
        assertTrue("$buttonTag touch width ${touchTarget.width} is below $minTouch", touchTarget.width >= minTouch - 1.0f)
        assertTrue("$buttonTag touch height ${touchTarget.height} is below $minTouch", touchTarget.height >= minTouch - 1.0f)

        val centerTolerance = px(2.dp)
        assertEquals("$glyphTag must be centered in $buttonTag", touchTarget.center.x, glyph.center.x, centerTolerance)
        assertEquals("$glyphTag must be centered in $buttonTag", touchTarget.center.y, glyph.center.y, centerTolerance)
        assertTrue(
            "$glyphTag must stay inside $buttonTag without clipping: glyph=$glyph button=$button touch=$touchTarget",
            glyph.left >= button.left - 0.5f &&
                glyph.right <= button.right + 0.5f &&
                glyph.top >= button.top - 0.5f &&
                glyph.bottom <= button.bottom + 0.5f,
        )
    }

    private fun scrollToTag(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    /**
     * The composer Add, Send and Stop symbols sit on the geometric center of the
     * message input box: the 48dp touch target centered in the rounded composer
     * box and its text input, and the text-sized glyph centered optically inside
     * that target (the Add, Send and Stop glyphs are vertically symmetric, so
     * geometric and optical centers coincide).
     */
    private fun assertComposerCentered(buttonTag: String, glyphTag: String) {
        val composer = bounds("composer")
        val input = bounds("composer-input")
        val buttonNode = rule.onNodeWithTag(buttonTag).fetchSemanticsNode()
        val touchTarget = buttonNode.touchBoundsInRoot
        val glyph = glyphBounds(glyphTag)
        val tolerance = px(1.dp)
        assertEquals(
            "$buttonTag must be vertically centered in the composer box",
            composer.center.y,
            touchTarget.center.y,
            tolerance,
        )
        assertEquals(
            "$buttonTag must be vertically centered with the message input",
            input.center.y,
            touchTarget.center.y,
            tolerance,
        )
        assertEquals(
            "$glyphTag must be vertically centered in $buttonTag",
            touchTarget.center.y,
            glyph.center.y,
            tolerance,
        )
    }

    private fun touchCenterY(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot.center.y

    @Test
    fun messageCodeAndNoticeActionsUseTextSizedGlyphsWithFortyEightDpTargets() {
        val code = "```kotlin\nval x = 1\n```"
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "Hello there"),
                        ChatFixtures.assistant(id = "a1", text = "Answer\n\n$code"),
                        ChatFixtures.notice(id = "n1", text = "Notice text"),
                        ChatFixtures.error(id = "e1", text = "Error text"),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        assertGlyphSize("copy-u1", "copy-u1-glyph", ChatActionSizing.ContentGlyph)
        assertGlyphSize("edit-u1", "edit-u1-glyph", ChatActionSizing.ContentGlyph)
        assertGlyphSize("copy-a1", "copy-a1-glyph", ChatActionSizing.ContentGlyph)
        assertGlyphSize("retry-a1", "retry-a1-glyph", ChatActionSizing.ContentGlyph)
        assertGlyphSize("code-copy", "code-copy-glyph", ChatActionSizing.ContentGlyph)
        assertGlyphSize("copy-n1", "copy-n1-glyph", ChatActionSizing.ContentGlyph)
        assertGlyphSize("copy-e1", "copy-e1-glyph", ChatActionSizing.ContentGlyph)

        // Exact accessibility labels are unchanged.
        rule.onNodeWithTag("copy-u1").assertContentDescriptionEquals("Copy message")
        rule.onNodeWithTag("edit-u1").assertContentDescriptionEquals("Edit message")
        rule.onNodeWithTag("copy-a1").assertContentDescriptionEquals("Copy response")
        rule.onNodeWithTag("retry-a1").assertContentDescriptionEquals("Retry response")
        rule.onNodeWithTag("code-copy").assertContentDescriptionEquals("Copy code")
        rule.onNodeWithTag("copy-n1").assertContentDescriptionEquals("Copy notice")
        rule.onNodeWithTag("copy-e1").assertContentDescriptionEquals("Copy error")

        // The adjacent symbol buttons stay side by side without overlapping.
        val userCopy = bounds("copy-u1")
        val userEdit = bounds("edit-u1")
        assertTrue("user action buttons overlap: copy=$userCopy edit=$userEdit", userCopy.right <= userEdit.left + 1.0f)
        val assistantCopy = bounds("copy-a1")
        val assistantRetry = bounds("retry-a1")
        assertTrue(
            "assistant action buttons overlap: copy=$assistantCopy retry=$assistantRetry",
            assistantCopy.right <= assistantRetry.left + 1.0f,
        )
    }

    @Test
    fun workDetailsCopyActionsUseTextSizedGlyphsWithFortyEightDpTargets() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "Run a tool"),
                        ChatFixtures.thinking(id = "th1", text = "Thinking detail", status = "complete"),
                        ChatFixtures.tool(id = "t1", output = "Tool output text", status = "completed"),
                        ChatFixtures.assistant(id = "a1", text = "Done"),
                    ),
                    workDetailsMode = WorkDetailsMode.VERBOSE,
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        scrollToTag("copy-thinking-th1")
        assertGlyphSize("copy-thinking-th1", "copy-thinking-th1-glyph", ChatActionSizing.ContentGlyph)
        scrollToTag("copy-tool-t1")
        assertGlyphSize("copy-tool-t1", "copy-tool-t1-glyph", ChatActionSizing.ContentGlyph)
        rule.onNodeWithTag("copy-thinking-th1").assertContentDescriptionEquals("Copy thought process")
        rule.onNodeWithTag("copy-tool-t1").assertContentDescriptionEquals("Copy tool output")
    }

    @Test
    fun composerActionsUseTextSizedGlyphsWithFortyEightDpTargets() {
        val holder = mutableStateOf(
            ChatFixtures.state(
                composer = ComposerState(
                    text = "Draft",
                    attachments = listOf(
                        ChatFixtures.attachment(
                            localId = "a1",
                            name = "note.txt",
                            status = AttachmentStatus.Ready,
                            uploadId = "up_1",
                        ),
                    ),
                ),
                activeRun = ActiveRun("r1", 1),
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        assertGlyphSize("attach-button", "attach-button-glyph", ChatActionSizing.ComposerGlyph)
        assertGlyphSize("remove-attachment-a1", "remove-attachment-a1-glyph", ChatActionSizing.ComposerGlyph)
        // Running with a non-empty draft shows Send with the effective mode.
        assertGlyphSize("send-button", "send-button-glyph", ChatActionSizing.ComposerGlyph)
        assertComposerCentered("attach-button", "attach-button-glyph")
        assertComposerCentered("send-button", "send-button-glyph")
        rule.onNodeWithTag("send-button").assertContentDescriptionEquals("Send, queue for after the current reply")
        rule.onNodeWithTag("attach-button").assertContentDescriptionEquals("Add attachment")
        rule.onNodeWithTag("remove-attachment-a1").assertContentDescriptionEquals("Remove note.txt")

        // Running with an empty draft shows the Stop glyph at the same size/target.
        holder.value = holder.value.copy(
            composer = ComposerState(text = ""),
            activeRun = ActiveRun("r1", 1),
        )
        rule.waitForIdle()
        assertGlyphSize("stop-button", "stop-button-glyph", ChatActionSizing.ComposerGlyph)
        assertComposerCentered("stop-button", "stop-button-glyph")
        rule.onNodeWithTag("stop-button").assertContentDescriptionEquals("Stop response")

        // Settling the run swaps back to Send; the Send glyph uses the same
        // composer size and touch target.
        holder.value = holder.value.copy(activeRun = null, composer = ComposerState(text = "Draft"))
        rule.waitForIdle()
        assertGlyphSize("send-button", "send-button-glyph", ChatActionSizing.ComposerGlyph)
        assertComposerCentered("send-button", "send-button-glyph")
        rule.onNodeWithTag("send-button").assertIsEnabled()
        rule.onNodeWithTag("send-button").assertContentDescriptionEquals("Send")
    }

    @Test
    fun composerAddAndSendOrStopSymbolsAreVerticallyCenteredInTheMessageInputBox() {
        val holder = mutableStateOf(ChatFixtures.state(composer = ComposerState(text = "Draft")))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        assertComposerCentered("attach-button", "attach-button-glyph")
        assertComposerCentered("send-button", "send-button-glyph")
        assertEquals(
            "Add and Send must share one vertical center",
            touchCenterY("attach-button"),
            touchCenterY("send-button"),
            px(1.dp),
        )

        // A running chat with a draft keeps Send (follow-up mode) centered.
        holder.value = holder.value.copy(activeRun = ActiveRun("r1", 1))
        rule.waitForIdle()
        assertComposerCentered("attach-button", "attach-button-glyph")
        assertComposerCentered("send-button", "send-button-glyph")
        assertEquals(
            "Add and Send (follow-up) must share one vertical center",
            touchCenterY("attach-button"),
            touchCenterY("send-button"),
            px(1.dp),
        )
        rule.onNodeWithTag("send-button").assertContentDescriptionEquals("Send, queue for after the current reply")

        // A running chat with an empty draft shows Stop at the same centered position.
        holder.value = holder.value.copy(composer = ComposerState(text = ""))
        rule.waitForIdle()
        assertComposerCentered("attach-button", "attach-button-glyph")
        assertComposerCentered("stop-button", "stop-button-glyph")
        assertEquals(
            "Add and Stop must share one vertical center",
            touchCenterY("attach-button"),
            touchCenterY("stop-button"),
            px(1.dp),
        )

        // A multi-line draft grows the input box; both symbols stay centered on
        // the box instead of sitting low or being pushed outside it.
        holder.value = holder.value.copy(
            activeRun = null,
            composer = ComposerState(text = "line one\nline two\nline three"),
        )
        rule.waitForIdle()
        assertGlyphSize("attach-button", "attach-button-glyph", ChatActionSizing.ComposerGlyph)
        assertGlyphSize("send-button", "send-button-glyph", ChatActionSizing.ComposerGlyph)
        assertComposerCentered("attach-button", "attach-button-glyph")
        assertComposerCentered("send-button", "send-button-glyph")
        rule.onNodeWithTag("send-button").assertContentDescriptionEquals("Send")
    }

    @Test
    fun disabledEditAndRetryKeepTextSizedGlyphsAndLabels() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    connection = dev.agentlan.mobile.ui.chats.ChatConnectionUi.Offline("No route"),
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "Hello there"),
                        ChatFixtures.assistant(id = "a1", text = "Reply"),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        // Disabled gating is unchanged; the glyph is still the smaller size.
        rule.onNodeWithTag("edit-u1").assertContentDescriptionEquals("Edit message")
        rule.onNodeWithTag("retry-a1").assertContentDescriptionEquals("Retry response")
        assertGlyphSize("edit-u1", "edit-u1-glyph", ChatActionSizing.ContentGlyph)
        assertGlyphSize("retry-a1", "retry-a1-glyph", ChatActionSizing.ContentGlyph)
    }

    @Test
    fun largeTextPresetScalesGlyphsWithTextAndKeepsLabelsAndTouchTargets() {
        val contentGlyph = ChatActionSizing.scaled(ChatActionSizing.ContentGlyph, TextSizePreset.LARGE.scale)
        val composerGlyph = ChatActionSizing.scaled(ChatActionSizing.ComposerGlyph, TextSizePreset.LARGE.scale)
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = TextSizePreset.LARGE) {
                ChatContent(
                    state = ChatFixtures.state(
                        items = listOf(
                            ChatFixtures.user(id = "u1", text = "Hello there"),
                            ChatFixtures.assistant(id = "a1", text = "Reply"),
                            ChatFixtures.notice(id = "n1", text = "Notice text"),
                        ),
                    ),
                    actions = ChatActions(),
                )
            }
        }
        rule.waitForIdle()

        // Drawn glyphs follow the scaled text while the 48dp targets stay put.
        assertGlyphSize("copy-u1", "copy-u1-glyph", contentGlyph)
        assertGlyphSize("edit-u1", "edit-u1-glyph", contentGlyph)
        assertGlyphSize("copy-a1", "copy-a1-glyph", contentGlyph)
        assertGlyphSize("retry-a1", "retry-a1-glyph", contentGlyph)
        assertGlyphSize("copy-n1", "copy-n1-glyph", contentGlyph)
        assertGlyphSize("send-button", "send-button-glyph", composerGlyph)
        assertComposerCentered("attach-button", "attach-button-glyph")
        assertComposerCentered("send-button", "send-button-glyph")
        rule.onNodeWithTag("copy-u1").assertContentDescriptionEquals("Copy message")
        rule.onNodeWithTag("edit-u1").assertContentDescriptionEquals("Edit message")
        rule.onNodeWithTag("copy-a1").assertContentDescriptionEquals("Copy response")
        rule.onNodeWithTag("retry-a1").assertContentDescriptionEquals("Retry response")
        rule.onNodeWithTag("send-button").assertContentDescriptionEquals("Send")
    }
}
