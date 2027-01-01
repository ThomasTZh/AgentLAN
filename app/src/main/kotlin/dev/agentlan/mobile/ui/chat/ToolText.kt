package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.ToolAttachment
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.TranscriptItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * Pure text helpers for the DSH-style thinking/tool member rows (spec 3.5.4 /
 * 3.5.5): the one-line brief priority, the tool output source, Arguments
 * formatting (plain string or pretty 2-space JSON), the compact JSON brief
 * capped at 120 characters, safe terminal/control-character sanitization and
 * display bounds for large outputs/arguments. No Android or Compose types.
 */
object ToolText {
    /** Character bound for every collapsed tool brief, including JSON fallback. */
    const val MAX_JSON_BRIEF = 120

    /** Expanded Arguments preview bound before the "Show all" control. */
    const val ARGUMENT_PREVIEW_CHARS = 8_000

    /** Expanded Output preview bound before the "Show all" control. */
    const val OUTPUT_PREVIEW_CHARS = 12_000

    fun thinkingBrief(text: String): String =
        text.lineSequence()
            .map { line -> line.replace("**", "").trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

    fun toolName(toolName: String?): String = toolName?.trim()?.takeIf { it.isNotEmpty() } ?: "Tool"

    /** Output source: item.text when non-blank, otherwise tool.output (raw). */
    fun output(item: TranscriptItem): String =
        item.text.takeIf { it.isNotBlank() } ?: item.tool?.output.orEmpty()

    /** Output source sanitized for display: ANSI/control sequences removed. */
    fun displayOutput(item: TranscriptItem): String = sanitizeTerminalText(output(item))

    /**
     * Brief priority:
     * description; command/cmd first line; file_path/path/file; subject;
     * task_id; query/pattern; url; agent; session_id/sessionId; name;
     * compact JSON of the input collapsed to one line and capped at 120
     * characters with `…`; first sanitized non-empty output line. Every value
     * collapses runs of whitespace and is capped at 120 characters. Empty when
     * none exists.
     */
    fun brief(item: TranscriptItem): String {
        val input = item.tool?.input
        if (input is JsonObject) {
            for (key in BRIEF_STRING_KEYS) {
                stringField(input, key)?.let { raw ->
                    val line: String? = if (key == "command" || key == "cmd") {
                        firstNonEmptyLine(raw)
                    } else {
                        collapseWhitespace(raw)
                    }
                    if (!line.isNullOrEmpty()) return boundBrief(line)
                }
            }
        }
        if (input != null && input !is JsonNull && !(input is JsonObject && input.isEmpty())) {
            val compact = when (input) {
                is JsonPrimitive -> collapseWhitespace(input.content)
                else -> collapseWhitespace(compactJson(input))
            }
            if (compact.isNotEmpty()) return boundBrief(compact)
        }
        val outputLine = sanitizeTerminalText(output(item))
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        return boundBrief(outputLine)
    }

    /**
     * Arguments section for Detailed/Verbose: null when omitted (missing input,
     * null, empty object or blank plain string); a plain string input shows that
     * string; everything else is pretty-printed JSON with 2-space indentation.
     */
    fun arguments(item: TranscriptItem): String? {
        val input = item.tool?.input ?: return null
        if (input is JsonNull) return null
        if (input is JsonObject && input.isEmpty()) return null
        if (input is JsonPrimitive) {
            val content = input.content
            if (content.isBlank()) return null
            return if (input.isString) content else content.trim()
        }
        return prettyJson(input)
    }

    fun compactJson(element: JsonElement): String = element.toString()

    fun prettyJson(element: JsonElement): String = pretty(element, 0)

    /**
     * Bounded preview for any long display string: returns [text] unchanged
     * when it fits, otherwise the leading characters and `…`. Used for large
     * tool arguments and outputs before the "Show all" control.
     */
    fun preview(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        if (maxChars <= 1) return "…".take(maxChars.coerceAtLeast(0))
        return text.take(maxChars - 1).trimEnd() + "…"
    }

    /**
     * Human-readable line for one metadata-only tool attachment (protocol 1
     * additive v1.6): name, kind and byte size. Never includes bytes or paths.
     */
    fun attachmentLabel(attachment: ToolAttachment): String {
        val kindLabel = when (attachment.kind.trim().lowercase()) {
            "image" -> "Image"
            "file" -> "File"
            else -> attachment.kind.trim().takeIf { it.isNotEmpty() } ?: "File"
        }
        val name = attachment.name.trim().takeIf { it.isNotEmpty() }
            ?: if (kindLabel == "Image") "Image" else "File"
        val parts = mutableListOf(name, kindLabel)
        if (attachment.size > 0L) parts.add(formatBytes(attachment.size))
        return parts.joinToString(" · ")
    }

    /**
     * Banner text for a host-truncated tool result (tool.outputTruncated), or
     * null when the host did not truncate it. [outputText] is the sanitized
     * text actually sent by the host.
     */
    fun truncationNotice(tool: ToolState?, outputText: String): String? {
        if (tool?.outputTruncated != true) return null
        val total = tool.outputSize
        val shown = outputText.length
        return if (total != null && total > shown) {
            "Output truncated by the host. Showing $shown of $total characters."
        } else {
            "Output truncated by the host."
        }
    }

    /**
     * Removes ANSI escape sequences (CSI, OSC, string, charset designators) and
     * non-printing control characters from terminal/command output while
     * keeping newlines and tabs. CRLF and lone CR become newlines so terminal
     * progress overwrites never hide output or render raw control bytes.
     */
    fun sanitizeTerminalText(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val c = text[index]
            when {
                c == '\u001B' -> {
                    index += 1
                    if (index >= text.length) break
                    when (text[index]) {
                        '[' -> {
                            // CSI: parameter/intermediate bytes until a final byte 0x40..0x7E.
                            index += 1
                            while (index < text.length) {
                                val code = text[index].code
                                index += 1
                                if (code in 0x40..0x7E) break
                            }
                        }

                        ']' -> {
                            // OSC: ends at BEL or ST (ESC \).
                            index += 1
                            while (index < text.length) {
                                if (text[index] == '\u0007') {
                                    index += 1
                                    break
                                }
                                if (text[index] == '\u001B' && index + 1 < text.length && text[index + 1] == '\\') {
                                    index += 2
                                    break
                                }
                                index += 1
                            }
                        }

                        'P', 'X', '^', '_' -> {
                            // DCS/SOS/PM/APC string sequences end at ST.
                            index += 1
                            while (index < text.length) {
                                if (text[index] == '\u001B' && index + 1 < text.length && text[index + 1] == '\\') {
                                    index += 2
                                    break
                                }
                                index += 1
                            }
                        }

                        '(', ')', '*', '+', '-', '.', '/' -> {
                            // Charset designator: ESC + designator + one final character.
                            index += 2
                        }

                        else -> index += 1
                    }
                }

                c == '\r' -> {
                    index += 1
                    if (index < text.length && text[index] == '\n') index += 1
                    out.append('\n')
                }

                c == '\n' || c == '\t' -> {
                    out.append(c)
                    index += 1
                }

                c.code < 0x20 || c.code == 0x7F || c.code in 0x80..0x9F -> {
                    index += 1
                }

                else -> {
                    out.append(c)
                    index += 1
                }
            }
        }
        return out.toString()
    }

    private val BRIEF_STRING_KEYS = listOf(
        "description",
        "command",
        "cmd",
        "file_path",
        "path",
        "file",
        "subject",
        "task_id",
        "query",
        "pattern",
        "url",
        "agent",
        "session_id",
        "sessionId",
        "name",
    )

    private fun collapseWhitespace(value: String): String =
        value.trim().replace(Regex("\\s+"), " ")

    private fun boundBrief(value: String): String {
        val collapsed = collapseWhitespace(value)
        if (collapsed.length <= MAX_JSON_BRIEF) return collapsed
        return collapsed.take(MAX_JSON_BRIEF - 1).trimEnd() + "…"
    }

    private fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }

    private fun pretty(element: JsonElement, depth: Int): String = when (element) {
        is JsonObject -> {
            if (element.isEmpty()) {
                "{}"
            } else {
                val indent = "  ".repeat(depth + 1)
                val close = "  ".repeat(depth)
                element.entries.joinToString(separator = ",\n", prefix = "{\n", postfix = "\n$close}") { (key, value) ->
                    "$indent${JsonPrimitive(key)}: ${pretty(value, depth + 1)}"
                }
            }
        }

        is JsonArray -> {
            if (element.isEmpty()) {
                "[]"
            } else {
                val indent = "  ".repeat(depth + 1)
                val close = "  ".repeat(depth)
                element.joinToString(separator = ",\n", prefix = "[\n", postfix = "\n$close]") { value ->
                    indent + pretty(value, depth + 1)
                }
            }
        }

        is JsonNull -> "null"
        is JsonPrimitive -> element.toString()
    }

    private fun stringField(obj: JsonObject, key: String): String? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        val value = primitive.content.trim()
        return value.takeIf { it.isNotEmpty() }
    }

    private fun firstNonEmptyLine(value: String?): String? =
        value?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
}
