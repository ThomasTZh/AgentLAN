package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.TranscriptItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for collapsed/expanded agent-update presentation and capability gating. */
class AgentUpdateDisplayTest {

    private val capable = Capabilities(agentUpdates = true, sandboxPolicy = true, liveFollow = true)
    private val piLike = Capabilities(agentUpdates = false, deliveryTicks = true)

    private fun update(
        family: String = "agentTeam",
        type: String = "memberMessage",
        title: String = "Agent Teams message",
        label: String? = "Alice",
        summary: String? = "Plan approved",
        status: String? = "running",
        statusLabel: String? = "In progress",
    ) = AgentUpdate(
        family = family,
        type = type,
        title = title,
        label = label,
        summary = summary,
        status = status,
        statusLabel = statusLabel,
    )

    private fun notice(id: String = "update_1", text: String = "Full detail\nSecond line", update: AgentUpdate? = update()) =
        TranscriptItem(id = id, role = "system", kind = "notice", text = text, status = "complete", agentUpdate = update)

    @Test
    fun onlyNoticeRowsOnHostsWithTheCapabilityUseTheInlineUpdateRow() {
        assertTrue(AgentUpdateDisplay.isAgentUpdate(notice(), capable))
        // Pi-like hosts never get the collapsed update row.
        assertFalse(AgentUpdateDisplay.isAgentUpdate(notice(), piLike))
        // A plain notice keeps the existing notice rendering.
        assertFalse(AgentUpdateDisplay.isAgentUpdate(notice(update = null), capable))
        // The contract carries agentUpdate only on notice rows.
        val message = TranscriptItem(id = "m1", role = "assistant", kind = "message", text = "hi", agentUpdate = update())
        assertFalse(AgentUpdateDisplay.isAgentUpdate(message, capable))
        val error = TranscriptItem(id = "e1", role = "system", kind = "error", text = "bad", agentUpdate = update())
        assertFalse(AgentUpdateDisplay.isAgentUpdate(error, capable))
    }

    @Test
    fun titleUsesTheHostTitleThenTypeThenUpdateFallback() {
        assertEquals("Agent Teams message", AgentUpdateDisplay.title(update()))
        assertEquals("memberMessage", AgentUpdateDisplay.title(update(title = " ")))
        assertEquals("subagentSettled", AgentUpdateDisplay.title(update(title = " ", type = "subagentSettled")))
        assertEquals("Update", AgentUpdateDisplay.title(update(title = "", type = " ")))
    }

    @Test
    fun labelIsHiddenWhenBlank() {
        assertEquals("Alice", AgentUpdateDisplay.label(update()))
        assertNull(AgentUpdateDisplay.label(update(label = " ")))
        assertNull(AgentUpdateDisplay.label(update(label = null)))
    }

    @Test
    fun headerLineShowsLabelAndSummaryAndFallsBackToTheFirstTextLine() {
        assertEquals(
            "Alice · Plan approved",
            AgentUpdateDisplay.headerLine(notice(), update()),
        )
        // Host summaries are whitespace-collapsed to one line.
        val collapsed = update(summary = "  Plan\n   approved  ")
        assertEquals("Alice · Plan approved", AgentUpdateDisplay.headerLine(notice(), collapsed))

        // No host summary: the first non-blank line of the durable detail text.
        val fromText = update(summary = null)
        assertEquals(
            "Alice · Full detail",
            AgentUpdateDisplay.headerLine(notice(text = "\n  Full detail  \nSecond line"), fromText),
        )

        // No label: just the summary.
        val labelOnly = update(label = " ")
        assertEquals("Plan approved", AgentUpdateDisplay.headerLine(notice(), labelOnly))

        // Nothing to show on the secondary line.
        val bare = update(label = null, summary = null)
        assertNull(AgentUpdateDisplay.headerLine(notice(text = " \n "), bare))
        assertNull(AgentUpdateDisplay.summary(notice(text = " \n "), bare))
    }

    @Test
    fun statusTextUsesTheHostLabelThenMapsKnownTokens() {
        assertEquals("In progress", AgentUpdateDisplay.statusText(update(status = "running", statusLabel = "In progress")))
        // Specific host labels such as Approved/Staged win over the normalized token.
        assertEquals("Approved", AgentUpdateDisplay.statusText(update(status = "running", statusLabel = "Approved")))
        assertEquals("Staged", AgentUpdateDisplay.statusText(update(status = "pending", statusLabel = "Staged")))
        // Missing label: readable token labels.
        assertEquals("Running", AgentUpdateDisplay.statusText(update(status = "running", statusLabel = null)))
        assertEquals("In progress", AgentUpdateDisplay.statusText(update(status = "in_progress", statusLabel = "")))
        assertEquals("Failed", AgentUpdateDisplay.statusText(update(status = "failed", statusLabel = " ")))
        assertEquals("Stopped", AgentUpdateDisplay.statusText(update(status = "stopped", statusLabel = null)))
        assertEquals("Cancelled", AgentUpdateDisplay.statusText(update(status = "cancelled", statusLabel = null)))
        assertEquals("Pending", AgentUpdateDisplay.statusText(update(status = "pending", statusLabel = null)))
        assertEquals("Completed", AgentUpdateDisplay.statusText(update(status = "completed", statusLabel = null)))
        // DSH 0.4 member activity tokens and settlement status labels.
        assertEquals("Active", AgentUpdateDisplay.statusText(update(status = "active", statusLabel = null)))
        assertEquals("Inactive", AgentUpdateDisplay.statusText(update(status = "inactive", statusLabel = null)))
        assertEquals(
            "Out of room",
            AgentUpdateDisplay.statusText(update(status = "stopped", statusLabel = "Out of room")),
        )
        assertNull(AgentUpdateDisplay.statusText(update(status = null, statusLabel = null)))
    }

    @Test
    fun statusToneMapsActiveCompletedFailedAndNeutral() {
        assertEquals(AgentUpdateTone.ACTIVE, AgentUpdateDisplay.statusTone(update(status = "running")))
        assertEquals(AgentUpdateTone.ACTIVE, AgentUpdateDisplay.statusTone(update(status = "claimed")))
        assertEquals(AgentUpdateTone.ACTIVE, AgentUpdateDisplay.statusTone(update(status = "in_progress")))
        assertEquals(AgentUpdateTone.ACTIVE, AgentUpdateDisplay.statusTone(update(status = "active")))
        assertEquals(AgentUpdateTone.COMPLETED, AgentUpdateDisplay.statusTone(update(status = "completed")))
        assertEquals(AgentUpdateTone.FAILED, AgentUpdateDisplay.statusTone(update(status = "failed")))
        assertEquals(AgentUpdateTone.NEUTRAL, AgentUpdateDisplay.statusTone(update(status = "pending")))
        assertEquals(AgentUpdateTone.NEUTRAL, AgentUpdateDisplay.statusTone(update(status = "stopped")))
        assertEquals(AgentUpdateTone.NEUTRAL, AgentUpdateDisplay.statusTone(update(status = "cancelled")))
        assertEquals(AgentUpdateTone.NEUTRAL, AgentUpdateDisplay.statusTone(update(status = "inactive")))
        assertEquals(AgentUpdateTone.NEUTRAL, AgentUpdateDisplay.statusTone(update(status = "future-token")))
        assertEquals(AgentUpdateTone.NEUTRAL, AgentUpdateDisplay.statusTone(update(status = null)))
    }

    @Test
    fun memberLinesUseNameRoleAndReadableStatusWithSafeFallbacks() {
        assertEquals(
            "Alice · reviewer · In progress",
            AgentUpdateDisplay.memberLine(AgentUpdate.Member(id = "m1", name = "Alice", role = "reviewer", status = "in_progress")),
        )
        assertEquals(
            "Bob · Pending",
            AgentUpdateDisplay.memberLine(AgentUpdate.Member(name = "Bob", role = " ", status = "pending")),
        )
        // Missing name falls back to the id, then a generic label.
        assertEquals("m2", AgentUpdateDisplay.memberLine(AgentUpdate.Member(id = "m2", name = " ")))
        assertEquals("Member", AgentUpdateDisplay.memberLine(AgentUpdate.Member()))
        assertEquals("Worker · custom-state", AgentUpdateDisplay.memberLine(AgentUpdate.Member(name = "Worker", status = "custom-state")))
    }

    @Test
    fun taskLinesUseSubjectAssigneeAndReadableStatusWithSafeFallbacks() {
        assertEquals(
            "Review plan · Alice · Claimed",
            AgentUpdateDisplay.taskLine(AgentUpdate.TaskItem(id = "task_1", subject = "Review plan", assignee = "Alice", status = "claimed")),
        )
        // Missing subject falls back to the task id.
        assertEquals("task_2", AgentUpdateDisplay.taskLine(AgentUpdate.TaskItem(id = "task_2", subject = " ")))
        assertEquals("Task", AgentUpdateDisplay.taskLine(AgentUpdate.TaskItem()))
        assertEquals(
            "Build · Completed",
            AgentUpdateDisplay.taskLine(AgentUpdate.TaskItem(id = "t", subject = "Build", status = "completed")),
        )
    }

    @Test
    fun toggleLabelsDescribeTheNextAction() {
        assertEquals("Expand update", AgentUpdateDisplay.toggleLabel(expanded = false))
        assertEquals("Collapse update", AgentUpdateDisplay.toggleLabel(expanded = true))
    }
}
