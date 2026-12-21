package dev.agentlan.mobile.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Composer input behavior: the empty input has no placeholder text, and a
 * draft that exceeds the compact five-row cap (by explicit newlines or by soft
 * wrapping) exposes an Expand/Collapse control. Expanding uses the available
 * vertical space without pushing Send/Add out of the window and never shrinks
 * below the compact five-row height in a short window, while the input keeps
 * its focus and typing behavior at the Large text preset. Focus/typing checks
 * hide the real IME before measuring the bounded test layout so a device
 * keyboard cannot change the test window; the bounded wrapper is tagged so the
 * geometry assertions measure the intended layout instead of a window root.
 */
@RunWith(AndroidJUnit4::class)
class ComposerUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /**
     * Hides the real soft keyboard after a focus click. Compose tests run in a
     * real activity on the ASUS, so focusing the input opens the device IME and
     * its inset shrinks the bounded test Box; waiting until the IME inset is no
     * longer visible makes the following height measurements deterministic.
     */
    private fun hideIme() {
        val activity = rule.activity
        rule.runOnUiThread {
            val window = activity.window
            WindowInsetsControllerCompat(window, window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
            insets == null || !insets.isVisible(WindowInsetsCompat.Type.ime())
        }
        rule.waitForIdle()
    }

    private fun composerState(
        text: String,
        editing: EditTarget? = null,
        withItems: Boolean = false,
    ) = ChatFixtures.state(
        items = if (withItems) listOf(ChatFixtures.user(), ChatFixtures.assistant()) else emptyList(),
        composer = ComposerState(text = text, editing = editing),
    )

    @Test
    fun emptyComposerShowsNoPlaceholderInWriteOrEditMode() {
        val holder = mutableStateOf(composerState(text = ""))
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(state = holder.value, actions = ChatActions())
            }
        }
        rule.onNodeWithTag("composer-input").assertExists()
        rule.onNodeWithText("Message").assertDoesNotExist()
        rule.onNodeWithText("Edit message").assertDoesNotExist()
        rule.onNodeWithText("Expand").assertDoesNotExist()

        holder.value = composerState(text = "", editing = EditTarget("u1", "Hello there"))
        rule.waitForIdle()
        // Edit mode is labelled by its banner; the input itself stays blank.
        rule.onNodeWithText("Editing message").assertExists()
        rule.onNodeWithText("Edit message").assertDoesNotExist()
        rule.onNodeWithText("Message").assertDoesNotExist()
        rule.onNodeWithTag("composer-expand-toggle").assertDoesNotExist()
    }

    @Test
    fun composerExpandsPastFiveRowsAndCollapsesBackToTheCap() {
        val fiveRows = (1..5).joinToString("\n") { "line $it" }
        val nineRows = (1..9).joinToString("\n") { "line $it" }
        val holder = mutableStateOf(composerState(text = fiveRows))
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(state = holder.value, actions = ChatActions())
            }
        }
        rule.waitForIdle()
        // Exactly five rows still fits the compact cap: no expander yet.
        rule.onNodeWithTag("composer-expand-toggle").assertDoesNotExist()
        val fiveRowHeight = bounds("composer-input").height

        holder.value = composerState(text = nineRows)
        rule.waitForIdle()
        rule.onNodeWithTag("composer-expand-toggle").assertIsDisplayed()
        rule.onNodeWithText("Expand").assertExists()
        val collapsed = bounds("composer-input")
        assertTrue(
            "a long draft stays at the compact five-row cap (five rows=$fiveRowHeight, collapsed=${collapsed.height})",
            collapsed.height <= fiveRowHeight + 1f,
        )
        rule.onNodeWithTag("send-button").assertIsDisplayed()
        rule.onNodeWithTag("attach-button").assertIsDisplayed()

        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collapse").assertExists()
        rule.onNodeWithText("Expand").assertDoesNotExist()
        val expanded = bounds("composer-input")
        assertTrue(
            "expanded input must show more than the five-row cap (collapsed=${collapsed.height}, expanded=${expanded.height})",
            expanded.height > collapsed.height * 1.25f,
        )
        rule.onNodeWithTag("send-button").assertIsDisplayed()
        rule.onNodeWithTag("attach-button").assertIsDisplayed()

        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Expand").assertExists()
        rule.onNodeWithText("Collapse").assertDoesNotExist()
        assertTrue(
            "collapse must return to the compact five-row height",
            bounds("composer-input").height <= fiveRowHeight + 1f,
        )
        rule.onNodeWithTag("send-button").assertIsDisplayed()
    }

    @Test
    fun softWrappedParagraphAlsoShowsTheExpanderAndCollapses() {
        // No newlines: all extra rows come from wrapping at the composer width.
        val longParagraph = List(10) {
            "This is one long paragraph typed into the composer that should wrap across many rows."
        }.joinToString(" ")
        val holder = mutableStateOf(composerState(text = "short draft"))
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(state = holder.value, actions = ChatActions())
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("composer-expand-toggle").assertDoesNotExist()
        rule.onNodeWithTag("composer-input").assertExists()

        holder.value = composerState(text = longParagraph)
        rule.waitForIdle()
        rule.onNodeWithTag("composer-expand-toggle").assertIsDisplayed()
        rule.onNodeWithText("Expand").assertExists()
        val collapsed = bounds("composer-input")

        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collapse").assertExists()
        val expanded = bounds("composer-input")
        assertTrue(
            "a wrapped paragraph must expand beyond its five-row cap (collapsed=${collapsed.height}, expanded=${expanded.height})",
            expanded.height > collapsed.height * 1.25f,
        )
        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Expand").assertExists()
        assertTrue(
            "collapsing a wrapped paragraph returns to the five-row cap",
            bounds("composer-input").height <= collapsed.height + 1f,
        )
    }

    @Test
    fun draftShrinkingBackToFiveRowsHidesExpanderAndResetsToCompact() {
        val nineRows = (1..9).joinToString("\n") { "line $it" }
        val holder = mutableStateOf(composerState(text = nineRows))
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(state = holder.value, actions = ChatActions())
            }
        }
        rule.waitForIdle()
        val collapsedHeight = bounds("composer-input").height
        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collapse").assertExists()
        val expandedHeight = bounds("composer-input").height
        assertTrue("expanded must grow", expandedHeight > collapsedHeight)

        holder.value = composerState(text = "line one\nline two\nline three")
        rule.waitForIdle()
        rule.onNodeWithTag("composer-expand-toggle").assertDoesNotExist()
        assertTrue(
            "the shrunk draft returns below the expanded height",
            bounds("composer-input").height < expandedHeight,
        )

        // Growing past five rows again starts from the compact cap: the old
        // expanded state must not survive the shrink below five rows.
        holder.value = composerState(text = nineRows)
        rule.waitForIdle()
        rule.onNodeWithTag("composer-expand-toggle").assertIsDisplayed()
        rule.onNodeWithText("Expand").assertExists()
        rule.onNodeWithText("Collapse").assertDoesNotExist()
        assertTrue(
            "a new long draft must start compact again",
            bounds("composer-input").height <= collapsedHeight + 1f,
        )
    }

    @Test
    fun expandedComposerAtLargeTextUsesAvailableHeightAndKeepsSendAndTypingUsable() {
        val longText = (1..18).joinToString("\n") { "Large text line $it with some extra words" }
        val holder = mutableStateOf(composerState(text = longText, withItems = true))
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = TextSizePreset.LARGE) {
                Box(modifier = Modifier.height(620.dp).testTag("composer-window")) {
                    ChatContent(
                        state = holder.value,
                        actions = ChatActions(
                            onComposerTextChange = { text ->
                                holder.value = holder.value.copy(
                                    composer = holder.value.composer.copy(text = text),
                                )
                            },
                        ),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Expand").assertIsDisplayed()
        val input = rule.onNodeWithTag("composer-input")
        val unfocusedCollapsed = bounds("composer-input")
        input.performClick().assertIsFocused()
        // The real device IME must not shrink the bounded test Box: hide it and
        // wait for the compact layout to return before measuring heights.
        hideIme()
        rule.waitUntil(timeoutMillis = 5_000) {
            bounds("composer-input").height >= unfocusedCollapsed.height - 1f
        }
        val collapsed = bounds("composer-input")
        assertTrue(
            "the keyboard must be hidden before measuring the bounded layout " +
                "(pre-focus=${unfocusedCollapsed.height}, after=${collapsed.height})",
            collapsed.height >= unfocusedCollapsed.height - 1f,
        )
        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        input.assertIsFocused()
        rule.onNodeWithText("Collapse").assertIsDisplayed()
        val expanded = bounds("composer-input")
        assertTrue(
            "expanded input at Large must grow beyond the five-row cap (collapsed=${collapsed.height}, expanded=${expanded.height})",
            expanded.height > collapsed.height * 1.25f,
        )
        rule.onNodeWithTag("send-button").assertIsDisplayed()
        rule.onNodeWithTag("attach-button").assertIsDisplayed()
        val window = bounds("composer-window")
        val composer = bounds("composer")
        assertTrue(
            "the expanded composer must stay inside the bounded window (composer=$composer, window=$window)",
            composer.top >= window.top - 0.5f && composer.bottom <= window.bottom + 0.5f,
        )
        assertTrue(
            "the transcript keeps vertical space while the composer is expanded",
            bounds("chat-transcript").height > 0f,
        )

        // Focus survives the toggle and text entry still reaches the composer.
        input.performTextInput(" typed")
        rule.waitForIdle()
        assertTrue(
            "typing after expanding must still update the draft",
            holder.value.composer.text.contains("typed"),
        )
        // Keep the final visibility check independent of any IME the test input
        // could have shown on a real device.
        hideIme()
        rule.onNodeWithTag("send-button").assertIsDisplayed()
    }

    @Test
    fun shortWindowExpandedComposerNeverShrinksBelowTheCompactHeight() {
        val longText = (1..18).joinToString("\n") { "Short window line $it with some extra words" }
        val holder = mutableStateOf(
            ChatFixtures.state(
                // No picker chips: this test needs a genuinely short window where
                // the 75% cap would fall below the compact five-row input height.
                models = emptyList(),
                thinking = emptyList(),
                composer = ComposerState(text = longText),
            ),
        )
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = TextSizePreset.LARGE) {
                Box(modifier = Modifier.height(300.dp).testTag("composer-window")) {
                    ChatContent(state = holder.value, actions = ChatActions())
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Expand").assertIsDisplayed()
        val collapsed = bounds("composer-input")
        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collapse").assertExists()
        val expanded = bounds("composer-input")
        assertTrue(
            "expanded input must never shrink below the compact height in a short window " +
                "(collapsed=${collapsed.height}, expanded=${expanded.height})",
            expanded.height >= collapsed.height - 0.5f,
        )
        assertTrue("the expanded input must keep a positive height", expanded.height > 0f)
        rule.onNodeWithTag("send-button").assertIsDisplayed()
        rule.onNodeWithTag("attach-button").assertIsDisplayed()
        val window = bounds("composer-window")
        val composer = bounds("composer")
        assertTrue(
            "the expanded composer must stay inside the short window (composer=$composer, window=$window)",
            composer.top >= window.top - 0.5f && composer.bottom <= window.bottom + 0.5f,
        )
        rule.onNodeWithTag("composer-expand-toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Expand").assertExists()
        assertTrue(
            "collapse must return to the compact height",
            bounds("composer-input").height <= collapsed.height + 1f,
        )
    }
}
