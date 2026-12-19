package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TranscriptItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Pure text helpers for the DSH-style thinking/tool member rows (spec 3.5.4 /
 * 3.5.5): the one-line brief priority, the tool output source, Arguments
 * formatting (plain string or pretty 2-space JSON) and the compact JSON brief
 * capped at 120 characters. No Android or Compose types.
 */
object ToolText {
    private const val MAX_JSON_BRIEF = 120

    fun thinkingBrief(text: String): String =
        text.lineSequence()
            .map { line -> line.replace("**", "").trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

    fun toolName(toolName: String?): String = toolName?.trim()?.takeIf { it.isNotEmpty() } ?: "Tool"

    /** Output source: item.text when non-blank, otherwise tool.output. */
    fun output(item: TranscriptItem): String =
        item.text.takeIf { it.isNotBlank() } ?: item.tool?.output.orEmpty()

    /**
     * Brief priority (spec 3.5.5):
     * description; command/cmd first line; file_path/path; query/pattern; url;
     * compact JSON of the input collapsed to one line and capped at 120
     * characters with `…`; first non-empty output line. Empty when none exists.
     */
    fun brief(item: TranscriptItem): String {
        val input = item.tool?.input
        if (input is JsonObject) {
            stringField(input, "description")?.let { return it }
            firstNonEmptyLine(stringField(input, "command"))?.let { return it }
            firstNonEmptyLine(stringField(input, "cmd"))?.let { return it }
            stringField(input, "file_path")?.let { return it }
            stringField(input, "path")?.let { return it }
            stringField(input, "query")?.let { return it }
            stringField(input, "pattern")?.let { return it }
            stringField(input, "url")?.let { return it }
        }
        if (input != null && input !is JsonNull && !(input is JsonObject && input.isEmpty())) {
            val compact = when (input) {
                is JsonPrimitive -> input.content.trim()
                else -> compactJson(input).trim()
            }
            if (compact.isNotEmpty()) {
                return if (compact.length <= MAX_JSON_BRIEF) compact else compact.take(MAX_JSON_BRIEF - 1) + "…"
            }
        }
        return output(item).lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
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
