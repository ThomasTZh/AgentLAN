package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.ThinkingOption

/** The thinking levels and resolved selection for one current model (spec 6.3). */
data class ThinkingResolution(
    val options: List<ThinkingOption>,
    val selectedId: String?,
    val selectedLabel: String?,
)

/**
 * Pure model-specific thinking resolution from the host-thinking contract
 * (docs/v1.1-interaction-spec.md section 6, docs/host-protocol.md section 7).
 *
 * Levels for a model:
 * 1. its per-model `thinking` list when the field is present (possibly empty);
 * 2. no levels when legacy `supportsThinking` is explicitly false;
 * 3. the top-level `hello.thinking` catalog otherwise (legacy fallback), also
 *    used when the model catalog is empty or the current model is unknown.
 *
 * Selection always resolves to a level in that list: keep the current id when
 * valid, else the model's valid `defaultThinking`, else the first level. With
 * no levels the selection is null and the Thinking chip is hidden.
 */
object ThinkingLevels {

    fun levelsFor(model: ModelOption?, fallbackThinking: List<ThinkingOption>): List<ThinkingOption> {
        if (model == null) return fallbackThinking
        model.thinking?.let { return it }
        if (model.supportsThinking == false) return emptyList()
        return fallbackThinking
    }

    fun resolve(
        model: ModelOption?,
        fallbackThinking: List<ThinkingOption>,
        topDefaultThinking: String?,
        currentThinking: String?,
    ): ThinkingResolution {
        val levels = levelsFor(model, fallbackThinking)
        if (levels.isEmpty()) return ThinkingResolution(emptyList(), null, null)

        val current = currentThinking?.takeIf { it.isNotBlank() }
            ?: model?.defaultThinking?.takeIf { it.isNotBlank() }
            ?: topDefaultThinking?.takeIf { it.isNotBlank() }
        val selectedId = when {
            current != null && levels.any { it.id == current } -> current
            else -> {
                val modelDefault = model?.defaultThinking?.takeIf { it.isNotBlank() }
                if (modelDefault != null && levels.any { it.id == modelDefault }) {
                    modelDefault
                } else {
                    levels.first().id
                }
            }
        }
        val label = levels.firstOrNull { it.id == selectedId }?.label?.takeIf { it.isNotBlank() } ?: selectedId
        return ThinkingResolution(options = levels, selectedId = selectedId, selectedLabel = label)
    }

    fun resolveForModel(
        modelId: String?,
        models: List<ModelOption>,
        fallbackThinking: List<ThinkingOption>,
        topDefaultThinking: String?,
        currentThinking: String?,
    ): ThinkingResolution = resolve(
        model = models.firstOrNull { it.id == modelId },
        fallbackThinking = fallbackThinking,
        topDefaultThinking = topDefaultThinking,
        currentThinking = currentThinking,
    )

    /** Levels for [modelId], with the same unknown/missing-model fallback as [resolveForModel]. */
    fun levelsForModel(
        modelId: String?,
        models: List<ModelOption>,
        fallbackThinking: List<ThinkingOption>,
    ): List<ThinkingOption> = levelsFor(models.firstOrNull { it.id == modelId }, fallbackThinking)

    /**
     * Pair validation for new-chat creation when a model is chosen at creation:
     * only a valid model/thinking pair is returned; a thinking id that is not
     * valid for the chosen model is resolved through [resolve].
     */
    fun resolveForCreate(
        requestedModelId: String?,
        requestedThinking: String?,
        models: List<ModelOption>,
        fallbackThinking: List<ThinkingOption>,
        hostDefaultModel: String?,
        hostDefaultThinking: String?,
    ): Pair<String?, String?> {
        val modelId = requestedModelId?.takeIf { it.isNotBlank() }
            ?: hostDefaultModel?.takeIf { it.isNotBlank() }
            ?: return null to null
        val resolution = resolveForModel(
            modelId = modelId,
            models = models,
            fallbackThinking = fallbackThinking,
            topDefaultThinking = hostDefaultThinking,
            currentThinking = requestedThinking,
        )
        return modelId to resolution.selectedId
    }
}
