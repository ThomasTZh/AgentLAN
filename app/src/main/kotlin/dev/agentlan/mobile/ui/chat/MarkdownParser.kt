package dev.agentlan.mobile.ui.chat

/**
 * Minimal Markdown parser for assistant prose. It covers what the chat surface
 * renders: paragraphs, ATX headings, fenced code blocks, unordered/ordered
 * lists, block quotes and inline code/bold/italic/links. Unknown constructs
 * stay as plain text; nothing is ever dropped.
 *
 * Parsing is pure (no Android or Compose types) so every block and inline rule
 * is covered by JVM unit tests; [MarkdownView] turns the result into text.
 */
sealed interface MarkdownBlock {
    data class Paragraph(val spans: List<InlineSpan>) : MarkdownBlock
    data class Heading(val level: Int, val spans: List<InlineSpan>) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
    data class ListBlock(val ordered: Boolean, val items: List<List<InlineSpan>>) : MarkdownBlock
    data class Quote(val spans: List<InlineSpan>) : MarkdownBlock
}

sealed interface InlineSpan {
    data class Text(val text: String) : InlineSpan
    data class Code(val text: String) : InlineSpan
    data class Bold(val spans: List<InlineSpan>) : InlineSpan
    data class Italic(val spans: List<InlineSpan>) : InlineSpan
    data class Link(val label: List<InlineSpan>, val url: String) : InlineSpan
}

object MarkdownParser {
    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private val unordered = Regex("^\\s*[-*+]\\s+(.*)$")
    private val ordered = Regex("^\\s*\\d+[.)]\\s+(.*)$")
    private val quote = Regex("^\\s*>\\s?(.*)$")

    fun parse(markdown: String): List<MarkdownBlock> {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraph = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks.add(MarkdownBlock.Paragraph(parseInline(paragraph.joinToString("\n"))))
                paragraph.clear()
            }
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmedStart = line.trimStart()
            if (trimmedStart.startsWith("```")) {
                flushParagraph()
                val info = trimmedStart.removePrefix("```").trim()
                val language = info.substringBefore(' ').substringBefore('\t').ifBlank { null }
                i += 1
                val code = mutableListOf<String>()
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    code.add(lines[i])
                    i += 1
                }
                if (i < lines.size) i += 1
                blocks.add(MarkdownBlock.CodeBlock(language = language, code = code.joinToString("\n")))
                continue
            }
            if (trimmedStart.isBlank()) {
                flushParagraph()
                i += 1
                continue
            }
            val headingMatch = heading.matchEntire(trimmedStart)
            if (headingMatch != null) {
                flushParagraph()
                blocks.add(
                    MarkdownBlock.Heading(
                        level = headingMatch.groupValues[1].length,
                        spans = parseInline(headingMatch.groupValues[2].trim()),
                    ),
                )
                i += 1
                continue
            }
            if (unordered.matches(trimmedStart)) {
                flushParagraph()
                val items = mutableListOf<List<InlineSpan>>()
                while (i < lines.size) {
                    val match = unordered.matchEntire(lines[i].trimStart()) ?: break
                    items.add(parseInline(match.groupValues[1]))
                    i += 1
                }
                blocks.add(MarkdownBlock.ListBlock(ordered = false, items = items))
                continue
            }
            if (ordered.matches(trimmedStart)) {
                flushParagraph()
                val items = mutableListOf<List<InlineSpan>>()
                while (i < lines.size) {
                    val match = ordered.matchEntire(lines[i].trimStart()) ?: break
                    items.add(parseInline(match.groupValues[1]))
                    i += 1
                }
                blocks.add(MarkdownBlock.ListBlock(ordered = true, items = items))
                continue
            }
            if (quote.matches(trimmedStart)) {
                flushParagraph()
                val quoted = mutableListOf<String>()
                while (i < lines.size) {
                    val match = quote.matchEntire(lines[i]) ?: break
                    quoted.add(match.groupValues[1])
                    i += 1
                }
                blocks.add(MarkdownBlock.Quote(parseInline(quoted.joinToString("\n"))))
                continue
            }
            paragraph.add(line.trimEnd())
            i += 1
        }
        flushParagraph()
        return blocks
    }

    fun parseInline(text: String): List<InlineSpan> = parseInlineInternal(text, 0, text.length)

    private fun parseInlineInternal(text: String, start: Int, end: Int): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        val buffer = StringBuilder()

        fun flush() {
            if (buffer.isNotEmpty()) {
                out.add(InlineSpan.Text(buffer.toString()))
                buffer.clear()
            }
        }

        var i = start
        while (i < end) {
            val c = text[i]
            if (c == '`') {
                val close = text.indexOf('`', i + 1)
                if (close in (i + 1) until end) {
                    flush()
                    out.add(InlineSpan.Code(text.substring(i + 1, close)))
                    i = close + 1
                    continue
                }
                buffer.append(c)
                i += 1
                continue
            }
            if ((c == '*' || c == '_') && i + 1 < end && text[i + 1] == c) {
                // `_` inside a word (snake_case) is literal text, not emphasis.
                val insideWord = c == '_' && i > start && text[i - 1].isLetterOrDigit()
                val close = if (insideWord) -1 else text.indexOf("$c$c", i + 2)
                if (close in (i + 2) until end) {
                    val after = if (close + 2 < end) text[close + 2] else ' '
                    if (c != '_' || !after.isLetterOrDigit()) {
                        flush()
                        out.add(InlineSpan.Bold(parseInlineInternal(text, i + 2, close)))
                        i = close + 2
                        continue
                    }
                }
                buffer.append(c)
                i += 1
                continue
            }
            if (c == '*' || c == '_') {
                val insideWord = c == '_' && i > start && text[i - 1].isLetterOrDigit()
                val close = if (insideWord) -1 else findSingleMarker(text, i + 1, end, c)
                if (close > i + 1) {
                    flush()
                    out.add(InlineSpan.Italic(parseInlineInternal(text, i + 1, close)))
                    i = close + 1
                    continue
                }
                buffer.append(c)
                i += 1
                continue
            }
            if (c == '[') {
                val closeLabel = text.indexOf(']', i + 1)
                if (closeLabel in (i + 1) until end && closeLabel + 1 < end && text[closeLabel + 1] == '(') {
                    val closeUrl = text.indexOf(')', closeLabel + 2)
                    if (closeUrl in (closeLabel + 2) until end) {
                        val label = text.substring(i + 1, closeLabel)
                        val url = text.substring(closeLabel + 2, closeUrl).trim()
                        if (url.isNotEmpty() && url.none { it.isWhitespace() }) {
                            flush()
                            out.add(
                                InlineSpan.Link(
                                    label = parseInlineInternal(label, 0, label.length),
                                    url = url,
                                ),
                            )
                            i = closeUrl + 1
                            continue
                        }
                    }
                }
                buffer.append(c)
                i += 1
                continue
            }
            buffer.append(c)
            i += 1
        }
        flush()
        return out
    }

    private fun findSingleMarker(text: String, from: Int, end: Int, marker: Char): Int {
        var j = from
        while (j < end) {
            if (text[j] == marker) {
                if (j + 1 < end && text[j + 1] == marker) {
                    j += 2
                    continue
                }
                if (j > from && (marker != '_' || j + 1 >= end || !text[j + 1].isLetterOrDigit())) {
                    return j
                }
            }
            j += 1
        }
        return -1
    }
}
