package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.TurnTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for Work details grouping, statuses, settings matrix and collapse timing. */
class WorkDetailsTest {

    private fun user(id: String, turn: TurnTiming? = null) =
        TranscriptItem(id = id, role = "user", kind = "message", text = "prompt $id", turn = turn)
    private fun assistant(id: String, status: String = "complete") =
        TranscriptItem(id = id, role = "assistant", kind = "message", text = "answer $id", status = status)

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

    // ---- Layout and grouping ------------------------------------------------

    @Test
    fun oneGroupPerTurnAtFirstWorkItemWithAllWorkItemsInOriginalOrder() {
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
        assertEquals(2, layout.groups.size)
        val first = layout.groups[0]
        assertEquals("th1", first.key)
        assertEquals(listOf("th1", "t1", "t2", "th2"), first.items.map { it.id })
        assertEquals(1, first.turnIndex)
        val second = layout.groups[1]
        assertEquals("th3", second.key)
        assertEquals(listOf("th3"), second.items.map { it.id })
        assertEquals(2, second.turnIndex)
        assertEquals(2, layout.currentTurnIndex)

        // Top-level: u1, group(th1), a1, a2, n1, u2, group(th3), a3.
        assertEquals(8, layout.entries.size)
        assertTrue(layout.entries[0] is TranscriptEntry.Item && (layout.entries[0] as TranscriptEntry.Item).item.id == "u1")
        assertTrue(layout.entries[1] is TranscriptEntry.WorkGroup && (layout.entries[1] as TranscriptEntry.WorkGroup).group.key == "th1")
        assertEquals(listOf("a1", "a2", "n1"), layout.entries.subList(2, 5).map { (it as TranscriptEntry.Item).item.id })
        assertTrue(layout.entries[5] is TranscriptEntry.Item && (layout.entries[5] as TranscriptEntry.Item).item.id == "u2")
        assertTrue(layout.entries[6] is TranscriptEntry.WorkGroup && (layout.entries[6] as TranscriptEntry.WorkGroup).group.key == "th3")
        assertTrue(layout.entries[7] is TranscriptEntry.Item && (layout.entries[7] as TranscriptEntry.Item).item.id == "a3")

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
        // Work details still contain only thinking/tool; the agent update stays
        // a top-level item in its original relative position.
        assertEquals(1, layout.groups.size)
        assertEquals(listOf("th1", "t1"), layout.groups.single().items.map { it.id })
        assertTrue(layout.entries[1] is TranscriptEntry.WorkGroup)
        assertEquals(
            listOf("update_1", "n1", "a1"),
            layout.entries.subList(2, 5).map { (it as TranscriptEntry.Item).item.id },
        )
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
}
