package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.ThinkingOption
import dev.agentlan.mobile.ui.UiFixtures
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for model-specific thinking levels (spec 6.3-6.6): chip
 * visibility per model, current-model-only sheet options, resolved labels,
 * capability/no-level hidden cases, disabled chips during a run and stale
 * sheet handling.
 */
@RunWith(AndroidJUnit4::class)
class ThinkingUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun low(label: String = "Low") = ThinkingOption("low", label)
    private fun medium(label: String = "Medium") = ThinkingOption("medium", label)
    private fun high(label: String = "High") = ThinkingOption("high", label)

    private fun flash(lowLabel: String = "Low", highLabel: String = "High") = ModelOption(
        id = "m1",
        label = "DeepSeek Flash",
        supportsThinking = true,
        thinking = listOf(low(lowLabel), high(highLabel)),
        defaultThinking = "low",
    )

    private fun chat() = ModelOption(
        id = "m2",
        label = "DeepSeek Chat",
        supportsThinking = false,
        thinking = emptyList(),
    )

    private fun plus() = ModelOption(
        id = "m3",
        label = "DeepSeek Plus",
        supportsThinking = true,
        thinking = listOf(low(), medium(), high()),
        defaultThinking = "medium",
    )

    private fun topThinking() = listOf(low(), high())

    private fun state(
        models: List<ModelOption> = listOf(flash(), chat(), plus()),
        thinking: List<ThinkingOption> = topThinking(),
        capabilities: Capabilities = UiFixtures.full,
        sessionModel: String? = "m1",
        sessionThinking: String? = "low",
        activeRun: ActiveRun? = null,
    ): ChatUiState {
        val base = ChatFixtures.state(
            capabilities = capabilities,
            models = models,
            thinking = thinking,
            activeRun = activeRun,
        )
        return base.copy(
            session = SessionSummary(
                id = "s1",
                title = "Fix login",
                model = sessionModel,
                thinking = sessionThinking,
                createdAt = 1,
                updatedAt = 2,
            ),
        )
    }

    private fun setContent(state: ChatUiState, actions: ChatActions = ChatActions()) {
        rule.setContent { ChatContent(state = state, actions = actions) }
    }

    @Test
    fun chipLabelFollowsTheModelSpecificLevelsAndResolvesInvalidThinking() {
        val holder = mutableStateOf(state())
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.onNodeWithTag("thinking-chip").assertExists()
        rule.onNodeWithText("Thinking: Low").assertExists()
        rule.onNodeWithText("Model: DeepSeek Flash").assertExists()
        assertEquals(listOf("low", "high"), holder.value.thinkingOptions.map { it.id })

        // Invalid session thinking is never shown; it resolves to the model default/first.
        holder.value = state(sessionThinking = "bogus")
        rule.waitForIdle()
        rule.onNodeWithText("Thinking: Low").assertExists()
        rule.onNodeWithText("Thinking: bogus").assertDoesNotExist()

        // Session thinking null uses the model's defaultThinking (medium), not top-level default.
        holder.value = state(sessionModel = "m3", sessionThinking = null)
        rule.waitForIdle()
        rule.onNodeWithText("Model: DeepSeek Plus").assertExists()
        rule.onNodeWithText("Thinking: Medium").assertExists()

        // Labels come from the current model's level list.
        holder.value = state(
            models = listOf(flash(lowLabel = "Fast", highLabel = "Deep")),
            sessionModel = "m1",
            sessionThinking = "high",
        )
        rule.waitForIdle()
        rule.onNodeWithText("Thinking: Deep").assertExists()
        rule.onNodeWithText("Thinking: High").assertDoesNotExist()
    }

    @Test
    fun noLevelModelHidesTheThinkingChipAndChangingModelsHidesAndShowsIt() {
        val holder = mutableStateOf(state())
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.onNodeWithTag("thinking-chip").assertExists()

        // Flash -> Chat (thinking: []) hides the chip, even with stale session thinking.
        holder.value = state(sessionModel = "m2", sessionThinking = "high")
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()
        rule.onNodeWithTag("model-chip").assertExists()
        rule.onNodeWithText("Model: DeepSeek Chat").assertExists()
        rule.onNodeWithText("Thinking: High").assertDoesNotExist()

        // Chat with clean thinking hides it as well.
        holder.value = state(sessionModel = "m2", sessionThinking = null)
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()
        rule.onNodeWithTag("model-chip").assertExists()

        // Back to a model with levels shows the resolved chip again.
        holder.value = state(sessionModel = "m3", sessionThinking = "medium")
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertExists()
        rule.onNodeWithText("Thinking: Medium").assertExists()
    }

    @Test
    fun legacyFallbackExplicitFalseEmptyCatalogAndCapabilityControlVisibility() {
        val holder = mutableStateOf(state())
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.onNodeWithTag("thinking-chip").assertExists()

        // Legacy host: supportsThinking absent + no per-model field -> top-level catalog.
        holder.value = state(
            models = listOf(ModelOption(id = "m1", label = "Legacy")),
            thinking = topThinking(),
            sessionModel = "m1",
            sessionThinking = "low",
        )
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertExists()
        rule.onNodeWithText("Thinking: Low").assertExists()

        // Explicit supportsThinking=false -> no levels, chip hidden even with top-level union.
        holder.value = state(
            models = listOf(ModelOption(id = "m1", label = "Plain", supportsThinking = false)),
            thinking = topThinking(),
            sessionModel = "m1",
            sessionThinking = "low",
        )
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()

        // Empty model catalog: fall back to the top-level catalog for thinking, hide model chip.
        holder.value = state(models = emptyList(), thinking = topThinking(), sessionModel = "m1", sessionThinking = "low")
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertExists()
        rule.onNodeWithText("Thinking: Low").assertExists()
        rule.onNodeWithTag("model-chip").assertDoesNotExist()

        // Empty fallback catalog hides the thinking chip.
        holder.value = state(models = emptyList(), thinking = emptyList(), sessionModel = "m1", sessionThinking = "low")
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()

        // Capability false hides the chip even for a model with levels.
        holder.value = state(
            capabilities = UiFixtures.full.copy(thinkingPicker = false),
            sessionModel = "m1",
            sessionThinking = "low",
        )
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()
        rule.onNodeWithTag("model-chip").assertExists()
    }

    @Test
    fun modelAndThinkingChipsAreDisabledWhileARunIsActive() {
        var modelClicks = 0
        var thinkingClicks = 0
        setContent(
            state(activeRun = ActiveRun("r1", 1)),
            ChatActions(
                onModelClick = { modelClicks += 1 },
                onThinkingClick = { thinkingClicks += 1 },
            ),
        )
        rule.onNodeWithTag("model-chip").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("thinking-chip").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("model-chip").performClick()
        rule.onNodeWithTag("thinking-chip").performClick()
        assertEquals(0, modelClicks)
        assertEquals(0, thinkingClicks)
    }

    @Test
    fun selectingAThinkingOptionUpdatesTheLabelAndClosesTheSheet() {
        val holder = mutableStateOf(state())
        val sheetOpen = mutableStateOf(true)
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ChatContent(
                        state = holder.value,
                        actions = ChatActions(onThinkingClick = { sheetOpen.value = true }),
                    )
                    if (sheetOpen.value) {
                        ThinkingPickerSheet(
                            state = holder.value,
                            enabled = true,
                            onSelect = { id ->
                                holder.value.session?.let { session ->
                                    holder.value = holder.value.copy(session = session.copy(thinking = id))
                                }
                                sheetOpen.value = false
                            },
                            onDismiss = { sheetOpen.value = false },
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Thinking").assertExists()
        rule.onNodeWithText("Thinking: Low").assertExists()
        rule.onNodeWithTag("picker-option-low").assertExists()
        rule.onNodeWithTag("picker-option-high").assertExists()
        rule.onNodeWithTag("picker-option-medium").assertDoesNotExist()

        rule.onNodeWithTag("picker-option-high").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Thinking: High").assertExists()
        rule.onNodeWithTag("picker-option-high").assertDoesNotExist()
    }

    @Test
    fun thinkingSheetListsOnlyCurrentModelLevelsAndRerendersOrClosesWhenTheModelChanges() {
        val holder = mutableStateOf(state())
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ThinkingPickerSheet(
                    state = holder.value,
                    enabled = true,
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Thinking").assertExists()
        rule.onNodeWithTag("picker-option-low").assertExists()
        rule.onNodeWithTag("picker-option-high").assertExists()

        // Model changes to Plus: the sheet now offers only Plus's levels, in order.
        holder.value = state(sessionModel = "m3", sessionThinking = "medium")
        rule.waitForIdle()
        rule.onNodeWithTag("picker-option-low").assertExists()
        rule.onNodeWithTag("picker-option-medium").assertExists()
        rule.onNodeWithTag("picker-option-high").assertExists()

        // Options come from the model, not the top-level union: Plus still includes
        // "low" even when the top-level catalog here only lists medium/high.
        holder.value = state(
            models = listOf(plus()),
            thinking = listOf(medium(), high()),
            sessionModel = "m3",
            sessionThinking = "medium",
        )
        rule.waitForIdle()
        rule.onNodeWithTag("picker-option-low").assertExists()
        rule.onNodeWithTag("picker-option-medium").assertExists()
        rule.onNodeWithTag("picker-option-high").assertExists()

        // Model changes to a no-level model: the sheet renders nothing.
        holder.value = state(sessionModel = "m2", sessionThinking = null)
        rule.waitForIdle()
        rule.onNodeWithTag("picker-option-medium").assertDoesNotExist()
        rule.onNodeWithText("Thinking").assertDoesNotExist()
    }

    @Test
    fun sheetSelectedRowMatchesTheResolvedThinkingId() {
        val holder = mutableStateOf(state(sessionModel = "m3", sessionThinking = "bogus"))
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ThinkingPickerSheet(
                    state = holder.value,
                    enabled = true,
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        // Invalid session thinking resolves to Plus's default medium; sheet shows all Plus levels.
        assertEquals("medium", holder.value.currentThinkingId)
        rule.onNodeWithTag("picker-option-low").assertExists()
        rule.onNodeWithTag("picker-option-medium").assertExists()
        rule.onNodeWithTag("picker-option-high").assertExists()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()
    }

    @Test
    fun unseenModelLevelsRenderFaithfullyAndCatalogRefreshReplacesThem() {
        fun nova(levels: List<ThinkingOption>, default: String?) = ModelOption(
            id = "nova-9b-preview",
            label = "Nova 9B Preview",
            supportsThinking = true,
            thinking = levels,
            defaultThinking = default,
        )
        val eco = ThinkingOption("eco", "Eco")
        val balanced = ThinkingOption("balanced", "Balanced")
        val turbo = ThinkingOption("turbo", "Turbo Max")
        val quantum = ModelOption(
            id = "quantum-1",
            label = "Quantum 1",
            supportsThinking = true,
            thinking = emptyList(),
        )
        val holder = mutableStateOf(
            state(
                models = listOf(nova(listOf(eco, balanced, turbo), "balanced"), quantum),
                thinking = listOf(ThinkingOption("legacy", "Legacy")),
                sessionModel = "nova-9b-preview",
                sessionThinking = "balanced",
            ),
        )
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ChatContent(state = holder.value, actions = ChatActions())
                    ThinkingPickerSheet(
                        state = holder.value,
                        enabled = true,
                        onSelect = {},
                        onDismiss = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Model: Nova 9B Preview").assertExists()
        rule.onNodeWithText("Thinking: Balanced").assertExists()
        rule.onNodeWithTag("picker-option-eco").assertExists()
        rule.onNodeWithTag("picker-option-balanced").assertExists()
        rule.onNodeWithTag("picker-option-turbo").assertExists()
        // The top-level legacy list and other models' levels are never used.
        rule.onNodeWithTag("picker-option-legacy").assertDoesNotExist()

        // A catalog refresh replaces the model's level list; a stale selection
        // resolves within the new list (its default), without another model's data.
        holder.value = state(
            models = listOf(nova(listOf(eco, turbo), "eco"), quantum),
            thinking = listOf(eco, turbo),
            sessionModel = "nova-9b-preview",
            sessionThinking = "balanced",
        )
        rule.waitForIdle()
        rule.onNodeWithText("Thinking: Eco").assertExists()
        rule.onNodeWithText("Thinking: Balanced").assertDoesNotExist()
        rule.onNodeWithTag("picker-option-eco").assertExists()
        rule.onNodeWithTag("picker-option-turbo").assertExists()
        rule.onNodeWithTag("picker-option-balanced").assertDoesNotExist()

        // The host-confirmed session update adopts the refreshed selection.
        holder.value = holder.value.copy(
            session = holder.value.session?.copy(thinking = "turbo"),
        )
        rule.waitForIdle()
        rule.onNodeWithText("Thinking: Turbo Max").assertExists()

        // Switching to a model with no levels hides the chip and the sheet.
        holder.value = holder.value.copy(
            session = holder.value.session?.copy(model = "quantum-1", thinking = null),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("thinking-chip").assertDoesNotExist()
        rule.onNodeWithTag("picker-option-eco").assertDoesNotExist()
        rule.onNodeWithText("Thinking").assertDoesNotExist()
    }
}
