package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.InteractionAnswer
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.QuestionAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the approval/question bottom-sheet content: every
 * interaction kind, capability/connection gating of controls, queue indicator,
 * inline errors, expiry text and the exact answer payloads sent to the host.
 */
@RunWith(AndroidJUnit4::class)
class ApprovalSheetContentTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setContent(
        interaction: dev.agentlan.mobile.proto.Interaction,
        pendingCount: Int = 1,
        submitting: Boolean = false,
        error: String? = null,
        online: Boolean = true,
        onAnswer: (InteractionAnswer) -> Unit = {},
        onDismissError: () -> Unit = {},
        onCopyCode: (String) -> Unit = {},
    ) {
        rule.setContent {
            ApprovalSheetContent(
                interaction = interaction,
                pendingCount = pendingCount,
                submitting = submitting,
                error = error,
                online = online,
                onAnswer = onAnswer,
                onDismissError = onDismissError,
                onCopyCode = onCopyCode,
            )
        }
    }

    @Test
    fun confirmShowsHostLabelsAndAnswersWithTheOptionId() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(
                title = "Run command",
                prompt = "Allow bash?",
                options = listOf(InteractionOption("allow", "Allow"), InteractionOption("deny", "Deny")),
            ),
            onAnswer = { answer = it },
        )
        rule.onNodeWithText("Run command").assertExists()
        rule.onNodeWithText("Allow bash?").assertExists()
        rule.onNodeWithText("Allow").assertExists()
        rule.onNodeWithText("Deny").assertExists()
        rule.onNodeWithTag("approval-option-allow").assertIsEnabled().performClick()
        assertEquals(InteractionAnswer(optionId = "allow"), answer)
    }

    @Test
    fun confirmWithoutOptionsFallsBackToYesNo() {
        var answer: InteractionAnswer? = null
        setContent(ChatFixtures.interaction(options = null), onAnswer = { answer = it })
        rule.onNodeWithText("Yes").assertExists()
        rule.onNodeWithText("No").assertExists()
        rule.onNodeWithTag("approval-option-no").performClick()
        assertEquals(InteractionAnswer(optionId = "no"), answer)
    }

    @Test
    fun choiceUsesTheDefaultTitleAndAnswersTheChosenOption() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(
                id = "i2",
                kind = "choice",
                title = null,
                prompt = "Pick a branch",
                options = listOf(InteractionOption("main", "main"), InteractionOption("dev", "dev")),
            ),
            onAnswer = { answer = it },
        )
        rule.onNodeWithText("Choose an option").assertExists()
        rule.onNodeWithText("Pick a branch").assertExists()
        rule.onNodeWithTag("approval-option-dev").performClick()
        assertEquals(InteractionAnswer(optionId = "dev"), answer)
    }

    @Test
    fun textAnswerRequiresNonBlankUnlessEmptyIsAllowed() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(id = "i3", kind = "text", title = "Your name", prompt = "Who are you?", allowEmpty = false),
            onAnswer = { answer = it },
        )
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()
        rule.onNodeWithTag("approval-text").performTextInput("Ada")
        rule.waitForIdle()
        rule.onNodeWithTag("approval-submit").assertIsEnabled().performClick()
        assertEquals(InteractionAnswer(text = "Ada"), answer)
    }

    @Test
    fun textAnswerUsesDefaultAndAllowsEmptyWhenConfigured() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(
                id = "i4",
                kind = "text",
                defaultValue = "start",
                allowEmpty = true,
            ),
            onAnswer = { answer = it },
        )
        rule.onNodeWithTag("approval-text").assertTextContains("start")
        rule.onNodeWithTag("approval-submit").assertIsEnabled()
        rule.onNodeWithTag("approval-text").performTextReplacement("")
        rule.waitForIdle()
        rule.onNodeWithTag("approval-submit").assertIsEnabled().performClick()
        assertEquals(InteractionAnswer(text = ""), answer)
    }

    @Test
    fun editorSendsTheEditedMultilineContent() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(id = "i5", kind = "editor", title = "Edit file", defaultValue = "line1\nline2"),
            onAnswer = { answer = it },
        )
        // The editor is prefilled with the multiline default value.
        rule.onNodeWithTag("approval-editor").assertTextContains("line1\nline2")
        rule.onNodeWithTag("approval-editor").performTextReplacement("edited\ncontent")
        rule.waitForIdle()
        rule.onNodeWithTag("approval-submit").performClick()
        assertEquals(InteractionAnswer(text = "edited\ncontent"), answer)
    }

    @Test
    fun questionBatchRequiresAnswersBuildsNestedPayloadAndShowsTheQueue() {
        var answer: InteractionAnswer? = null
        val interaction = ChatFixtures.interaction(
            id = "i6",
            kind = "questions",
            title = "Questions",
            questions = listOf(
                InteractionQuestion(
                    id = "q1",
                    prompt = "Pick one",
                    kind = "choice",
                    options = listOf(InteractionOption("a", "Option A"), InteractionOption("b", "Option B")),
                ),
                InteractionQuestion(id = "q2", prompt = "Notes", kind = "text", required = false, allowEmpty = true),
                InteractionQuestion(id = "q3", prompt = "Content", kind = "editor", defaultValue = "start"),
            ),
        )
        setContent(interaction, pendingCount = 2, onAnswer = { answer = it })
        rule.onNodeWithText("1 more waiting").assertExists()
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()

        rule.onNodeWithTag("question-q1-option-b").performClick()
        rule.onNodeWithTag("question-q2").performTextInput("extra notes")
        rule.waitForIdle()
        // Typing opens the soft keyboard; the Submit button can sit below the fold on a phone,
        // so scroll it above the IME before injecting the tap.
        rule.onNodeWithTag("approval-submit").performScrollTo().assertIsEnabled().performClick()
        rule.waitForIdle()
        val answers = answer?.answers
        assertNotNull(answers)
        assertEquals(3, answers!!.size)
        assertEquals(
            QuestionAnswer(questionId = "q1", optionId = "b"),
            answers.first { it.questionId == "q1" },
        )
        assertEquals(QuestionAnswer(questionId = "q2", text = "extra notes"), answers.first { it.questionId == "q2" })
        assertEquals(QuestionAnswer(questionId = "q3", text = "start"), answers.first { it.questionId == "q3" })
    }

    @Test
    fun optionalQuestionMayBeLeftBlank() {
        var answer: InteractionAnswer? = null
        val interaction = ChatFixtures.interaction(
            id = "i7",
            kind = "questions",
            questions = listOf(
                InteractionQuestion(id = "q1", prompt = "Confirm", kind = "confirm"),
                InteractionQuestion(id = "q2", prompt = "Notes", kind = "text", required = false),
            ),
        )
        setContent(interaction, onAnswer = { answer = it })
        rule.onNodeWithTag("approval-submit").assertIsNotEnabled()
        rule.onNodeWithTag("question-q1-option-yes").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("approval-submit").assertIsEnabled().performClick()
        rule.waitForIdle()
        val answers = answer?.answers
        assertEquals(listOf(QuestionAnswer(questionId = "q1", optionId = "yes")), answers)
    }

    @Test
    fun submittingShowsSendingAndDisablesDecisionControls() {
        setContent(
            ChatFixtures.interaction(options = listOf(InteractionOption("allow", "Allow"))),
            submitting = true,
        )
        rule.onNodeWithText("Sending…").assertExists()
        rule.onNodeWithTag("approval-option-allow").assertIsNotEnabled()
    }

    @Test
    fun errorIsShownInlineAndCanBeDismissed() {
        var dismissals = 0
        setContent(
            ChatFixtures.interaction(options = listOf(InteractionOption("allow", "Allow"))),
            error = "Choose one of the options.",
            onDismissError = { dismissals += 1 },
        )
        rule.onNodeWithTag("approval-error").assertExists()
        rule.onNodeWithText("Choose one of the options.").assertExists()
        rule.onNodeWithText("Dismiss").performClick()
        assertEquals(1, dismissals)
    }

    @Test
    fun offlineDisablesAnsweringAndExplainsIt() {
        setContent(
            ChatFixtures.interaction(options = listOf(InteractionOption("allow", "Allow"))),
            online = false,
        )
        rule.onNodeWithText("Reconnect to answer this request.").assertExists()
        rule.onNodeWithTag("approval-option-allow").assertIsNotEnabled()
    }

    @Test
    fun expiryShowsACountdownAndTimedOutWhenPast() {
        val future = System.currentTimeMillis() + 60_000
        val holder = mutableStateOf(ChatFixtures.interaction(id = "i8", expiresAt = future))
        rule.setContent {
            ApprovalSheetContent(
                interaction = holder.value,
                pendingCount = 1,
                submitting = false,
                error = null,
                online = true,
                onAnswer = {},
            )
        }
        rule.onNode(hasText("Expires in ", substring = true)).assertExists()

        holder.value = ChatFixtures.interaction(id = "i9", expiresAt = System.currentTimeMillis() - 1_000)
        rule.waitForIdle()
        rule.onNodeWithText("Timed out").assertExists()
        rule.onNodeWithTag("approval-option-yes").assertExists()
    }

    @Test
    fun expiredTimedQuestionRemainsAnswerableAndIsNeverApproval() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(
                id = "i_timed",
                kind = "choice",
                title = "Choose a branch",
                prompt = "Which branch should I use?",
                options = listOf(InteractionOption("main", "Main"), InteractionOption("dev", "Dev")),
                expiresAt = System.currentTimeMillis() - 1_000,
            ),
            onAnswer = { answer = it },
        )
        rule.onNodeWithText("Timed out").assertExists()
        rule.onNodeWithTag("approval-option-main").assertIsEnabled().performClick()
        assertEquals(InteractionAnswer(optionId = "main"), answer)
    }

    @Test
    fun fixedApprovalIntentChoiceHasNoCustomRowOrSkipAndAnswersAnOption() {
        var answer: InteractionAnswer? = null
        setContent(
            ChatFixtures.interaction(
                id = "i_approval",
                kind = "choice",
                title = "Computer use approval",
                prompt = "Allow the assistant to control the mouse and keyboard?",
                options = listOf(
                    InteractionOption("approve", "Allow once"),
                    InteractionOption("reject", "Deny"),
                    InteractionOption("remember_approve", "Always allow"),
                ),
                allowCustom = false,
                allowEmpty = null,
            ),
            onAnswer = { answer = it },
        )
        rule.onNodeWithText("Allow once").assertExists()
        rule.onNodeWithText("Deny").assertExists()
        rule.onNodeWithTag("approval-custom").assertDoesNotExist()
        rule.onNodeWithTag("approval-skip").assertDoesNotExist()
        rule.onNodeWithText("Skip").assertDoesNotExist()
        rule.onNodeWithTag("approval-option-approve").assertIsEnabled().performClick()
        assertEquals(InteractionAnswer(optionId = "approve"), answer)
    }

    @Test
    fun moreWaitingOnlyAppearsForQueuedRequests() {
        val holder = mutableStateOf(ChatFixtures.interaction(id = "i10"))
        val pending = mutableStateOf(3)
        rule.setContent {
            ApprovalSheetContent(
                interaction = holder.value,
                pendingCount = pending.value,
                submitting = false,
                error = null,
                online = true,
                onAnswer = {},
            )
        }
        rule.onNodeWithText("2 more waiting").assertExists()
        pending.value = 1
        rule.waitForIdle()
        rule.onNodeWithText("2 more waiting").assertDoesNotExist()
    }

    @Test
    fun markdownDetailFormatRendersThePlanReviewAsMarkdown() {
        val plan = "# Ship the plan\n\n1. Build\n2. Test\n\n```kotlin\nfun main() {}\n```"
        var copied: String? = null
        val interaction = ChatFixtures.interaction(
            id = "plan_review",
            kind = "questions",
            title = "Plan review",
            prompt = "Approve this plan and leave plan mode?",
            detail = plan,
            detailFormat = "markdown",
            questions = listOf(
                InteractionQuestion(
                    id = "plan-review",
                    prompt = "Approve this plan and leave plan mode?",
                    kind = "choice",
                    options = listOf(
                        InteractionOption("Approve", "Approve"),
                        InteractionOption("Keep planning", "Keep planning"),
                    ),
                ),
            ),
        )
        setContent(interaction, onCopyCode = { copied = it })

        rule.onNodeWithTag("approval-detail-markdown").assertExists()
        // Markdown headings, list items and code render as Markdown, not as raw text.
        rule.onNodeWithText("Ship the plan").assertExists()
        rule.onNodeWithText("Build").assertExists()
        rule.onNodeWithText("Test").assertExists()
        rule.onNodeWithText("fun main() {}").assertExists()
        rule.onNodeWithTag("code-copy").performClick()
        assertEquals("fun main() {}", copied)
        // The raw "# " marker and ``` fences are not shown as literal text.
        rule.onAllNodesWithText("# Ship the plan").assertCountEquals(0)
        rule.onAllNodesWithText("```kotlin", substring = true).assertCountEquals(0)
        // The review choices still follow the plan in the same sheet.
        rule.onNodeWithTag("question-plan-review-option-Approve").assertExists()
        rule.onNodeWithTag("question-plan-review-option-Keep planning").assertExists()
    }

    @Test
    fun plainOrUnknownDetailFormatKeepsTheExistingPlainTextRendering() {
        val detail = "# Not rendered as a heading"
        val holder = mutableStateOf(ChatFixtures.interaction(id = "plain", kind = "text", prompt = "Question", detail = detail))
        rule.setContent {
            ApprovalSheetContent(
                interaction = holder.value,
                pendingCount = 1,
                submitting = false,
                error = null,
                online = true,
                onAnswer = {},
            )
        }
        rule.onNodeWithTag("approval-detail-markdown").assertDoesNotExist()
        rule.onNodeWithText(detail).assertExists()
        rule.onNodeWithText("Not rendered as a heading").assertDoesNotExist()

        // An unknown format is treated like an absent one: plain small text.
        holder.value = ChatFixtures.interaction(
            id = "future",
            kind = "text",
            prompt = "Question",
            detail = detail,
            detailFormat = "future-format",
        )
        rule.waitForIdle()
        rule.onNodeWithTag("approval-detail-markdown").assertDoesNotExist()
        rule.onNodeWithText(detail).assertExists()
    }

    @Test
    fun unknownInteractionKindExplainsItCannotBeShown() {
        setContent(ChatFixtures.interaction(id = "i11", kind = "future-kind", title = "Future request"))
        rule.onNodeWithText("Future request").assertExists()
        rule.onNodeWithText("This request cannot be shown in this app.").assertExists()
    }
}
