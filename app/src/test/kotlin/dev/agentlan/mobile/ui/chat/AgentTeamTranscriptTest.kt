package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.ItemEvent
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.TranscriptEvent
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.UploadLimits
import dev.agentlan.mobile.support.ScriptedTransport
import dev.agentlan.mobile.support.TestCapabilities
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * App-side Agent Teams transcript coverage: the saved sanitized real DSH
 * captain-session slice from the saved real transcript, plus live mid-stream Agent Teams updates.
 *
 * Main-session work items are ordinary assistant `thinking`/`tool` items;
 * Agent Teams rows are top-level `system`/`notice` items carrying
 * `agentUpdate`. These tests prove the app keeps every main item, puts it in
 * the right per-run Work details group, and orders it with the update rows.
 */
class AgentTeamTranscriptTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val savedIds = listOf(
        "update_3512",
        "think_147_1",
        "tool_call_00_vALnW0KpITAn1zi7oBUs4768",
        "update_3520",
        "think_147_2",
        "tool_call_00_GUSzpt2cMLmhLaqtzEJV9293",
        "think_147_3",
        "asst_147_3",
    )

    private fun savedItems(): List<TranscriptItem> {
        val stream = javaClass.classLoader!!.getResourceAsStream("saved-agent-team-transcript.json")
            ?: error("saved-agent-team-transcript.json is missing from test resources")
        val raw = stream.use { it.readBytes().decodeToString() }
        return ProtocolJson.decodeFromString(ListSerializer(TranscriptItem.serializer()), raw)
    }

    private fun user(id: String, runId: String? = null, createdAt: Long = 0) = TranscriptItem(
        id = id,
        role = "user",
        kind = "message",
        text = "prompt $id",
        createdAt = createdAt,
        status = "complete",
        runId = runId,
    )

    private fun assistant(
        id: String,
        runId: String? = null,
        createdAt: Long = 0,
        status: String = "complete",
        text: String = "answer $id",
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "message",
        text = text,
        createdAt = createdAt,
        status = status,
        runId = runId,
    )

    private fun thinking(
        id: String,
        runId: String? = null,
        createdAt: Long = 0,
        status: String = "complete",
        text: String = "reasoning $id",
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "thinking",
        text = text,
        createdAt = createdAt,
        status = status,
        runId = runId,
    )

    private fun tool(
        id: String,
        runId: String? = null,
        createdAt: Long = 0,
        status: String? = "completed",
        itemStatus: String? = "complete",
        outputStatus: String? = status,
        name: String = "bash",
        output: String = "output $id",
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = output,
        createdAt = createdAt,
        status = itemStatus,
        runId = runId,
        tool = ToolState(callId = "call_$id", name = name, output = output, status = outputStatus),
    )

    private fun update(id: String, runId: String? = null, createdAt: Long = 0) = TranscriptItem(
        id = id,
        role = "system",
        kind = "notice",
        text = "Agent Teams update $id body",
        createdAt = createdAt,
        status = "complete",
        runId = runId,
        agentUpdate = AgentUpdate(
            family = "agentTeam",
            type = "memberMessage",
            title = "Agent Teams message",
            label = "host",
            summary = "report $id",
            status = "completed",
            statusLabel = "Completed",
        ),
    )

    private fun entryKeys(layout: WorkDetailsLayout): List<String> = layout.entries.map { entry ->
        when (entry) {
            is TranscriptEntry.Item -> entry.item.id
            is TranscriptEntry.WorkGroup -> "work:${entry.group.key}"
        }
    }

    private fun controller(): Pair<ChatController, OfflineCache> {
        val transport = ScriptedTransport()
        val commands = HostCommands(transport)
        val cache = OfflineCache(File(temp.root, "offline"))
        val controller = ChatController(
            connectionId = "c1",
            connectionName = "Desk Host",
            sessionId = "s1",
            commands = commands,
            uploader = ChatUploader { _, _, _ -> HostResult.Err("upload-failed", "No uploads in this test.") },
            cache = cache,
            now = { 1_000L },
        )
        val capabilities = TestCapabilities.full
        controller.updateRuntime(
            HelloMessage(
                protocol = 1,
                harness = "dsh",
                name = "Desk Host",
                version = "0.1.0",
                capabilities = capabilities,
            ),
            capabilities,
            UploadLimits(),
        )
        controller.setConnection(ChatConnectionUi.Online)
        return controller to cache
    }

    // ---- Saved real Agent Teams transcript ---------------------------------

    @Test
    fun savedRealAgentTeamTranscriptParsesCompleteAndInHostOrder() {
        val items = savedItems()
        assertEquals(savedIds, items.map { it.id })
        assertEquals(setOf("message", "thinking", "tool", "notice"), items.map { it.kind }.toSet())
        assertEquals(3, items.count { it.kind == "thinking" })
        assertEquals(2, items.count { it.kind == "tool" })
        assertEquals(listOf("run_turn_147"), items.mapNotNull { it.runId }.distinct())

        // Android's stable createdAt ordering agrees with the host snapshot order.
        assertEquals(savedIds, sortTranscript(items).map { it.id })

        // Main-session work is complete, not placeholder/streaming rows hidden
        // behind the collapsed Agent Teams updates.
        val thinkingItems = items.filter { it.kind == "thinking" }
        assertTrue(thinkingItems.all { it.role == "assistant" && it.status == "complete" && it.text.isNotBlank() })
        val toolItems = items.filter { it.kind == "tool" }
        assertEquals(listOf("agent_teams_create_task", "agent_teams_edit_plan"), toolItems.map { it.tool?.name })
        assertTrue(toolItems.all { it.role == "assistant" && it.tool?.status == "completed" && !it.tool.output.isNullOrBlank() })

        val updates = items.filter { it.kind == "notice" }
        assertEquals(listOf("memberMessage", "subagentSettled"), updates.map { it.agentUpdate?.type })
        assertTrue(updates.all { it.role == "system" && it.agentUpdate != null })
        val capable = Capabilities(agentUpdates = true)
        assertEquals(2, items.count { AgentUpdateDisplay.isAgentUpdate(it, capable) })
        assertFalse(items.any { WorkDetailsBuilder.isWorkItem(it) && it.agentUpdate != null })
        assertEquals("Agent Teams message", updates.first().agentUpdate?.title)
        assertEquals("host", updates.first().agentUpdate?.label)
        assertEquals("Completed", updates.first().agentUpdate?.statusLabel)
    }

    @Test
    fun savedRealAgentTeamTranscriptShowsAllMainWorkInChronologicalSplitGroups() {
        val items = savedItems()
        val layout = WorkDetailsBuilder.build(items)
        assertEquals(2, layout.groups.size)
        val firstGroup = layout.groups[0]
        val secondGroup = layout.groups[1]
        assertEquals("think_147_1", firstGroup.key)
        assertEquals(0, firstGroup.turnIndex)
        assertNull(firstGroup.userItem)
        assertEquals(
            listOf(
                "think_147_1",
                "tool_call_00_vALnW0KpITAn1zi7oBUs4768",
            ),
            firstGroup.items.map { it.id },
        )
        assertEquals(
            listOf(
                "think_147_2",
                "tool_call_00_GUSzpt2cMLmhLaqtzEJV9293",
                "think_147_3",
            ),
            secondGroup.items.map { it.id },
        )
        assertEquals(0, secondGroup.turnIndex)
        assertNull(secondGroup.userItem)
        // Every main thinking/tool item is present in order; none is hidden.
        assertEquals(
            items.filter { WorkDetailsBuilder.isWorkItem(it) }.map { it.id },
            layout.groups.flatMap { group -> group.items.map { it.id } },
        )
        // Update rows stay top-level outside the Work details group, and the
        // final assistant answer stays outside it as well.
        assertEquals(
            listOf(
                "update_3512",
                "work:think_147_1",
                "update_3520",
                "work:think_147_2",
                "asst_147_3",
            ),
            entryKeys(layout),
        )
        assertFalse(firstGroup.isLastGroupInTurn)
        assertTrue(secondGroup.isLastGroupInTurn)
        assertEquals(WorkDetailsGroupStatus.COMPLETED, WorkDetailsBuilder.groupStatus(firstGroup, null, emptyMap(), isCurrentTurn = true))
        assertEquals("Completed", WorkDetailsHeader.headerText(firstGroup, WorkDetailsGroupStatus.COMPLETED, emptyMap(), emptyMap()))
        assertEquals(WorkDetailsGroupStatus.COMPLETED, WorkDetailsBuilder.groupStatus(secondGroup, null, emptyMap(), isCurrentTurn = true))
        assertEquals("Completed", WorkDetailsHeader.headerText(secondGroup, WorkDetailsGroupStatus.COMPLETED, emptyMap(), emptyMap()))
    }

    // ---- Run-woken Agent Teams turns --------------------------------------

    @Test
    fun agentTeamsRunsWithoutHumanPromptsGetTheirOwnGroupsAlongsideUpdateRows() {
        val items = listOf(
            user("user_1", runId = "run_turn_1", createdAt = 10),
            thinking("think_1_1", runId = "run_turn_1", createdAt = 20),
            assistant("asst_1_1", runId = "run_turn_1", createdAt = 30),
            update("update_2", runId = "run_turn_2", createdAt = 40),
            thinking("think_2_1", runId = "run_turn_2", createdAt = 50),
            tool("tool_2", runId = "run_turn_2", createdAt = 60),
            assistant("asst_2_1", runId = "run_turn_2", createdAt = 70),
            update("update_3", runId = "run_turn_3", createdAt = 80),
            thinking("think_3_1", runId = "run_turn_3", createdAt = 90),
            tool("tool_3", runId = "run_turn_3", createdAt = 100),
            assistant("asst_3_1", runId = "run_turn_3", createdAt = 110),
            update("update_4", runId = "run_turn_4", createdAt = 120),
            assistant("asst_4_1", runId = "run_turn_4", createdAt = 130),
            update("update_5", runId = "run_turn_5", createdAt = 140),
            thinking("think_5_1", runId = "run_turn_5", createdAt = 150),
            assistant("asst_5_1", runId = "run_turn_5", createdAt = 160),
            user("user_2", runId = "run_turn_6", createdAt = 170),
            thinking("think_6_1", runId = "run_turn_6", createdAt = 180),
            tool("tool_6", runId = "run_turn_6", createdAt = 190),
        )
        val layout = WorkDetailsBuilder.build(items)

        // Five assistant turns with work: one human-prompted turn, three
        // run-woken Agent Teams turns, an assistant-only run with no group, the
        // next run-woken turn, then the next human-prompted turn.
        assertEquals(5, layout.groups.size)
        assertEquals(6, layout.currentTurnIndex)
        assertEquals(
            listOf(
                listOf("think_1_1"),
                listOf("think_2_1", "tool_2"),
                listOf("think_3_1", "tool_3"),
                listOf("think_5_1"),
                listOf("think_6_1", "tool_6"),
            ),
            layout.groups.map { group -> group.items.map { it.id } },
        )
        assertEquals(listOf("user_1", null, null, null, "user_2"), layout.groups.map { it.userItem?.id })
        assertEquals(listOf(1, 2, 3, 5, 6), layout.groups.map { it.turnIndex })
        assertTrue(layout.groups.all { group -> group.items.mapNotNull { it.runId }.distinct().size <= 1 })

        // Each run's group sits at its own first work item, after that turn's
        // Agent Teams update row and before its answer; update rows stay top-level.
        assertEquals(
            listOf(
                "user_1",
                "work:think_1_1",
                "asst_1_1",
                "update_2",
                "work:think_2_1",
                "asst_2_1",
                "update_3",
                "work:think_3_1",
                "asst_3_1",
                "update_4",
                "asst_4_1",
                "update_5",
                "work:think_5_1",
                "asst_5_1",
                "user_2",
                "work:think_6_1",
            ),
            entryKeys(layout),
        )
        val topLevelIds = layout.entries.filterIsInstance<TranscriptEntry.Item>().map { it.item.id }
        assertTrue(topLevelIds.containsAll(listOf("update_2", "update_3", "update_4", "update_5")))
        assertFalse(topLevelIds.any { id -> items.first { it.id == id }.let(WorkDetailsBuilder::isWorkItem) })
    }

    @Test
    fun agentTeamsRunGroupUsesLiveRunStateAndRealRunTimingWithoutAUserItem() {
        val group = WorkDetailsBuilder.build(
            listOf(
                update("update_2", runId = "run_turn_2", createdAt = 10),
                thinking("think_2_1", runId = "run_turn_2", createdAt = 20, status = "streaming"),
                tool(
                    "tool_2",
                    runId = "run_turn_2",
                    createdAt = 30,
                    status = "running",
                    itemStatus = "running",
                    outputStatus = "running",
                ),
            ),
        ).groups.single()
        assertNull(group.userItem)

        assertEquals(
            WorkDetailsGroupStatus.RUNNING,
            WorkDetailsBuilder.groupStatus(group, ActiveRun("run_turn_2", 20), emptyMap(), isCurrentTurn = true),
        )
        assertEquals(
            "Running commands",
            WorkDetailsHeader.headerText(group, WorkDetailsGroupStatus.RUNNING, emptyMap(), emptyMap()),
        )

        val outcomes = mapOf("run_turn_2" to "finished")
        val timings = mapOf("run_turn_2" to RunTiming(startedAt = 1_000, endedAt = 3_500))
        assertEquals(
            WorkDetailsGroupStatus.COMPLETED,
            WorkDetailsBuilder.groupStatus(group, null, outcomes, isCurrentTurn = true),
        )
        assertEquals(
            "Completed in 2 seconds",
            WorkDetailsHeader.headerText(group, WorkDetailsGroupStatus.COMPLETED, outcomes, timings),
        )
        assertEquals(
            "Stopped",
            WorkDetailsHeader.headerText(group, WorkDetailsGroupStatus.STOPPED, outcomes, timings),
        )
    }

    // ---- ChatController snapshots and live updates ------------------------

    @Test
    fun savedAgentTeamSnapshotAndCacheKeepAllMainThinkingAndTools() = runBlocking {
        val (controller, cache) = controller()
        val items = savedItems()
        controller.onHostEvent(TranscriptEvent(sessionId = "s1", items = items))

        val state = controller.state.value
        assertEquals(savedIds, state.items.map { it.id })
        assertEquals(3, state.items.count { it.kind == "thinking" })
        assertEquals(2, state.items.count { it.kind == "tool" })
        assertEquals(2, state.items.count { it.agentUpdate != null })

        val cached = cache.loadTranscript("c1", "s1")!!
        assertEquals(savedIds, cached.items.map { it.id })
        assertEquals(items.map { it.text }, cached.items.map { it.text })
        assertEquals(2, cached.items.count { it.agentUpdate != null })

        val groups = WorkDetailsBuilder.build(state.items).groups
        assertEquals(2, groups.size)
        assertEquals(5, groups.sumOf { it.items.size })
        assertEquals(
            listOf(
                "think_147_1",
                "tool_call_00_vALnW0KpITAn1zi7oBUs4768",
            ),
            groups[0].items.map { it.id },
        )
        assertEquals(
            listOf(
                "think_147_2",
                "tool_call_00_GUSzpt2cMLmhLaqtzEJV9293",
                "think_147_3",
            ),
            groups[1].items.map { it.id },
        )
    }

    @Test
    fun liveAgentTeamUpdateSnapshotKeepsStreamingThinkingAndAnswerOrdered() = runBlocking {
        val (controller, _) = controller()
        val user = user("user_1", runId = "run_turn_1", createdAt = 100)
        val streamingThink = thinking(
            "think_1_1",
            runId = "run_turn_1",
            createdAt = 110,
            status = "streaming",
            text = "A member report arrived;",
        )
        val streamingAnswer = assistant(
            "asst_1_1",
            runId = "run_turn_1",
            createdAt = 120,
            status = "streaming",
            text = "Working on",
        )
        val update = update("update_1", runId = "run_turn_1", createdAt = 150)

        controller.onHostEvent(TranscriptEvent(sessionId = "s1", items = listOf(user)))
        controller.onHostEvent(
            ItemEvent(
                type = "thinking",
                sessionId = "s1",
                itemId = "think_1_1",
                runId = "run_turn_1",
                item = streamingThink,
                done = false,
            ),
        )
        controller.onHostEvent(
            ItemEvent(
                type = "assistant",
                sessionId = "s1",
                itemId = "asst_1_1",
                runId = "run_turn_1",
                item = streamingAnswer,
                done = false,
            ),
        )
        assertEquals(
            listOf("user_1", "think_1_1", "asst_1_1"),
            controller.state.value.items.map { it.id },
        )

        // The host publishes a full transcript snapshot when the Agent Teams
        // update lands mid-stream; thinking/answer keep their stream start time
        // and stay ahead of the update row.
        controller.onHostEvent(TranscriptEvent(sessionId = "s1", items = listOf(user, streamingThink, streamingAnswer, update)))
        assertEquals(
            listOf("user_1", "think_1_1", "asst_1_1", "update_1"),
            controller.state.value.items.map { it.id },
        )

        // Durable commit events arrive as done item updates with the same
        // createdAt; the rows update in place and remain ordered.
        controller.onHostEvent(
            ItemEvent(
                type = "thinking",
                sessionId = "s1",
                itemId = "think_1_1",
                runId = "run_turn_1",
                item = streamingThink.copy(
                    text = "A member report arrived; schedule the next follow-up task.",
                    status = "complete",
                ),
                done = true,
            ),
        )
        controller.onHostEvent(
            ItemEvent(
                type = "assistant",
                sessionId = "s1",
                itemId = "asst_1_1",
                runId = "run_turn_1",
                item = streamingAnswer.copy(text = "Working on the follow-up.", status = "complete"),
                done = true,
            ),
        )
        val state = controller.state.value
        assertEquals(listOf("user_1", "think_1_1", "asst_1_1", "update_1"), state.items.map { it.id })
        assertEquals(
            "A member report arrived; schedule the next follow-up task.",
            state.items.first { it.id == "think_1_1" }.text,
        )
        assertEquals("Working on the follow-up.", state.items.first { it.id == "asst_1_1" }.text)
        assertEquals("complete", state.items.first { it.id == "think_1_1" }.status)
        assertEquals("complete", state.items.first { it.id == "asst_1_1" }.status)

        val layout = WorkDetailsBuilder.build(state.items)
        val group = layout.groups.single()
        assertEquals(listOf("think_1_1"), group.items.map { it.id })
        assertEquals("user_1", group.userItem?.id)
        assertEquals(listOf("user_1", "work:think_1_1", "asst_1_1", "update_1"), entryKeys(layout))
    }

    @Test
    fun liveAgentTeamsRunWokenWithoutAHumanPromptStartsANewWorkGroupForItsToolCalls() = runBlocking {
        val (controller, _) = controller()
        val items = listOf(
            user("user_1", runId = "run_turn_1", createdAt = 100),
            thinking("think_1_1", runId = "run_turn_1", createdAt = 110),
            update("update_2", runId = "run_turn_2", createdAt = 120),
            thinking("think_2_1", runId = "run_turn_2", createdAt = 130, status = "streaming"),
            tool(
                "tool_2",
                runId = "run_turn_2",
                createdAt = 140,
                status = "running",
                itemStatus = "running",
                outputStatus = "running",
                output = "partial output",
            ),
        )
        controller.onHostEvent(TranscriptEvent(sessionId = "s1", items = items))

        val layout = WorkDetailsBuilder.build(controller.state.value.items)
        assertEquals(
            listOf(listOf("think_1_1"), listOf("think_2_1", "tool_2")),
            layout.groups.map { group -> group.items.map { it.id } },
        )
        assertEquals(listOf("user_1", null), layout.groups.map { it.userItem?.id })
        assertEquals(
            listOf("user_1", "work:think_1_1", "update_2", "work:think_2_1"),
            entryKeys(layout),
        )
        // The run-woken turn is active and exposes its live tool activity.
        val current = layout.groups.last()
        assertEquals(
            WorkDetailsGroupStatus.RUNNING,
            WorkDetailsBuilder.groupStatus(current, ActiveRun("run_turn_2", 130), emptyMap(), isCurrentTurn = true),
        )
        assertEquals(
            "Running commands",
            WorkDetailsHeader.headerText(current, WorkDetailsGroupStatus.RUNNING, emptyMap(), emptyMap()),
        )
    }
}
