package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.proto.AutocompleteCandidate
import dev.agentlan.mobile.ui.UiFixtures
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Composer `/` autocomplete UI checks (docs/host-protocol.md 8.10/9.13):
 * host-ordered candidate rows (unknown kinds rendered generically), tap and
 * keyboard selection/insertion preserving the draft after the caret, explicit
 * loading-independent no-match/unavailable states, scrolling for large
 * catalogs, escape dismissal and no request/menu on hosts without the
 * `autocomplete` capability.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AutocompleteUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val skill = AutocompleteCandidate(
        kind = "skill",
        name = "code-review",
        description = "Review the changes since a fixed point.",
        insertText = "/code-review ",
    )
    private val command = AutocompleteCandidate(
        kind = "command",
        name = "deploy",
        insertText = "/deploy ",
    )
    private val unknownKind = AutocompleteCandidate(
        kind = "futureKind",
        name = "future-item",
        description = "Generic candidate",
        insertText = "/future-item ",
    )

    private fun setComposerContent(
        initialText: String = "",
        autocomplete: Boolean = true,
        onRequest: suspend (String) -> AutocompleteFetchResult = { AutocompleteFetchResult() },
    ): Pair<MutableState<ChatUiState>, CopyOnWriteArrayList<String>> {
        val holder = mutableStateOf(
            ChatFixtures.state(
                capabilities = UiFixtures.full.copy(autocomplete = autocomplete),
                composer = ComposerState(text = initialText),
            ),
        )
        val requests = CopyOnWriteArrayList<String>()
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(
                    state = holder.value,
                    actions = ChatActions(
                        onComposerTextChange = { text ->
                            holder.value = holder.value.copy(
                                composer = holder.value.composer.copy(text = text),
                            )
                        },
                        onAutocompleteRequest = { query ->
                            requests += query
                            onRequest(query)
                        },
                    ),
                )
            }
        }
        rule.waitForIdle()
        return holder to requests
    }

    @Test
    fun typingSlashShowsCandidatesInHostOrderAndTappingInsertsWithCaretAfterIt() {
        val candidates = listOf(skill, command, unknownKind)
        val (holder, requests) = setComposerContent { AutocompleteFetchResult(candidates = candidates) }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/co")
        rule.waitForIdle()

        assertEquals(listOf("co"), requests.toList())
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()
        rule.onNodeWithTag("autocomplete-candidate-0").assertTextContains("code-review", substring = true)
        rule.onNodeWithTag("autocomplete-candidate-0").assertTextContains("Review the changes", substring = true)
        rule.onNodeWithTag("autocomplete-candidate-1").assertTextContains("deploy", substring = true)
        // Unknown candidate kinds are shown generically, never dropped.
        rule.onNodeWithTag("autocomplete-candidate-2").assertTextContains("future-item", substring = true)
        rule.onNodeWithTag("autocomplete-candidate-2").assertTextContains("Generic candidate", substring = true)
        rule.onNodeWithTag("autocomplete-candidate-3").assertDoesNotExist()

        rule.onNodeWithTag("autocomplete-candidate-0").performClick()
        rule.waitForIdle()
        assertEquals("/code-review ", holder.value.composer.text)
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
        // The caret is placed after insertText, so typing continues after its space.
        input.assertIsFocused()
        input.performTextInput("args")
        rule.waitForIdle()
        assertEquals("/code-review args", holder.value.composer.text)
    }

    @Test
    fun hostCommandLabelIsShownAsTheRowTitleAndTappingInsertsItsCommand() {
        val planCommand = AutocompleteCandidate(
            kind = "command",
            name = "plan",
            label = "Plan",
            description = "Enter or leave plan mode",
            insertText = "/plan ",
        )
        val (holder, _) = setComposerContent { AutocompleteFetchResult(candidates = listOf(planCommand, skill)) }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/pl")
        rule.waitForIdle()

        // The host-provided label is the visible row title, with the description below.
        rule.onNodeWithTag("autocomplete-candidate-0").assertTextContains("Plan", substring = true)
        rule.onNodeWithTag("autocomplete-candidate-0").assertTextContains("Enter or leave plan mode", substring = true)
        rule.onNodeWithTag("autocomplete-candidate-1").assertTextContains("code-review", substring = true)

        // Picking inserts the complete command line and puts the caret after it.
        rule.onNodeWithTag("autocomplete-candidate-0").performClick()
        rule.waitForIdle()
        assertEquals("/plan ", holder.value.composer.text)
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
        input.performTextInput("the rollout")
        rule.waitForIdle()
        assertEquals("/plan the rollout", holder.value.composer.text)
    }

    @Test
    fun emptyCatalogAndNoMatchShowExplicitStatuses() {
        val (_, requests) = setComposerContent { AutocompleteFetchResult(candidates = emptyList()) }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/")
        rule.waitForIdle()
        assertEquals(listOf(""), requests.toList())
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()
        rule.onNodeWithTag("autocomplete-status").assertTextEquals("No skills or commands available")
        rule.onNodeWithTag("autocomplete-list").assertDoesNotExist()
        rule.onNodeWithTag("autocomplete-candidate-0").assertDoesNotExist()

        input.performTextInput("zzz")
        rule.waitForIdle()
        assertEquals(listOf("", "zzz"), requests.toList())
        rule.onNodeWithTag("autocomplete-status").assertTextEquals("No matching skills or commands")
    }

    @Test
    fun requestFailureShowsUnavailableStatusAndLeavesDraftUsable() {
        val (holder, _) = setComposerContent { AutocompleteFetchResult(error = "not-supported") }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/co")
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-status").assertTextEquals("Autocomplete unavailable")
        rule.onNodeWithTag("autocomplete-candidate-0").assertDoesNotExist()
        assertEquals("/co", holder.value.composer.text)
        input.assertIsFocused()
    }

    @Test
    fun hostsWithoutAutocompleteCapabilityNeverRequestOrShowTheMenu() {
        val (holder, requests) = setComposerContent(autocomplete = false) {
            AutocompleteFetchResult(candidates = listOf(skill))
        }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/co")
        rule.waitForIdle()
        assertEquals("/co", holder.value.composer.text)
        assertTrue("hosts without autocomplete must never be called", requests.isEmpty())
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
        rule.onNodeWithTag("autocomplete-status").assertDoesNotExist()
        rule.onNodeWithTag("composer-input").assertIsFocused()
    }

    @Test
    fun whitespaceNewlineAndCaretOutsideTheFirstTokenCloseTheMenu() {
        val (holder, requests) = setComposerContent {
            AutocompleteFetchResult(candidates = listOf(skill))
        }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/co")
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()

        input.performTextInput(" rest")
        rule.waitForIdle()
        assertEquals("/co rest", holder.value.composer.text)
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
        assertEquals(listOf("co"), requests.toList())

        // Moving the caret back into the first token reopens the menu with the
        // query between `/` and the caret.
        input.performTextInputSelection(TextRange(3))
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()
        assertTrue(requests.count { it == "co" } >= 2)

        // Moving the caret into the argument text closes it again.
        input.performTextInputSelection(TextRange(5))
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()

        input.performTextInputSelection(TextRange(3))
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()
        input.performTextInput("\n")
        rule.waitForIdle()
        assertEquals("/co\n rest", holder.value.composer.text)
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
        input.assertIsFocused()
    }

    @Test
    fun arrowKeysMoveTheSelectionAndEnterOrTabInsertsTheHighlightedCandidate() {
        val candidates = listOf(skill, command, unknownKind)
        val (holder, _) = setComposerContent { AutocompleteFetchResult(candidates = candidates) }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/co")
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-candidate-0").assertIsSelected()
        rule.onNodeWithTag("autocomplete-candidate-1").assertIsNotSelected()

        input.performKeyInput { pressKey(Key.DirectionDown) }
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-candidate-0").assertIsNotSelected()
        rule.onNodeWithTag("autocomplete-candidate-1").assertIsSelected()

        input.performKeyInput { pressKey(Key.DirectionUp) }
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-candidate-0").assertIsSelected()

        input.performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionDown)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-candidate-2").assertIsSelected()
        input.performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals("/future-item ", holder.value.composer.text)
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()

        // Tab accepts the first highlighted candidate after a fresh trigger.
        input.performTextReplacement("/de")
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-candidate-0").assertIsSelected()
        input.performKeyInput { pressKey(Key.Tab) }
        rule.waitForIdle()
        assertEquals("/code-review ", holder.value.composer.text)
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
    }

    @Test
    fun escapeDismissesTheMenuUntilTheQueryChanges() {
        val candidates = listOf(skill, command)
        val (holder, requests) = setComposerContent { AutocompleteFetchResult(candidates = candidates) }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/co")
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()

        input.performKeyInput { pressKey(Key.Escape) }
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
        assertEquals("/co", holder.value.composer.text)

        // Escape only hides the menu; changing the query opens it again.
        input.performTextInput("d")
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()
        assertEquals("/cod", holder.value.composer.text)
        assertTrue(requests.contains("cod"))
    }

    @Test
    fun selectingACandidateAtACaretInsideTheTokenPreservesTextAfterIt() {
        val (holder, requests) = setComposerContent(initialText = "/co rest") {
            AutocompleteFetchResult(candidates = listOf(skill))
        }
        val input = rule.onNodeWithTag("composer-input")
        input.performClick()
        rule.waitForIdle()
        requests.clear()
        input.performTextInputSelection(TextRange(3))
        rule.waitForIdle()
        assertEquals(listOf("co"), requests.toList())
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()
        rule.onNodeWithTag("autocomplete-candidate-0").assertIsSelected()

        rule.onNodeWithTag("autocomplete-candidate-0").performClick()
        rule.waitForIdle()
        assertEquals("/code-review  rest", holder.value.composer.text)
        // The caret sits immediately after insertText, before the preserved rest.
        input.performTextInput("X")
        rule.waitForIdle()
        assertEquals("/code-review X rest", holder.value.composer.text)
    }

    @Test
    fun loadingShowsSearchStatusUntilCandidatesArrive() {
        val gate = CompletableDeferred<AutocompleteFetchResult>()
        val (_, requests) = setComposerContent { gate.await() }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/co")
        rule.waitForIdle()
        assertEquals(listOf("co"), requests.toList())
        rule.onNodeWithTag("autocomplete-status").assertTextEquals("Searching skills and commands…")
        rule.onNodeWithTag("autocomplete-candidate-0").assertDoesNotExist()

        gate.complete(AutocompleteFetchResult(candidates = listOf(skill)))
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-candidate-0").assertTextContains("code-review", substring = true)
        rule.onNodeWithTag("autocomplete-status").assertDoesNotExist()
    }

    @Test
    fun enterWithoutAnOpenMenuKeepsNormalMultilineTextBehaviorAndDoesNotSend() {
        var sends = 0
        val holder = mutableStateOf(
            ChatFixtures.state(
                capabilities = UiFixtures.full,
                composer = ComposerState(text = "hello"),
            ),
        )
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(
                    state = holder.value,
                    actions = ChatActions(
                        onComposerTextChange = { text ->
                            holder.value = holder.value.copy(
                                composer = holder.value.composer.copy(text = text),
                            )
                        },
                        onSend = { sends += 1 },
                    ),
                )
            }
        }
        rule.waitForIdle()
        val input = rule.onNodeWithTag("composer-input")
        input.performClick().assertIsFocused()
        rule.onNodeWithTag("autocomplete-menu").assertDoesNotExist()
        input.performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals("hello\n", holder.value.composer.text)
        assertEquals("Enter without an open candidate menu must not send", 0, sends)
    }

    @Test
    fun longCandidateListScrollsInsideABoundedMenu() {
        val many = (1..20).map { index ->
            AutocompleteCandidate(
                kind = "command",
                name = "cmd-$index",
                description = "Command $index",
                insertText = "/cmd-$index ",
            )
        }
        setComposerContent { AutocompleteFetchResult(candidates = many) }
        val input = rule.onNodeWithTag("composer-input")
        input.performTextInput("/cmd")
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-menu").assertIsDisplayed()
        rule.onNodeWithTag("autocomplete-candidate-0").assertIsDisplayed()
        // The bounded list composes only its visible slice; the rest is reachable by scrolling.
        rule.onNodeWithTag("autocomplete-candidate-19").assertDoesNotExist()
        rule.onNodeWithTag("autocomplete-list")
            .performScrollToNode(hasTestTag("autocomplete-candidate-19"))
        rule.waitForIdle()
        rule.onNodeWithTag("autocomplete-candidate-19").assertIsDisplayed()
    }
}
