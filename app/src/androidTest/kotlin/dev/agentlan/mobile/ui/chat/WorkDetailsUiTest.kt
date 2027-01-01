package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.TurnTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Compose UI tests for the DSH-style chat presentation (spec 3.1-3.6): one
 * unboxed Work details group per assistant turn, member-row disclosure,
 * mode/collapse-timing matrix and symbol-only action visibility.
 */
@RunWith(AndroidJUnit4::class)
class WorkDetailsUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setContent(state: ChatUiState, actions: ChatActions = ChatActions()) {
        rule.setContent { ChatContent(state = state, actions = actions) }
    }

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    private fun input() = buildJsonObject {
        put("description", "List files")
        put("command", "ls -la")
    }

    @Test
    fun splitGroupsHoldAdjacentWorkAndExpandingTheOwnerRevealsTheTemporaryReply() {
        val items = listOf(
            ChatFixtures.user("u1"),
            ChatFixtures.thinking(id = "th1", text = "first thought", runId = "r1"),
            ChatFixtures.assistant("a1"),
            ChatFixtures.tool(id = "t1", output = "one", runId = "r1"),
            ChatFixtures.notice("n1"),
            ChatFixtures.tool(id = "t2", output = "two", runId = "r1"),
            ChatFixtures.user("u2"),
            ChatFixtures.thinking(id = "th2", text = "second thought", runId = "r2"),
        )
        setContent(ChatFixtures.state(items = items))
        scrollTo("work-details-group-th1")
        // Split groups at every non-work item; keys are the first work item ids.
        rule.onNodeWithTag("work-details-group-th1").assertExists()
        scrollTo("work-details-group-t1")
        rule.onNodeWithTag("work-details-group-t1").assertExists()
        scrollTo("work-details-group-t2")
        rule.onNodeWithTag("work-details-group-t2").assertExists()
        scrollTo("work-details-group-th2")
        rule.onNodeWithTag("work-details-group-th2").assertExists()
        rule.onNodeWithTag("work-details-group-th1").assertHasNoClickAction()

        // Default Final answer only + collapsed owner: the temporary reply is
        // absent from the composed transcript (it would sit after th1).
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-a1").assertDoesNotExist()
        // Collapsed history groups expose no member rows.
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("item-t1").assertDoesNotExist()
        rule.onNodeWithTag("item-t2").assertDoesNotExist()
        rule.onNodeWithTag("item-th2").assertDoesNotExist()

        // Expanding the owning group reveals its members and the temporary reply
        // in chronological top-level position; other work stays in their groups.
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("item-a1").assertExists()
        rule.onNodeWithTag("item-t1").assertDoesNotExist()
        rule.onNodeWithTag("item-t2").assertDoesNotExist()

        scrollTo("work-details-toggle-t1")
        rule.onNodeWithTag("work-details-toggle-t1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-t1").assertExists()
        scrollTo("work-details-toggle-t2")
        rule.onNodeWithTag("work-details-toggle-t2").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-t2").assertExists()
        rule.onNodeWithTag("item-n1").assertExists()
        rule.onNodeWithTag("item-th2").assertDoesNotExist()
    }

    @Test
    fun historyModesCollapseExceptVerboseWhichIsExpandedAndNotCollapsible() {
        val items = listOf(
            ChatFixtures.user(),
            ChatFixtures.thinking(id = "th1", text = "history thought", status = "complete"),
            ChatFixtures.tool(id = "t1", output = "history output", status = "completed", input = input()),
            ChatFixtures.assistant(),
        )
        val holder = mutableStateOf(ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.DETAILED))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }

        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed")
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("item-t1").assertDoesNotExist()

        holder.value = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.VERBOSE)
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("item-t1").assertExists()
        rule.onNodeWithText("history thought").assertExists()
        rule.onNodeWithText("Arguments").assertExists()
        rule.onNodeWithTag("work-details-toggle-th1").assertHasNoClickAction()
        // Verbose group has no collapse control: all members remain present.
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("item-t1").assertExists()

        holder.value = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.STANDARD)
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        holder.value = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.COMPACT)
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
    }

    private fun runningState(mode: WorkDetailsMode) = ChatFixtures.state(
        items = listOf(
            ChatFixtures.user(),
            ChatFixtures.thinking(id = "th1", text = "live reasoning", status = "streaming", runId = "r1"),
            ChatFixtures.assistant("a1", status = "streaming"),
        ),
        activeRun = ActiveRun("r1", 1),
        workDetailsMode = mode,
    )

    @Test
    fun compactRunningGroupStartsCollapsedAndShowsLiveContentWithoutBriefWhenOpened() {
        setContent(runningState(WorkDetailsMode.COMPACT))
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Analyzing the request")
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()

        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        // Compact collapsed member rows show title and status only, no brief.
        rule.onNodeWithText("live reasoning", substring = true).assertDoesNotExist()
        rule.onNodeWithText("thinking…").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("live reasoning").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
    }

    @Test
    fun standardAndDetailedRunningGroupsStartExpandedWithBriefs() {
        val holder = mutableStateOf(runningState(WorkDetailsMode.STANDARD))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Analyzing the request")
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("thinking-toggle-th1").assertExists()
        rule.onNodeWithText("live reasoning", substring = true).assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()

        holder.value = runningState(WorkDetailsMode.DETAILED)
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("thinking-toggle-th1").assertExists()
        rule.onNodeWithText("live reasoning", substring = true).assertExists()
    }

    @Test
    fun dshHeaderShowsLiveActivityTitleFromRunningToolAndAnalyzingFallback() {
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user(),
                    ChatFixtures.thinking(id = "th1", text = "planning", status = "streaming", runId = "r1"),
                    ChatFixtures.tool(
                        id = "t1",
                        output = "",
                        status = "running",
                        name = "bash",
                        itemStatus = "running",
                        toolStatus = "running",
                        runId = "r1",
                    ),
                ),
                activeRun = ActiveRun("r1", 1),
                workDetailsMode = WorkDetailsMode.DETAILED,
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Running commands")
        rule.onNodeWithTag("work-details-toggle-th1")
            .assertContentDescriptionEquals("Work details, Running commands")

        // Latest running tool's category updates live.
        holder.value = holder.value.copy(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "planning", status = "streaming", runId = "r1"),
                ChatFixtures.tool(
                    id = "t1",
                    output = "",
                    status = "completed",
                    name = "bash",
                    itemStatus = "complete",
                    toolStatus = "completed",
                    runId = "r1",
                ),
                ChatFixtures.tool(
                    id = "t2",
                    output = "",
                    status = "running",
                    name = "read_image",
                    itemStatus = "running",
                    toolStatus = "running",
                    runId = "r1",
                ),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Reading images")

        // No running tool while the turn is still running: analyzing the request.
        holder.value = holder.value.copy(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "planning", status = "streaming", runId = "r1"),
                ChatFixtures.tool(
                    id = "t1",
                    output = "",
                    status = "completed",
                    name = "bash",
                    itemStatus = "complete",
                    toolStatus = "completed",
                    runId = "r1",
                ),
                ChatFixtures.tool(
                    id = "t2",
                    output = "",
                    status = "completed",
                    name = "read_image",
                    itemStatus = "complete",
                    toolStatus = "completed",
                    runId = "r1",
                ),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Analyzing the request")
        rule.onNodeWithText("Work details").assertDoesNotExist()
    }

    @Test
    fun dshHeaderShowsCompletedInFromTurnTimingAndStoppedFailedWithoutDuration() {
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user(turn = TurnTiming(startedAt = 1_000, endedAt = 6_500, status = "finished")),
                    ChatFixtures.thinking(id = "th1", text = "done", status = "complete", runId = "r1"),
                    ChatFixtures.assistant("a1"),
                ),
                workDetailsMode = WorkDetailsMode.DETAILED,
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed in 5 seconds")
        rule.onNodeWithTag("work-details-toggle-th1")
            .assertContentDescriptionEquals("Work details, Completed in 5 seconds, collapsed")
        // The Work details name stays in the accessible label, not as a separate status text.
        rule.onNodeWithText("Work details").assertDoesNotExist()
        rule.onNodeWithTag("work-details-group-th1").assertExists()

        // Stopped/error show labels with no duration.
        holder.value = holder.value.copy(
            items = listOf(
                ChatFixtures.user(turn = TurnTiming(startedAt = 1_000, endedAt = 6_500, status = "stopped")),
                ChatFixtures.thinking(id = "th1", text = "done", status = "complete", runId = "r1"),
                ChatFixtures.assistant("a1"),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Stopped")
        rule.onNodeWithText("Completed in", substring = true).assertDoesNotExist()

        holder.value = holder.value.copy(
            items = listOf(
                ChatFixtures.user(turn = TurnTiming(startedAt = 1_000, endedAt = 6_500, status = "error")),
                ChatFixtures.thinking(id = "th1", text = "done", status = "complete", runId = "r1"),
                ChatFixtures.assistant("a1"),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Failed")
        rule.onNodeWithText("Completed in", substring = true).assertDoesNotExist()

        // Finished turn without real host timing shows Completed, never a fake duration.
        holder.value = holder.value.copy(
            items = listOf(
                ChatFixtures.user(turn = TurnTiming(startedAt = 1_000, status = "finished")),
                ChatFixtures.thinking(id = "th1", text = "done", status = "complete", runId = "r1"),
                ChatFixtures.assistant("a1"),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed")
        rule.onNodeWithText("Completed in", substring = true).assertDoesNotExist()
    }

    @Test
    fun dshHeaderShowsCompletedInForLiveRunUsingFinalTurnStart() {
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user(turn = TurnTiming(startedAt = 1_000, status = "running")),
                    ChatFixtures.thinking(id = "th1", text = "live", status = "streaming", runId = "r1"),
                ),
                activeRun = ActiveRun("r1", 500),
                runTimings = mapOf("r1" to RunTiming(startedAt = 500, endedAt = null)),
                workDetailsMode = WorkDetailsMode.DETAILED,
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Analyzing the request")

        // Terminal run end: turn.startedAt 1000 -> run endedAt 6500 = 5 seconds,
        // not the 6 seconds the prompt-acceptance run.startedAt 500 would give.
        holder.value = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user(turn = TurnTiming(startedAt = 1_000, status = "running")),
                ChatFixtures.thinking(id = "th1", text = "live", status = "complete", runId = "r1"),
                ChatFixtures.assistant("a1"),
            ),
            activeRun = null,
            runOutcomes = mapOf("r1" to "finished"),
            runTimings = mapOf("r1" to RunTiming(startedAt = 500, endedAt = 6_500)),
            workDetailsMode = WorkDetailsMode.DETAILED,
        )
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed in 5 seconds")
        rule.onNodeWithTag("work-details-toggle-th1")
            .assertContentDescriptionEquals("Work details, Completed in 5 seconds, collapsed")
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
    }

    @Test
    fun onCompletionAutoCollapsesAndResetsMemberRows() {
        val running = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "thought text", status = "streaming", runId = "r1"),
                ChatFixtures.tool(id = "t1", output = "tool output", status = "running", input = input(), runId = "r1"),
                ChatFixtures.assistant("a1", status = "streaming"),
            ),
            activeRun = ActiveRun("r1", 1),
            workDetailsMode = WorkDetailsMode.DETAILED,
            collapseTiming = CollapseTiming.ON_COMPLETION,
        )
        val holder = mutableStateOf(running)
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("thought text").assertExists()

        // Terminal finished event: status and collapse happen together; members reset.
        holder.value = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "thought text", status = "complete", runId = "r1"),
                ChatFixtures.tool(id = "t1", output = "tool output", status = "completed", input = input(), runId = "r1"),
                ChatFixtures.assistant("a1", status = "complete"),
            ),
            activeRun = null,
            runOutcomes = mapOf("r1" to "finished"),
            workDetailsMode = WorkDetailsMode.DETAILED,
            collapseTiming = CollapseTiming.ON_COMPLETION,
        )
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed")
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("item-t1").assertDoesNotExist()
        rule.onNodeWithContentDescription("Copy thought process").assertDoesNotExist()

        // Expanding the group shows member rows collapsed again (reset).
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
        rule.onNodeWithText("thought text", substring = true).assertExists()
        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("thought text").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertExists()
    }

    @Test
    fun onNextMessageKeepsGroupOpenAtCompletionAndCollapsesOnNextPrompt() {
        val running = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "thought", status = "streaming", runId = "r1"),
                ChatFixtures.assistant("a1", status = "streaming"),
            ),
            activeRun = ActiveRun("r1", 1),
            workDetailsMode = WorkDetailsMode.DETAILED,
            collapseTiming = CollapseTiming.ON_NEXT_MESSAGE,
        )
        val holder = mutableStateOf(running)
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()

        val completed = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "thought", status = "complete", runId = "r1"),
                ChatFixtures.assistant("a1", status = "complete"),
            ),
            activeRun = null,
            runOutcomes = mapOf("r1" to "finished"),
            workDetailsMode = WorkDetailsMode.DETAILED,
            collapseTiming = CollapseTiming.ON_NEXT_MESSAGE,
        )
        holder.value = completed
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed")
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithText("thought").assertExists()

        // Typing a draft (composer change) does not collapse earlier groups.
        holder.value = completed.copy(composer = ComposerState(text = "next prompt draft"))
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()

        // The accepted next prompt triggers the collapse and resets member rows.
        holder.value = completed.copy(promptSubmitCount = 1)
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-status-th1").assertTextEquals("Completed")
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
    }

    @Test
    fun verboseNeverAutoCollapsesAndIndividualMemberRowsStayManual() {
        val running = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "verbose thought", status = "streaming", runId = "r1"),
                ChatFixtures.assistant("a1", status = "streaming"),
            ),
            activeRun = ActiveRun("r1", 1),
            workDetailsMode = WorkDetailsMode.VERBOSE,
        )
        val holder = mutableStateOf(running)
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-th1")
        // Verbose rows start expanded with full content; a streaming row has no Copy.
        rule.onNodeWithText("verbose thought").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
        rule.onNodeWithTag("work-details-toggle-th1").assertHasNoClickAction()

        val completed = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user(),
                ChatFixtures.thinking(id = "th1", text = "verbose thought", status = "complete", runId = "r1"),
                ChatFixtures.assistant("a1", status = "complete"),
            ),
            activeRun = null,
            runOutcomes = mapOf("r1" to "finished"),
            workDetailsMode = WorkDetailsMode.VERBOSE,
            collapseTiming = CollapseTiming.ON_COMPLETION,
            promptSubmitCount = 3,
        )
        holder.value = completed
        rule.waitForIdle()
        rule.onNodeWithText("verbose thought").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertExists()

        // A member row can still be collapsed manually and stays collapsed through prompts.
        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
        rule.onNodeWithText("verbose thought", substring = true).assertExists()
        holder.value = completed.copy(promptSubmitCount = 4)
        rule.waitForIdle()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()
        rule.onNodeWithTag("work-details-toggle-th1").assertHasNoClickAction()
    }

    @Test
    fun expandedToolBodyShowsSummaryInCompactStandardAndArgumentsInDetailedVerbose() {
        val items = listOf(
            ChatFixtures.user(),
            ChatFixtures.tool(id = "t1", output = "tool output", status = "completed", input = input(), runId = "r1"),
        )
        val holder = mutableStateOf(ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.COMPACT))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        scrollTo("work-details-group-t1")
        rule.onNodeWithTag("work-details-toggle-t1").performClick()
        rule.waitForIdle()
        // Compact collapsed member rows show title and status only, no brief.
        rule.onNodeWithTag("tool-toggle-t1").assertExists()
        rule.onNodeWithText("List files", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("tool-toggle-t1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Summary").assertExists()
        rule.onNodeWithText("List files").assertExists()
        rule.onNodeWithText("Arguments").assertDoesNotExist()
        rule.onNodeWithText("Output").assertExists()
        rule.onNodeWithText("tool output").assertExists()

        holder.value = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.STANDARD)
        rule.waitForIdle()
        // Member manual state is preserved across Compact -> Standard.
        rule.onNodeWithText("Summary").assertExists()
        rule.onNodeWithText("Arguments").assertDoesNotExist()

        holder.value = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.DETAILED)
        rule.waitForIdle()
        // Member manual state preserved: expanded body now shows Arguments, not Summary.
        rule.onNodeWithText("Arguments").assertExists()
        rule.onNodeWithText("description", substring = true).assertExists()
        rule.onNodeWithText("Summary").assertDoesNotExist()
        rule.onNodeWithText("Output").assertExists()

        holder.value = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.VERBOSE)
        rule.waitForIdle()
        rule.onNodeWithText("Arguments").assertExists()
        rule.onNodeWithText("Output").assertExists()
    }

    @Test
    fun collapsedRowsAndBlankOrRunningMembersHaveNoCopyAndOutputPlaceholdersAreRoleCorrect() {
        val items = listOf(
            ChatFixtures.user(),
            ChatFixtures.thinking(id = "thEmpty", text = "", status = "complete", runId = "r1"),
            ChatFixtures.thinking(id = "thText", text = "reasoning here", status = "failed", runId = "r1"),
            ChatFixtures.tool(id = "tBlank", output = "", status = "completed", runId = "r1"),
            ChatFixtures.tool(id = "tError", output = "", status = "error", runId = "r1"),
            ChatFixtures.tool(id = "tStopped", output = "", status = "stopped", runId = "r1"),
        )
        setContent(ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.DETAILED))
        scrollTo("work-details-group-thEmpty")
        // History group status: a failed thinking member fails the group.
        rule.onNodeWithTag("work-details-status-thEmpty").assertTextEquals("Failed")
        rule.onNodeWithTag("work-details-toggle-thEmpty").performClick()
        rule.waitForIdle()
        // Collapsed rows never carry Copy, even when brief happens to be the full text.
        rule.onNodeWithContentDescription("Copy thought process").assertDoesNotExist()
        rule.onNodeWithContentDescription("Copy tool output").assertDoesNotExist()

        rule.onNodeWithTag("thinking-toggle-thEmpty").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("copy-thinking-thEmpty").assertDoesNotExist()

        rule.onNodeWithTag("thinking-toggle-thText").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("copy-thinking-thText").assertExists()
        rule.onNodeWithText("reasoning here").assertExists()

        rule.onNodeWithTag("tool-toggle-tBlank").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("No output").assertExists()
        rule.onNodeWithTag("copy-tool-tBlank").assertDoesNotExist()

        rule.onNodeWithTag("tool-toggle-tError").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Tool failed").assertExists()
        rule.onNodeWithTag("copy-tool-tError").assertDoesNotExist()

        rule.onNodeWithTag("tool-toggle-tStopped").performScrollTo().performClick()
        rule.waitForIdle()
        // Header status and the blank-output placeholder are both "Stopped".
        assertTrue(
            "stopped tool shows its Stopped status and blank-output placeholder",
            rule.onAllNodesWithText("Stopped").fetchSemanticsNodes().isNotEmpty(),
        )
        rule.onNodeWithTag("copy-tool-tStopped").assertDoesNotExist()
    }

    @Test
    fun runningToolWithBlankOutputOmitsTheOutputSectionAndCopy() {
        setContent(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user(),
                    ChatFixtures.tool(
                        id = "tRunning",
                        output = "",
                        status = "running",
                        name = "bash",
                        itemStatus = "running",
                        toolStatus = "running",
                        runId = "r1",
                    ),
                ),
                workDetailsMode = WorkDetailsMode.STANDARD,
            ),
        )
        scrollTo("work-details-group-tRunning")
        // History-style running member makes the group Running and expanded; row collapsed.
        rule.onNodeWithTag("work-details-status-tRunning").assertTextEquals("Running commands")
        rule.onNodeWithTag("tool-toggle-tRunning").assertExists()
        rule.onNodeWithTag("tool-toggle-tRunning").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("copy-tool-tRunning").assertDoesNotExist()
        rule.onNodeWithText("Output").assertDoesNotExist()
        rule.onNodeWithText("No output").assertDoesNotExist()
        rule.onNodeWithText("Tool failed").assertDoesNotExist()
    }

    @Test
    fun symbolOnlyMessageAndSystemActionsHaveExactDescriptionsAndNoTextLabels() {
        val items = listOf(
            ChatFixtures.user(id = "u1", text = "Hello there"),
            ChatFixtures.assistant(id = "a1", text = "Hi! Fixed it."),
            ChatFixtures.notice(id = "n1"),
            ChatFixtures.error(id = "e1"),
            ChatFixtures.user(id = "u2", text = "").copy(
                attachments = listOf(
                    dev.agentlan.mobile.proto.Attachment(
                        id = "att1",
                        name = "note.txt",
                        mime = "text/plain",
                        size = 3,
                        kind = "file",
                    ),
                ),
            ),
        )
        var copies = 0
        var edits = 0
        var retries = 0
        setContent(
            ChatFixtures.state(items = items),
            ChatActions(
                onCopyMessage = { copies += 1 },
                onEdit = { edits += 1 },
                onRetry = { retries += 1 },
            ),
        )
        // No visible text labels on chat content actions.
        for (label in listOf("Copy", "Edit", "Retry", "Copy response", "Copy message", "Stop")) {
            rule.onNodeWithText(label).assertDoesNotExist()
        }
        scrollTo("item-u1")
        rule.onNodeWithTag("copy-u1").assertExists().assertContentDescriptionEquals("Copy message").performClick()
        rule.onNodeWithTag("edit-u1").assertExists().assertContentDescriptionEquals("Edit message").performClick()
        // User actions are end-aligned; assistant actions start-aligned under the markdown.
        val root = rule.onNodeWithTag("chat-transcript").fetchSemanticsNode().boundsInRoot
        val userCopy = rule.onNodeWithTag("copy-u1").fetchSemanticsNode().boundsInRoot
        val assistantCopy = rule.onNodeWithTag("copy-a1").fetchSemanticsNode().boundsInRoot
        assertTrue("user actions should sit at the end under the bubble", userCopy.right > root.width * 0.75f)
        assertTrue("assistant actions should sit at the start under the markdown", assistantCopy.left < root.width * 0.25f)

        rule.onNodeWithTag("copy-a1").assertExists().assertContentDescriptionEquals("Copy response").performClick()
        rule.onNodeWithTag("retry-a1").assertExists().assertContentDescriptionEquals("Retry response").performClick()
        scrollTo("item-n1")
        rule.onNodeWithTag("copy-n1").assertExists().assertContentDescriptionEquals("Copy notice").performClick()
        scrollTo("item-e1")
        rule.onNodeWithTag("copy-e1").assertExists().assertContentDescriptionEquals("Copy error").performClick()
        assertEquals(4, copies)
        assertEquals(1, edits)
        assertEquals(1, retries)

        // Attachments-only user message: no Copy/Edit (no text to copy or edit).
        scrollTo("item-u2")
        rule.onNodeWithTag("copy-u2").assertDoesNotExist()
        rule.onNodeWithTag("edit-u2").assertDoesNotExist()
        rule.onNodeWithText("Attached: note.txt").assertExists()
    }

    @Test
    fun userBubbleHasNoYouLabelOrChevronAndLongPromptsAreFullyShown() {
        val longPrompt = "A long prompt that should wrap inside the user bubble rather than fold. ".repeat(6).trim() + " END"
        setContent(
            ChatFixtures.state(items = listOf(ChatFixtures.user(id = "u1", text = longPrompt), ChatFixtures.assistant(id = "a1"))),
        )
        rule.onNodeWithText(longPrompt).assertExists()
        rule.onNodeWithText("you:", substring = true).assertDoesNotExist()
        rule.onNodeWithText("agent:", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Show more").assertDoesNotExist()
        // User bubble Copy is visible; the bubble is always fully shown.
        rule.onNodeWithTag("copy-u1").assertExists()
        rule.onNodeWithTag("edit-u1").assertExists()
    }

    @Test
    fun streamingAssistantHasNoActionsOrCodeCopyAndComposerStopIsSymbolOnly() {
        val codeText = "```kotlin\nval x = 1\n```"
        var stops = 0
        val running = ChatFixtures.state(
            items = listOf(ChatFixtures.user(), ChatFixtures.assistant(id = "a1", text = codeText, status = "streaming")),
            activeRun = ActiveRun("r1", 1),
        )
        val holder = mutableStateOf(running)
        rule.setContent {
            ChatContent(state = holder.value, actions = ChatActions(onStop = { stops += 1 }))
        }
        scrollTo("item-a1")
        rule.onNodeWithText("Streaming…").assertExists()
        rule.onNodeWithTag("copy-a1").assertDoesNotExist()
        rule.onNodeWithTag("retry-a1").assertDoesNotExist()
        rule.onNodeWithTag("code-copy").assertDoesNotExist()
        // Stop replaces Send with a symbol-only control and no visible text label.
        rule.onNodeWithTag("send-button").assertDoesNotExist()
        rule.onNodeWithTag("stop-button").assertExists().assertIsEnabled().assertContentDescriptionEquals("Stop response")
        rule.onNodeWithText("Stop").assertDoesNotExist()
        rule.onNodeWithTag("stop-button").performClick()
        assertEquals(1, stops)

        // While stopping: disabled, content description stays, spinner replaces the glyph.
        holder.value = running.copy(stopping = true)
        rule.waitForIdle()
        rule.onNodeWithTag("stop-button").assertExists().assertIsNotEnabled().assertContentDescriptionEquals("Stop response")
        rule.onNodeWithTag("stop-button").performClick()
        assertEquals(1, stops)

        // Settled: actions and code Copy appear; Stop goes away.
        holder.value = ChatFixtures.state(
            items = listOf(ChatFixtures.user(), ChatFixtures.assistant(id = "a1", text = codeText, status = "complete")),
            activeRun = null,
        )
        rule.waitForIdle()
        rule.onNodeWithTag("copy-a1").assertExists().assertContentDescriptionEquals("Copy response")
        rule.onNodeWithTag("retry-a1").assertExists().assertContentDescriptionEquals("Retry response")
        rule.onNodeWithTag("code-copy").assertExists().assertContentDescriptionEquals("Copy code")
        rule.onNodeWithTag("stop-button").assertDoesNotExist()
        rule.onNodeWithTag("send-button").assertExists()
    }

    @Test
    fun hostWithoutStopCapabilityDoesNotShowStopSymbolAndCapabilitiesStillGateEditRetry() {
        val piLike = dev.agentlan.mobile.ui.UiFixtures.piLike.copy(editMessage = false, retryMessage = false, stop = false)
        val holder = mutableStateOf(
            ChatFixtures.state(
                capabilities = piLike,
                items = listOf(ChatFixtures.user(), ChatFixtures.assistant()),
                activeRun = ActiveRun("r1", 1),
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.onNodeWithTag("stop-button").assertDoesNotExist()
        rule.onNodeWithTag("send-button").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("copy-u1").assertExists()
        rule.onNodeWithTag("copy-a1").assertExists()
        rule.onNodeWithTag("edit-u1").assertDoesNotExist()
        rule.onNodeWithTag("retry-a1").assertDoesNotExist()

        holder.value = holder.value.copy(activeRun = null)
        rule.waitForIdle()
        rule.onNodeWithTag("stop-button").assertDoesNotExist()
        rule.onNodeWithTag("send-button").assertExists()
    }
}
