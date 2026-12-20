package dev.agentlan.mobile.ui

import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.ui.chat.ChatActions
import dev.agentlan.mobile.ui.chat.ChatContent
import dev.agentlan.mobile.ui.chat.ChatFixtures
import dev.agentlan.mobile.ui.chat.ComposerState
import dev.agentlan.mobile.ui.chat.EditTarget
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import dev.agentlan.mobile.ui.chats.ChatListActions
import dev.agentlan.mobile.ui.chats.ChatListContent
import dev.agentlan.mobile.ui.chats.ChatListState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression tests for the "keyboard must not reopen on app resume" rule.
 *
 * The keyboard is opened from focus, so focus is the observable that matters
 * here: a focused text field is what makes Android restore the IME when the
 * window returns to the foreground. The device check verifies the IME itself;
 * these tests verify that returning never leaves a text field focused, that
 * drafts and the edit state survive, and that tapping the composer still
 * focuses it (and therefore opens the keyboard).
 */
@RunWith(AndroidJUnit4::class)
class KeyboardResumeUiTest {

    @get:Rule
    val rule = createComposeRule()

    /** Lifecycle driven by the test: RESUMED is the app, CREATED is another app in front. */
    private class TestLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry

        fun moveTo(state: Lifecycle.State) {
            registry.currentState = state
        }
    }

    private fun TestLifecycleOwner.resume() = rule.runOnUiThread {
        moveTo(Lifecycle.State.RESUMED)
    }

    private fun TestLifecycleOwner.background() = rule.runOnUiThread {
        moveTo(Lifecycle.State.CREATED)
    }

    @Test
    fun composerKeepsItsDraftAndEditStateAndStaysUnfocusedAfterReturning() {
        val owner = TestLifecycleOwner()
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = listOf(ChatFixtures.user()),
                composer = ComposerState(
                    text = "draft in progress",
                    editing = EditTarget("u1", "Hello there"),
                    draftLoaded = true,
                ),
            ),
        )
        val actions = ChatActions(
            onComposerTextChange = { text ->
                holder.value = holder.value.copy(composer = holder.value.composer.copy(text = text))
            },
        )
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                KeepKeyboardClosedOnResume()
                ChatContent(state = holder.value, actions = actions)
            }
        }
        owner.resume()
        rule.waitForIdle()

        // Tapping the composer is the explicit request for text entry.
        rule.onNodeWithTag("composer-input").performClick().assertIsFocused()
        rule.onNodeWithTag("composer-input").performTextReplacement("draft in progress more")
        rule.waitForIdle()
        assertEquals("draft in progress more", holder.value.composer.text)

        // Switching to another app pauses and stops the activity.
        owner.background()
        rule.waitForIdle()
        rule.onNodeWithTag("composer-input").assertIsNotFocused()
        rule.onNodeWithTag("composer-input").assertTextContains("draft in progress more")
        rule.onNodeWithTag("edit-banner").assertExists()
        assertEquals(EditTarget("u1", "Hello there"), holder.value.composer.editing)

        // Returning to AgentLAN must not restore focus or reopen the keyboard.
        owner.resume()
        rule.waitForIdle()
        rule.onNodeWithTag("composer-input").assertIsNotFocused()
        rule.onNodeWithTag("composer-input").assertTextContains("draft in progress more")
        rule.onNodeWithTag("edit-banner").assertExists()

        // Tapping the composer again still opens text entry.
        rule.onNodeWithTag("composer-input").performClick().assertIsFocused()
        rule.onNodeWithTag("composer-input").performTextReplacement("final draft")
        rule.waitForIdle()
        assertEquals("final draft", holder.value.composer.text)
    }

    @Test
    fun chatListSearchKeepsItsQueryAndStaysUnfocusedAfterReturning() {
        val owner = TestLifecycleOwner()
        val holder = mutableStateOf(
            ChatListState(
                capabilities = UiFixtures.full,
                connection = ChatConnectionUi.Online,
            ),
        )
        val actions = ChatListActions(
            onSearchQueryChange = { query ->
                holder.value = holder.value.copy(query = query)
            },
        )
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                KeepKeyboardClosedOnResume()
                ChatListContent(
                    state = holder.value,
                    connectionName = "Desk Host",
                    connectionSummary = "DSH · 192.168.1.20:3083",
                    actions = actions,
                )
            }
        }
        owner.resume()
        rule.waitForIdle()

        rule.onNodeWithTag("search-field").performClick().assertIsFocused()
        rule.onNodeWithTag("search-field").performTextReplacement("bug")
        rule.waitForIdle()
        assertEquals("bug", holder.value.query)

        owner.background()
        rule.waitForIdle()
        rule.onNodeWithTag("search-field").assertIsNotFocused()
        rule.onNodeWithTag("search-field").assertTextContains("bug")
        assertEquals("bug", holder.value.query)

        owner.resume()
        rule.waitForIdle()
        rule.onNodeWithTag("search-field").assertIsNotFocused()
        rule.onNodeWithTag("search-field").assertTextContains("bug")

        rule.onNodeWithTag("search-field").performClick().assertIsFocused()
    }

    @Test
    fun focusRestoredBeforeTheFirstResumeIsReleased() {
        val owner = TestLifecycleOwner()
        val field = FocusRequester()
        val text = mutableStateOf("restored draft")
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                KeepKeyboardClosedOnResume()
                TextField(
                    value = text.value,
                    onValueChange = { text.value = it },
                    modifier = Modifier
                        .focusRequester(field)
                        .testTag("field"),
                )
            }
        }
        rule.waitForIdle()

        // A recreated screen can restore focus before ON_RESUME arrives.
        rule.runOnUiThread { field.requestFocus() }
        rule.waitForIdle()
        rule.onNodeWithTag("field").assertIsFocused()

        owner.resume()
        rule.waitForIdle()
        rule.onNodeWithTag("field").assertIsNotFocused()
        rule.onNodeWithTag("field").assertTextContains("restored draft")

        // The user's tap after returning still focuses the field.
        rule.onNodeWithTag("field").performClick().assertIsFocused()
    }
}
