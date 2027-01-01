package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TeamMember
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TeamTask

/**
 * Pure presentation helpers for the read-only built-in Agent Teams surface
 * (docs/host-protocol.md 8.11). Host ids, labels, status ids and warning text
 * are preserved verbatim; unknown statuses stay visible with neutral styling
 * and missing optional fields fall back without inventing state.
 */
object TeamBoard {
    /** Collapsed-row description preview bound, cut on a word boundary. */
    const val DESCRIPTION_PREVIEW_CHARS = 160

    /** Expanded description preview bound before the "Show full" control. */
    const val DESCRIPTION_BOUND_CHARS = 4_000

    private const val UNASSIGNED = "Unassigned"
    private const val EMPTY_STATUS_FALLBACK = "Task"

    data class Counts(
        val total: Int = 0,
        val completed: Int = 0,
        val inProgress: Int = 0,
        val pending: Int = 0,
        val other: Int = 0,
    )

    /** Resolved blocker row for the expanded task details. */
    data class ResolvedBlocker(val id: String, val subject: String?, val status: String?)

    /** Tasks shown on the board: host `deleted` tombstones are never listed. */
    fun visibleTasks(team: TeamState): List<TeamTask> =
        team.tasks.filter { it.status.trim().lowercase() != "deleted" }

    fun tasksById(tasks: List<TeamTask>): Map<String, TeamTask> = tasks.associateBy { it.id }

    fun counts(team: TeamState): Counts {
        var completed = 0
        var inProgress = 0
        var pending = 0
        var other = 0
        val tasks = visibleTasks(team)
        for (task in tasks) {
            when (task.status.trim().lowercase()) {
                "completed" -> completed += 1
                "in_progress" -> inProgress += 1
                "pending" -> pending += 1
                else -> other += 1
            }
        }
        return Counts(
            total = tasks.size,
            completed = completed,
            inProgress = inProgress,
            pending = pending,
            other = other,
        )
    }

    fun taskSubject(task: TeamTask): String =
        task.subject.trim().takeIf { it.isNotEmpty() }
            ?: task.id.trim().takeIf { it.isNotEmpty() }
            ?: EMPTY_STATUS_FALLBACK

    fun taskStatusLabel(status: String): String = when (status.trim().lowercase()) {
        "pending" -> "Pending"
        "in_progress" -> "In progress"
        "completed" -> "Completed"
        else -> status.trim().takeIf { it.isNotEmpty() } ?: EMPTY_STATUS_FALLBACK
    }

    fun taskStatusTone(status: String): AgentUpdateTone = when (status.trim().lowercase()) {
        "in_progress", "claimed", "running" -> AgentUpdateTone.ACTIVE
        "completed" -> AgentUpdateTone.COMPLETED
        "failed" -> AgentUpdateTone.FAILED
        else -> AgentUpdateTone.NEUTRAL
    }

    fun ownerLabel(task: TeamTask): String =
        task.owner?.trim()?.takeIf { it.isNotEmpty() } ?: UNASSIGNED

    fun warnings(task: TeamTask): List<String> =
        task.warnings.map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Host-derived readiness when present; otherwise derived from the blockers
     * for a pending task (missing blockers count as not completed, matching
     * DSH's taskReady). Non-pending tasks are never ready.
     */
    fun isReady(task: TeamTask, byId: Map<String, TeamTask>): Boolean {
        task.ready?.let { return it }
        if (task.status.trim().lowercase() != "pending") return false
        return task.blockedBy.all { id -> byId[id]?.status?.trim()?.lowercase() == "completed" }
    }

    fun isBlocked(task: TeamTask, byId: Map<String, TeamTask>): Boolean =
        task.status.trim().lowercase() == "pending" && !isReady(task, byId)

    fun blockers(task: TeamTask, byId: Map<String, TeamTask>): List<ResolvedBlocker> =
        task.blockedBy.map { id ->
            val blocker = byId[id]
            ResolvedBlocker(
                id = id,
                subject = blocker?.subject?.trim()?.takeIf { it.isNotEmpty() }
                    ?: blocker?.id?.trim()?.takeIf { it.isNotEmpty() },
                status = blocker?.status?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

    /** Renders "id: subject (status)" when both exist, otherwise "id (status)". */
    fun blockerLine(blocker: ResolvedBlocker): String {
        val distinctSubject = blocker.subject?.takeIf { it != blocker.id }
        val head = if (distinctSubject != null) "${blocker.id}: $distinctSubject" else blocker.id
        val status = blocker.status?.let { " (${taskStatusLabel(it)})" }.orEmpty()
        return "$head$status"
    }

    /** Collapsed blocker summary line, bounded to the first two ids. */
    fun blockedByText(task: TeamTask): String? {
        if (task.blockedBy.isEmpty()) return null
        val shown = task.blockedBy.take(2).joinToString(", ")
        val more = task.blockedBy.size - 2
        return if (more > 0) "Blocked by $shown +$more" else "Blocked by $shown"
    }

    fun metadataLine(task: TeamTask): String {
        val id = task.id.trim().takeIf { it.isNotEmpty() } ?: "task"
        val revision = task.revision?.let { " · revision $it" }.orEmpty()
        return "$id$revision"
    }

    /**
     * Whether the Top-bar Team chip should be visible: Team mode is on, the
     * board has retained tasks, or the host reported a projection failure.
     * Disabled chats with nothing retained stay uncluttered.
     */
    fun chipVisible(team: TeamState): Boolean =
        team.enabled || visibleTasks(team).isNotEmpty() || !team.failure.isNullOrBlank()

    fun chipText(team: TeamState): String {
        if (!team.failure.isNullOrBlank()) return "Team !"
        if (!team.enabled) return "Team off"
        val counts = counts(team)
        return if (counts.total > 0) "Team ${counts.completed}/${counts.total}" else "Team"
    }

    fun chipDescription(team: TeamState): String {
        if (!team.failure.isNullOrBlank()) return "Agent Teams, task records invalid"
        if (!team.enabled) return "Agent Teams, off"
        val counts = counts(team)
        if (counts.total == 0) return "Agent Teams, on, no shared tasks"
        val byId = tasksById(visibleTasks(team))
        val blocked = visibleTasks(team).count { isBlocked(it, byId) }
        val parts = mutableListOf(
            "Agent Teams, on",
            "${counts.completed} of ${counts.total} tasks completed",
        )
        if (counts.inProgress > 0) parts.add("${counts.inProgress} in progress")
        if (counts.pending > 0) parts.add("${counts.pending} pending")
        if (blocked > 0) parts.add("$blocked blocked")
        return parts.joinToString(", ")
    }

    /** One subtle counts line shown above the shared task list. */
    fun countsSummary(team: TeamState): String {
        val counts = counts(team)
        val parts = mutableListOf("${counts.completed} of ${counts.total} completed")
        if (counts.inProgress > 0) parts.add("${counts.inProgress} in progress")
        if (counts.pending > 0) parts.add("${counts.pending} pending")
        if (counts.other > 0) parts.add("${counts.other} other")
        return parts.joinToString(" · ")
    }

    /** Accessibility description for one task's expand/collapse control. */
    fun taskToggleDescription(task: TeamTask, byId: Map<String, TeamTask>): String {
        val parts = mutableListOf(
            taskSubject(task),
            taskStatusLabel(task.status),
            "Owner: ${ownerLabel(task)}",
        )
        if (task.status.trim().lowercase() == "pending") {
            parts.add(if (isReady(task, byId)) "Ready" else "Blocked")
        }
        val warningCount = warnings(task).size
        if (warningCount > 0) {
            parts.add("$warningCount warning${if (warningCount == 1) "" else "s"}")
        }
        return "Task, " + parts.joinToString(", ")
    }

    fun memberName(member: TeamMember): String =
        member.name.trim().takeIf { it.isNotEmpty() }
            ?: member.id?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Member"

    fun memberRole(member: TeamMember): String? = member.role?.trim()?.takeIf { it.isNotEmpty() }

    fun memberStatusLabel(status: String): String = when (status.trim().lowercase()) {
        "running" -> "Running"
        "completed" -> "Completed"
        "inactive" -> "Inactive"
        "active" -> "Active"
        "pending" -> "Pending"
        "in_progress" -> "In progress"
        "failed" -> "Failed"
        "stopped" -> "Stopped"
        "cancelled" -> "Cancelled"
        else -> status.trim()
    }

    fun memberLine(member: TeamMember): String {
        val parts = mutableListOf(memberName(member))
        memberRole(member)?.let(parts::add)
        member.status?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(memberStatusLabel(it)) }
        return parts.joinToString(" · ")
    }

    /** One-line word-bounded description preview for the collapsed task row. */
    fun descriptionPreview(description: String?, maxChars: Int = DESCRIPTION_PREVIEW_CHARS): String? {
        val collapsed = collapseWhitespace(description) ?: return null
        return boundTextAtWords(collapsed, maxChars)
    }

    /**
     * Word-bounded description for the expanded details. Preserves line breaks
     * and spacing; a truncated result ends on a word boundary with an ellipsis.
     */
    fun boundDescription(description: String, maxChars: Int = DESCRIPTION_BOUND_CHARS): String {
        val trimmed = description.trim()
        if (trimmed.length <= maxChars) return trimmed
        return boundTextAtWords(trimmed, maxChars)
    }

    /**
     * Cuts [text] to at most [maxChars] characters on the last whitespace
     * boundary before the limit, appending an ellipsis. Text with no usable
     * boundary is cut at the character limit minus the ellipsis.
     */
    fun boundTextAtWords(text: String, maxChars: Int): String {
        if (maxChars <= 1) return "…".take(maxChars.coerceAtLeast(0))
        if (text.length <= maxChars) return text
        val window = text.substring(0, maxChars - 1)
        var cut = -1
        for (index in window.indices.reversed()) {
            if (window[index].isWhitespace()) {
                cut = index
                break
            }
        }
        val head = if (cut > 0) window.substring(0, cut).trimEnd() else window.trimEnd()
        if (head.isEmpty()) return "…"
        return "$head…"
    }

    private fun collapseWhitespace(value: String?): String? {
        val collapsed = value?.trim()?.replace(Regex("\\s+"), " ")
        return collapsed?.takeIf { it.isNotEmpty() }
    }
}
