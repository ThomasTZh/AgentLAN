package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.TranscriptItem
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * App-side coverage for the DSH 0.4 built-in Agent Teams transcript fixture:
 * native agent-message/subagent-settled update rows, team_task_* generic tool
 * rows and an image-producing tool result carrying metadata-only attachments.
 */
class AgentTeamV04TranscriptTest {

    private fun savedItems(): List<TranscriptItem> {
        val stream = javaClass.classLoader!!.getResourceAsStream("saved-agent-team-v04-transcript.json")
            ?: error("saved-agent-team-v04-transcript.json is missing from test resources")
        val raw = stream.use { it.readBytes().decodeToString() }
        return ProtocolJson.decodeFromString(ListSerializer(TranscriptItem.serializer()), raw)
    }

    @Test
    fun dsh04TeamTranscriptDecodesAndKeepsUpdatesOutsideWorkGroups() {
        val items = savedItems()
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
        assertEquals(items.map { it.id }, sortTranscript(items).map { it.id })

        val agentMessage = items[0]
        assertTrue(AgentUpdateDisplay.isAgentUpdate(agentMessage, dev.agentlan.mobile.proto.Capabilities(agentUpdates = true)))
        assertEquals("agentMessage", agentMessage.agentUpdate!!.type)
        assertEquals("Task message received", agentMessage.agentUpdate!!.title)
        assertEquals("reviewer", agentMessage.agentUpdate!!.label)
        assertEquals("team:s_root", agentMessage.agentUpdate!!.groupId)
        assertEquals("The patch is ready for review.", agentMessage.agentUpdate!!.summary)

        val settled = items[4]
        assertEquals("subagentSettled", settled.agentUpdate!!.type)
        assertEquals("Subagent run completed", settled.agentUpdate!!.title)
        assertEquals("completed", settled.agentUpdate!!.status)
        assertEquals("Completed", settled.agentUpdate!!.statusLabel)
        assertEquals("reviewer", settled.agentUpdate!!.label)

        // Team task tools stay ordinary tool rows with bounded subject/task_id briefs.
        val create = items[2]
        assertEquals("team_task_create", create.tool!!.name)
        // The generic brief priority shows the description first when both
        // description and subject are present, exactly like other tools.
        assertEquals("Complete details and acceptance criteria.", ToolText.brief(create))
        val update = items[3]
        assertEquals("team_task_update", update.tool!!.name)
        assertEquals("task-1", ToolText.brief(update))
        // No Team task tool result is rendered as an agent update row.
        assertTrue(items.filter { it.kind == "tool" }.all { it.agentUpdate == null })

        // Image result keeps the text envelope and metadata-only attachment.
        val image = items[5]
        assertEquals("read_image", image.tool!!.name)
        assertEquals(1, image.tool!!.attachments.size)
        assertEquals("shot.png", image.tool!!.attachments[0].name)
        assertEquals("image/png", image.tool!!.attachments[0].mime)
        assertEquals("image", image.tool!!.attachments[0].kind)
        assertEquals("shot.png · Image · 12.1 KB", ToolText.attachmentLabel(image.tool!!.attachments[0]))
        assertTrue(ToolText.displayOutput(image).contains("<path>/home/me/shot.png</path>"))

        // Work details groups hold only thinking/tool items; updates and the
        // final answer stay top-level entries at their transcript positions.
        val layout = WorkDetailsBuilder.build(items)
        val entryKeys = layout.entries.map { entry ->
            when (entry) {
                is TranscriptEntry.Item -> entry.item.id
                is TranscriptEntry.WorkGroup -> "work:${entry.group.key}"
            }
        }
        assertEquals(
            listOf(
                "update_5001",
                "work:think_150_1",
                "update_5002",
                "work:tool_call_read_image",
                "asst_150_1",
            ),
            entryKeys,
        )
        assertEquals(2, layout.groups.size)
        val group = layout.groups[0]
        assertEquals(
            listOf("think_150_1", "tool_call_task_create", "tool_call_task_update"),
            group.items.map { it.id },
        )
        assertEquals(
            listOf("tool_call_read_image"),
            layout.groups[1].items.map { it.id },
        )
        assertEquals("Coordinating subagents", WorkDetailsHeader.toolActivityTitle("team_task_create"))
    }
}
