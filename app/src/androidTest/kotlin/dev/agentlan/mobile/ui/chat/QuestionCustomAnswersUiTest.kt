package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionAnswer
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.QuestionAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the DSH-web custom typed answer / multi-select /
 * Skip behavior in ask-questions sheets:
 * - "Type your answer" row with capability gating;
 * - single-select custom is exclusive with options and trims;
 * - multi-select toggles options, keeps custom alongside selected ids, and
 *   custom alone sends selected: [];
 * - Skip sends {selected: []} only when allowEmpty; blank/whitespace input
 *   disables Submit;
 * - batch questions apply the same rules, skip is explicit per question and
 *   selected-only answers stay in the legacy shape when capability is off.
 */
@RunWith(AndroidJUnit4::class)
class QuestionCustomAnswersUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val options = listOf(InteractionOption("a", "Option A"), InteractionOption("b", "Option B"))

    private fun setContent(
        interaction: Interaction,
        questionCustomAnswers: Boolean = true,
        error: String? = null,
        onAnswer: (InteractionAnswer) -> Unit = {},
        onDismissError: () -> Unit = {},
    ) {
        rule.setContent {
            ApprovalSheetContent(
                interaction = interaction,
                pendingCount = 1,
                submitting = false,
                error = error,
                online = true,
                onAnswer = onAnswer,
                onDismissError = onDismissError,
                questionCustomAnswers = questionCustomAnswers,
            )
        }
    }

    private fun clickTag(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun singleSelectShowsCustomRowClearsOptionOnTypingAndTrimsCustom() {
        var answer: InteractionAnswer? = null
        val interaction = ChatFixtures.interaction(
            id = "c1",
            kind = "choice",
            title = "Choose",
            prompt = "Pick a branch",
            options = options,
            allowCustom = true,
            allowEmpty = true,
        )
        setContent(interaction, onAnswer = { answer = it })

        rule.onNodeWithText("Type your answer").assertExists()
        rule.onNodeWithTag("approval-custom").assertExists()
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()

        // Selecting an option is a selection now, not an immediate answer.
        clickTag("approval-option-a")
        assertNull("option selection waits for Submit", answer)
        clickTag("approval-submit")
        assertEquals(InteractionAnswer(optionId = "a"), answer)

        // Typing a custom answer drops the selected option (DSH web exclusive row).
        answer = null
        rule.onNodeWithTag("approval-custom").performScrollTo().performTextReplacement("  typed answer  ")
        rule.waitForIdle()
        clickTag("approval-submit")
        assertEquals(InteractionAnswer(custom = "typed answer"), answer)

        // Selecting another option clears the custom text again.
        answer = null
        rule.onNodeWithTag("approval-custom").performScrollTo()
        rule.onNodeWithTag("approval-option-b").performScrollTo().performClick()
        rule.waitForIdle()
        clickTag("approval-submit")
        assertEquals(InteractionAnswer(optionId = "b"), answer)
    }

    @Test
    fun blankOrWhitespaceCustomDisablesSubmitAndSkipSendsEmptySelected() {
        var answer: InteractionAnswer? = null
        val interaction = ChatFixtures.interaction(
            id = "c2",
            kind = "choice",
            title = "Choose",
            options = options,
            allowCustom = true,
            allowEmpty = true,
        )
        setContent(interaction, onAnswer = { answer = it })

        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()
        rule.onNodeWithTag("approval-custom").performScrollTo().performTextReplacement("   \n  ")
        rule.waitForIdle()
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()
        assertNull(answer)

        clickTag("approval-skip")
        assertEquals(InteractionAnswer(selected = emptyList()), answer)
    }

    @Test
    fun choiceWithoutAllowEmptyHasNoSkipAndRejectsBlankSubmit() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(
                id = "c3",
                kind = "choice",
                options = options,
                allowCustom = true,
                allowEmpty = false,
            ),
            onAnswer = { answer = it },
        )
        rule.onNodeWithTag("approval-skip").assertDoesNotExist()
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()
        rule.onNodeWithTag("approval-custom").performScrollTo().performTextReplacement("  own  ")
        rule.waitForIdle()
        clickTag("approval-submit")
        assertEquals(InteractionAnswer(custom = "own"), answer)
    }

    @Test
    fun multiSelectCombinesSelectedOptionsWithCustomAndSkipsWithoutCustom() {
        var answer: InteractionAnswer? = null
        val interaction = ChatFixtures.interaction(
            id = "m1",
            kind = "choice",
            title = "Pick many",
            options = options,
            allowCustom = true,
            multiSelect = true,
            allowEmpty = true,
        )
        setContent(interaction, onAnswer = { answer = it })
        rule.onNodeWithTag("approval-custom-checkbox").assertExists()
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()

        clickTag("approval-option-a")
        clickTag("approval-option-b")
        rule.onNodeWithTag("approval-custom").performScrollTo().performTextReplacement("  extra note  ")
        rule.waitForIdle()
        clickTag("approval-submit")
        assertEquals(InteractionAnswer(selected = listOf("a", "b"), custom = "extra note"), answer)

        // Toggling both options off with custom present sends custom alone as
        // selected: [] + custom (multi-select keeps custom while editing).
        answer = null
        clickTag("approval-option-a")
        clickTag("approval-option-b")
        clickTag("approval-submit")
        assertEquals(InteractionAnswer(selected = emptyList(), custom = "extra note"), answer)

        // Skip sends {selected: []} only, dropping selected ids and custom.
        answer = null
        clickTag("approval-option-a")
        clickTag("approval-skip")
        assertEquals(InteractionAnswer(selected = emptyList()), answer)
    }

    @Test
    fun capabilityOffHidesCustomRowAndMultiSelectAndUsesLegacyImmediateChoice() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(
                id = "legacy",
                kind = "choice",
                options = options,
                allowCustom = true,
                multiSelect = true,
                allowEmpty = false,
            ),
            questionCustomAnswers = false,
            onAnswer = { answer = it },
        )
        rule.onNodeWithTag("approval-custom").assertDoesNotExist()
        rule.onNodeWithText("Type your answer").assertDoesNotExist()
        rule.onNodeWithTag("approval-submit").assertDoesNotExist()
        rule.onNodeWithTag("approval-skip").assertDoesNotExist()
        clickTag("approval-option-a")
        assertEquals("legacy plain choice answers immediately", InteractionAnswer(optionId = "a"), answer)
    }

    @Test
    fun batchQuestionsSupportCustomMultiChoiceOptionsSkipAndText() {
        var answer: InteractionAnswer? = null
        val questions = listOf(
            InteractionQuestion(
                id = "q1",
                prompt = "Single with custom",
                kind = "choice",
                options = options,
                allowCustom = true,
                allowEmpty = true,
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
        )
        setContent(
            ChatFixtures.interaction(
                id = "batch1",
                kind = "questions",
                title = "Questions",
                questions = questions,
            ),
            onAnswer = { answer = it },
        )
        rule.onNodeWithTag("question-q1-custom").assertExists()
        rule.onNodeWithTag("question-q2-custom").assertExists()
        rule.onNodeWithTag("question-q1-option-a").assertExists()
        rule.onNodeWithTag("question-q2-option-a").assertExists()
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()

        // Custom single-select + multi-select options/custom + optional text.
        rule.onNodeWithTag("question-q1-custom").performScrollTo().performTextReplacement("  typed one  ")
        clickTag("question-q2-option-a")
        clickTag("question-q2-option-b")
        rule.onNodeWithTag("question-q2-custom").performScrollTo().performTextReplacement("  extra  ")
        rule.onNodeWithTag("question-q3").performScrollTo().performTextReplacement("note")
        rule.waitForIdle()
        clickTag("approval-submit")
        val first = answer?.answers
        assertEquals(
            listOf(
                QuestionAnswer(questionId = "q1", custom = "typed one"),
                QuestionAnswer(questionId = "q2", custom = "extra", selected = listOf("a", "b")),
                QuestionAnswer(questionId = "q3", text = "note"),
            ),
            first,
        )

        // Selecting an option on the single-select question clears its custom text.
        answer = null
        clickTag("question-q1-option-a")
        clickTag("approval-submit")
        assertEquals(
            QuestionAnswer(questionId = "q1", optionId = "a"),
            answer!!.answers!!.first { it.questionId == "q1" },
        )

        // Explicit Skip is required for blank allowEmpty choices and sends selected: [].
        answer = null
        clickTag("question-q1-skip")
        rule.onNodeWithTag("question-q1-skipped").assertExists()
        clickTag("approval-submit")
        val skipped = answer!!.answers!!
        assertEquals(QuestionAnswer(questionId = "q1", selected = emptyList()), skipped.first { it.questionId == "q1" })
        assertEquals(
            QuestionAnswer(questionId = "q2", custom = "extra", selected = listOf("a", "b")),
            skipped.first { it.questionId == "q2" },
        )
    }

    @Test
    fun batchCustomAndMultiAreGatedOffAndUseLegacyRadioOptions() {
        var answer: InteractionAnswer? = null
        val questions = listOf(
            InteractionQuestion(
                id = "q1",
                prompt = "Pick",
                kind = "choice",
                options = options,
                allowCustom = true,
                multiSelect = true,
            ),
        )
        setContent(
            ChatFixtures.interaction(id = "batch2", kind = "questions", questions = questions),
            questionCustomAnswers = false,
            onAnswer = { answer = it },
        )
        rule.onNodeWithTag("question-q1-custom").assertDoesNotExist()
        rule.onNodeWithTag("question-q1-custom-checkbox").assertDoesNotExist()
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()
        clickTag("question-q1-option-a")
        clickTag("approval-submit")
        assertEquals(
            listOf(QuestionAnswer(questionId = "q1", optionId = "a")),
            answer?.answers,
        )
    }

    @Test
    fun hostErrorForCustomAnswerIsShownInlineAndDismissible() {
        var dismissals = 0
        setContent(
            ChatFixtures.interaction(
                id = "err1",
                kind = "choice",
                options = options,
                allowCustom = true,
            ),
            error = "That custom answer is not allowed for this question.",
            onAnswer = {},
            onDismissError = { dismissals++ },
        )
        rule.onNodeWithTag("approval-error").assertExists()
        rule.onNodeWithText("That custom answer is not allowed for this question.").assertExists()
        rule.onNodeWithTag("approval-custom").assertExists()
        rule.onNodeWithText("Dismiss").performClick()
        assertEquals(1, dismissals)
    }
}
