package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ToolAttachment
import dev.agentlan.mobile.proto.TranscriptItem
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for safe generic rendering of DSH 0.4 tool calls/results:
 * unknown tools and extra arguments, image/file attachment metadata, host
 * truncation notices and previews, oversized arguments, and terminal/ANSI
 * sanitization. Every non-Team tool stays an ordinary generic tool row.
 */
@RunWith(AndroidJUnit4::class)
class GenericToolUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun textOf(tag: String): String =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }
            .orEmpty()

    private fun render(items: List<TranscriptItem>) {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(items = items, workDetailsMode = WorkDetailsMode.VERBOSE),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun unknownToolRendersGenericallyWithOpaqueExtraArguments() {
        val input = buildJsonObject {
            put("description", "Future tool")
            put("sandbox_permissions", "danger-full-access")
            put("justification", "Need to inspect restricted files")
            put("future_argument", buildJsonObject { put("nested", true) })
        }
        render(
            listOf(
                ChatFixtures.user("u1"),
                ChatFixtures.tool(
                    id = "future",
                    name = "future_tool",
                    input = input,
                    output = "result ok",
                    toolStatus = "completed",
                    itemStatus = "complete",
                ),
            ),
        )
        rule.onNodeWithText("Tool · future_tool").assertExists()
        val arguments = textOf("tool-arguments-future")
        assertTrue(arguments.contains("\"sandbox_permissions\": \"danger-full-access\""))
        assertTrue(arguments.contains("\"justification\": \"Need to inspect restricted files\""))
        assertTrue(arguments.contains("\"future_argument\""))
        rule.onNodeWithTag("tool-output-future").assertTextEquals("result ok")
    }

    @Test
    fun imageAndFileToolResultsShowAttachmentMetadataWithoutNoOutput() {
        val image = ToolAttachment(
            id = "sha256:abc",
            name = "shot.png",
            mime = "image/png",
            size = 12345L,
            kind = "image",
        )
        val file = ToolAttachment(id = "sha256:def", name = "report.pdf", mime = "application/pdf", size = 2_097_152L, kind = "file")
        render(
            listOf(
                ChatFixtures.user("u1"),
                // Empty text output + attachment: must not claim "No output".
                ChatFixtures.tool(
                    id = "img1",
                    name = "read_image",
                    input = buildJsonObject { put("path", "/home/me/shot.png") },
                    output = "",
                    attachments = listOf(image),
                    toolStatus = "completed",
                    itemStatus = "complete",
                ),
                // Envelope text plus page image attachments (document_render shape).
                ChatFixtures.tool(
                    id = "img2",
                    name = "document_render",
                    input = buildJsonObject { put("input", "/home/me/report.pdf") },
                    output = "Rendered 1 page",
                    attachments = listOf(image, file),
                    toolStatus = "completed",
                    itemStatus = "complete",
                ),
            ),
        )
        rule.onNodeWithTag("tool-attachment-img1-0").assertTextEquals("shot.png · Image · 12.1 KB")
        rule.onNodeWithText("No output").assertDoesNotExist()
        rule.onNodeWithTag("tool-output-img1").assertDoesNotExist()
        rule.onNodeWithTag("tool-output-img2").assertTextEquals("Rendered 1 page")
        rule.onNodeWithTag("tool-attachment-img2-0").assertTextEquals("shot.png · Image · 12.1 KB")
        rule.onNodeWithTag("tool-attachment-img2-1").assertTextEquals("report.pdf · File · 2.0 MB")
    }

    @Test
    fun hostTruncatedOutputShowsNoticePreviewAndShowAllControl() {
        val full = "x".repeat(12_500)
        render(
            listOf(
                ChatFixtures.user("u1"),
                ChatFixtures.tool(
                    id = "big",
                    name = "bash",
                    input = buildJsonObject { put("command", "cat huge.log") },
                    output = full,
                    toolStatus = "completed",
                    itemStatus = "complete",
                    outputTruncated = true,
                    outputSize = 262_144L,
                ),
            ),
        )
        rule.onNodeWithTag("tool-truncated-big").assertTextEquals(
            "Output truncated by the host. Showing 12500 of 262144 characters.",
        )
        val clipped = textOf("tool-output-big")
        assertEquals(ToolText.OUTPUT_PREVIEW_CHARS, clipped.length)
        assertTrue(clipped.endsWith("…"))
        rule.onNodeWithTag("tool-output-more-big").assertTextEquals("Show all").performClick()
        rule.waitForIdle()
        assertEquals(full, textOf("tool-output-big"))
        rule.onNodeWithTag("tool-output-more-big").assertTextEquals("Show less").performClick()
        rule.waitForIdle()
        assertEquals(ToolText.OUTPUT_PREVIEW_CHARS, textOf("tool-output-big").length)
    }

    @Test
    fun oversizedArgumentsArePreviewedWithShowAllAndKeepExtraArguments() {
        val content = "y".repeat(9_000)
        val input = buildJsonObject {
            put("description", "Write generated file")
            put("command", "write /tmp/file")
            put("content", content)
            put("sandbox_permissions", "danger-full-access")
            put("justification", "Need write access")
        }
        render(
            listOf(
                ChatFixtures.user("u1"),
                ChatFixtures.tool(
                    id = "write",
                    name = "write",
                    input = input,
                    output = "written",
                    toolStatus = "completed",
                    itemStatus = "complete",
                ),
            ),
        )
        val clipped = textOf("tool-arguments-write")
        assertEquals(ToolText.ARGUMENT_PREVIEW_CHARS, clipped.length)
        assertTrue(clipped.endsWith("…"))
        assertFalse(clipped.contains(content))
        rule.onNodeWithTag("tool-arguments-more-write").assertTextEquals("Show all").performClick()
        rule.waitForIdle()
        val shown = textOf("tool-arguments-write")
        assertTrue(shown.contains("\"content\": \"$content\""))
        assertTrue(shown.contains("\"sandbox_permissions\": \"danger-full-access\""))
        assertTrue(shown.contains("\"justification\": \"Need write access\""))
        rule.onNodeWithTag("tool-arguments-more-write").assertTextEquals("Show less")
    }

    @Test
    fun terminalOutputSanitizesAnsiAndControlSequencesForDisplay() {
        render(
            listOf(
                ChatFixtures.user("u1"),
                ChatFixtures.tool(
                    id = "term",
                    name = "terminal_send",
                    input = buildJsonObject { put("sessionId", "term-1"); put("text", "ls") },
                    output = "\u001B[31merror\u001B[0m\r\nline\u0007\u001B]0;title\u0007",
                    toolStatus = "completed",
                    itemStatus = "complete",
                ),
            ),
        )
        val shown = textOf("tool-output-term")
        assertEquals("error\nline", shown)
        assertFalse(shown.contains("\u001B"))
        assertFalse(shown.contains("\u0007"))
    }

    @Test
    fun representativeDshToolsRenderAsGenericRowsInOneTranscript() {
        val names = listOf(
            "terminal_send",
            "job_list",
            "run_code",
            "present",
            "document_convert",
            "session_event_read",
            "mcp__playwright__browser_take_screenshot",
            "team_task_list",
            "subagent_fork",
            "list_agents",
            "ask_user_question",
        )
        val holder = mutableStateOf(listOf<TranscriptItem>(ChatFixtures.user("u1")))
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(items = holder.value, workDetailsMode = WorkDetailsMode.VERBOSE),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
        val tools = names.mapIndexed { index, name ->
            ChatFixtures.tool(
                id = "tool_$index",
                name = name,
                input = buildJsonObject { put("description", "Run $name"); put("task_id", "task-1") },
                output = "ok",
                createdAt = 20L + index,
                toolStatus = "completed",
                itemStatus = "complete",
            )
        }
        holder.value = listOf(ChatFixtures.user("u1")) + tools
        rule.waitForIdle()
        for (name in names) {
            rule.onNodeWithText("Tool · $name").assertExists()
        }
    }
}
