package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.ThinkingOption
import dev.agentlan.mobile.support.TestCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for model-specific thinking levels, resolution, chip visibility and new-chat pairs (spec 6.3-6.6). */
class ThinkingLevelsTest {

    private val low = ThinkingOption("low", "Low")
    private val medium = ThinkingOption("medium", "Medium")
    private val high = ThinkingOption("high", "High")
    private val topLevels = listOf(low, high)

    private fun flash() = ModelOption(
        id = "flash",
        label = "DeepSeek Flash",
        supportsThinking = true,
        thinking = listOf(low, high),
        defaultThinking = "low",
    )

    private fun chat() = ModelOption(
        id = "chat",
        label = "DeepSeek Chat",
        supportsThinking = false,
        thinking = emptyList(),
    )

    private fun plus() = ModelOption(
        id = "plus",
        label = "Plus",
        supportsThinking = true,
        thinking = listOf(low, medium, high),
        defaultThinking = "medium",
    )

    private fun legacyModel() = ModelOption(id = "legacy", label = "Legacy")

    private fun legacyNoThinking() = ModelOption(id = "plain", label = "Plain", supportsThinking = false)

    private fun state(
        models: List<ModelOption> = listOf(flash(), chat(), plus()),
        thinking: List<ThinkingOption> = topLevels,
        defaultModel: String? = "flash",
        defaultThinking: String? = "low",
        session: SessionSummary? = SessionSummary(id = "s1", title = "Chat", model = "flash", thinking = "low"),
        thinkingPicker: Boolean = true,
        modelPicker: Boolean = true,
        suppressed: Boolean = false,
    ) = ChatUiState(
        sessionId = "s1",
        connectionName = "Desk Host",
        session = session,
        capabilities = TestCapabilities.full.copy(
            thinkingPicker = thinkingPicker,
            modelPicker = modelPicker,
        ),
        models = models,
        thinking = thinking,
        defaultModel = defaultModel,
        defaultThinking = defaultThinking,
        thinkingSelectionSuppressed = suppressed,
    )

    // ---- levelsFor ----------------------------------------------------------

    @Test
    fun perModelLevelsTakePrecedenceAndPreserveHostOrder() {
        assertEquals(listOf(low, high), ThinkingLevels.levelsFor(flash(), topLevels))
        assertEquals(listOf(low, medium, high), ThinkingLevels.levelsFor(plus(), topLevels))
        assertEquals(emptyList<ThinkingOption>(), ThinkingLevels.levelsFor(chat(), topLevels))
        // A present empty list means no levels even when the model claims support.
        val emptyButSupported = ModelOption(id = "x", supportsThinking = true, thinking = emptyList())
        assertEquals(emptyList<ThinkingOption>(), ThinkingLevels.levelsFor(emptyButSupported, topLevels))
        // The per-model field wins when present, even with an inconsistent legacy flag.
        val perModelFalse = ModelOption(id = "y", supportsThinking = false, thinking = listOf(high))
        assertEquals(listOf(high), ThinkingLevels.levelsFor(perModelFalse, topLevels))
        // Unknown/missing model falls back to the top-level catalog.
        assertEquals(topLevels, ThinkingLevels.levelsFor(null, topLevels))
        assertEquals(topLevels, ThinkingLevels.levelsForModel("unknown", listOf(flash()), topLevels))
        assertEquals(listOf(low, high), ThinkingLevels.levelsForModel("flash", listOf(flash()), topLevels))
        assertEquals(emptyList<ThinkingOption>(), ThinkingLevels.levelsForModel("chat", listOf(chat()), topLevels))
    }

    @Test
    fun legacyFallbackUsesTopLevelUnlessSupportsThinkingIsExplicitlyFalse() {
        // Absent field + absent flag = legacy fallback to the top-level catalog.
        assertEquals(topLevels, ThinkingLevels.levelsFor(legacyModel(), topLevels))
        // supportsThinking = true without per-model list = top-level fallback.
        val legacyTrue = ModelOption(id = "old", supportsThinking = true)
        assertEquals(topLevels, ThinkingLevels.levelsFor(legacyTrue, topLevels))
        // Explicit false with no per-model list = no levels, even with a non-empty union.
        assertEquals(emptyList<ThinkingOption>(), ThinkingLevels.levelsFor(legacyNoThinking(), topLevels))
        // Legacy host with top-level catalog empty = no levels.
        assertEquals(emptyList<ThinkingOption>(), ThinkingLevels.levelsFor(legacyModel(), emptyList()))
    }

    // ---- resolveThinking ----------------------------------------------------

    @Test
    fun resolveKeepsAValidCurrentLevelFirst() {
        val resolution = ThinkingLevels.resolve(plus(), topLevels, topDefaultThinking = "low", currentThinking = "high")
        assertEquals(listOf(low, medium, high), resolution.options)
        assertEquals("high", resolution.selectedId)
        assertEquals("High", resolution.selectedLabel)
    }

    @Test
    fun resolveFallsBackToModelDefaultThenFirstLevel() {
        // Invalid current -> model default (medium).
        var resolution = ThinkingLevels.resolve(plus(), topLevels, topDefaultThinking = "low", currentThinking = "bogus")
        assertEquals("medium", resolution.selectedId)
        assertEquals("Medium", resolution.selectedLabel)

        // Empty current -> model default (medium), not the top-level default.
        resolution = ThinkingLevels.resolve(plus(), topLevels, topDefaultThinking = "high", currentThinking = null)
        assertEquals("medium", resolution.selectedId)

        // Invalid model default, invalid current -> first level.
        val invalidDefault = plus().copy(defaultThinking = "bogus")
        resolution = ThinkingLevels.resolve(invalidDefault, topLevels, topDefaultThinking = "high", currentThinking = "bogus")
        assertEquals("low", resolution.selectedId)

        // No model default, invalid current -> first level (even when top-level default is valid).
        val noDefault = plus().copy(defaultThinking = null)
        resolution = ThinkingLevels.resolve(noDefault, topLevels, topDefaultThinking = "high", currentThinking = "bogus")
        assertEquals("low", resolution.selectedId)
    }

    @Test
    fun resolveUsesTopLevelDefaultWhenThereIsNoSessionOrModelDefault() {
        val noModelDefault = ModelOption(id = "m", thinking = listOf(low, high))
        var resolution = ThinkingLevels.resolve(noModelDefault, topLevels, topDefaultThinking = "high", currentThinking = null)
        assertEquals("high", resolution.selectedId)
        // Top-level default invalid for the model -> first.
        resolution = ThinkingLevels.resolve(noModelDefault, topLevels, topDefaultThinking = "zzz", currentThinking = "zzz")
        assertEquals("low", resolution.selectedId)
        // No session/model/top default -> first.
        resolution = ThinkingLevels.resolve(noModelDefault, topLevels, topDefaultThinking = null, currentThinking = null)
        assertEquals("low", resolution.selectedId)
    }

    @Test
    fun resolveReturnsNoSelectionWhenTheModelHasNoLevels() {
        val explicitEmpty = ThinkingLevels.resolve(chat(), topLevels, "low", "high")
        assertEquals(emptyList<ThinkingOption>(), explicitEmpty.options)
        assertNull(explicitEmpty.selectedId)
        assertNull(explicitEmpty.selectedLabel)

        val legacyNone = ThinkingLevels.resolve(legacyNoThinking(), topLevels, "low", "low")
        assertEquals(emptyList<ThinkingOption>(), legacyNone.options)
        assertNull(legacyNone.selectedId)

        val noFallback = ThinkingLevels.resolve(legacyModel(), emptyList(), "low", "low")
        assertNull(noFallback.selectedId)
    }

    @Test
    fun resolveUsesTheModelLevelLabelAndFallsBackToTheIdWhenBlank() {
        val custom = ModelOption(
            id = "custom",
            thinking = listOf(ThinkingOption("high", "Very High"), ThinkingOption("blank", "")),
            defaultThinking = "high",
        )
        assertEquals("Very High", ThinkingLevels.resolve(custom, topLevels, null, "high").selectedLabel)
        assertEquals("blank", ThinkingLevels.resolve(custom, topLevels, null, "blank").selectedLabel)
    }

    @Test
    fun unknownModelResolutionFallsBackToTopLevelCatalogAndFirstLevel() {
        val unknown = ThinkingLevels.resolveForModel(
            modelId = "zzz",
            models = listOf(flash()),
            fallbackThinking = topLevels,
            topDefaultThinking = "high",
            currentThinking = "zzz",
        )
        assertEquals(topLevels, unknown.options)
        assertEquals("low", unknown.selectedId)
        assertEquals("Low", unknown.selectedLabel)

        val noModel = ThinkingLevels.resolveForModel(
            modelId = null,
            models = emptyList(),
            fallbackThinking = topLevels,
            topDefaultThinking = "high",
            currentThinking = "high",
        )
        assertEquals(topLevels, noModel.options)
        assertEquals("high", noModel.selectedId)
    }

    // ---- resolveForCreate ---------------------------------------------------

    @Test
    fun createPairOnlyPassesAValidPairForTheChosenModel() {
        val models = listOf(flash(), chat(), plus())
        assertEquals("plus" to "high", ThinkingLevels.resolveForCreate("plus", "high", models, topLevels, "flash", "low"))
        assertEquals("plus" to "low", ThinkingLevels.resolveForCreate("plus", "low", models, topLevels, "flash", "low"))
        // Invalid level for the chosen model resolves to its default (or first).
        assertEquals("plus" to "medium", ThinkingLevels.resolveForCreate("plus", "bogus", models, topLevels, "flash", "low"))
        // A model with no levels gets no thinking passed.
        assertEquals("chat" to null, ThinkingLevels.resolveForCreate("chat", "low", models, topLevels, "flash", "low"))
        // Host chooses the model: use the host default model and its default/first.
        assertEquals("flash" to "high", ThinkingLevels.resolveForCreate(null, "high", models, topLevels, "flash", "low"))
        assertEquals("plus" to "medium", ThinkingLevels.resolveForCreate(null, null, models, topLevels, "plus", "low"))
        assertEquals("chat" to null, ThinkingLevels.resolveForCreate(null, null, models, topLevels, "chat", "low"))
        // No known model at all: let the host choose; pass no thinking pair.
        assertEquals(null to null, ThinkingLevels.resolveForCreate(null, null, models, topLevels, null, "low"))
    }

    // ---- ChatUiState chip visibility and labels ----------------------------

    @Test
    fun chipShowsOnlyForAModelWithLevelsAndUsesTheModelLevelLabel() {
        val s = state()
        assertTrue(s.showModelPicker)
        assertTrue(s.showThinkingPicker)
        assertEquals(listOf(low, high), s.thinkingOptions)
        assertEquals("low", s.currentThinkingId)
        assertEquals("Low", s.currentThinkingLabel)
        assertEquals("flash", s.currentModel?.id)

        // Invalid session thinking never appears; it resolves to the model default.
        val invalid = state(session = SessionSummary(id = "s1", model = "flash", thinking = "bogus"))
        assertEquals("low", invalid.currentThinkingId)
        assertEquals("Low", invalid.currentThinkingLabel)
        assertTrue(invalid.showThinkingPicker)

        // Label comes from the model's list, not the top-level union.
        val custom = ModelOption(
            id = "m",
            label = "M",
            supportsThinking = true,
            thinking = listOf(ThinkingOption("high", "Extra High")),
            defaultThinking = "high",
        )
        val customState = state(models = listOf(custom), session = SessionSummary(id = "s1", model = "m", thinking = "high"))
        assertEquals("Extra High", customState.currentThinkingLabel)
        assertEquals(listOf("high"), customState.thinkingOptions.map { it.id })
    }

    @Test
    fun noLevelModelHidesTheThinkingChipButKeepsTheModelChip() {
        val noLevel = state(
            session = SessionSummary(id = "s1", model = "chat", thinking = "high"), // stale host value ignored
        )
        assertEquals(emptyList<ThinkingOption>(), noLevel.thinkingOptions)
        assertNull(noLevel.currentThinkingId)
        assertEquals("Thinking", noLevel.currentThinkingLabel)
        assertFalse(noLevel.showThinkingPicker)
        assertTrue(noLevel.showModelPicker)
        assertEquals("chat", noLevel.currentModelId)

        // Selecting a no-level model from a model with levels hides the chip after the change.
        val fromFlash = state()
        assertTrue(fromFlash.showThinkingPicker)
        val afterChange = fromFlash.copy(session = SessionSummary(id = "s1", model = "chat", thinking = null))
        assertFalse(afterChange.showThinkingPicker)
        assertTrue(afterChange.showModelPicker)

        // Changing back to a model with levels shows the chip again with a resolved level.
        val back = afterChange.copy(session = SessionSummary(id = "s1", model = "plus", thinking = "medium"))
        assertTrue(back.showThinkingPicker)
        assertEquals("medium", back.currentThinkingId)
        assertEquals("Medium", back.currentThinkingLabel)
    }

    @Test
    fun singleLevelModelShowsTheChipAndTheOneOption() {
        val single = ModelOption(
            id = "single",
            label = "Single",
            supportsThinking = true,
            thinking = listOf(ThinkingOption("only", "Only")),
            defaultThinking = "only",
        )
        val s = state(models = listOf(single), session = SessionSummary(id = "s1", model = "single", thinking = "only"))
        assertTrue(s.showThinkingPicker)
        assertEquals(listOf(ThinkingOption("only", "Only")), s.thinkingOptions)
        assertEquals("only", s.currentThinkingId)
        assertEquals("Only", s.currentThinkingLabel)
    }

    @Test
    fun capabilityAndCatalogFallbacksControlChipVisibility() {
        // Capability false hides the chip regardless of levels.
        val noCapability = state(
            session = SessionSummary(id = "s1", model = "chat"),
            thinkingPicker = false,
        )
        assertFalse(noCapability.showThinkingPicker)
        val capOffWithLevels = state(thinkingPicker = false)
        assertFalse(capOffWithLevels.showThinkingPicker)

        // Legacy model without per-model levels uses the top-level catalog when the capability is true.
        val legacy = state(models = listOf(legacyModel()), session = SessionSummary(id = "s1", model = "legacy", thinking = "high"))
        assertTrue(legacy.showThinkingPicker)
        assertEquals(listOf(low, high), legacy.thinkingOptions)
        assertEquals("high", legacy.currentThinkingId)

        // Legacy explicit supportsThinking=false model has no levels.
        val plain = state(models = listOf(legacyNoThinking()), session = SessionSummary(id = "s1", model = "plain", thinking = "low"))
        assertFalse(plain.showThinkingPicker)
        assertTrue(plain.showModelPicker)

        // Empty model catalog or unknown model falls back to the top-level catalog.
        val emptyCatalog = state(models = emptyList(), session = SessionSummary(id = "s1", model = "anything", thinking = "low"))
        assertTrue(emptyCatalog.showThinkingPicker)
        assertEquals(topLevels, emptyCatalog.thinkingOptions)
        assertFalse(emptyCatalog.showModelPicker)
        val unknownModel = state(session = SessionSummary(id = "s1", model = "unknown", thinking = "high"))
        assertTrue(unknownModel.showThinkingPicker)
        assertEquals("high", unknownModel.currentThinkingId)

        // Empty top-level fallback with no per-model list hides the chip.
        val noFallback = state(models = listOf(legacyModel()), thinking = emptyList(), session = SessionSummary(id = "s1", model = "legacy"))
        assertFalse(noFallback.showThinkingPicker)

        // Model picker capability still gates the model chip independently.
        val noModelPicker = state(modelPicker = false)
        assertFalse(noModelPicker.showModelPicker)
        assertTrue(noModelPicker.showThinkingPicker)
    }

    @Test
    fun unseenModelIdsAndNovelLevelListsAreUsedFaithfullyWithoutSharing() {
        // New or unknown model ids carry their own host-advertised levels; none
        // of these ids is known to the client and none shares another model's list.
        val nova = ModelOption(
            id = "nova-9b-preview",
            label = "Nova 9B Preview",
            supportsThinking = true,
            thinking = listOf(
                ThinkingOption("eco", "Eco"),
                ThinkingOption("balanced", "Balanced"),
                ThinkingOption("turbo", "Turbo Max"),
            ),
            defaultThinking = "balanced",
        )
        val quantum = ModelOption(
            id = "quantum-1",
            label = "Quantum 1",
            supportsThinking = true,
            thinking = emptyList(),
        )
        val other = ModelOption(
            id = "other-vendor::solo-7",
            label = "Solo 7",
            supportsThinking = true,
            thinking = listOf(ThinkingOption("solo", "Solo")),
            defaultThinking = "solo",
        )
        val models = listOf(nova, quantum, other)
        val legacyTop = listOf(ThinkingOption("legacy-low", "Legacy Low"), ThinkingOption("legacy-high", "Legacy High"))

        assertEquals(
            listOf("eco", "balanced", "turbo"),
            ThinkingLevels.levelsForModel("nova-9b-preview", models, legacyTop).map { it.id },
        )
        assertEquals(
            listOf("Eco", "Balanced", "Turbo Max"),
            ThinkingLevels.levelsForModel("nova-9b-preview", models, legacyTop).map { it.label },
        )
        assertEquals(emptyList<ThinkingOption>(), ThinkingLevels.levelsForModel("quantum-1", models, legacyTop))
        assertEquals(
            listOf("solo"),
            ThinkingLevels.levelsForModel("other-vendor::solo-7", models, legacyTop).map { it.id },
        )

        // Resolution for the unseen model uses its own levels and its own default,
        // not another model's list and not the top-level legacy default.
        val resolution = ThinkingLevels.resolve(
            model = nova,
            fallbackThinking = legacyTop,
            topDefaultThinking = "legacy-high",
            currentThinking = "bogus",
        )
        assertEquals(listOf("eco", "balanced", "turbo"), resolution.options.map { it.id })
        assertEquals("balanced", resolution.selectedId)
        assertEquals("Balanced", resolution.selectedLabel)
        assertEquals("Solo", ThinkingLevels.resolve(other, legacyTop, "legacy-high", "bogus").selectedLabel)
        assertEquals(emptyList<ThinkingOption>(), ThinkingLevels.resolve(quantum, legacyTop, "legacy-high", "eco").options)

        // A model's own levels work even when the top-level legacy catalog is empty.
        val ownListOnly = state(
            models = listOf(nova),
            thinking = emptyList(),
            defaultModel = "nova-9b-preview",
            defaultThinking = null,
            session = SessionSummary(id = "s1", model = "nova-9b-preview", thinking = "balanced"),
        )
        assertTrue(ownListOnly.showThinkingPicker)
        assertEquals(listOf("eco", "balanced", "turbo"), ownListOnly.thinkingOptions.map { it.id })
        assertEquals("balanced", ownListOnly.currentThinkingId)
        assertEquals("Balanced", ownListOnly.currentThinkingLabel)
    }

    @Test
    fun hostAdvertisedDeepSeekFlashLevelsAppearExactlyAsOffLowHighMax() {
        // DSH Flash's four levels are host-advertised data, not a client special
        // case; the same path displays any ordered id/label list verbatim.
        val flash = ModelOption(
            id = "deepseek-official/deepseek-flash",
            label = "DeepSeek Flash",
            supportsThinking = true,
            thinking = listOf(
                ThinkingOption("off", "Off"),
                ThinkingOption("low", "Low"),
                ThinkingOption("high", "High"),
                ThinkingOption("max", "Max"),
            ),
            defaultThinking = "off",
        )
        val s = state(
            models = listOf(flash),
            thinking = listOf(ThinkingOption("legacy", "Legacy")),
            defaultModel = "deepseek-official/deepseek-flash",
            defaultThinking = "off",
            session = SessionSummary(id = "s1", model = "deepseek-official/deepseek-flash", thinking = "high"),
        )
        assertEquals(listOf("off", "low", "high", "max"), s.thinkingOptions.map { it.id })
        assertEquals(listOf("Off", "Low", "High", "Max"), s.thinkingOptions.map { it.label })
        assertEquals("high", s.currentThinkingId)
        assertEquals("High", s.currentThinkingLabel)
        assertTrue(s.showThinkingPicker)
    }

    @Test
    fun suppressedFallbackHidesTheChipUntilReconciled() {
        val suppressed = state(suppressed = true)
        assertFalse(suppressed.showThinkingPicker)
        assertNull(suppressed.currentThinkingId)
        assertEquals("Thinking", suppressed.currentThinkingLabel)
        assertTrue(suppressed.showModelPicker)

        val reconciled = suppressed.copy(thinkingSelectionSuppressed = false)
        assertTrue(reconciled.showThinkingPicker)
        assertEquals("low", reconciled.currentThinkingId)
        assertEquals("Low", reconciled.currentThinkingLabel)
    }
}
