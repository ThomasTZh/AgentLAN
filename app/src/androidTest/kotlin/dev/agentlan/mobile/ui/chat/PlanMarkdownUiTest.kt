package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI checks for whole-plan Markdown rendering: a complete `exit_plan_mode`
 * plan renders as Markdown at its transcript position (never raw arguments,
 * tool output or tool name), stays out of Work details, while partial or
 * malformed plan payloads keep the existing tool row.
 */
@RunWith(AndroidJUnit4::class)
class PlanMarkdownUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val plan = "# Ship the feature\n\n1. Build\n2. Test\n\n```kotlin\nfun main() {}\n```"

    private fun planItem(
        id: String = "plan_1",
        planValue: String? = plan,
        input: JsonElement? = null,
        output: String = "Plan approved — plan mode exited.",
        itemStatus: String = "streaming",
        toolStatus: String = "running",
    ): TranscriptItem = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = output,
        createdAt = 30,
        status = itemStatus,
        tool = ToolState(
            callId = "call_plan",
            name = PlanMarkdown.PLAN_TOOL_NAME,
            input = input ?: planValue?.let { value -> buildJsonObject { put("plan", value) } },
            output = output,
            status = toolStatus,
        ),
    )

    private fun setContent(items: List<TranscriptItem>, workDetailsMode: WorkDetailsMode = WorkDetailsMode.DETAILED, actions: ChatActions = ChatActions()) {
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(
                    state = ChatFixtures.state(items = items, workDetailsMode = workDetailsMode),
                    actions = actions,
                )
            }
        }
        rule.waitForIdle()
    }

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    @Test
    fun wholePlanRendersMarkdownInsteadOfRawToolOutput() {
        var copiedCode: String? = null
        val actions = ChatActions(onCopyCode = { copiedCode = it })
        setContent(
            items = listOf(
                ChatFixtures.user(),
                planItem(),
                ChatFixtures.assistant(text = "Plan approved, starting now."),
            ),
            actions = actions,
        )
        scrollTo("plan-plan_1")
        rule.onNodeWithTag("plan-plan_1").assertIsDisplayed()
        rule.onNodeWithTag("plan-markdown-plan_1").assertExists()

        // The plan Markdown renders as prose, list items and a code block.
        rule.onNodeWithText("Ship the feature").assertExists()
        rule.onNodeWithText("Build").assertExists()
        rule.onNodeWithText("Test").assertExists()
        rule.onNodeWithText("fun main() {}").assertExists()
        rule.onNodeWithTag("code-copy").performClick()
        assertEquals("fun main() {}", copiedCode)

        // Raw JSON arguments, the tool output and the tool name never render.
        rule.onAllNodesWithText("exit_plan_mode").assertCountEquals(0)
        rule.onAllNodesWithText("call_plan").assertCountEquals(0)
        rule.onAllNodesWithText("Plan approved — plan mode exited.").assertCountEquals(0)
        rule.onAllNodesWithText("# Ship the feature").assertCountEquals(0)
        rule.onAllNodesWithText("\"plan\"", substring = true).assertCountEquals(0)
        // A whole plan is not folded into Work details: no group exists for it.
        rule.onNodeWithTag("work-details-group-plan_1").assertDoesNotExist()
        rule.onNodeWithTag("tool-toggle-plan_1").assertDoesNotExist()
    }

    @Test
    fun partialOrHeadinglessPlanKeepsTheExistingWorkDetailsToolRow() {
        val partial = planItem(
            id = "plan_partial",
            planValue = null,
            input = buildJsonObject { put("plan", "1. Build\n2. Test (no heading yet)") },
            output = "Partial plan arguments",
            itemStatus = "complete",
            toolStatus = "completed",
        )
        setContent(
            items = listOf(ChatFixtures.user(), partial, ChatFixtures.assistant(text = "Still planning.")),
            workDetailsMode = WorkDetailsMode.VERBOSE,
        )
        rule.onNodeWithTag("plan-plan_partial").assertDoesNotExist()
        rule.onNodeWithTag("plan-markdown-plan_partial").assertDoesNotExist()
        // The existing tool row (Work details group + expanded Arguments) remains.
        rule.onNodeWithTag("work-details-group-plan_partial").assertExists()
        scrollTo("work-details-group-plan_partial")
        rule.onNodeWithText("Arguments").assertExists()
    }

    @Test
    fun planWithNoHeadingOrMissingInputIsNotRenderedAsAPlan() {
        val noHeading = planItem(id = "plan_no_heading", planValue = "Just steps without a title", itemStatus = "complete", toolStatus = "completed")
        val missingInput = planItem(id = "plan_missing", planValue = null, input = null, itemStatus = "complete", toolStatus = "completed")
        setContent(
            items = listOf(ChatFixtures.user(), noHeading, missingInput, ChatFixtures.assistant()),
            workDetailsMode = WorkDetailsMode.VERBOSE,
        )
        rule.onNodeWithTag("plan-plan_no_heading").assertDoesNotExist()
        rule.onNodeWithTag("plan-plan_missing").assertDoesNotExist()
        rule.onAllNodesWithTag("plan-markdown-plan_no_heading").assertCountEquals(0)
        rule.onNodeWithTag("work-details-group-plan_no_heading").assertExists()
    }

    @Test
    fun completePlanFromACompletedCallStillRendersIndependently() {
        val completed = planItem(
            id = "plan_done",
            output = "Plan approved",
            itemStatus = "complete",
            toolStatus = "completed",
        )
        setContent(items = listOf(ChatFixtures.user(), completed))
        scrollTo("plan-plan_done")
        rule.onNodeWithTag("plan-plan_done").assertExists()
        rule.onNodeWithText("Ship the feature").assertExists()
        // The review outcome is carried by the interaction, not repeated in the plan row.
        rule.onAllNodesWithText("Plan approved").assertCountEquals(0)
    }
}
