package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TeamMember
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TeamTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for the read-only Agent Teams board presentation helpers. */
class TeamBoardTest {

    private fun task(
        id: String = "task-1",
        subject: String = "Audit search API",
        description: String? = "Complete details and acceptance criteria",
        status: String = "pending",
        owner: String? = "reviewer",
        ownerId: String? = "s_child",
        blockedBy: List<String> = emptyList(),
        writeScopes: List<String> = emptyList(),
        ready: Boolean? = null,
        warnings: List<String> = emptyList(),
        revision: Int? = 1,
    ) = TeamTask(
        id = id,
        revision = revision,
        subject = subject,
        description = description,
        status = status,
        owner = owner,
        ownerId = ownerId,
        blockedBy = blockedBy,
        writeScopes = writeScopes,
        ready = ready,
        warnings = warnings,
    )

    private fun team(
        enabled: Boolean = true,
        tasks: List<TeamTask> = emptyList(),
        members: List<TeamMember> = emptyList(),
        failure: String? = null,
    ) = TeamState(
        enabled = enabled,
        teamId = "s_root",
        failure = failure,
        members = members,
        tasks = tasks,
    )

    @Test
    fun visibleTasksExcludeDeletedTombstonesAndCountsStayAccurate() {
        val deleted = task(id = "task-4", status = "deleted")
        val other = task(id = "task-5", status = "blocked-ish")
        val team = team(
            tasks = listOf(
                task(id = "task-1", status = "pending"),
                task(id = "task-2", status = "in_progress"),
                task(id = "task-3", status = "completed"),
                deleted,
                other,
            ),
        )
        val visible = TeamBoard.visibleTasks(team)
        assertEquals(listOf("task-1", "task-2", "task-3", "task-5"), visible.map { it.id })
        val counts = TeamBoard.counts(team)
        assertEquals(4, counts.total)
        assertEquals(1, counts.completed)
        assertEquals(1, counts.inProgress)
        assertEquals(1, counts.pending)
        assertEquals(1, counts.other)
        assertEquals("1 of 4 completed · 1 in progress · 1 pending · 1 other", TeamBoard.countsSummary(team))
    }

    @Test
    fun statusLabelsAndTonesPreserveUnknownTokens() {
        assertEquals("Pending", TeamBoard.taskStatusLabel("pending"))
        assertEquals("In progress", TeamBoard.taskStatusLabel("in_progress"))
        assertEquals("Completed", TeamBoard.taskStatusLabel("completed"))
        assertEquals("future-status", TeamBoard.taskStatusLabel(" future-status "))
        assertEquals("Task", TeamBoard.taskStatusLabel("  "))
        assertEquals(AgentUpdateTone.NEUTRAL, TeamBoard.taskStatusTone("pending"))
        assertEquals(AgentUpdateTone.ACTIVE, TeamBoard.taskStatusTone("in_progress"))
        assertEquals(AgentUpdateTone.COMPLETED, TeamBoard.taskStatusTone("completed"))
        assertEquals(AgentUpdateTone.FAILED, TeamBoard.taskStatusTone("failed"))
        assertEquals(AgentUpdateTone.NEUTRAL, TeamBoard.taskStatusTone("future-status"))
    }

    @Test
    fun ownerSubjectAndWarningFallbacksAreSafe() {
        assertEquals("reviewer", TeamBoard.ownerLabel(task(owner = "reviewer")))
        assertEquals("Unassigned", TeamBoard.ownerLabel(task(owner = " ")))
        assertEquals("Unassigned", TeamBoard.ownerLabel(task(owner = null)))
        assertEquals("Audit search API", TeamBoard.taskSubject(task()))
        assertEquals("task-1", TeamBoard.taskSubject(task(subject = " ")))
        assertEquals("Task", TeamBoard.taskSubject(task(id = " ", subject = "")))
        assertEquals(listOf("w1", "w2"), TeamBoard.warnings(task(warnings = listOf(" w1 ", "", "w2"))))
        assertEquals("task-1 · revision 2", TeamBoard.metadataLine(task(revision = 2)))
        assertEquals("task-1", TeamBoard.metadataLine(task(revision = null)))
        assertEquals("task · revision 1", TeamBoard.metadataLine(task(id = " ", revision = 1)))
    }

    @Test
    fun readinessUsesHostFlagAndDerivesFromBlockersWhenAbsent() {
        val blocker = task(id = "task-0", status = "completed")
        val incompleteBlocker = task(id = "task-2", status = "in_progress")
        val byId = mapOf("task-0" to blocker, "task-2" to incompleteBlocker)

        // Host ready=true wins even when blockedBy names a missing task.
        val hostReady = task(blockedBy = listOf("missing"), ready = true)
        assertTrue(TeamBoard.isReady(hostReady, byId))
        assertFalse(TeamBoard.isBlocked(hostReady, byId))

        // Host ready=false wins for a pending task without blockers.
        val hostBlocked = task(ready = false)
        assertFalse(TeamBoard.isReady(hostBlocked, byId))
        assertTrue(TeamBoard.isBlocked(hostBlocked, byId))

        // Derived when absent: all blockers completed -> ready.
        assertTrue(TeamBoard.isReady(task(blockedBy = listOf("task-0")), byId))
        assertFalse(TeamBoard.isBlocked(task(blockedBy = listOf("task-0")), byId))
        // Empty blockedBy with absent ready -> ready.
        assertTrue(TeamBoard.isReady(task(blockedBy = emptyList()), byId))
        // Incomplete or missing blockers -> blocked.
        assertFalse(TeamBoard.isReady(task(blockedBy = listOf("task-2")), byId))
        assertFalse(TeamBoard.isReady(task(blockedBy = listOf("missing")), byId))
        // Non-pending tasks are never ready/blocked.
        assertFalse(TeamBoard.isReady(task(status = "in_progress", ready = null), byId))
        assertFalse(TeamBoard.isBlocked(task(status = "in_progress", ready = null), byId))
        assertFalse(TeamBoard.isReady(task(status = "completed", ready = null), byId))
        assertFalse(TeamBoard.isBlocked(task(status = "completed", ready = null), byId))
    }

    @Test
    fun blockersResolveSubjectsAndStatusesAndSummaryIsBounded() {
        val byId = mapOf(
            "task-0" to task(id = "task-0", subject = "First task", status = "completed"),
            "task-2" to task(id = "task-2", subject = "Second task", status = "in_progress"),
        )
        val blocked = task(blockedBy = listOf("task-0", "missing", "task-2"))
        val blockers = TeamBoard.blockers(blocked, byId)
        assertEquals(3, blockers.size)
        assertEquals("task-0: First task (Completed)", TeamBoard.blockerLine(blockers[0]))
        // Missing blockers show the id only without inventing a status.
        assertEquals("missing", TeamBoard.blockerLine(blockers[1]))
        assertEquals("task-2: Second task (In progress)", TeamBoard.blockerLine(blockers[2]))
        // Only the first two ids are shown on the collapsed row, with +N.
        assertEquals("Blocked by task-0, missing +1", TeamBoard.blockedByText(blocked))
        assertEquals("Blocked by task-0", TeamBoard.blockedByText(task(blockedBy = listOf("task-0"))))
        assertNull(TeamBoard.blockedByText(task(blockedBy = emptyList())))
    }

    @Test
    fun chipVisibilityTextAndDescriptionCoverOnOffRetainedTasksAndFailure() {
        val disabledEmpty = team(enabled = false)
        assertFalse(TeamBoard.chipVisible(disabledEmpty))
        assertEquals("Team off", TeamBoard.chipText(disabledEmpty))
        assertEquals("Agent Teams, off", TeamBoard.chipDescription(disabledEmpty))

        val enabledEmpty = team(enabled = true)
        assertTrue(TeamBoard.chipVisible(enabledEmpty))
        assertEquals("Team", TeamBoard.chipText(enabledEmpty))
        assertEquals("Agent Teams, on, no shared tasks", TeamBoard.chipDescription(enabledEmpty))

        val enabledWithTasks = team(
            enabled = true,
            tasks = listOf(
                task(id = "task-1", status = "completed", blockedBy = emptyList(), ready = false),
                task(id = "task-2", status = "completed", blockedBy = emptyList(), ready = false),
                task(id = "task-3", status = "in_progress", blockedBy = emptyList(), ready = false),
                task(id = "task-4", status = "pending", blockedBy = listOf("task-0"), ready = false),
                task(id = "task-5", status = "pending", blockedBy = emptyList(), ready = true),
            ),
        )
        assertEquals("Team 2/5", TeamBoard.chipText(enabledWithTasks))
        assertEquals(
            "Agent Teams, on, 2 of 5 tasks completed, 1 in progress, 2 pending, 1 blocked",
            TeamBoard.chipDescription(enabledWithTasks),
        )

        // Disabled with retained tasks stays visible as off, matching DSH retention.
        val retained = team(enabled = false, tasks = listOf(task(id = "task-1", status = "completed")))
        assertTrue(TeamBoard.chipVisible(retained))
        assertEquals("Team off", TeamBoard.chipText(retained))

        val failed = team(enabled = true, tasks = listOf(task()), failure = "persisted task record is invalid")
        assertTrue(TeamBoard.chipVisible(failed))
        assertEquals("Team !", TeamBoard.chipText(failed))
        assertEquals("Agent Teams, task records invalid", TeamBoard.chipDescription(failed))
        assertEquals("Team !", TeamBoard.chipText(team(enabled = false, failure = "bad")))
    }

    @Test
    fun memberLinesUseNameRoleAndReadableStatusWithSafeFallbacks() {
        assertEquals(
            "reviewer · review the patch · Running",
            TeamBoard.memberLine(TeamMember(id = "s1", name = "reviewer", role = "review the patch", status = "running")),
        )
        assertEquals("reviewer · Completed", TeamBoard.memberLine(TeamMember(name = "reviewer", status = "completed")))
        assertEquals("reviewer · Inactive", TeamBoard.memberLine(TeamMember(name = "reviewer", status = "inactive")))
        assertEquals("s1", TeamBoard.memberLine(TeamMember(id = "s1", name = " ")))
        assertEquals("Member", TeamBoard.memberLine(TeamMember()))
        assertEquals("Worker · custom-state", TeamBoard.memberLine(TeamMember(name = "Worker", status = "custom-state")))
    }

    @Test
    fun descriptionsAreWordBoundedWithoutCuttingMidWord() {
        val description = "First line of the task.\nSecond line explains the acceptance criteria in detail."
        assertEquals(
            "First line of the task. Second line explains the acceptance criteria in detail.",
            TeamBoard.descriptionPreview(description, maxChars = 200),
        )
        // Preview truncates at the last word boundary before the limit.
        val preview = TeamBoard.descriptionPreview("alpha beta gamma delta", maxChars = 15)!!
        assertEquals("alpha beta…", preview)
        assertTrue(preview.length <= 15)
        assertFalse(preview.contains("gam"))
        // A single long token is cut at the character limit safely.
        val longToken = TeamBoard.descriptionPreview("x".repeat(50), maxChars = 10)!!
        assertEquals(10, longToken.length)
        assertTrue(longToken.endsWith("…"))
        assertNull(TeamBoard.descriptionPreview("   "))
        assertNull(TeamBoard.descriptionPreview(null))

        // Expanded description keeps line breaks and only truncates when over the bound.
        assertEquals(description, TeamBoard.boundDescription(description, maxChars = 200))
        val longDescription = "word ".repeat(50).trim()
        val bounded = TeamBoard.boundDescription(longDescription, maxChars = 40)
        assertTrue(bounded.length <= 40)
        assertTrue(bounded.endsWith("…"))
        assertFalse(bounded.removeSuffix("…").endsWith(" "))
        // Word boundary check: every word before the ellipsis is complete.
        assertTrue(bounded.removeSuffix("…").split(" ").all { it == "word" })
    }

    @Test
    fun taskToggleDescriptionIncludesStatusOwnerReadinessAndWarnings() {
        val byId = mapOf("task-0" to task(id = "task-0", status = "in_progress"))
        val blocked = task(blockedBy = listOf("task-0"), ready = false, warnings = listOf("overlap"))
        assertEquals(
            "Task, Audit search API, Pending, Owner: reviewer, Blocked, 1 warning",
            TeamBoard.taskToggleDescription(blocked, byId),
        )
        val ready = task(status = "completed", owner = null, ready = false)
        assertEquals(
            "Task, Audit search API, Completed, Owner: Unassigned",
            TeamBoard.taskToggleDescription(ready, byId),
        )
    }
}
