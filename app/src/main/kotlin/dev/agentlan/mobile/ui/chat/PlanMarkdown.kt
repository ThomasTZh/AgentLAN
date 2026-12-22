package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TranscriptItem
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One complete plan presented by a plan-mode tool: its heading title and Markdown body. */
data class PlanDocument(
    val title: String,
    val markdown: String,
)

/**
 * Whole-plan detection for plan-mode tool calls (docs/host-protocol.md 8.4).
 *
 * DSH's plan-mode tool is `exit_plan_mode` with input `{ "plan": "# Plan..." }`:
 * the complete plan as Markdown starting with a level-1 heading. DSH appends
 * the complete `tool/call` arguments before the plan review and keeps the tool
 * status running while the review is pending, so a whole plan is trusted by
 * shape, never by item or tool status: a `streaming` or `running` item with a
 * complete plan object renders immediately, and a completed, failed or
 * unapproved call keeps its plan. Partial or streaming arguments are never
 * placed in `tool.input` by a conforming host, and any absent, non-string,
 * blank or heading-less `plan` falls back to the existing tool-row rendering:
 * an incomplete plan is never shown as a plan.
 *
 * This is a pure client rule with no protocol field, so it works against
 * older hosts that already send `tool.input` for the durable call.
 */
object PlanMarkdown {
    /** The DSH plan-mode tool name; Pi 1.4.0 has no plan-mode tool. */
    const val PLAN_TOOL_NAME: String = "exit_plan_mode"

    /** A level-1 Markdown heading with non-whitespace text on its first line. */
    private val HEADING = Regex("^#\\s+(\\S[^\\r\\n]*)")

    /**
     * Returns the plan when [item] is a plan-mode tool call carrying a whole
     * plan, otherwise null so the item keeps its existing rendering.
     */
    fun planOf(item: TranscriptItem): PlanDocument? {
        if (item.kind != "tool") return null
        val tool = item.tool ?: return null
        if (tool.name != PLAN_TOOL_NAME) return null
        val input = tool.input as? JsonObject ?: return null
        val planElement = input["plan"] as? JsonPrimitive ?: return null
        // A JSON number/boolean is a primitive too; only a JSON string is a plan.
        if (!planElement.isString) return null
        val plan = planElement.contentOrNull ?: return null
        val trimmed = plan.trim()
        if (trimmed.isEmpty()) return null
        val match = HEADING.find(trimmed) ?: return null
        val title = match.groupValues[1].trim()
        if (title.isEmpty()) return null
        // The payload is the exact plan string as sent (not trimmed, not the
        // tool output or the item text).
        return PlanDocument(title = title, markdown = plan)
    }
}
