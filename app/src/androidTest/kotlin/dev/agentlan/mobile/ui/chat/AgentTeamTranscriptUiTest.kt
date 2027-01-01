package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.data.WorkDetailsMode
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI coverage for the saved sanitized real DSH Agent Teams main-session
 * transcript fixture and a live Agent Teams run woken without a human
 * prompt: main-session thinking and tool calls stay visible and ordered in
 * their Work details groups alongside collapsed Agent Teams update rows.
 */
@RunWith(AndroidJUnit4::class)
class AgentTeamTranscriptUiTest {

    @get:Rule
    val rule = createComposeRule()

    // Host/fixture order: each thinking row is followed by its tool call, not
    // all thinking rows first. Work details preserves this order.
    private val orderedWorkIds = listOf(
        "think_147_1",
        "tool_call_00_vALnW0KpITAn1zi7oBUs4768",
        "think_147_2",
        "tool_call_00_GUSzpt2cMLmhLaqtzEJV9293",
        "think_147_3",
    )
    private val toolIds = orderedWorkIds.filter { it.startsWith("tool_call_") }

    private fun savedItems(): List<TranscriptItem> {
        val context = InstrumentationRegistry.getInstrumentation().context
        val raw = context.assets.open("saved-agent-team-transcript.json").bufferedReader().use { it.readText() }
        return ProtocolJson.decodeFromString(ListSerializer(TranscriptItem.serializer()), raw)
    }

    private fun savedV04Items(): List<TranscriptItem> {
        val context = InstrumentationRegistry.getInstrumentation().context
        val raw = context.assets.open("saved-agent-team-v04-transcript.json").bufferedReader().use { it.readText() }
        return ProtocolJson.decodeFromString(ListSerializer(TranscriptItem.serializer()), raw)
    }

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    private fun top(tag: String): Float = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun savedRealAgentTeamTranscriptShowsMainWorkOrderedAlongsideCollapsedUpdates() {
        val items = savedItems()
        assertEquals(orderedWorkIds, items.filter { WorkDetailsBuilder.isWorkItem(it) }.map { it.id })
        rule.setContent {
            ChatContent(state = ChatFixtures.state(items = items), actions = ChatActions())
        }
        rule.waitForIdle()
        scrollTo("work-details-toggle-think_147_1")

        // Agent Teams rows stay collapsed top-level rows.
        rule.onNodeWithTag("agent-update-toggle-update_3512").assertExists()
        rule.onNodeWithTag("agent-update-title-update_3512").assertTextEquals("Agent Teams message")
        rule.onNodeWithTag("agent-update-body-update_3512").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-toggle-update_3520").assertExists()
        rule.onNodeWithTag("agent-update-body-update_3520").assertDoesNotExist()

        // Main thinking/tool calls are never top-level; the history Work details
        // groups are present, collapsed, and split at the update row.
        rule.onNodeWithTag("work-details-toggle-think_147_1").assertExists()
        scrollTo("work-details-toggle-think_147_2")
        rule.onNodeWithTag("work-details-toggle-think_147_2").assertExists()
        rule.onNodeWithTag("item-think_147_1").assertDoesNotExist()
        rule.onNodeWithTag("item-${toolIds.first()}").assertDoesNotExist()

        scrollTo("work-details-toggle-think_147_1")
        rule.onNodeWithTag("work-details-toggle-think_147_1").performClick()
        rule.waitForIdle()
        scrollTo("work-details-toggle-think_147_2")
        rule.onNodeWithTag("work-details-toggle-think_147_2").performClick()
        rule.waitForIdle()

        // All three main-session thinking rows and both tool rows are visible.
        for (id in orderedWorkIds) {
            scrollTo("item-$id")
            rule.onNodeWithTag("item-$id").assertExists()
        }
        for (id in listOf("think_147_1", "think_147_2", "think_147_3")) {
            scrollTo("item-$id")
            rule.onNodeWithTag("thinking-toggle-$id").assertExists()
        }
        scrollTo("item-${toolIds.first()}")
        rule.onNodeWithText("Tool · agent_teams_create_task").assertExists()
        scrollTo("item-${toolIds.last()}")
        rule.onNodeWithText("Tool · agent_teams_edit_plan").assertExists()

        // They keep their host order inside each split group: [think, tool] and
        // [think, tool, think].
        scrollTo("item-think_147_1")
        val firstTops = listOf("think_147_1", toolIds.first()).map { top("item-$it") }
        assertEquals("first group work rows must be strictly ordered", firstTops.sorted(), firstTops)
        scrollTo("item-think_147_2")
        val secondTops = listOf("think_147_2", toolIds.last(), "think_147_3").map { top("item-$it") }
        assertEquals("second group work rows must be strictly ordered", secondTops.sorted(), secondTops)
        assertTrue("work rows must have distinct positions", secondTops.zipWithNext().all { (a, b) -> a < b })

        // Agent update rows remain collapsed and the answer remains outside the group.
        rule.onNodeWithTag("agent-update-body-update_3512").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-body-update_3520").assertDoesNotExist()
        scrollTo("item-asst_147_3")
        rule.onNodeWithTag("item-asst_147_3").assertExists()
        rule.onNodeWithText("t4 accepted.", substring = true).assertExists()
    }

    @Test
    fun liveAgentTeamsRunWokenWithoutAHumanPromptShowsItsToolCallsInANewGroup() {
        val saved = savedItems()
        val holder = mutableStateOf(ChatFixtures.state(items = saved))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        val liveUpdate = TranscriptItem(
            id = "update_3530",
            role = "system",
            kind = "notice",
            text = "Subagent finished its follow-up.",
            createdAt = 200,
            status = "complete",
            runId = "run_turn_148",
            agentUpdate = AgentUpdate(
                family = "agentTeam",
                type = "memberMessage",
                title = "Agent Teams message",
                label = "host",
                summary = "Live report",
                status = "running",
            ),
        )
        val liveThinking = TranscriptItem(
            id = "think_148_1",
            role = "assistant",
            kind = "thinking",
            text = "Live follow-up reasoning",
            createdAt = 210,
            status = "streaming",
            runId = "run_turn_148",
        )
        val liveTool = TranscriptItem(
            id = "tool_call_live",
            role = "assistant",
            kind = "tool",
            text = "created t14",
            createdAt = 220,
            status = "running",
            runId = "run_turn_148",
            tool = ToolState(
                callId = "call_live",
                name = "agent_teams_create_task",
                output = "created t14",
                status = "running",
            ),
        )
        holder.value = holder.value.copy(
            items = saved + listOf(liveUpdate, liveThinking, liveTool),
            activeRun = ActiveRun("run_turn_148", 200),
        )
        rule.waitForIdle()
        scrollTo("work-details-toggle-think_148_1")

        // The live update row arrives collapsed; the new run's Work details
        // group is separate from the history group and expanded while running.
        rule.onNodeWithTag("agent-update-toggle-update_3530").assertExists()
        rule.onNodeWithTag("agent-update-body-update_3530").assertDoesNotExist()
        rule.onNodeWithTag("work-details-toggle-think_148_1").assertExists()
        rule.onNodeWithTag("item-think_148_1").assertExists()
        rule.onNodeWithTag("item-tool_call_live").assertExists()
        rule.onNodeWithText("Tool · agent_teams_create_task").assertExists()

        // The earlier history group stayed collapsed with its own work; the live
        // run's items were not merged into it.
        scrollTo("work-details-toggle-think_147_1")
        rule.onNodeWithTag("work-details-toggle-think_147_1").assertExists()
        rule.onNodeWithTag("item-think_147_1").assertDoesNotExist()
        rule.onNodeWithTag("item-${toolIds.first()}").assertDoesNotExist()
    }

    @Test
    fun savedDsh04TeamTranscriptShowsNativeUpdatesTaskToolsAndAttachmentMetadata() {
        val items = savedV04Items()
        assertEquals(
            listOf(
                "update_5001",
                "think_150_1",
                "tool_call_task_create",
                "tool_call_task_update",
                "update_5002",
                "tool_call_read_image",
                "asst_150_1",
            ),
            items.map { it.id },
        )
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.VERBOSE),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        // Native DSH 0.4 update rows stay collapsed top-level rows (unless the
        // test expands them) with the DSH web titles and labels.
        scrollTo("agent-update-toggle-update_5001")
        rule.onNodeWithTag("agent-update-title-update_5001").assertTextEquals("Task message received")
        rule.onNodeWithTag("agent-update-summary-update_5001").assertTextEquals("reviewer · The patch is ready for review.")
        assertEquals("collapsed", stateDescription("agent-update-toggle-update_5001"))
        scrollTo("agent-update-toggle-update_5002")
        rule.onNodeWithTag("agent-update-title-update_5002").assertTextEquals("Subagent run completed")
        rule.onNodeWithTag("agent-update-status-update_5002").assertTextEquals("Completed")
        assertEquals("collapsed", stateDescription("agent-update-toggle-update_5002"))
        rule.onNodeWithTag("agent-update-body-update_5002").assertDoesNotExist()

        // Team task tool calls and the image tool render as generic tool rows
        // inside the run's split Work details groups (Verbose).
        scrollTo("work-details-group-think_150_1")
        rule.onNodeWithText("Tool · team_task_create").assertExists()
        rule.onNodeWithText("Tool · team_task_update").assertExists()
        scrollTo("work-details-group-tool_call_read_image")
        rule.onNodeWithText("Tool · read_image").assertExists()
        rule.onNodeWithTag("tool-attachment-tool_call_read_image-0").assertExists()
        rule.onNodeWithTag("tool-attachment-tool_call_read_image-0").assertTextEquals("shot.png · Image · 12.1 KB")
        // The final assistant answer remains outside the group.
        scrollTo("item-asst_150_1")
        rule.onNodeWithText("The task board is updated", substring = true).assertExists()
    }

    private fun stateDescription(tag: String): String? =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config
            .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.StateDescription)
}
