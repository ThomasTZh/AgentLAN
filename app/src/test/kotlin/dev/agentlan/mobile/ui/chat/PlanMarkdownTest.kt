package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.ToolState
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM checks for whole-plan detection (`exit_plan_mode` tool input) and
 * the Work details exclusion rule (docs/host-protocol.md 8.4/8.10).
 */
class PlanMarkdownTest {

    private val plan = "# Ship the feature\n\n1. Build\n2. Test\n\n```kotlin\nfun main() {}\n```"

    private fun planItem(
        id: String = "plan_1",
        name: String = PlanMarkdown.PLAN_TOOL_NAME,
        input: JsonElement? = buildJsonObject { put("plan", plan) },
        output: String? = "Plan approved — plan mode exited.",
        itemStatus: String? = "streaming",
        toolStatus: String? = "running",
    ): TranscriptItem = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = output ?: "",
        createdAt = 30,
        status = itemStatus,
        tool = ToolState(callId = "call_plan", name = name, input = input, output = output, status = toolStatus),
    )

    @Test
    fun completePlanToolInputBecomesThePlanDocument() {
        val document = PlanMarkdown.planOf(planItem())
        assertEquals("Ship the feature", document!!.title)
        // The payload is the exact plan string as sent, never the tool output.
        assertEquals(plan, document.markdown)
        assertFalse(document.markdown.contains("Plan approved"))
    }

    @Test
    fun completePlanRendersRegardlessOfToolOrItemStatus() {
        // DSH keeps the tool running while the plan review is pending, and the
        // plan card remains after approval, a failed call or dismissal.
        for (toolStatus in listOf("running", "completed", "error")) {
            for (itemStatus in listOf("streaming", "complete", "failed", "stopped")) {
                val item = planItem(toolStatus = toolStatus, itemStatus = itemStatus)
                assertEquals("status $toolStatus/$itemStatus", "Ship the feature", PlanMarkdown.planOf(item)?.title)
            }
        }
    }

    @Test
    fun planWithLeadingWhitespaceUsesTheFirstHeadingButKeepsTheOriginalMarkdown() {
        val raw = "\n\n  # Trimmed title  \nBody\n"
        val item = planItem(input = buildJsonObject { put("plan", raw) })
        val document = PlanMarkdown.planOf(item)
        assertEquals("Trimmed title", document!!.title)
        assertEquals(raw, document.markdown)
    }

    @Test
    fun partialOrMalformedPlanPayloadsNeverBecomePlans() {
        val invalid: List<Pair<String, JsonElement?>> = listOf(
            "absent input" to null,
            "non-object input" to JsonPrimitive("{\"plan\":\"# P"),
            "missing plan" to buildJsonObject { put("other", "# Plan") },
            "blank plan" to buildJsonObject { put("plan", "   \n\t ") },
            "no heading" to buildJsonObject { put("plan", "1. Build\n2. Deploy") },
            "heading without text" to buildJsonObject { put("plan", "#   \n  ") },
            "hash without space" to buildJsonObject { put("plan", "#Plan\nBody") },
            "heading on a later line only" to buildJsonObject { put("plan", "Intro\n# Plan\nBody") },
            "number plan" to buildJsonObject { put("plan", 5) },
            "boolean plan" to buildJsonObject { put("plan", true) },
        )
        for ((label, input) in invalid) {
            assertNull(label, PlanMarkdown.planOf(planItem(input = input)))
        }
    }

    @Test
    fun otherToolsAndItemsAreNeverPlans() {
        // The plan is in the output text only: never inferred from output or prose.
        assertNull(PlanMarkdown.planOf(planItem(input = null, output = "# Plan\nBody")))
        assertNull(PlanMarkdown.planOf(planItem(name = "bash")))
        assertNull(PlanMarkdown.planOf(planItem(name = "exit_plan_mode_tool")))
        assertNull(
            PlanMarkdown.planOf(
                TranscriptItem(id = "a1", role = "assistant", kind = "message", text = "# Plan\nBody", createdAt = 1),
            ),
        )
        // A tool item without the tool block is not a plan.
        assertNull(
            PlanMarkdown.planOf(
                TranscriptItem(id = "t0", role = "assistant", kind = "tool", text = "# Plan", createdAt = 1, tool = null),
            ),
        )
    }

    @Test
    fun wholePlanItemsAreNotFoldedIntoWorkDetails() {
        val planRow = planItem(id = "plan_1", itemStatus = "complete", toolStatus = "completed")
        val partialPlanRow = planItem(
            id = "plan_partial",
            input = buildJsonObject { put("plan", "1. Build without a heading") },
            itemStatus = "complete",
            toolStatus = "completed",
        )
        val otherTool = TranscriptItem(
            id = "tool_1",
            role = "assistant",
            kind = "tool",
            text = "file.txt",
            createdAt = 31,
            status = "complete",
            tool = ToolState(callId = "call_1", name = "bash", input = buildJsonObject { put("cmd", "ls") }, output = "file.txt", status = "completed"),
        )

        assertFalse(WorkDetailsBuilder.isWorkItem(planRow))
        assertTrue(WorkDetailsBuilder.isWorkItem(partialPlanRow))
        assertTrue(WorkDetailsBuilder.isWorkItem(otherTool))

        // A turn with only a plan has no Work details group and keeps the plan
        // as its own transcript entry at its original position.
        val onlyPlan = WorkDetailsBuilder.build(
            listOf(
                TranscriptItem(id = "u1", role = "user", kind = "message", text = "Plan it", createdAt = 10),
                planRow,
                TranscriptItem(id = "a1", role = "assistant", kind = "message", text = "Done", createdAt = 40),
            ),
        )
        assertTrue(onlyPlan.groups.isEmpty())
        assertEquals(
            listOf("u1", "plan_1", "a1"),
            onlyPlan.entries.map { entry ->
                when (entry) {
                    is TranscriptEntry.Item -> entry.item.id
                    is TranscriptEntry.WorkGroup -> "group:${entry.group.key}"
                }
            },
        )

        // A partial plan stays a work item and folds with the other tools.
        val mixed = WorkDetailsBuilder.build(
            listOf(
                TranscriptItem(id = "u2", role = "user", kind = "message", text = "Go", createdAt = 10),
                partialPlanRow,
                otherTool,
                planRow,
            ),
        )
        assertEquals(1, mixed.groups.size)
        assertEquals(listOf("plan_partial", "tool_1"), mixed.groups[0].items.map { it.id })
        assertEquals(
            listOf("u2", "group:plan_partial", "plan_1"),
            mixed.entries.map { entry ->
                when (entry) {
                    is TranscriptEntry.Item -> entry.item.id
                    is TranscriptEntry.WorkGroup -> "group:${entry.group.key}"
                }
            },
        )
    }
}
