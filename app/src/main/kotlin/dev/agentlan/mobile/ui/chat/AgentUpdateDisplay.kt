package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.TranscriptItem

/** Tone used for an agent-update status label. */
enum class AgentUpdateTone {
    ACTIVE,
    COMPLETED,
    FAILED,
    NEUTRAL,
}

/**
 * Pure presentation helpers for collapsed inline subagent and Agent Teams
 * updates. Host vocabulary is preserved; missing optional labels fall back to
 * the host ids and an absent summary falls back to the first line of the
 * durable detail text so the collapsed row is still informative.
 */
object AgentUpdateDisplay {
    private val whitespace = Regex("\\s+")

    /**
     * True only for an Agent Teams/subagent update row on a host that
     * advertises `capabilities.agentUpdates`. Hosts without the capability
     * keep the plain notice rendering.
     */
    fun isAgentUpdate(item: TranscriptItem, capabilities: Capabilities): Boolean =
        capabilities.agentUpdates && item.kind == "notice" && item.agentUpdate != null

    fun title(update: AgentUpdate): String =
        update.title.takeIf { it.isNotBlank() }
            ?: update.type.takeIf { it.isNotBlank() }
            ?: "Update"

    fun label(update: AgentUpdate): String? = update.label?.takeIf { it.isNotBlank() }

    /** Secondary collapsed line: host label followed by the one-line summary. */
    fun headerLine(item: TranscriptItem, update: AgentUpdate): String? {
        val parts = listOfNotNull(label(update), summary(item, update))
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Collapsed one-line summary from the host, or the first line of detail text. */
    fun summary(item: TranscriptItem, update: AgentUpdate): String? {
        update.summary?.let(::collapseWhitespace)?.takeIf { it.isNotBlank() }?.let { return it }
        return item.text.lineSequence()
            .map(::collapseWhitespace)
            .firstOrNull { it.isNotBlank() }
    }

    fun statusText(update: AgentUpdate): String? {
        update.statusLabel?.takeIf { it.isNotBlank() }?.let { return it }
        return update.status?.takeIf { it.isNotBlank() }?.let(::statusTokenLabel)
    }

    fun statusTone(update: AgentUpdate): AgentUpdateTone = when (update.status) {
        "running", "claimed", "in_progress", "active" -> AgentUpdateTone.ACTIVE
        "completed" -> AgentUpdateTone.COMPLETED
        "failed" -> AgentUpdateTone.FAILED
        else -> AgentUpdateTone.NEUTRAL
    }

    fun toggleLabel(expanded: Boolean): String = if (expanded) "Collapse update" else "Expand update"

    /** Known normalized/harness tokens get readable labels; unknown ids show verbatim. */
    fun statusTokenLabel(token: String): String = when (token) {
        "pending" -> "Pending"
        "running" -> "Running"
        "active" -> "Active"
        "inactive" -> "Inactive"
        "completed" -> "Completed"
        "failed" -> "Failed"
        "stopped" -> "Stopped"
        "cancelled" -> "Cancelled"
        "claimed" -> "Claimed"
        "in_progress" -> "In progress"
        else -> token
    }

    fun memberLine(member: AgentUpdate.Member): String {
        val name = member.name.takeIf { it.isNotBlank() }
            ?: member.id?.takeIf { it.isNotBlank() }
            ?: "Member"
        val parts = mutableListOf(name)
        member.role?.takeIf { it.isNotBlank() }?.let(parts::add)
        member.status?.takeIf { it.isNotBlank() }?.let { parts.add(statusTokenLabel(it)) }
        return parts.joinToString(" · ")
    }

    fun taskLine(task: AgentUpdate.TaskItem): String {
        val title = task.subject?.takeIf { it.isNotBlank() }
            ?: task.id.takeIf { it.isNotBlank() }
            ?: "Task"
        val parts = mutableListOf(title)
        task.assignee?.takeIf { it.isNotBlank() }?.let(parts::add)
        task.status?.takeIf { it.isNotBlank() }?.let { parts.add(statusTokenLabel(it)) }
        return parts.joinToString(" · ")
    }

    private fun collapseWhitespace(value: String): String = value.trim().replace(whitespace, " ")
}
