package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for the DSH tool/thinking text helpers (spec 3.5.4 / 3.5.5). */
class ToolTextTest {

    private fun item(
        text: String = "",
        toolName: String = "bash",
        toolStatus: String? = "completed",
        input: kotlinx.serialization.json.JsonElement? = null,
        toolOutput: String? = "out",
    ) = TranscriptItem(
        id = "t1",
        role = "assistant",
        kind = "tool",
        text = text,
        status = toolStatus,
        tool = ToolState(callId = "c1", name = toolName, input = input, output = toolOutput, status = toolStatus),
    )

    private fun input(vararg pairs: Pair<String, Any>) = buildJsonObject {
        for ((key, value) in pairs) {
            when (value) {
                is String -> put(key, value)
                is Int -> put(key, value)
                is Boolean -> put(key, value)
                else -> error("unsupported $value")
            }
        }
    }

    @Test
    fun thinkingBriefIsTheFirstNonEmptyLineWithBoldMarkersRemoved() {
        assertEquals("Let me check the logs", ToolText.thinkingBrief("\n\n**Let me check the logs**\nmore detail"))
        assertEquals("plain reasoning", ToolText.thinkingBrief("plain reasoning"))
        assertEquals("step two now", ToolText.thinkingBrief("  step **two** now  "))
        assertEquals("", ToolText.thinkingBrief("   \n\n  "))
        // Live streaming text changes the brief.
        assertEquals("partial", ToolText.thinkingBrief("partial"))
    }

    @Test
    fun toolNameIsTrimmedWithFallback() {
        assertEquals("bash", ToolText.toolName(" bash "))
        assertEquals("Tool", ToolText.toolName(""))
        assertEquals("Tool", ToolText.toolName("   "))
        assertEquals("Tool", ToolText.toolName(null))
    }

    @Test
    fun outputPrefersItemTextThenToolOutput() {
        assertEquals("item text", ToolText.output(item(text = "item text", toolOutput = "tool output")))
        assertEquals("tool output", ToolText.output(item(text = "", toolOutput = "tool output")))
        assertEquals("tool output", ToolText.output(item(text = "  ", toolOutput = "tool output")))
        assertEquals("", ToolText.output(item(text = "", toolOutput = null)))
    }

    @Test
    fun briefPriorityDescriptionCommandFileQueryUrlJsonOutput() {
        val description = input("description" to "List files", "command" to "ls", "url" to "http://x")
        assertEquals("List files", ToolText.brief(item(input = description)))

        val command = input("command" to "ls -la\nsecond line", "file_path" to "/tmp/a")
        assertEquals("ls -la", ToolText.brief(item(input = command)))

        val cmd = input("cmd" to "npm test\nmore", "file_path" to "/tmp/a")
        assertEquals("npm test", ToolText.brief(item(input = cmd)))

        val filePath = input("file_path" to "/tmp/file.kt", "path" to "/tmp/other", "query" to "q")
        assertEquals("/tmp/file.kt", ToolText.brief(item(input = filePath)))

        val path = input("path" to "/tmp/only", "query" to "q")
        assertEquals("/tmp/only", ToolText.brief(item(input = path)))

        val query = input("query" to "needle", "pattern" to "pat", "url" to "http://x")
        assertEquals("needle", ToolText.brief(item(input = query)))

        val pattern = input("pattern" to "glob**", "url" to "http://x")
        assertEquals("glob**", ToolText.brief(item(input = pattern)))

        val url = input("url" to "https://example.test/path")
        assertEquals("https://example.test/path", ToolText.brief(item(input = url)))
    }

    @Test
    fun blankPriorityFieldsAreSkipped() {
        val input = input("description" to "   ", "command" to "\n   ", "file_path" to " ", "url" to "http://x")
        assertEquals("http://x", ToolText.brief(item(input = input)))
    }

    @Test
    fun compactJsonBriefIsOneLineCappedAt120WithEllipsis() {
        val short = input("alpha" to "a b", "beta" to 2)
        val shortBrief = ToolText.brief(item(input = short, toolOutput = "ignored output"))
        assertFalse(shortBrief.contains('\n'))
        assertTrue(shortBrief.contains("\"alpha\""))
        assertTrue(shortBrief.length <= 120)

        val long = input("alpha" to "x".repeat(300))
        val longBrief = ToolText.brief(item(input = long, toolOutput = "ignored output"))
        assertEquals(120, longBrief.length)
        assertTrue(longBrief.endsWith("…"))
        assertFalse(longBrief.contains('\n'))
    }

    @Test
    fun emptyObjectInputIsTreatedAsNoInputAndFallsBackToOutput() {
        val empty = buildJsonObject { }
        assertEquals("first output line", ToolText.brief(item(input = empty, toolOutput = "\nfirst output line\nsecond")))
        assertEquals("first output line", ToolText.brief(item(input = null, toolOutput = "\n first output line \nsecond")))
        assertEquals("", ToolText.brief(item(input = null, toolOutput = "  \n ")))
    }

    @Test
    fun argumentsOmitMissingNullEmptyObjectAndBlankString() {
        assertNull(ToolText.arguments(item(input = null)))
        assertNull(ToolText.arguments(item(input = JsonNull)))
        assertNull(ToolText.arguments(item(input = buildJsonObject { })))
        assertNull(ToolText.arguments(item(input = JsonPrimitive("   "))))

        assertEquals("plain string input", ToolText.arguments(item(input = JsonPrimitive("plain string input"))))
        assertEquals("42", ToolText.arguments(item(input = JsonPrimitive(42))))
        assertEquals("true", ToolText.arguments(item(input = JsonPrimitive(true))))
    }

    @Test
    fun argumentsPrettyPrintJsonWithTwoSpaceIndentation() {
        val input = buildJsonObject {
            put("command", "ls -la")
            put("nested", buildJsonObject { put("ok", true) })
            put("items", buildJsonArray { add(JsonPrimitive(1)); add(JsonPrimitive(2)) })
        }
        val pretty = ToolText.arguments(item(input = input))!!
        assertEquals(
            "{\n" +
                "  \"command\": \"ls -la\",\n" +
                "  \"nested\": {\n" +
                "    \"ok\": true\n" +
                "  },\n" +
                "  \"items\": [\n" +
                "    1,\n" +
                "    2\n" +
                "  ]\n" +
                "}",
            pretty,
        )
        // Re-parseable JSON, 2-space indentation at each level.
        assertEquals("{}", ToolText.prettyJson(buildJsonObject { }))
        assertEquals("[]", ToolText.prettyJson(buildJsonArray { }))
    }

    @Test
    fun compactJsonIsSingleLine() {
        val input = buildJsonObject {
            put("command", "ls -la")
            put("flag", true)
        }
        assertEquals("{\"command\":\"ls -la\",\"flag\":true}", ToolText.compactJson(input))
        assertFalse(ToolText.compactJson(input).contains('\n'))
    }
}
