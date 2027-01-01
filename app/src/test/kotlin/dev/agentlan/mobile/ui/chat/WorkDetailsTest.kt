package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.TurnTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Pure JVM tests for Work details grouping, statuses, settings matrix and collapse timing. */
class WorkDetailsTest {

    private fun user(id: String, turn: TurnTiming? = null, runId: String? = null) =
        TranscriptItem(id = id, role = "user", kind = "message", text = "prompt $id", turn = turn, runId = runId)
    private fun assistant(id: String, status: String = "complete", runId: String? = null) =
        TranscriptItem(id = id, role = "assistant", kind = "message", text = "answer $id", status = status, runId = runId)

    private fun thinking(
        id: String,
        status: String = "complete",
        text: String = "reasoning $id",
        runId: String? = null,
    ) = TranscriptItem(id = id, role = "assistant", kind = "thinking", text = text, status = status, runId = runId)

    private fun tool(
        id: String,
        status: String? = "completed",
        output: String = "out $id",
        itemStatus: String? = null,
        runId: String? = null,
        outputStatus: String? = status,
        name: String = "bash",
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = output,
        status = itemStatus,
        runId = runId,
        tool = ToolState(callId = "call_$id", name = name, output = output, status = outputStatus),
    )

    private fun notice(id: String) = TranscriptItem(id = id, role = "assistant", kind = "notice", text = "notice $id")

    private fun update(id: String, runId: String? = null) = TranscriptItem(
        id = id,
        role = "system",
        kind = "notice",
        text = "Team update",
        status = "complete",
        runId = runId,
        agentUpdate = AgentUpdate(
            family = "agentTeam",
            type = "memberMessage",
            title = "Agent Teams message",
            label = "reviewer",
        ),
    )

    private fun planItem(id: String, runId: String? = null) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = "plan",
        status = "complete",
        runId = runId,
        tool = ToolState(
            callId = "call_$id",
            name = "exit_plan_mode",
            input = buildJsonObject { put("plan", "# Ship it\n\n- step one") },
            output = "plan",
            status = "completed",
        ),
    )

    private fun plan(
        layout: WorkDetailsLayout,
        foldedReplies: FoldedReplies = FoldedReplies.FINAL,
        mode: WorkDetailsMode = WorkDetailsMode.DETAILED,
        timing: CollapseTiming = CollapseTiming.ON_COMPLETION,
        activeRun: ActiveRun? = null,
        runOutcomes: Map<String, String> = emptyMap(),
        expandedGroupKeys: Set<String> = emptySet(),
    ) = WorkDetailsFold.plan(
        layout = layout,
        foldedReplies = foldedReplies,
        mode = mode,
        timing = timing,
        activeRun = activeRun,
        runOutcomes = runOutcomes,
        expandedGroupKeys = expandedGroupKeys,
    )

    // ---- Layout and grouping ------------------------------------------------

    @Test
    fun splitGroupsAtNonWorkItemsInChronologicalOrderWithinATurn() {
        val items = listOf(
            user("u1"),
            thinking("th1"),
            assistant("a1"),
            tool("t1"),
            assistant("a2"),
            notice("n1"),
            tool("t2"),
            thinking("th2"),
            user("u2"),
            thinking("th3"),
            assistant("a3"),
        )
        val layout = WorkDetailsBuilder.build(items)
        assertEquals(4, layout.groups.size)
        assertEquals("th1", layout.groups[0].key)
        assertEquals(listOf("th1"), layout.groups[0].items.map { it.id })
        assertEquals(1, layout.groups[0].turnIndex)
        assertFalse(layout.groups[0].isLastGroupInTurn)
        assertEquals("t1", layout.groups[1].key)
        assertEquals(listOf("t1"), layout.groups[1].items.map { it.id })
        assertFalse(layout.groups[1].isLastGroupInTurn)
        assertEquals("t2", layout.groups[2].key)
        assertEquals(listOf("t2", "th2"), layout.groups[2].items.map { it.id })
        assertEquals(1, layout.groups[2].turnIndex)
        assertTrue(layout.groups[2].isLastGroupInTurn)
        assertEquals("th3", layout.groups[3].key)
        assertEquals(listOf("th3"), layout.groups[3].items.map { it.id })
        assertEquals(2, layout.groups[3].turnIndex)
        assertTrue(layout.groups[3].isLastGroupInTurn)
        assertEquals(2, layout.currentTurnIndex)

        // Top-level: u1, group(th1), a1, group(t1), a2, n1, group(t2), u2, group(th3), a3.
        assertEquals(10, layout.entries.size)
        assertTrue(layout.entries[0] is TranscriptEntry.Item && (layout.entries[0] as TranscriptEntry.Item).item.id == "u1")
        assertTrue(layout.entries[1] is TranscriptEntry.WorkGroup && (layout.entries[1] as TranscriptEntry.WorkGroup).group.key == "th1")
        assertEquals("a1", (layout.entries[2] as TranscriptEntry.Item).item.id)
        assertTrue(layout.entries[3] is TranscriptEntry.WorkGroup && (layout.entries[3] as TranscriptEntry.WorkGroup).group.key == "t1")
        assertEquals(listOf("a2", "n1"), layout.entries.subList(4, 6).map { (it as TranscriptEntry.Item).item.id })
        assertTrue(layout.entries[6] is TranscriptEntry.WorkGroup && (layout.entries[6] as TranscriptEntry.WorkGroup).group.key == "t2")
        assertTrue(layout.entries[7] is TranscriptEntry.Item && (layout.entries[7] as TranscriptEntry.Item).item.id == "u2")
        assertTrue(layout.entries[8] is TranscriptEntry.WorkGroup && (layout.entries[8] as TranscriptEntry.WorkGroup).group.key == "th3")
        assertTrue(layout.entries[9] is TranscriptEntry.Item && (layout.entries[9] as TranscriptEntry.Item).item.id == "a3")

        // No thinking/tool item remains a top-level entry, and assistant messages are never members.
        val topLevelIds = layout.entries.filterIsInstance<TranscriptEntry.Item>().map { it.item.id }
        assertFalse(topLevelIds.any { it in setOf("th1", "t1", "t2", "th2", "th3") })
        assertFalse(layout.groups.any { group -> group.items.any { it.kind == "message" } })
    }

    @Test
    fun singleWorkItemStillGetsOneGroupAndTurnWithoutWorkHasNoGroup() {
        val single = WorkDetailsBuilder.build(listOf(user("u1"), tool("t1"), assistant("a1")))
        assertEquals(1, single.groups.size)
        assertEquals("t1", single.groups[0].key)
        assertTrue(single.entries[1] is TranscriptEntry.WorkGroup)

        val none = WorkDetailsBuilder.build(listOf(user("u1"), assistant("a1"), notice("n1")))
        assertTrue(none.groups.isEmpty())
        assertEquals(listOf("u1", "a1", "n1"), none.entries.map { (it as TranscriptEntry.Item).item.id })
    }

    @Test
    fun agentUpdateNoticeRowsStayTopLevelAndAreNeverWorkItems() {
        val updateNotice = TranscriptItem(
            id = "update_1",
            role = "system",
            kind = "notice",
            text = "Team created\nMembers and tasks follow",
            status = "complete",
            agentUpdate = AgentUpdate(
                family = "agentTeam",
                type = "teamCreated",
                title = "Agent team created",
                label = "Review Team",
            ),
        )
        assertFalse(WorkDetailsBuilder.isWorkItem(updateNotice))

        val layout = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1"),
                updateNotice,
                notice("n1"),
                tool("t1"),
                assistant("a1"),
            ),
        )
        // Work details still contain only thinking/tool; the agent update splits
        // the groups and stays a top-level item in its original relative position.
        assertEquals(2, layout.groups.size)
        assertEquals(listOf("th1"), layout.groups[0].items.map { it.id })
        assertEquals(listOf("t1"), layout.groups[1].items.map { it.id })
        assertTrue(layout.entries[1] is TranscriptEntry.WorkGroup)
        assertEquals("update_1", (layout.entries[2] as TranscriptEntry.Item).item.id)
        assertEquals("n1", (layout.entries[3] as TranscriptEntry.Item).item.id)
        assertTrue(layout.entries[4] is TranscriptEntry.WorkGroup)
        assertEquals("a1", (layout.entries[5] as TranscriptEntry.Item).item.id)
        assertTrue(
            layout.entries.filterIsInstance<TranscriptEntry.Item>()
                .any { it.item.id == "update_1" && it.item.agentUpdate?.type == "teamCreated" },
        )
    }

    @Test
    fun leadingTurnBeforeFirstUserMessageFormsAGroup() {
        val layout = WorkDetailsBuilder.build(listOf(thinking("th0"), user("u1"), tool("t1"), assistant("a1")))
        assertEquals(2, layout.groups.size)
        assertEquals("th0", layout.groups[0].key)
        assertEquals(0, layout.groups[0].turnIndex)
        assertEquals("t1", layout.groups[1].key)
        assertEquals(1, layout.groups[1].turnIndex)
        assertTrue(layout.entries[0] is TranscriptEntry.WorkGroup)
        assertTrue(layout.entries[1] is TranscriptEntry.Item && (layout.entries[1] as TranscriptEntry.Item).item.id == "u1")
        assertTrue(layout.entries[2] is TranscriptEntry.WorkGroup)
        assertTrue(layout.entries[3] is TranscriptEntry.Item && (layout.entries[3] as TranscriptEntry.Item).item.id == "a1")
    }

    @Test
    fun groupKeyIsTheFirstWorkItemAndStableWhenLaterItemsAppend() {
        val before = WorkDetailsBuilder.build(listOf(user("u1"), thinking("th1", runId = "r1"), assistant("a1")))
        val after = WorkDetailsBuilder.build(
            listOf(user("u1"), thinking("th1", runId = "r1"), tool("t1", runId = "r1"), assistant("a1")),
        )
        assertEquals("th1", before.groups.single().key)
        assertEquals("th1", after.groups.single().key)
        assertEquals(listOf("th1", "t1"), after.groups.single().items.map { it.id })
    }

    // ---- Group status -------------------------------------------------------

    @Test
    fun liveRunStatusComesFromTheActiveRunAndTerminalOutcome() {
        val group = WorkDetailsBuilder.build(listOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"))).groups.single()
        val active = ActiveRun("r1", 1)
        assertEquals(
            WorkDetailsGroupStatus.RUNNING,
            WorkDetailsBuilder.groupStatus(group, active, emptyMap(), isCurrentTurn = true),
        )
        assertEquals(
            WorkDetailsGroupStatus.COMPLETED,
            WorkDetailsBuilder.groupStatus(group, null, mapOf("r1" to "finished"), isCurrentTurn = true),
        )
        assertEquals(
            WorkDetailsGroupStatus.FAILED,
            WorkDetailsBuilder.groupStatus(group, null, mapOf("r1" to "error"), isCurrentTurn = true),
        )
        assertEquals(
            WorkDetailsGroupStatus.STOPPED,
            WorkDetailsBuilder.groupStatus(group, null, mapOf("r1" to "stopped"), isCurrentTurn = true),
        )
    }

    @Test
    fun currentTurnGroupWithoutRunIdIsRunningWhileARunIsActive() {
        val group = WorkDetailsBuilder.build(listOf(user("u1"), tool("t1", status = "completed"))).groups.single()
        assertEquals(
            WorkDetailsGroupStatus.RUNNING,
            WorkDetailsBuilder.groupStatus(group, ActiveRun("r9", 1), emptyMap(), isCurrentTurn = true),
        )
        // An earlier turn's group is not treated as the active run.
        assertEquals(
            WorkDetailsGroupStatus.COMPLETED,
            WorkDetailsBuilder.groupStatus(group, ActiveRun("r9", 1), emptyMap(), isCurrentTurn = false),
        )
    }

    @Test
    fun historyStatusUsesMemberLifecycleAndIgnoresToolOutputError() {
        fun statusOf(vararg items: TranscriptItem): WorkDetailsGroupStatus {
            val layout = WorkDetailsBuilder.build(listOf(user("u1")) + items.toList())
            return WorkDetailsBuilder.groupStatus(layout.groups.single(), null, emptyMap(), isCurrentTurn = false)
        }
        assertEquals(WorkDetailsGroupStatus.RUNNING, statusOf(thinking("th1", status = "streaming")))
        assertEquals(WorkDetailsGroupStatus.RUNNING, statusOf(tool("t1", status = "running", itemStatus = "running")))
        assertEquals(WorkDetailsGroupStatus.FAILED, statusOf(thinking("th1", status = "failed")))
        assertEquals(WorkDetailsGroupStatus.STOPPED, statusOf(tool("t1", status = "stopped", itemStatus = "stopped")))
        assertEquals(WorkDetailsGroupStatus.COMPLETED, statusOf(thinking("th1"), tool("t1")))
        // A recovered tool failure (tool output Error, item completed) does not fail the group.
        assertEquals(
            WorkDetailsGroupStatus.COMPLETED,
            statusOf(tool("t1", status = "error", itemStatus = "completed", outputStatus = "error")),
        )
        // Running wins over failed/stopped, failed wins over stopped.
        assertEquals(
            WorkDetailsGroupStatus.RUNNING,
            statusOf(thinking("th1", status = "failed"), tool("t1", status = "running", itemStatus = "running")),
        )
        assertEquals(
            WorkDetailsGroupStatus.FAILED,
            statusOf(thinking("th1", status = "failed"), tool("t1", status = "stopped", itemStatus = "stopped")),
        )
    }

    // ---- Turn timing and DSH header -----------------------------------------

    @Test
    fun groupsCarryTheStartingUserItemAndItsTurnTiming() {
        val layout = WorkDetailsBuilder.build(
            listOf(
                thinking("th0"),
                user("u1", TurnTiming(startedAt = 100, endedAt = 200, status = "finished")),
                thinking("th1"),
                assistant("a1"),
                user("u2", TurnTiming(startedAt = 300, status = "running")),
                tool("t1"),
            ),
        )
        assertEquals(3, layout.groups.size)
        // Leading work before any user message has no timing owner.
        assertEquals(null, layout.groups[0].userItem)
        assertEquals("u1", layout.groups[1].userItem?.id)
        assertEquals(TurnTiming(100, 200, "finished"), layout.groups[1].userItem?.turn)
        assertEquals("u2", layout.groups[2].userItem?.id)
        assertEquals(300L, layout.groups[2].userItem?.turn?.startedAt)
        assertEquals("running", layout.groups[2].userItem?.turn?.status)
    }

    @Test
    fun turnStatusIsAuthoritativeForHistoryGroupStatus() {
        fun status(turn: TurnTiming?): WorkDetailsGroupStatus {
            val layout = WorkDetailsBuilder.build(listOf(user("u1", turn), thinking("th1", status = "complete")))
            return WorkDetailsBuilder.groupStatus(layout.groups.single(), null, emptyMap(), isCurrentTurn = false)
        }
        assertEquals(WorkDetailsGroupStatus.COMPLETED, status(TurnTiming(100, 200, "finished")))
        assertEquals(WorkDetailsGroupStatus.STOPPED, status(TurnTiming(100, 200, "stopped")))
        assertEquals(WorkDetailsGroupStatus.FAILED, status(TurnTiming(100, 200, "error")))
        assertEquals(WorkDetailsGroupStatus.RUNNING, status(TurnTiming(100, null, "running")))
        // Without a turn block the member lifecycle still decides history status.
        assertEquals(WorkDetailsGroupStatus.COMPLETED, status(null))

        // A terminal live outcome wins over a stale running turn block.
        val live = WorkDetailsBuilder.build(
            listOf(
                user("u1", TurnTiming(100, null, "running")),
                thinking("th1", status = "streaming", runId = "r1"),
            ),
        )
        assertEquals(
            WorkDetailsGroupStatus.COMPLETED,
            WorkDetailsBuilder.groupStatus(live.groups.single(), null, mapOf("r1" to "finished"), isCurrentTurn = true),
        )
    }

    @Test
    fun dshHeaderShowsLiveActivityTitleForRunningGroups() {
        fun header(vararg items: TranscriptItem): String {
            val group = WorkDetailsBuilder.build(items.toList()).groups.single()
            return WorkDetailsHeader.headerText(
                group = group,
                status = WorkDetailsGroupStatus.RUNNING,
                runOutcomes = emptyMap(),
                runTimings = emptyMap(),
            )
        }
        val streamingThinking = thinking("th1", status = "streaming", runId = "r1")
        // No running tool: analyzing the request (streaming or just before a tool).
        assertEquals("Analyzing the request", header(user("u1"), streamingThinking))
        assertEquals(
            "Analyzing the request",
            header(user("u1"), thinking("th1", status = "complete", runId = "r1")),
        )
        // Latest running tool's category wins.
        assertEquals(
            "Running commands",
            header(
                user("u1"),
                streamingThinking,
                tool("t1", status = "running", itemStatus = "running", runId = "r1", name = "bash"),
            ),
        )
        assertEquals(
            "Searching the web",
            header(
                user("u1"),
                tool("t1", status = "running", itemStatus = "running", runId = "r1", name = "bash"),
                tool("t2", status = "running", itemStatus = "running", runId = "r1", name = "web_search"),
            ),
        )
        // Completed tools do not count as running; fall back to analyzing.
        assertEquals(
            "Analyzing the request",
            header(
                user("u1"),
                streamingThinking,
                tool("t1", status = "completed", itemStatus = "complete", runId = "r1", name = "bash"),
            ),
        )
    }

    @Test
    fun dshHeaderMapsToolNamesToActivityCategories() {
        for (name in listOf(
            "bash", "pwsh", "exec_command", "write_stdin", "terminal_exec", "BASH",
            "job_kill", "job_list", "job_output", "user_terminal_list", "user_terminal_read",
        )) {
            assertEquals("Running commands", WorkDetailsHeader.toolActivityTitle(name))
        }
        assertEquals("Reading files", WorkDetailsHeader.toolActivityTitle("read"))
        for (name in listOf("read_image", "view_image")) {
            assertEquals("Reading images", WorkDetailsHeader.toolActivityTitle(name))
        }
        assertEquals("Writing files", WorkDetailsHeader.toolActivityTitle("write"))
        for (name in listOf("edit", "apply_patch")) {
            assertEquals("Editing files", WorkDetailsHeader.toolActivityTitle(name))
        }
        for (name in listOf("grep", "glob", "code_inspect", "workspace_inspect")) {
            assertEquals("Searching code", WorkDetailsHeader.toolActivityTitle(name))
        }
        assertEquals("Running code", WorkDetailsHeader.toolActivityTitle("run_code"))
        assertEquals("Searching the web", WorkDetailsHeader.toolActivityTitle("web_search"))
        assertEquals("Visiting web pages", WorkDetailsHeader.toolActivityTitle("web_fetch"))
        for (name in listOf(
            "subagent", "subagent_explore", "subagent_fork", "subagent_oar",
            "list_subagent_models", "list_agents", "send_message", "wait_agent",
            "interrupt_agent", "session_send_message",
            "team_task_create", "team_task_get", "team_task_list", "team_task_update",
        )) {
            assertEquals("Coordinating subagents", WorkDetailsHeader.toolActivityTitle(name))
        }
        for (name in listOf("todo_write", "create_goal", "update_goal", "get_goal")) {
            assertEquals("Updating the plan", WorkDetailsHeader.toolActivityTitle(name))
        }
        for (name in listOf("ask_user_question", "request_user_input")) {
            assertEquals("Waiting for your action", WorkDetailsHeader.toolActivityTitle(name))
        }
        for (name in listOf("unknown_tool", "inspect", "", null)) {
            assertEquals("Calling tools", WorkDetailsHeader.toolActivityTitle(name))
        }
    }

    @Test
    fun dshHeaderShowsCompletedInDurationFromHistoryTurnTiming() {
        fun header(turn: TurnTiming?): String {
            val layout = WorkDetailsBuilder.build(listOf(user("u1", turn), thinking("th1", runId = "r1")))
            val group = layout.groups.single()
            val status = WorkDetailsBuilder.groupStatus(group, null, emptyMap(), isCurrentTurn = false)
            return WorkDetailsHeader.headerText(group, status, emptyMap(), emptyMap())
        }
        assertEquals("Completed in 5 seconds", header(TurnTiming(1_000, 6_000, "finished")))
        // elapsed = max(1000, endedAt - startedAt): sub-second gaps clamp to one second.
        assertEquals("Completed in 1 second", header(TurnTiming(1_000, 1_000, "finished")))
        assertEquals("Completed in 1 second", header(TurnTiming(1_000, 1_500, "finished")))
        assertEquals("Completed in 1 minute 0 seconds", header(TurnTiming(1_000, 61_000, "finished")))
        assertEquals("Completed in 1 hour 2 minutes 3 seconds", header(TurnTiming(1_000, 3_724_000, "finished")))
        // Stopped/error show labels with no duration.
        assertEquals("Stopped", header(TurnTiming(1_000, 6_000, "stopped")))
        assertEquals("Failed", header(TurnTiming(1_000, 6_000, "error")))
        // Finished without both real timestamps shows the neutral label, never a fake duration.
        assertEquals("Completed", header(TurnTiming(1_000, null, "finished")))
        assertEquals("Completed", header(TurnTiming(null, 6_000, "finished")))
        assertEquals("Completed", header(null))
    }

    @Test
    fun dshHeaderPrefersTurnStartAndUsesLiveRunEndForCompletedTurn() {
        // DSH run.startedAt is prompt acceptance; the user item's turn.startedAt
        // is the exact turn start and must win once it has arrived.
        val withTurn = WorkDetailsBuilder.build(
            listOf(
                user("u1", TurnTiming(startedAt = 1_000, status = "running")),
                thinking("th1", status = "streaming", runId = "r1"),
            ),
        ).groups.single()
        val outcomes = mapOf("r1" to "finished")
        val timings = mapOf("r1" to RunTiming(startedAt = 500, endedAt = 6_500))
        assertEquals(
            WorkDetailsGroupStatus.COMPLETED,
            WorkDetailsBuilder.groupStatus(withTurn, null, outcomes, isCurrentTurn = true),
        )
        // turn.startedAt 1000 -> terminal run endedAt 6500 = 5.5s -> 5 seconds.
        assertEquals(
            "Completed in 5 seconds",
            WorkDetailsHeader.headerText(withTurn, WorkDetailsGroupStatus.COMPLETED, outcomes, timings),
        )

        // Until the turn block arrives, fall back to the run's host startedAt.
        val withoutTurn = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1", status = "streaming", runId = "r1"),
            ),
        ).groups.single()
        assertEquals(
            "Completed in 6 seconds",
            WorkDetailsHeader.headerText(withoutTurn, WorkDetailsGroupStatus.COMPLETED, outcomes, timings),
        )

        // A finished history turn uses its own persisted end boundary.
        val history = WorkDetailsBuilder.build(
            listOf(
                user("u1", TurnTiming(startedAt = 1_000, endedAt = 8_000, status = "finished")),
                thinking("th1", runId = "r1"),
            ),
        ).groups.single()
        assertEquals(
            "Completed in 7 seconds",
            WorkDetailsHeader.headerText(history, WorkDetailsGroupStatus.COMPLETED, outcomes, timings),
        )
    }

    @Test
    fun dshHeaderNeverFabricatesDurationFromMissingTiming() {
        val noTurnLive = WorkDetailsBuilder.build(
            listOf(user("u1"), thinking("th1", status = "streaming", runId = "r1")),
        ).groups.single()
        val outcomes = mapOf("r1" to "finished")
        // Run finished (status finished) but the host never reported a start.
        assertEquals(
            "Completed",
            WorkDetailsHeader.headerText(
                noTurnLive,
                WorkDetailsGroupStatus.COMPLETED,
                outcomes,
                mapOf("r1" to RunTiming(startedAt = null, endedAt = 6_000)),
            ),
        )
        // Missing end boundary on a finished turn.
        assertEquals(
            "Completed",
            WorkDetailsHeader.headerText(
                noTurnLive,
                WorkDetailsGroupStatus.COMPLETED,
                outcomes,
                mapOf("r1" to RunTiming(startedAt = 1_000, endedAt = null)),
            ),
        )
        // Error turn with complete members stays Failed, never Completed in.
        val errorTurn = WorkDetailsBuilder.build(
            listOf(
                user("u1", TurnTiming(startedAt = 1_000, endedAt = 2_000, status = "error")),
                thinking("th1", status = "complete"),
            ),
        ).groups.single()
        val errorStatus = WorkDetailsBuilder.groupStatus(errorTurn, null, emptyMap(), isCurrentTurn = false)
        assertEquals(WorkDetailsGroupStatus.FAILED, errorStatus)
        assertEquals(
            "Failed",
            WorkDetailsHeader.headerText(errorTurn, errorStatus, emptyMap(), emptyMap()),
        )
    }

    @Test
    fun dshHeaderToneMarksOnlyLiveActivityAndNeverSettledSuccessOrFailure() {
        assertEquals(WorkDetailsHeader.Tone.ACTIVE, WorkDetailsHeader.tone(WorkDetailsGroupStatus.RUNNING))
        // Completed, failed and stopped headers stay neutral: the collapsed header
        // is never marked as a success or failure status colour.
        for (status in listOf(
            WorkDetailsGroupStatus.COMPLETED,
            WorkDetailsGroupStatus.FAILED,
            WorkDetailsGroupStatus.STOPPED,
        )) {
            assertEquals("status $status", WorkDetailsHeader.Tone.NEUTRAL, WorkDetailsHeader.tone(status))
        }
    }

    @Test
    fun dshDurationFormattingCoversSecondsMinutesAndHours() {
        assertEquals("1 second", WorkDetailsHeader.formatDuration(1_000))
        assertEquals("5 seconds", WorkDetailsHeader.formatDuration(5_000))
        assertEquals("59 seconds", WorkDetailsHeader.formatDuration(59_999))
        assertEquals("1 minute 0 seconds", WorkDetailsHeader.formatDuration(60_000))
        assertEquals("1 minute 1 second", WorkDetailsHeader.formatDuration(61_000))
        assertEquals("59 minutes 59 seconds", WorkDetailsHeader.formatDuration(3_599_000))
        assertEquals("1 hour 0 minutes 0 seconds", WorkDetailsHeader.formatDuration(3_600_000))
        assertEquals("1 hour 2 minutes 3 seconds", WorkDetailsHeader.formatDuration(3_723_000))
        assertEquals("1 hour 1 minute 1 second", WorkDetailsHeader.formatDuration(3_661_000))
    }

    // ---- State machine helpers ---------------------------------------------

    private fun layoutOf(vararg items: TranscriptItem) = WorkDetailsBuilder.build(items.toList())
    private fun statusOf(group: WorkDetailsGroup, layout: WorkDetailsLayout, activeRun: ActiveRun?, outcomes: Map<String, String>) =
        WorkDetailsBuilder.groupStatus(group, activeRun, outcomes, group.turnIndex == layout.currentTurnIndex)

    private fun expanded(
        state: WorkDetailsUiState,
        layout: WorkDetailsLayout,
        mode: WorkDetailsMode,
        activeRun: ActiveRun? = null,
        outcomes: Map<String, String> = emptyMap(),
    ): Boolean {
        val group = layout.groups.single()
        val status = statusOf(group, layout, activeRun, outcomes)
        return WorkDetailsStateMachine.isGroupExpanded(state, group.key, status, mode)
    }

    @Test
    fun historyGroupsStartCollapsedExceptVerbose() {
        val layout = layoutOf(user("u1"), thinking("th1"), tool("t1"), assistant("a1"))
        for (mode in WorkDetailsMode.entries) {
            val state = WorkDetailsStateMachine.reduce(
                WorkDetailsUiState(),
                layout,
                mode,
                CollapseTiming.ON_COMPLETION,
                activeRun = null,
                runOutcomes = emptyMap(),
                promptSubmitCount = 0,
            )
            assertEquals("mode $mode", mode == WorkDetailsMode.VERBOSE, expanded(state, layout, mode))
            // Rows are expanded by default only in Verbose.
            assertEquals(
                "mode $mode row",
                mode == WorkDetailsMode.VERBOSE,
                WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", mode),
            )
        }
    }

    @Test
    fun runningGroupFollowsEachModesRunningRule() {
        val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        val expected = mapOf(
            WorkDetailsMode.COMPACT to false,
            WorkDetailsMode.STANDARD to true,
            WorkDetailsMode.DETAILED to true,
            WorkDetailsMode.VERBOSE to true,
        )
        for ((mode, isExpanded) in expected) {
            val state = WorkDetailsStateMachine.reduce(
                WorkDetailsUiState(),
                layout,
                mode,
                CollapseTiming.ON_COMPLETION,
                activeRun = active,
                runOutcomes = emptyMap(),
                promptSubmitCount = 0,
            )
            assertEquals("mode $mode", isExpanded, expanded(state, layout, mode, active))
        }
    }

    @Test
    fun chatOpenedWhileRunIsActiveKeepsHistoryCollapsedAndActiveTurnPerMode() {
        val layout = layoutOf(
            user("u1"), thinking("th1", runId = "r0"), assistant("a1"),
            user("u2"), thinking("th2", status = "streaming", runId = "r1"),
        )
        val active = ActiveRun("r1", 1)
        val state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        val history = layout.groups[0]
        val current = layout.groups[1]
        val historyStatus = statusOf(history, layout, active, emptyMap())
        val currentStatus = statusOf(current, layout, active, emptyMap())
        assertEquals(WorkDetailsGroupStatus.COMPLETED, historyStatus)
        assertEquals(WorkDetailsGroupStatus.RUNNING, currentStatus)
        assertFalse(WorkDetailsStateMachine.isGroupExpanded(state, history.key, historyStatus, WorkDetailsMode.DETAILED))
        assertTrue(WorkDetailsStateMachine.isGroupExpanded(state, current.key, currentStatus, WorkDetailsMode.DETAILED))

        val compact = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.COMPACT,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertFalse(WorkDetailsStateMachine.isGroupExpanded(compact, history.key, historyStatus, WorkDetailsMode.COMPACT))
        assertFalse(WorkDetailsStateMachine.isGroupExpanded(compact, current.key, currentStatus, WorkDetailsMode.COMPACT))
    }

    @Test
    fun manualGroupToggleOpensAndCollapsesAndResetsMemberRows() {
        val layout = layoutOf(user("u1"), thinking("th1"), assistant("a1"))
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = null,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED))
        state = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = false, mode = WorkDetailsMode.DETAILED)
        assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED))
        state = WorkDetailsStateMachine.toggleMember(state, "th1", "th1", currentlyExpanded = false, mode = WorkDetailsMode.DETAILED)
        assertTrue(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.DETAILED))
        // Toggling the group closed resets the member rows.
        state = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = true, mode = WorkDetailsMode.DETAILED)
        assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED))
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.DETAILED))
        // Reopening shows rows collapsed again.
        state = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = false, mode = WorkDetailsMode.DETAILED)
        assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED))
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.DETAILED))
    }

    @Test
    fun verboseGroupCannotBeCollapsedAndMemberStatePersistsThroughPrompt() {
        val layout = layoutOf(user("u1"), thinking("th1", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.VERBOSE,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.VERBOSE, active))
        assertTrue(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.VERBOSE))
        val unchanged = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = true, mode = WorkDetailsMode.VERBOSE)
        assertEquals(state, unchanged)
        // Manually collapsing a member row in Verbose persists.
        state = WorkDetailsStateMachine.toggleMember(state, "th1", "th1", currentlyExpanded = true, mode = WorkDetailsMode.VERBOSE)
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.VERBOSE))
        // Completion never auto-collapses Verbose; member state stays.
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.VERBOSE,
            CollapseTiming.ON_COMPLETION,
            activeRun = null,
            runOutcomes = mapOf("r1" to "finished"),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.VERBOSE, outcomes = mapOf("r1" to "finished")))
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.VERBOSE))
        // Next prompt also does not collapse Verbose or reset its member rows.
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.VERBOSE,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = mapOf("r1" to "finished"),
            promptSubmitCount = 1,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.VERBOSE, outcomes = mapOf("r1" to "finished")))
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.VERBOSE))
    }

    // ---- Collapse timing ----------------------------------------------------

    @Test
    fun onCompletionAutoCollapsesEveryNonVerboseModeIncludingManualOpenAndResetsMembers() {
        for (mode in listOf(WorkDetailsMode.COMPACT, WorkDetailsMode.STANDARD, WorkDetailsMode.DETAILED)) {
            val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
            val active = ActiveRun("r1", 1)
            var state = WorkDetailsStateMachine.reduce(
                WorkDetailsUiState(),
                layout,
                mode,
                CollapseTiming.ON_COMPLETION,
                activeRun = active,
                runOutcomes = emptyMap(),
                promptSubmitCount = 0,
            )
            // Open the group (Compact) or keep it open, and expand a member row.
            val wasExpanded = expanded(state, layout, mode, active)
            if (!wasExpanded) {
                state = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = false, mode = mode)
            }
            state = WorkDetailsStateMachine.toggleMember(state, "th1", "th1", currentlyExpanded = false, mode = mode)
            assertTrue(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", mode))

            val outcomes = mapOf("r1" to "finished")
            state = WorkDetailsStateMachine.reduce(
                state,
                layout,
                mode,
                CollapseTiming.ON_COMPLETION,
                activeRun = null,
                runOutcomes = outcomes,
                promptSubmitCount = 0,
            )
            assertEquals("mode $mode", WorkDetailsGroupStatus.COMPLETED, statusOf(layout.groups.single(), layout, null, outcomes))
            assertFalse("mode $mode should auto-collapse", expanded(state, layout, mode, outcomes = outcomes))
            assertFalse("mode $mode resets member rows", WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", mode))
        }
    }

    @Test
    fun errorAndStoppedTerminalEventsAlsoCollapseOnCompletion() {
        for ((outcome, status) in listOf(
            "error" to WorkDetailsGroupStatus.FAILED,
            "stopped" to WorkDetailsGroupStatus.STOPPED,
        )) {
            val layout = layoutOf(user("u1"), tool("t1", status = "running", runId = "r1"), assistant("a1"))
            val active = ActiveRun("r1", 1)
            var state = WorkDetailsStateMachine.reduce(
                WorkDetailsUiState(),
                layout,
                WorkDetailsMode.DETAILED,
                CollapseTiming.ON_COMPLETION,
                activeRun = active,
                runOutcomes = emptyMap(),
                promptSubmitCount = 0,
            )
            assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED, active))
            val outcomes = mapOf("r1" to outcome)
            state = WorkDetailsStateMachine.reduce(
                state,
                layout,
                WorkDetailsMode.DETAILED,
                CollapseTiming.ON_COMPLETION,
                activeRun = null,
                runOutcomes = outcomes,
                promptSubmitCount = 0,
            )
            assertEquals(status, statusOf(layout.groups.single(), layout, null, outcomes))
            assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
        }
    }

    @Test
    fun onNextMessageKeepsGroupOpenAtCompletionThenCollapsesOnNextPrompt() {
        val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED, active))
        state = WorkDetailsStateMachine.toggleMember(state, "th1", "th1", currentlyExpanded = false, mode = WorkDetailsMode.DETAILED)
        val outcomes = mapOf("r1" to "finished")
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        // Stays open at completion, and the manual row state is still there.
        assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
        assertTrue(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.DETAILED))
        // Typing a draft / switching chats does not increment the counter; no collapse.
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
        // Next accepted prompt collapses all earlier groups and resets members.
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 1,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.DETAILED))
    }

    @Test
    fun onNextMessageKeepsManuallyOpenedCompactGroupOpenUntilTheNextPrompt() {
        val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.COMPACT,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.COMPACT, active))
        state = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = false, mode = WorkDetailsMode.COMPACT)
        assertTrue(expanded(state, layout, WorkDetailsMode.COMPACT, active))
        val outcomes = mapOf("r1" to "finished")
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.COMPACT,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.COMPACT, outcomes = outcomes))
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.COMPACT,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 1,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.COMPACT, outcomes = outcomes))
    }

    @Test
    fun onNextMessageLeavesAGroupClosedAtCompletionClosed() {
        val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        state = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = true, mode = WorkDetailsMode.DETAILED)
        assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED, active))
        val outcomes = mapOf("r1" to "finished")
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
    }

    @Test
    fun changedTimingDoesNotReplayPastCompletionOrOpenExistingGroups() {
        val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        val outcomes = mapOf("r1" to "finished")
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
        // Switching to On next message must not reopen the completed group.
        val switched = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertFalse(expanded(switched, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))

        // A group left open under On next message stays open when timing switches
        // to On completion; the past terminal event is not replayed.
        var open = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        open = WorkDetailsStateMachine.reduce(
            open,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_NEXT_MESSAGE,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertTrue(expanded(open, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
        val timedOut = WorkDetailsStateMachine.reduce(
            open,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertTrue(expanded(timedOut, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
        // Its next prompt still closes the retained group.
        val afterPrompt = WorkDetailsStateMachine.reduce(
            timedOut,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 1,
        )
        assertFalse(expanded(afterPrompt, layout, WorkDetailsMode.DETAILED, outcomes = outcomes))
    }

    @Test
    fun changingModeReevaluatesGroupsWithoutManualOverrideButKeepsManualOverrides() {
        val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.STANDARD,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.STANDARD, active))
        // Standard -> Compact running default collapses the group.
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.COMPACT,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.COMPACT, active))
        // Compact -> Standard running default expands it again.
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.STANDARD,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.STANDARD, active))

        // Manual override is retained across mode changes and dormant in Verbose.
        state = WorkDetailsStateMachine.toggleGroup(state, "th1", currentlyExpanded = true, mode = WorkDetailsMode.DETAILED)
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertFalse(expanded(state, layout, WorkDetailsMode.DETAILED, active))
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.VERBOSE,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.VERBOSE, active))
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.STANDARD,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertFalse("the pre-Verbose manual close override applies again", expanded(state, layout, WorkDetailsMode.STANDARD, active))
    }

    @Test
    fun switchingToVerboseKeepsAlreadyRenderedMemberStateAndNewRowsDefaultExpanded() {
        val layout = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), tool("t1", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        // Running Detailed group is expanded by default; expand only th1, t1 stays collapsed.
        assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED, active))
        state = WorkDetailsStateMachine.toggleMember(state, "th1", "th1", currentlyExpanded = false, mode = WorkDetailsMode.DETAILED)
        assertTrue(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.DETAILED))
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "t1", WorkDetailsMode.DETAILED))

        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.VERBOSE,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.VERBOSE, active))
        assertTrue("already expanded rows keep their state", WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.VERBOSE))
        assertFalse(
            "already rendered collapsed rows are not force-opened by Verbose",
            WorkDetailsStateMachine.isMemberExpanded(state, "th1", "t1", WorkDetailsMode.VERBOSE),
        )

        // A member row that first appears while Verbose is selected defaults to expanded.
        val withNewTool = layoutOf(
            user("u1"),
            thinking("th1", status = "streaming", runId = "r1"),
            tool("t1", status = "running", runId = "r1"),
            tool("t2", status = "running", runId = "r1"),
            assistant("a1"),
        )
        state = WorkDetailsStateMachine.reduce(
            state,
            withNewTool,
            WorkDetailsMode.VERBOSE,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "t2", WorkDetailsMode.VERBOSE))
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.VERBOSE,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )

        // Back to Detailed while still running: the group has no manual override,
        // so the running default expands it; member manual state is preserved
        // (th1 expanded, t1 collapsed because it was rendered collapsed before Verbose).
        state = WorkDetailsStateMachine.reduce(
            state,
            layout,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        assertTrue(expanded(state, layout, WorkDetailsMode.DETAILED, active))
        assertTrue(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "th1", WorkDetailsMode.DETAILED))
        assertFalse(WorkDetailsStateMachine.isMemberExpanded(state, "th1", "t1", WorkDetailsMode.DETAILED))
    }

    @Test
    fun lateItemAfterAutomaticCollapseJoinsWithoutReexpanding() {
        val first = layoutOf(user("u1"), thinking("th1", status = "streaming", runId = "r1"), assistant("a1"))
        val active = ActiveRun("r1", 1)
        var state = WorkDetailsStateMachine.reduce(
            WorkDetailsUiState(),
            first,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = active,
            runOutcomes = emptyMap(),
            promptSubmitCount = 0,
        )
        val outcomes = mapOf("r1" to "finished")
        state = WorkDetailsStateMachine.reduce(
            state,
            first,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertFalse(expanded(state, first, WorkDetailsMode.DETAILED, outcomes = outcomes))

        val late = layoutOf(user("u1"), thinking("th1", status = "complete", runId = "r1"), tool("t1", status = "completed", runId = "r1"), assistant("a1"))
        state = WorkDetailsStateMachine.reduce(
            state,
            late,
            WorkDetailsMode.DETAILED,
            CollapseTiming.ON_COMPLETION,
            activeRun = null,
            runOutcomes = outcomes,
            promptSubmitCount = 0,
        )
        assertEquals("th1", late.groups.single().key)
        assertEquals(listOf("th1", "t1"), late.groups.single().items.map { it.id })
        assertFalse("late item must not re-expand the collapsed group", expanded(state, late, WorkDetailsMode.DETAILED, outcomes = outcomes))
    }

    // ---- v1.6.1 split grouping, exchanges, final answers and folded replies ----

    @Test
    fun userPlanNoticeAgentUpdateAndBlankAssistantSplitWorkGroups() {
        val items = listOf(
            user("u1"),
            thinking("th1", runId = "r1"),
            user("u2", runId = "r1"),
            tool("t1", runId = "r1"),
            planItem("plan1", runId = "r1"),
            tool("t2", runId = "r1"),
            notice("n1"),
            thinking("th2", runId = "r1"),
            update("update1", runId = "r1"),
            TranscriptItem(
                id = "blank",
                role = "assistant",
                kind = "message",
                text = "   ",
                status = "streaming",
                runId = "r1",
            ),
            tool("t3", runId = "r1"),
            assistant("a1", runId = "r1"),
        )
        val layout = WorkDetailsBuilder.build(items)
        assertEquals(
            listOf(
                listOf("th1"),
                listOf("t1"),
                listOf("t2"),
                listOf("th2"),
                listOf("t3"),
            ),
            layout.groups.map { group -> group.items.map { it.id } },
        )
        // Plan row, notice, agent update and blank assistant stay top-level at
        // their chronological positions and split the groups.
        assertEquals(
            listOf(
                "u1",
                "work:th1",
                "u2",
                "work:t1",
                "plan1",
                "work:t2",
                "n1",
                "work:th2",
                "update1",
                "blank",
                "work:t3",
                "a1",
            ),
            layout.entries.map { entry ->
                when (entry) {
                    is TranscriptEntry.Item -> entry.item.id
                    is TranscriptEntry.WorkGroup -> "work:${entry.group.key}"
                }
            },
        )
        assertTrue(layout.groups.none { group -> group.items.any { it.id == "plan1" || it.id == "update1" || it.id == "blank" } })
    }

    @Test
    fun finalAnswerIsTheLastSettledReplyWithNoWorkAfterIt() {
        // Last reply settled and no work follows: final answer, earlier reply temporary.
        val layout = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1", runId = "r1"),
                assistant("a1", runId = "r1"),
                tool("t1", runId = "r1"),
                assistant("a2", runId = "r1"),
            ),
        )
        val exchange = layout.exchanges.single()
        assertEquals("run:r1", exchange.key)
        assertEquals("a2", exchange.finalAnswerId)
        assertEquals(listOf("a1"), exchange.temporaryReplyIds)
        val entries = layout.entries.filterIsInstance<TranscriptEntry.Item>()
        val a1 = entries.single { it.item.id == "a1" }
        val a2 = entries.single { it.item.id == "a2" }
        assertTrue(a1.isTemporaryReply)
        assertFalse(a2.isTemporaryReply)
        assertEquals("th1", a1.foldOwnerGroupKey)
        assertEquals("t1", a2.foldOwnerGroupKey)

        // Trailing agent updates do not invalidate the final answer.
        val trailingUpdate = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1", runId = "r1"),
                assistant("a1", runId = "r1"),
                update("update1", runId = "r1"),
            ),
        )
        assertEquals("a1", trailingUpdate.exchanges.single().finalAnswerId)
        assertTrue(trailingUpdate.exchanges.single().temporaryReplyIds.isEmpty())

        // A plan row after the reply is work evidence and prevents a final answer.
        val planAfter = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1", runId = "r1"),
                assistant("a1", runId = "r1"),
                planItem("plan1", runId = "r1"),
            ),
        )
        assertNull(planAfter.exchanges.single().finalAnswerId)
        assertEquals(listOf("a1"), planAfter.exchanges.single().temporaryReplyIds)
        assertTrue(planAfter.exchanges.single().workAfterLastReply)
        // The plan row itself stays a top-level entry and is never temporary.
        val planEntry = planAfter.entries.filterIsInstance<TranscriptEntry.Item>().single { it.item.id == "plan1" }
        assertFalse(planEntry.isTemporaryReply)
        assertNull(planEntry.foldOwnerGroupKey)

        // Work item after the last reply: no final answer; all visible replies temporary.
        val workAfter = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1", runId = "r1"),
                assistant("a1", runId = "r1"),
                tool("t1", runId = "r1"),
            ),
        )
        assertNull(workAfter.exchanges.single().finalAnswerId)
        assertEquals(listOf("a1"), workAfter.exchanges.single().temporaryReplyIds)

        // A streaming last reply is not settled: no final answer while running.
        val live = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1", runId = "r1"),
                assistant("a1", status = "streaming", runId = "r1"),
            ),
        )
        assertNull(live.exchanges.single().finalAnswerId)
        assertEquals(listOf("a1"), live.exchanges.single().temporaryReplyIds)
    }

    @Test
    fun temporaryReplyOwnerIsNearestPrecedingElseFollowingGroupInTheExchange() {
        // Reply before any group in its exchange: owner is the following group.
        val following = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                assistant("a_temp", runId = "r1"),
                thinking("th1", runId = "r1"),
                assistant("a_final", runId = "r1"),
            ),
        )
        val temp = following.entries.filterIsInstance<TranscriptEntry.Item>().single { it.item.id == "a_temp" }
        assertEquals("th1", temp.foldOwnerGroupKey)
        assertTrue(temp.isTemporaryReply)
        val finished = mapOf("r1" to "finished")
        assertEquals(
            setOf("a_temp"),
            plan(following, runOutcomes = finished).hiddenEntryKeys,
        )
        assertTrue(plan(following, runOutcomes = finished, expandedGroupKeys = setOf("th1")).hiddenEntryKeys.isEmpty())

        // Reply between groups: owner is the nearest preceding group (th1), not th2.
        val preceding = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                thinking("th1", runId = "r1"),
                assistant("a_temp", runId = "r1"),
                thinking("th2", runId = "r1"),
                assistant("a_final", runId = "r1"),
            ),
        )
        val tempBetween = preceding.entries.filterIsInstance<TranscriptEntry.Item>().single { it.item.id == "a_temp" }
        assertEquals("th1", tempBetween.foldOwnerGroupKey)
        assertEquals(setOf("a_temp"), plan(preceding, runOutcomes = finished).hiddenEntryKeys)
        assertEquals(setOf("a_temp"), plan(preceding, runOutcomes = finished, expandedGroupKeys = setOf("th2")).hiddenEntryKeys)
        assertTrue(plan(preceding, runOutcomes = finished, expandedGroupKeys = setOf("th1")).hiddenEntryKeys.isEmpty())

        // No group in the exchange: no owner and never hidden.
        val noGroup = WorkDetailsBuilder.build(
            listOf(
                user("u1"),
                assistant("a_temp", runId = "r1"),
                assistant("a_final", runId = "r1"),
            ),
        )
        val tempNoGroup = noGroup.entries.filterIsInstance<TranscriptEntry.Item>().single { it.item.id == "a_temp" }
        assertNull(tempNoGroup.foldOwnerGroupKey)
        assertTrue(tempNoGroup.isTemporaryReply)
        assertTrue(plan(noGroup, runOutcomes = finished).hiddenEntryKeys.isEmpty())
        assertTrue(plan(noGroup, runOutcomes = finished, expandedGroupKeys = emptySet()).eligibleExchangeKeys.isEmpty())
    }

    @Test
    fun repliesAfterCollapseSettingsControlTemporaryReplyHiding() {
        val items = listOf(
            user("u1"),
            thinking("th1", runId = "r1"),
            assistant("a_temp", runId = "r1"),
            thinking("th2", runId = "r1"),
            assistant("a_final", runId = "r1"),
        )
        val layout = WorkDetailsBuilder.build(items)
        val finished = mapOf("r1" to "finished")

        val finalOnly = plan(layout, foldedReplies = FoldedReplies.FINAL, runOutcomes = finished)
        assertEquals(setOf("a_final"), finalOnly.finalAnswerIds)
        assertEquals(setOf("a_temp"), finalOnly.temporaryReplyIds)
        assertEquals(setOf("run:r1"), finalOnly.eligibleExchangeKeys)
        assertEquals(setOf("a_temp"), finalOnly.hiddenEntryKeys)

        val allReplies = plan(layout, foldedReplies = FoldedReplies.ALL, runOutcomes = finished)
        assertEquals(setOf("a_final"), allReplies.finalAnswerIds)
        assertEquals(setOf("a_temp"), allReplies.temporaryReplyIds)
        assertTrue(allReplies.eligibleExchangeKeys.isEmpty())
        assertTrue(allReplies.hiddenEntryKeys.isEmpty())

        val verbose = plan(layout, mode = WorkDetailsMode.VERBOSE, runOutcomes = finished)
        assertTrue(verbose.eligibleExchangeKeys.isEmpty())
        assertTrue(verbose.hiddenEntryKeys.isEmpty())

        // Expanding the owning group reveals the reply at its chronological position.
        val expanded = plan(layout, runOutcomes = finished, expandedGroupKeys = setOf("th1"))
        assertTrue(expanded.hiddenEntryKeys.isEmpty())
        assertEquals(
            listOf("u1", "work:th1", "a_temp", "work:th2", "a_final"),
            layout.entries.map { entry ->
                when (entry) {
                    is TranscriptEntry.Item -> entry.item.id
                    is TranscriptEntry.WorkGroup -> "work:${entry.group.key}"
                }
            },
        )
    }

    @Test
    fun runningStoppedFailedSteeredAndHistoryExchangesDoNotHideReplies() {
        val finishedItems = listOf(
            user("u1", runId = "r1"),
            thinking("th1", runId = "r1"),
            assistant("a_temp", runId = "r1"),
            thinking("th2", runId = "r1"),
            assistant("a_final", runId = "r1"),
        )
        val layout = WorkDetailsBuilder.build(finishedItems)

        // Live run active even though items look settled.
        val running = plan(layout, activeRun = ActiveRun("r1", 1))
        assertTrue(running.finalAnswerIds.isEmpty())
        assertEquals(setOf("a_temp", "a_final"), running.temporaryReplyIds)
        assertTrue(running.eligibleExchangeKeys.isEmpty())
        assertTrue(running.hiddenEntryKeys.isEmpty())

        // Streaming marker without an active run is still running.
        val streaming = WorkDetailsBuilder.build(
            listOf(
                user("u1", runId = "r1"),
                thinking("th1", status = "streaming", runId = "r1"),
                assistant("a_temp", runId = "r1"),
                assistant("a_final", status = "streaming", runId = "r1"),
            ),
        )
        val live = plan(streaming)
        assertTrue(live.finalAnswerIds.isEmpty())
        assertTrue(live.hiddenEntryKeys.isEmpty())

        // Terminal stopped/error outcomes keep temporary replies visible.
        for (outcome in listOf("stopped", "error")) {
            val failed = plan(layout, runOutcomes = mapOf("r1" to outcome))
            assertEquals(setOf("a_final"), failed.finalAnswerIds)
            assertEquals(setOf("a_temp"), failed.temporaryReplyIds)
            assertTrue(failed.eligibleExchangeKeys.isEmpty())
            assertTrue(failed.hiddenEntryKeys.isEmpty())
        }

        // Interleaved steering user input inside the same runId exchange.
        val steered = WorkDetailsBuilder.build(
            listOf(
                user("u1", runId = "r1"),
                thinking("th1", runId = "r1"),
                user("u_steer", runId = "r1"),
                assistant("a_temp", runId = "r1"),
                thinking("th2", runId = "r1"),
                assistant("a_final", runId = "r1"),
            ),
        )
        val steeredExchange = steered.exchanges.single()
        assertTrue(steeredExchange.interleavedInput)
        assertEquals("a_final", steeredExchange.finalAnswerId)
        val steeredPlan = plan(steered, runOutcomes = mapOf("r1" to "finished"))
        assertTrue(steeredPlan.hiddenEntryKeys.isEmpty())
        // The steering user message starts a new assistant turn but shares the
        // exchange; its work group still splits at the user message.
        assertEquals(2, steered.groups.size)

        // Opening consecutive user messages before process evidence are not interleaved.
        val opening = WorkDetailsBuilder.build(
            listOf(
                user("u1", runId = "r1"),
                user("u2", runId = "r1"),
                thinking("th1", runId = "r1"),
                assistant("a_temp", runId = "r1"),
                thinking("th2", runId = "r1"),
                assistant("a_final", runId = "r1"),
            ),
        )
        assertFalse(opening.exchanges.single().interleavedInput)

        // History without run ids: closed finished turn hides; stopped/running turn does not.
        fun historyPlan(turnStatus: String): WorkDetailsFold.Plan {
            val items = listOf(
                user("u1", TurnTiming(1_000, 2_000, turnStatus)),
                thinking("th1"),
                assistant("a_temp"),
                thinking("th2"),
                assistant("a_final"),
            )
            return plan(WorkDetailsBuilder.build(items))
        }
        assertEquals(setOf("a_temp"), historyPlan("finished").hiddenEntryKeys)
        assertEquals(setOf("a_final"), historyPlan("finished").finalAnswerIds)
        assertTrue(historyPlan("stopped").hiddenEntryKeys.isEmpty())
        assertTrue(historyPlan("error").hiddenEntryKeys.isEmpty())
        assertTrue(historyPlan("running").hiddenEntryKeys.isEmpty())
        assertTrue(historyPlan("running").finalAnswerIds.isEmpty())
    }

    @Test
    fun onNextMessageKeepsTheLatestExchangeVisibleUntilALaterExchangeExists() {
        val first = WorkDetailsBuilder.build(
            listOf(
                user("u1", runId = "r1"),
                thinking("th1", runId = "r1"),
                assistant("a_temp", runId = "r1"),
                thinking("th2", runId = "r1"),
                assistant("a_final", runId = "r1"),
            ),
        )
        val finished = mapOf("r1" to "finished")
        // Latest exchange: exempt under On next message, so nothing hides after completion.
        val latestPlan = plan(first, timing = CollapseTiming.ON_NEXT_MESSAGE, runOutcomes = finished)
        assertTrue(latestPlan.eligibleExchangeKeys.isEmpty())
        assertTrue(latestPlan.hiddenEntryKeys.isEmpty())
        // On completion the same exchange is eligible immediately.
        assertEquals(
            setOf("a_temp"),
            plan(first, timing = CollapseTiming.ON_COMPLETION, runOutcomes = finished).hiddenEntryKeys,
        )

        // A later user message/exchange ends the latest-exchange exemption.
        val withLater = WorkDetailsBuilder.build(
            listOf(
                user("u1", runId = "r1"),
                thinking("th1", runId = "r1"),
                assistant("a_temp", runId = "r1"),
                thinking("th2", runId = "r1"),
                assistant("a_final", runId = "r1"),
                user("u2", runId = "r2"),
                assistant("a_next", runId = "r2"),
            ),
        )
        val nextPlan = plan(withLater, timing = CollapseTiming.ON_NEXT_MESSAGE, runOutcomes = finished)
        assertEquals(setOf("run:r1"), nextPlan.eligibleExchangeKeys)
        assertEquals(setOf("a_temp"), nextPlan.hiddenEntryKeys)
        // History/reopened chat: latest exchange exempt, older exchanges fold.
        val history = WorkDetailsBuilder.build(
            listOf(
                user("u1", TurnTiming(1_000, 2_000, "finished")),
                thinking("th1"),
                assistant("a_temp"),
                thinking("th2"),
                assistant("a_final"),
                user("u2", TurnTiming(3_000, 4_000, "finished")),
                assistant("a_next"),
            ),
        )
        val historyPlan = plan(history, timing = CollapseTiming.ON_NEXT_MESSAGE)
        assertEquals(setOf("a_temp"), historyPlan.hiddenEntryKeys)
    }

    @Test
    fun onlyTheFinalSplitGroupOfATurnShowsTheTurnDuration() {
        val layout = WorkDetailsBuilder.build(
            listOf(
                user("u1", TurnTiming(1_000, 6_000, "finished")),
                thinking("th1", runId = "r1"),
                tool("t1", runId = "r1"),
                assistant("a1", runId = "r1"),
                tool("t2", runId = "r1"),
            ),
        )
        val outcomes = mapOf("r1" to "finished")
        val timings = mapOf("r1" to RunTiming(startedAt = 1_000, endedAt = 6_000))
        assertEquals(2, layout.groups.size)
        assertFalse(layout.groups[0].isLastGroupInTurn)
        assertTrue(layout.groups[1].isLastGroupInTurn)
        assertEquals(
            "Completed",
            WorkDetailsHeader.headerText(layout.groups[0], WorkDetailsGroupStatus.COMPLETED, outcomes, timings),
        )
        assertEquals(
            "Completed in 5 seconds",
            WorkDetailsHeader.headerText(layout.groups[1], WorkDetailsGroupStatus.COMPLETED, outcomes, timings),
        )
        // Both split groups still share the run's terminal status.
        assertTrue(
            layout.groups.all {
                WorkDetailsBuilder.groupStatus(it, null, outcomes, isCurrentTurn = true) == WorkDetailsGroupStatus.COMPLETED
            },
        )
    }
}
