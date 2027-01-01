package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.TurnTiming
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose coverage for v1.6.1 chronological split Work details and Replies
 * After Collapse: interleaved running order, hiding/revealing temporary
 * replies through their owning group, settings, timing, Verbose, stopped or
 * steered turns, history, and plan/agent-update separation.
 */
@RunWith(AndroidJUnit4::class)
class FoldedRepliesUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun planItem(id: String = "plan1", runId: String = "r1") = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = "Plan approved — plan mode exited.",
        createdAt = 15,
        status = "complete",
        runId = runId,
        tool = ToolState(
            callId = "call_$id",
            name = "exit_plan_mode",
            input = buildJsonObject { put("plan", "# Ship the feature\n\n- Build\n- Test") },
            output = "Plan approved",
            status = "completed",
        ),
    )

    private fun updateItem(id: String = "update1", runId: String = "r1") = TranscriptItem(
        id = id,
        role = "system",
        kind = "notice",
        text = "Team update body",
        createdAt = 16,
        status = "complete",
        runId = runId,
        agentUpdate = AgentUpdate(
            family = "agentTeam",
            type = "memberMessage",
            title = "Agent Teams message",
            label = "reviewer",
            summary = "Reviewed the patch",
        ),
    )

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    private fun top(tag: String): Float = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    private fun setContent(state: ChatUiState) {
        rule.setContent { ChatContent(state = state, actions = ChatActions()) }
    }

    @Test
    fun runningSequenceInterleavesWorkTemporaryAndFinalInChronologicalOrder() {
        val state = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user("u1", runId = "r1"),
                ChatFixtures.thinking(id = "th1", text = "first work", runId = "r1"),
                ChatFixtures.assistant("a_temp", text = "Temporary update", runId = "r1"),
                ChatFixtures.tool(id = "t1", output = "tool output", runId = "r1"),
                ChatFixtures.assistant("a_final", text = "Final answer so far", status = "streaming", runId = "r1"),
            ),
            activeRun = ActiveRun("r1", 1),
            workDetailsMode = WorkDetailsMode.COMPACT,
            foldedReplies = FoldedReplies.FINAL,
        )
        setContent(state)
        rule.waitForIdle()
        scrollTo("item-u1")
        for (tag in listOf("item-u1", "work-details-group-th1", "item-a_temp", "work-details-group-t1", "item-a_final")) {
            rule.onNodeWithTag(tag).assertExists()
        }
        // Compact running groups are collapsed; messages stay top-level in order.
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        val tops = listOf(
            "item-u1",
            "work-details-group-th1",
            "item-a_temp",
            "work-details-group-t1",
            "item-a_final",
        ).map { top(it) }
        assertEquals("chronological entries must be strictly ordered", tops.sorted(), tops)
        assertTrue(tops.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun completedDefaultHidesTemporaryReplyAndExpandingTheOwnerRevealsIt() {
        val items = listOf(
            ChatFixtures.user("u1", runId = "r1"),
            ChatFixtures.thinking(id = "th1", text = "first work", runId = "r1"),
            ChatFixtures.assistant("a_temp", text = "Temporary update", runId = "r1"),
            ChatFixtures.thinking(id = "th2", text = "second work", runId = "r1"),
            ChatFixtures.assistant("a_final", text = "Final answer", runId = "r1"),
        )
        setContent(
            ChatFixtures.state(
                items = items,
                runOutcomes = mapOf("r1" to "finished"),
            ),
        )
        rule.waitForIdle()
        // Split groups exist between the messages; history groups start collapsed.
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-group-th1").assertExists()
        scrollTo("work-details-group-th2")
        rule.onNodeWithTag("work-details-group-th2").assertExists()
        // Default Final answer only: temporary reply hidden while its owner is collapsed.
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-a_temp").assertDoesNotExist()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()

        // Expanding the owning nearest preceding group reveals the temporary reply
        // at its chronological top-level position; it is not a group member row.
        scrollTo("work-details-toggle-th1")
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        rule.onNodeWithText("Temporary update").assertExists()
        rule.onNodeWithTag("item-th1").assertExists()
        // Collapsing the owner hides it again.
        scrollTo("work-details-toggle-th1")
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-a_temp").assertDoesNotExist()
    }

    @Test
    fun followingGroupOwnsATemporaryReplyWhenNoGroupPrecedesIt() {
        setContent(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user("u1", runId = "r1"),
                    ChatFixtures.assistant("a_temp", text = "Early temporary reply", runId = "r1"),
                    ChatFixtures.thinking(id = "th1", text = "later work", runId = "r1"),
                    ChatFixtures.assistant("a_final", text = "Final answer", runId = "r1"),
                ),
                runOutcomes = mapOf("r1" to "finished"),
            ),
        )
        rule.waitForIdle()
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-a_temp").assertDoesNotExist()
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        // Chronological order: temporary reply, then its owning group, then the final answer.
        scrollTo("item-u1")
        assertTrue(top("item-a_temp") < top("work-details-group-th1"))
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()
        // Collapse again hides the temporary reply.
        scrollTo("work-details-toggle-th1")
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-a_temp").assertDoesNotExist()
    }

    @Test
    fun allRepliesVerboseAndNoGroupExchangesKeepTemporaryRepliesVisible() {
        val items = listOf(
            ChatFixtures.user("u1", runId = "r1"),
            ChatFixtures.thinking(id = "th1", text = "first work", runId = "r1"),
            ChatFixtures.assistant("a_temp", text = "Temporary update", runId = "r1"),
            ChatFixtures.thinking(id = "th2", text = "second work", runId = "r1"),
            ChatFixtures.assistant("a_final", text = "Final answer", runId = "r1"),
        )
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = items,
                runOutcomes = mapOf("r1" to "finished"),
                foldedReplies = FoldedReplies.ALL,
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        // All replies: temporary reply remains top-level and visible.
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()

        // Verbose: groups expanded, all replies visible; setting hidden elsewhere.
        holder.value = holder.value.copy(
            workDetailsMode = WorkDetailsMode.VERBOSE,
            foldedReplies = FoldedReplies.FINAL,
        )
        rule.waitForIdle()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        rule.onNodeWithTag("item-th1").assertExists()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()

        // Exchange with no Work details group: no owner, never hidden.
        holder.value = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user("u1", runId = "r2"),
                ChatFixtures.assistant("a_temp", text = "Temporary update", runId = "r2"),
                ChatFixtures.assistant("a_final", text = "Final answer", runId = "r2"),
            ),
            runOutcomes = mapOf("r2" to "finished"),
        )
        rule.waitForIdle()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()
    }

    @Test
    fun stoppedFailedAndSteeredTurnsKeepTemporaryRepliesVisible() {
        val items = listOf(
            ChatFixtures.user("u1", runId = "r1"),
            ChatFixtures.thinking(id = "th1", text = "first work", runId = "r1"),
            ChatFixtures.assistant("a_temp", text = "Temporary update", runId = "r1"),
            ChatFixtures.thinking(id = "th2", text = "second work", runId = "r1"),
            ChatFixtures.assistant("a_final", text = "Final answer", runId = "r1"),
        )
        val holder = mutableStateOf(
            ChatFixtures.state(items = items, runOutcomes = mapOf("r1" to "stopped")),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()

        // A failed/error exchange keeps the temporary reply visible too.
        holder.value = ChatFixtures.state(items = items, runOutcomes = mapOf("r1" to "error"))
        rule.waitForIdle()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()

        // Steered/interleaved user input inside the same run keeps temp visible.
        holder.value = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user("u1", runId = "r1"),
                ChatFixtures.thinking(id = "th1", text = "first work", runId = "r1"),
                ChatFixtures.user("u_steer", text = "Steer this", runId = "r1"),
                ChatFixtures.assistant("a_temp", text = "Temporary update", runId = "r1"),
                ChatFixtures.thinking(id = "th2", text = "second work", runId = "r1"),
                ChatFixtures.assistant("a_final", text = "Final answer", runId = "r1"),
            ),
            runOutcomes = mapOf("r1" to "finished"),
        )
        rule.waitForIdle()
        scrollTo("item-u_steer")
        rule.onNodeWithTag("item-u_steer").assertExists()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()
    }

    @Test
    fun historyWithoutRunIdsUsesTurnStatusAndOutcomesForTheSameFold() {
        val finishedItems = listOf(
            ChatFixtures.user("u1", turn = TurnTiming(1_000, 2_000, "finished")),
            ChatFixtures.thinking(id = "th1", text = "first work"),
            ChatFixtures.assistant("a_temp", text = "Temporary update"),
            ChatFixtures.thinking(id = "th2", text = "second work"),
            ChatFixtures.assistant("a_final", text = "Final answer"),
        )
        val holder = mutableStateOf(ChatFixtures.state(items = finishedItems))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-a_temp").assertDoesNotExist()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()

        // A stopped history turn keeps the temporary reply visible.
        holder.value = ChatFixtures.state(
            items = listOf(
                ChatFixtures.user("u1", turn = TurnTiming(1_000, 2_000, "stopped")),
                ChatFixtures.thinking(id = "th1", text = "first work"),
                ChatFixtures.assistant("a_temp", text = "Temporary update"),
                ChatFixtures.thinking(id = "th2", text = "second work"),
                ChatFixtures.assistant("a_final", text = "Final answer"),
            ),
        )
        rule.waitForIdle()
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()
    }

    @Test
    fun planAndAgentUpdateRowsSplitGroupsAndStayTopLevel() {
        setContent(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user("u1", runId = "r1"),
                    ChatFixtures.thinking(id = "th1", text = "before plan", runId = "r1"),
                    planItem("plan1", runId = "r1"),
                    ChatFixtures.tool(id = "t1", output = "tool output", runId = "r1"),
                    updateItem("update1", runId = "r1"),
                    ChatFixtures.assistant("a_final", text = "Final answer", runId = "r1"),
                ),
                workDetailsMode = WorkDetailsMode.VERBOSE,
                runOutcomes = mapOf("r1" to "finished"),
            ),
        )
        rule.waitForIdle()
        // Plan row is its own top-level Markdown row, not a group member or group.
        scrollTo("plan-plan1")
        rule.onNodeWithTag("plan-plan1").assertExists()
        rule.onNodeWithTag("plan-markdown-plan1").assertExists()
        rule.onNodeWithTag("work-details-group-plan1").assertDoesNotExist()
        rule.onNodeWithTag("item-plan1").assertDoesNotExist()
        // Agent update row stays top-level (collapsed) and splits groups.
        scrollTo("agent-update-toggle-update1")
        rule.onNodeWithTag("agent-update-toggle-update1").assertExists()
        // Split work groups each hold only their adjacent work items.
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("work-details-group-th1").assertExists()
        rule.onNodeWithTag("item-th1").assertExists()
        scrollTo("work-details-group-t1")
        rule.onNodeWithTag("work-details-group-t1").assertExists()
        scrollTo("item-t1")
        rule.onNodeWithTag("item-t1").assertExists()
        // Final answer remains top-level and visible after the split entries.
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()
        assertTrue(rule.onNodeWithTag("agent-update-title-update1").fetchSemanticsNode().boundsInRoot.top >= 0f)
    }

    @Test
    fun onNextMessageKeepsLatestTemporaryReplyVisibleUntilALaterExchange() {
        val items = listOf(
            ChatFixtures.user("u1", runId = "r1"),
            ChatFixtures.thinking(id = "th1", text = "first work", runId = "r1"),
            ChatFixtures.assistant("a_temp", text = "Temporary update", runId = "r1"),
            ChatFixtures.thinking(id = "th2", text = "second work", runId = "r1"),
            ChatFixtures.assistant("a_final", text = "Final answer", runId = "r1"),
        )
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = items,
                runOutcomes = mapOf("r1" to "finished"),
                collapseTiming = CollapseTiming.ON_NEXT_MESSAGE,
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        // Latest exchange is exempt under On next message: temp reply stays visible.
        scrollTo("item-a_temp")
        rule.onNodeWithTag("item-a_temp").assertExists()
        // A later opening user message/exchange ends the exemption.
        holder.value = ChatFixtures.state(
            items = items + listOf(
                ChatFixtures.user("u2", runId = "r2"),
                ChatFixtures.assistant("a_next", text = "Next reply", runId = "r2"),
            ),
            runOutcomes = mapOf("r1" to "finished"),
            collapseTiming = CollapseTiming.ON_NEXT_MESSAGE,
        )
        rule.waitForIdle()
        scrollTo("work-details-group-th1")
        rule.onNodeWithTag("item-a_temp").assertDoesNotExist()
        scrollTo("item-a_final")
        rule.onNodeWithTag("item-a_final").assertExists()
        scrollTo("item-a_next")
        rule.onNodeWithTag("item-a_next").assertExists()
    }
}
