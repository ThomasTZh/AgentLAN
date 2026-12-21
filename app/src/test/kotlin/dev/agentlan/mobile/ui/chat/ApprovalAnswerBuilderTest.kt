package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionAnswer
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.QuestionAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure DSH-web answer-shape tests for custom typed answers and multi-select:
 * - single-select custom trims and is exclusive with an option (custom wins);
 * - multi-select sends selected ids plus optional custom, custom alone sends
 *   `selected: []` + custom, Skip sends `{selected: []}` only when allowEmpty;
 * - single-select Skip sends `{selected: []}`;
 * - batch questions apply the same rules per choice question, preserve the
 *   explicit skip for allowEmpty, omit optional blank answers, keep confirm
 *   option-only and text/editor `text` answers;
 * - capability gates hide rich fields in the builder as they do in the UI.
 */
class ApprovalAnswerBuilderTest {

    private val options = listOf(
        InteractionOption("a", "Option A"),
        InteractionOption("b", "Option B"),
    )

    private fun choice(
        id: String = "i1",
        allowCustom: Boolean? = true,
        multiSelect: Boolean? = null,
        allowEmpty: Boolean? = null,
        required: Boolean = true,
    ) = Interaction(
        id = id,
        kind = "choice",
        prompt = "Pick",
        options = options,
        allowCustom = allowCustom,
        multiSelect = multiSelect,
        allowEmpty = allowEmpty,
    )

    @Test
    fun singleSelectCustomIsTrimmedAndWinsOverSelectedOption() {
        val interaction = choice()
        assertEquals(
            InteractionAnswer(custom = "typed answer"),
            buildChoiceAnswer(interaction, selectedOptionIds = listOf("a"), custom = "  typed answer  "),
        )
        assertEquals(
            InteractionAnswer(custom = "only custom"),
            buildChoiceAnswer(interaction, selectedOptionIds = emptyList(), custom = "only custom"),
        )
        assertEquals(
            InteractionAnswer(optionId = "a"),
            buildChoiceAnswer(interaction, selectedOptionIds = listOf("a"), custom = "   "),
        )
        assertEquals(
            InteractionAnswer(optionId = "b"),
            buildChoiceAnswer(interaction, selectedOptionIds = listOf("b"), custom = ""),
        )
        assertNull("blank custom with no option is not an answer", buildChoiceAnswer(interaction, emptyList(), "  \n "))
        assertNull(buildChoiceAnswer(interaction, emptyList(), ""))
    }

    @Test
    fun singleSelectSkipRequiresAllowEmptyAndNeverSendsCustom() {
        val allowEmpty = choice(allowEmpty = true)
        assertEquals(
            InteractionAnswer(selected = emptyList()),
            buildChoiceAnswer(allowEmpty, emptyList(), "", skipped = true),
        )
        assertEquals(
            InteractionAnswer(selected = emptyList()),
            buildChoiceAnswer(allowEmpty, listOf("a"), "typed", skipped = true),
        )
        assertNull("skip is rejected when allowEmpty is false", buildChoiceAnswer(choice(), emptyList(), "", skipped = true))
        assertNull("blank without explicit skip is not submitted", buildChoiceAnswer(allowEmpty, emptyList(), ""))
    }

    @Test
    fun multiSelectCombinesSelectedIdsAndCustomAndSupportsSkip() {
        val multi = choice(multiSelect = true, allowEmpty = true)
        assertEquals(
            InteractionAnswer(selected = listOf("a", "b"), custom = "extra note"),
            buildChoiceAnswer(multi, listOf("a", "b"), "  extra note "),
        )
        assertEquals(
            InteractionAnswer(selected = emptyList(), custom = "only custom"),
            buildChoiceAnswer(multi, emptyList(), "only custom"),
        )
        assertEquals(
            InteractionAnswer(selected = listOf("a", "b")),
            buildChoiceAnswer(multi, listOf("a", "b"), "  "),
        )
        assertEquals(
            "duplicate ids are collapsed",
            InteractionAnswer(selected = listOf("a")),
            buildChoiceAnswer(multi, listOf("a", "a"), ""),
        )
        assertNull(buildChoiceAnswer(multi, emptyList(), "   "))
        assertEquals(
            InteractionAnswer(selected = emptyList()),
            buildChoiceAnswer(multi, listOf("a", "b"), "typed", skipped = true),
        )
    }

    @Test
    fun capabilityGatesDisableCustomAndMultiSelectSemantics() {
        val richSingle = choice()
        assertNull(
            "custom is ignored when the capability is off",
            buildChoiceAnswer(richSingle, emptyList(), "typed", customEnabled = false),
        )
        assertEquals(
            InteractionAnswer(optionId = "a"),
            buildChoiceAnswer(richSingle, listOf("a"), "typed", customEnabled = false),
        )
        assertNull(
            "custom ignored and no option selected is unanswered",
            buildChoiceAnswer(choice(allowCustom = false), emptyList(), "typed"),
        )

        val multi = choice(multiSelect = true)
        assertEquals(
            "multiSelect ignored when capability is off: legacy single option wins",
            InteractionAnswer(optionId = "a"),
            buildChoiceAnswer(multi, listOf("a", "b"), "", multiSelectEnabled = false),
        )
        assertEquals(
            "single-select custom still wins when only multi is gated off",
            InteractionAnswer(custom = "own"),
            buildChoiceAnswer(multi, listOf("a"), "  own ", multiSelectEnabled = false),
        )
    }

    @Test
    fun confirmStaysOptionOnlyAndIgnoresCustomOrSkipFields() {
        val confirm = Interaction(
            id = "c1",
            kind = "confirm",
            options = listOf(InteractionOption("yes", "Yes"), InteractionOption("no", "No")),
            allowCustom = true,
            multiSelect = true,
            allowEmpty = true,
        )
        assertEquals(
            InteractionAnswer(optionId = "yes"),
            buildChoiceAnswer(confirm, listOf("yes"), "ignored custom", skipped = true),
        )
        assertNull(buildChoiceAnswer(confirm, emptyList(), "ignored custom"))
        assertEquals(InteractionAnswer(optionId = "no"), buildChoiceAnswer(confirm, listOf("no"), ""))
    }

    @Test
    fun batchChoiceQuestionsApplyCustomMultiSelectAndSkipRules() {
        val questions = listOf(
            InteractionQuestion(
                id = "q1",
                prompt = "Single with custom",
                kind = "choice",
                options = options,
                allowCustom = true,
            ),
            InteractionQuestion(
                id = "q2",
                prompt = "Multi with custom",
                kind = "choice",
                options = options,
                allowCustom = true,
                multiSelect = true,
                allowEmpty = true,
            ),
            InteractionQuestion(id = "q3", prompt = "Notes", kind = "text", required = false),
            InteractionQuestion(
                id = "q4",
                prompt = "Confirm",
                kind = "confirm",
                options = listOf(InteractionOption("yes", "Yes"), InteractionOption("no", "No")),
            ),
        )
        val answers = buildQuestionAnswers(
            questions = questions,
            selections = mapOf("q1" to "a", "q4" to "yes"),
            texts = mapOf("q3" to "free note"),
            customAnswers = mapOf("q1" to "  custom one  ", "q2" to " extra "),
            multiSelections = mapOf("q2" to listOf("a", "b")),
        )
        assertEquals(
            listOf(
                QuestionAnswer(questionId = "q1", custom = "custom one"),
                QuestionAnswer(questionId = "q2", custom = "extra", selected = listOf("a", "b")),
                QuestionAnswer(questionId = "q4", optionId = "yes"),
                QuestionAnswer(questionId = "q3", text = "free note"),
            ).sortedBy { it.questionId },
            answers!!.sortedBy { it.questionId },
        )
    }

    @Test
    fun batchMultiCustomAloneSendsEmptySelectedAndExplicitSkipPreserved() {
        val questions = listOf(
            InteractionQuestion(
                id = "q1",
                prompt = "Pick",
                kind = "choice",
                options = options,
                allowCustom = true,
                multiSelect = true,
                allowEmpty = true,
            ),
            InteractionQuestion(
                id = "q2",
                prompt = "Optional pick",
                kind = "choice",
                options = options,
                allowEmpty = true,
                required = false,
            ),
        )
        val customOnly = buildQuestionAnswers(
            questions = listOf(questions[0]),
            selections = emptyMap(),
            texts = emptyMap(),
            customAnswers = mapOf("q1" to "  own answer "),
        )
        assertEquals(
            listOf(QuestionAnswer(questionId = "q1", custom = "own answer", selected = emptyList())),
            customOnly,
        )

        val skipped = buildQuestionAnswers(
            questions = questions,
            selections = mapOf("q2" to "a"),
            texts = emptyMap(),
            customAnswers = mapOf("q1" to "ignored"),
            multiSelections = mapOf("q1" to listOf("a")),
            skippedQuestions = setOf("q1", "q2"),
        )
        assertEquals(
            listOf(
                QuestionAnswer(questionId = "q1", selected = emptyList()),
                QuestionAnswer(questionId = "q2", selected = emptyList()),
            ),
            skipped,
        )

        // Required unanswered choice questions make the batch incomplete;
        // optional unanswered ones are omitted, not sent as skips.
        val incomplete = listOf(
            InteractionQuestion(id = "q1", prompt = "Pick", kind = "choice", options = options, allowEmpty = true),
            InteractionQuestion(id = "q2", prompt = "Optional", kind = "choice", options = options, required = false),
        )
        assertNull(buildQuestionAnswers(incomplete, emptyMap(), emptyMap()))
        val onlyOptional = buildQuestionAnswers(
            listOf(InteractionQuestion(id = "q2", prompt = "Optional", kind = "choice", options = options, required = false)),
            emptyMap(),
            emptyMap(),
        )
        assertEquals(emptyList<QuestionAnswer>(), onlyOptional)

        val skippedOptional = buildQuestionAnswers(
            listOf(InteractionQuestion(id = "q2", prompt = "Optional", kind = "choice", options = options, required = false, allowEmpty = true)),
            selections = emptyMap(),
            texts = emptyMap(),
            skippedQuestions = setOf("q2"),
        )
        assertEquals(listOf(QuestionAnswer(questionId = "q2", selected = emptyList())), skippedOptional)
    }

    @Test
    fun batchCapabilityGatesAndLegacyFallbackKeepWorking() {
        val rich = InteractionQuestion(
            id = "q1",
            prompt = "Pick",
            kind = "choice",
            options = options,
            allowCustom = true,
            multiSelect = true,
        )
        assertNull(
            buildQuestionAnswers(
                questions = listOf(rich),
                selections = emptyMap(),
                texts = emptyMap(),
                customAnswers = mapOf("q1" to "own"),
                customAnswersAllowed = false,
                multiSelectAllowed = false,
            ),
        )
        assertEquals(
            listOf(QuestionAnswer(questionId = "q1", optionId = "a")),
            buildQuestionAnswers(
                questions = listOf(rich),
                selections = mapOf("q1" to "a"),
                texts = emptyMap(),
                customAnswers = mapOf("q1" to "ignored when capability is off"),
                customAnswersAllowed = false,
                multiSelectAllowed = false,
            ),
        )
        assertEquals(
            listOf(QuestionAnswer(questionId = "q1", selected = listOf("a", "b"))),
            buildQuestionAnswers(
                questions = listOf(rich),
                selections = emptyMap(),
                texts = emptyMap(),
                customAnswers = mapOf("q1" to "ignored when capability is off"),
                multiSelections = mapOf("q1" to listOf("a", "b")),
                customAnswersAllowed = false,
                multiSelectAllowed = true,
            ),
        )
        // Legacy multi field with only the old option map behaves as a one-item selection.
        assertEquals(
            listOf(QuestionAnswer(questionId = "q1", selected = listOf("a"))),
            buildQuestionAnswers(
                questions = listOf(rich),
                selections = mapOf("q1" to "a"),
                texts = emptyMap(),
            ),
        )
        // Selected ids plus custom are both preserved when the host is rich.
        assertEquals(
            listOf(QuestionAnswer(questionId = "q1", custom = "own", selected = listOf("a"))),
            buildQuestionAnswers(
                questions = listOf(rich),
                selections = mapOf("q1" to "a"),
                texts = emptyMap(),
                customAnswers = mapOf("q1" to " own "),
            ),
        )
    }

    @Test
    fun legacyChoiceAndTextBuilderBehaviorIsUnchanged() {
        val questions = listOf(
            InteractionQuestion(id = "q1", prompt = "Pick", kind = "choice", options = options),
            InteractionQuestion(id = "q2", prompt = "Notes", kind = "text", required = false, allowEmpty = true),
            InteractionQuestion(id = "q3", prompt = "Content", kind = "editor", defaultValue = "start"),
        )
        assertNull(buildQuestionAnswers(questions, emptyMap(), emptyMap()))
        assertNull(buildQuestionAnswers(questions, mapOf("q1" to "a"), mapOf("q3" to "  ")))
        val answers = buildQuestionAnswers(
            questions,
            selections = mapOf("q1" to "a"),
            texts = mapOf("q2" to "extra notes", "q3" to "start"),
        )
        assertEquals(
            listOf(
                QuestionAnswer(questionId = "q1", optionId = "a"),
                QuestionAnswer(questionId = "q2", text = "extra notes"),
                QuestionAnswer(questionId = "q3", text = "start"),
            ).sortedBy { it.questionId },
            answers!!.sortedBy { it.questionId },
        )
    }
}
