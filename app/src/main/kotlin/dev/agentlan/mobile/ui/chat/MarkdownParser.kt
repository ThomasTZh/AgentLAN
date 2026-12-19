package dev.agentlan.mobile.ui.chat

/**
 * Markdown parser for chat messages. It covers common Markdown as it appears
 * in assistant output: paragraphs, ATX and setext headings, fenced code blocks
 * (backtick or tilde fences), horizontal rules, ordered/unordered lists with
 * nesting and task items, block quotes containing any block, GFM pipe tables
 * and inline code, emphasis/strong, strikethrough, links and autolinks.
 * Unknown constructs stay as plain text; nothing is ever dropped.
 *
 * Parsing is pure (no Android or Compose types) so every block and inline rule
 * is covered by JVM unit tests; [MarkdownView] turns the result into Compose
 * text and tables.
 */
sealed interface MarkdownBlock {
    data class Paragraph(val spans: List<InlineSpan>) : MarkdownBlock
    data class Heading(val level: Int, val spans: List<InlineSpan>) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
    data class ListBlock(
        val ordered: Boolean,
        val start: Int = 1,
        val items: List<ListItem>,
    ) : MarkdownBlock
    data class Quote(val blocks: List<MarkdownBlock>) : MarkdownBlock
    data class Table(
        val header: List<List<InlineSpan>>,
        val alignments: List<TableAlignment>,
        val rows: List<List<List<InlineSpan>>>,
    ) : MarkdownBlock {
        val columnCount: Int get() = header.size
    }
    data object HorizontalRule : MarkdownBlock
}

/** Column alignment from a GFM table delimiter row. */
enum class TableAlignment { START, CENTER, END }

/** GFM task-list marker state for a list item. */
enum class TaskState { UNCHECKED, CHECKED }

data class ListItem(
    val spans: List<InlineSpan>,
    val task: TaskState? = null,
    val children: List<MarkdownBlock.ListBlock> = emptyList(),
)

sealed interface InlineSpan {
    data class Text(val text: String) : InlineSpan
    data class Code(val text: String) : InlineSpan
    data class Bold(val spans: List<InlineSpan>) : InlineSpan
    data class Italic(val spans: List<InlineSpan>) : InlineSpan
    data class Strikethrough(val spans: List<InlineSpan>) : InlineSpan
    data class Link(val label: List<InlineSpan>, val url: String) : InlineSpan
}

object MarkdownParser {
    private val headingRegex = Regex("^(#{1,6})(?:\\s+(.*))?$")
    private val closingHashesRegex = Regex("\\s+#+$")
    private val quoteRegex = Regex("^\\s*>\\s?(.*)$")
    private val unorderedMarkerRegex = Regex("^([ \\t]*)([-+*])(?:[ \\t]+(.*))?$")
    private val orderedMarkerRegex = Regex("^([ \\t]*)(\\d{1,9})([.)])(?:[ \\t]+(.*))?$")
    private val taskRegex = Regex("^\\[([ xX])\\](?:\\s+(.*))?$")
    private val delimiterCellRegex = Regex("^:?-+:?$")

    // LazyColumn disposes and recreates off-screen messages while scrolling a
    // long chat; parsing the same 1-5 ms Markdown message again on every
    // re-entry was a repeated Slow-UI-thread source. Keep a small LRU of parse
    // results (bounded characters so large messages/attachments cannot pin
    // heap). Pure function: the cached lists are never mutated by callers.
    private const val CACHE_ENTRIES = 64
    private const val CACHE_MAX_CHARS = 32_768
    private val parseCache = object : LinkedHashMap<String, List<MarkdownBlock>>(CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MarkdownBlock>>): Boolean =
            size > CACHE_ENTRIES
    }

    fun parse(markdown: String): List<MarkdownBlock> {
        val cacheable = markdown.length <= CACHE_MAX_CHARS
        if (cacheable) {
            synchronized(parseCache) {
                parseCache[markdown]?.let { return it }
            }
        }
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val blocks = parseBlocks(normalized.split('\n'))
        if (cacheable) {
            synchronized(parseCache) { parseCache[markdown] = blocks }
        }
        return blocks
    }

    private fun parseBlocks(lines: List<String>): List<MarkdownBlock> {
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
            val trimmed = line.trim()

            val fence = fenceStart(trimmed)
            if (fence != null) {
                flushParagraph()
                val (marker, length, info) = fence
                val language = info.substringBefore(' ').substringBefore('\t').ifBlank { null }
                i += 1
                val code = mutableListOf<String>()
                while (i < lines.size && !isFenceClose(lines[i].trim(), marker, length)) {
                    code.add(lines[i])
                    i += 1
                }
                if (i < lines.size) i += 1
                blocks.add(MarkdownBlock.CodeBlock(language = language, code = code.joinToString("\n")))
                continue
            }
            if (trimmed.isEmpty()) {
                flushParagraph()
                i += 1
                continue
            }
            if (paragraph.isNotEmpty()) {
                val setext = setextLevel(trimmed)
                if (setext != null) {
                    val spans = parseInline(paragraph.joinToString("\n").trim())
                    paragraph.clear()
                    blocks.add(MarkdownBlock.Heading(level = setext, spans = spans))
                    i += 1
                    continue
                }
            }
            if (isHorizontalRule(trimmed)) {
                flushParagraph()
                blocks.add(MarkdownBlock.HorizontalRule)
                i += 1
                continue
            }
            val headingMatch = if (trimmed.startsWith("#")) headingRegex.matchEntire(trimmed) else null
            if (headingMatch != null) {
                flushParagraph()
                val title = headingMatch.groupValues[2].trim().replace(closingHashesRegex, "").trimEnd()
                blocks.add(
                    MarkdownBlock.Heading(
                        level = headingMatch.groupValues[1].length,
                        spans = parseInline(title),
                    ),
                )
                i += 1
                continue
            }
            if (line.contains('|')) {
                val table = parseTable(lines, i)
                if (table != null) {
                    flushParagraph()
                    blocks.add(table.first)
                    i = table.second
                    continue
                }
            }
            val listMarker = matchListMarker(line)
            if (listMarker != null) {
                flushParagraph()
                val (list, next) = parseList(lines, i, listMarker.indent, listMarker.ordered)
                blocks.add(list)
                i = next
                continue
            }
            val quoteMatch = if (startsQuote(line)) quoteRegex.matchEntire(line) else null
            if (quoteMatch != null) {
                flushParagraph()
                val quoted = mutableListOf<String>()
                while (i < lines.size) {
                    if (!startsQuote(lines[i])) break
                    val match = quoteRegex.matchEntire(lines[i]) ?: break
                    quoted.add(match.groupValues[1])
                    i += 1
                }
                blocks.add(MarkdownBlock.Quote(parseBlocks(quoted)))
                continue
            }
            paragraph.add(line.trimEnd())
            i += 1
        }
        flushParagraph()
        return blocks
    }

    private data class Fence(val marker: Char, val length: Int, val info: String)

    private fun fenceStart(trimmed: String): Fence? {
        val marker = trimmed.firstOrNull() ?: return null
        if (marker != '`' && marker != '~') return null
        val length = trimmed.takeWhile { it == marker }.length
        if (length < 3) return null
        val info = trimmed.substring(length)
        if (marker == '`' && info.contains('`')) return null
        return Fence(marker, length, info.trim())
    }

    private fun isFenceClose(trimmed: String, marker: Char, length: Int): Boolean {
        val run = trimmed.takeWhile { it == marker }.length
        return run >= length && trimmed.substring(run).isBlank()
    }

    /** One or more `=` (level 1) or `-` (level 2) characters; CommonMark setext underline. */
    private fun setextLevel(trimmed: String): Int? {
        val marker = trimmed.firstOrNull() ?: return null
        if (marker != '=' && marker != '-') return null
        if (trimmed.any { it != marker }) return null
        return if (marker == '=') 1 else 2
    }

    private fun isHorizontalRule(trimmed: String): Boolean {
        if (trimmed.length < 3) return false
        val marker = trimmed[0]
        if (marker != '*' && marker != '-' && marker != '_') return false
        var count = 0
        for (c in trimmed) {
            when (c) {
                marker -> count += 1
                ' ', '\t' -> Unit
                else -> return false
            }
        }
        return count >= 3
    }

    private data class ListMarker(
        val indent: Int,
        val ordered: Boolean,
        val number: Int,
        val content: String,
        val task: TaskState?,
    )

    private fun matchListMarker(line: String): ListMarker? {
        // Cheap first-character gate: prose is the overwhelmingly common line
        // in a long Markdown message and must not pay two regex attempts.
        var first = 0
        while (first < line.length && (line[first] == ' ' || line[first] == '\t')) first += 1
        if (first >= line.length) return null
        val marker = line[first]
        if (marker == '-' || marker == '+' || marker == '*') {
            unorderedMarkerRegex.matchEntire(line)?.let { match ->
                val (task, content) = extractTask(match.groupValues[3].trimEnd())
                return ListMarker(
                    indent = indentWidth(match.groupValues[1]),
                    ordered = false,
                    number = 1,
                    content = content,
                    task = task,
                )
            }
            return null
        }
        if (marker !in '0'..'9') return null
        orderedMarkerRegex.matchEntire(line)?.let { match ->
            val (task, content) = extractTask(match.groupValues[4].trimEnd())
            return ListMarker(
                indent = indentWidth(match.groupValues[1]),
                ordered = true,
                number = match.groupValues[2].toIntOrNull() ?: 1,
                content = content,
                task = task,
            )
        }
        return null
    }

    private fun startsQuote(line: String): Boolean {
        var i = 0
        while (i < line.length && line[i].isWhitespace()) i += 1
        return i < line.length && line[i] == '>'
    }

    private fun extractTask(content: String): Pair<TaskState?, String> {
        if (!content.startsWith("[")) return null to content
        val match = taskRegex.matchEntire(content) ?: return null to content
        val state = if (match.groupValues[1] == " ") TaskState.UNCHECKED else TaskState.CHECKED
        return state to match.groupValues[2]
    }

    private fun indentWidth(prefix: String): Int {
        var width = 0
        for (c in prefix) {
            width += if (c == '\t') 4 - (width % 4) else 1
        }
        return width
    }

    private fun leadingIndent(line: String): Int {
        var width = 0
        for (c in line) {
            when (c) {
                ' ' -> width += 1
                '\t' -> width += 4 - (width % 4)
                else -> return width
            }
        }
        return width
    }

    private fun parseList(
        lines: List<String>,
        start: Int,
        baseIndent: Int,
        ordered: Boolean,
    ): Pair<MarkdownBlock.ListBlock, Int> {
        val items = mutableListOf<ListItem>()
        var i = start
        var startNumber = 1

        while (i < lines.size) {
            // Loose lists keep going across blank lines between sibling items.
            var nextNonBlank = i
            while (nextNonBlank < lines.size && lines[nextNonBlank].isBlank()) nextNonBlank += 1
            if (nextNonBlank != i) {
                val sibling = if (nextNonBlank < lines.size) matchListMarker(lines[nextNonBlank]) else null
                if (sibling != null && sibling.indent == baseIndent && sibling.ordered == ordered) {
                    i = nextNonBlank
                } else {
                    break
                }
            }
            val marker = matchListMarker(lines[i]) ?: break
            if (marker.indent != baseIndent || marker.ordered != ordered) break
            if (items.isEmpty() && ordered) startNumber = marker.number

            val contentLines = mutableListOf(marker.content)
            val children = mutableListOf<MarkdownBlock.ListBlock>()
            i += 1

            while (i < lines.size) {
                val next = lines[i]
                if (next.isBlank()) {
                    var nextNonBlankInItem = i
                    while (nextNonBlankInItem < lines.size && lines[nextNonBlankInItem].isBlank()) {
                        nextNonBlankInItem += 1
                    }
                    if (nextNonBlankInItem >= lines.size) break
                    val nextMarker = matchListMarker(lines[nextNonBlankInItem])
                    val nextIndent = leadingIndent(lines[nextNonBlankInItem])
                    if (nextIndent > baseIndent && (nextMarker != null || nextIndent >= baseIndent + 2)) {
                        var blanks = i
                        while (blanks < nextNonBlankInItem) {
                            contentLines.add("")
                            blanks += 1
                        }
                        i = nextNonBlankInItem
                        continue
                    }
                    break
                }
                val nextIndent = leadingIndent(next)
                val nextMarker = matchListMarker(next)
                if (nextMarker != null && nextIndent > baseIndent) {
                    val (child, childEnd) = parseList(lines, i, nextIndent, nextMarker.ordered)
                    if (childEnd == i) break
                    children.add(child)
                    i = childEnd
                    continue
                }
                if (nextMarker != null) break
                if (nextIndent > baseIndent) {
                    contentLines.add(next.trim())
                    i += 1
                    continue
                }
                break
            }

            while (contentLines.isNotEmpty() && contentLines.last().isBlank()) {
                contentLines.removeAt(contentLines.lastIndex)
            }
            items.add(
                ListItem(
                    spans = parseInline(contentLines.joinToString("\n")),
                    task = marker.task,
                    children = children,
                ),
            )
        }
        return MarkdownBlock.ListBlock(ordered = ordered, start = startNumber, items = items) to i
    }

    private fun parseTable(lines: List<String>, start: Int): Pair<MarkdownBlock.Table, Int>? {
        val headerCells = splitTableRow(lines[start])
        if (headerCells.isEmpty()) return null
        if (start + 1 >= lines.size) return null
        val delimiterLine = lines[start + 1]
        if (!delimiterLine.contains('|')) return null
        val delimiterCells = splitTableRow(delimiterLine)
        if (delimiterCells.size != headerCells.size) return null
        val alignments = delimiterCells.map { cell ->
            if (!delimiterCellRegex.matches(cell)) return null
            when {
                cell.startsWith(":") && cell.endsWith(":") -> TableAlignment.CENTER
                cell.endsWith(":") -> TableAlignment.END
                else -> TableAlignment.START
            }
        }

        val rows = mutableListOf<List<List<InlineSpan>>>()
        var i = start + 2
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || !trimmed.contains('|')) break
            if (isTableTerminator(line, trimmed)) break
            val cells = normalizeCells(splitTableRow(line), headerCells.size)
            rows.add(cells.map { parseInline(it) })
            i += 1
        }
        return MarkdownBlock.Table(
            header = headerCells.map { parseInline(it) },
            alignments = alignments,
            rows = rows,
        ) to i
    }

    private fun isTableTerminator(raw: String, trimmed: String): Boolean =
        trimmed.startsWith(">") ||
            headingRegex.matches(trimmed) ||
            fenceStart(trimmed) != null ||
            isHorizontalRule(trimmed) ||
            matchListMarker(raw) != null

    /**
     * Splits one GFM pipe-table row into trimmed cell texts. Outer pipes are
     * optional; `\|` is an escaped literal pipe inside a cell.
     */
    private fun splitTableRow(line: String): List<String> {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return emptyList()
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var i = if (trimmed.startsWith("|")) 1 else 0
        while (i < trimmed.length) {
            val c = trimmed[i]
            if (c == '\\' && i + 1 < trimmed.length && trimmed[i + 1] == '|') {
                current.append('|')
                i += 2
                continue
            }
            if (c == '|') {
                cells.add(current.toString())
                current.clear()
                i += 1
                continue
            }
            current.append(c)
            i += 1
        }
        val endsWithPipe = trimmed.endsWith("|") && !isEscapedAt(trimmed, trimmed.length - 1)
        if (!endsWithPipe) cells.add(current.toString())
        return cells.map { it.trim() }
    }

    private fun isEscapedAt(text: String, index: Int): Boolean {
        var count = 0
        var j = index - 1
        while (j >= 0 && text[j] == '\\') {
            count += 1
            j -= 1
        }
        return count % 2 == 1
    }

    private fun normalizeCells(cells: List<String>, count: Int): List<String> =
        if (cells.size >= count) cells.take(count) else cells + List(count - cells.size) { "" }

    fun parseInline(text: String): List<InlineSpan> = parseInlineInternal(text, 0, text.length, allowBareUrls = true)

    private fun parseInlineInternal(
        text: String,
        start: Int,
        end: Int,
        allowBareUrls: Boolean,
    ): List<InlineSpan> {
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
            if (c == '\\' && i + 1 < end && isEscapable(text[i + 1])) {
                buffer.append(text[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                val run = countRun(text, i, end, '`')
                val close = findClosingRun(text, i + run, end, '`', run)
                if (close >= 0) {
                    flush()
                    var content = text.substring(i + run, close)
                    if (
                        content.length >= 2 &&
                        content.startsWith(" ") &&
                        content.endsWith(" ") &&
                        content.any { it != ' ' }
                    ) {
                        content = content.substring(1, content.length - 1)
                    }
                    out.add(InlineSpan.Code(content))
                    i = close + run
                    continue
                }
                buffer.append(text, i, i + run)
                i += run
                continue
            }
            if (c == '~' && i + 1 < end && text[i + 1] == '~') {
                val close = findStrikethroughClose(text, i + 2, end)
                if (close > i + 2 && !text[i + 2].isWhitespace()) {
                    flush()
                    out.add(
                        InlineSpan.Strikethrough(
                            parseInlineInternal(text, i + 2, close, allowBareUrls),
                        ),
                    )
                    i = close + 2
                    continue
                }
                buffer.append("~~")
                i += 2
                continue
            }
            if (c == '*' || c == '_') {
                val run = countRun(text, i, end, c).coerceAtMost(3)
                val insideWord = c == '_' && i > start && text[i - 1].isLetterOrDigit()
                val canOpen = !insideWord && i + run < end && !text[i + run].isWhitespace()
                var styled: InlineSpan? = null
                var nextIndex = i
                if (canOpen) {
                    for (delimiter in intArrayOf(3, 2, 1)) {
                        if (run < delimiter) continue
                        val openEnd = i + delimiter
                        val close = findEmphasisClose(text, openEnd, end, c, delimiter)
                        if (close > openEnd) {
                            val inner = parseInlineInternal(text, openEnd, close, allowBareUrls)
                            styled = when (delimiter) {
                                3 -> InlineSpan.Bold(listOf(InlineSpan.Italic(inner)))
                                2 -> InlineSpan.Bold(inner)
                                else -> InlineSpan.Italic(inner)
                            }
                            nextIndex = close + delimiter
                            break
                        }
                    }
                }
                if (styled != null) {
                    flush()
                    out.add(styled)
                    i = nextIndex
                    continue
                }
                buffer.append(c)
                i += 1
                continue
            }
            if (c == '[') {
                val link = parseLink(text, i, end)
                if (link != null) {
                    flush()
                    out.add(InlineSpan.Link(label = link.label, url = link.url))
                    i = link.next
                    continue
                }
            }
            if (c == '<') {
                val close = text.indexOf('>', i + 1)
                if (close in (i + 1) until end) {
                    val content = text.substring(i + 1, close)
                    if (isWebUrl(content)) {
                        flush()
                        out.add(InlineSpan.Link(label = listOf(InlineSpan.Text(content)), url = content))
                        i = close + 1
                        continue
                    }
                }
            }
            if (allowBareUrls && (c == 'h' || c == 'H') && (i == start || isUrlBoundary(text[i - 1]))) {
                val url = matchBareUrl(text, i, end)
                if (url != null) {
                    flush()
                    out.add(InlineSpan.Link(label = listOf(InlineSpan.Text(url)), url = url))
                    i += url.length
                    continue
                }
            }
            buffer.append(c)
            i += 1
        }
        flush()
        return out
    }

    private data class ParsedLink(val label: List<InlineSpan>, val url: String, val next: Int)

    private fun parseLink(text: String, start: Int, end: Int): ParsedLink? {
        var depth = 0
        var closeLabel = -1
        var i = start
        while (i < end) {
            val c = text[i]
            if (c == '\\' && i + 1 < end) {
                i += 2
                continue
            }
            if (c == '[') {
                depth += 1
            } else if (c == ']') {
                depth -= 1
                if (depth == 0) {
                    closeLabel = i
                    break
                }
            }
            i += 1
        }
        if (closeLabel < 0 || closeLabel + 1 >= end || text[closeLabel + 1] != '(') return null

        var parenthesis = 0
        var closeUrl = -1
        var j = closeLabel + 1
        while (j < end) {
            val c = text[j]
            if (c == '\\' && j + 1 < end) {
                j += 2
                continue
            }
            if (c == '(') {
                parenthesis += 1
            } else if (c == ')') {
                parenthesis -= 1
                if (parenthesis == 0) {
                    closeUrl = j
                    break
                }
            }
            j += 1
        }
        if (closeUrl < 0) return null

        val inner = text.substring(closeLabel + 2, closeUrl).trim()
        if (inner.isEmpty()) return null
        val firstWhitespace = inner.indexOfFirst { it.isWhitespace() }
        val url = if (firstWhitespace < 0) inner else inner.substring(0, firstWhitespace)
        val remainder = if (firstWhitespace < 0) "" else inner.substring(firstWhitespace).trim()
        if (url.isEmpty() || url.any { it == '<' || it == '>' }) return null
        if (remainder.isNotEmpty() && !isQuotedTitle(remainder)) return null

        val label = parseInlineInternal(text, start + 1, closeLabel, allowBareUrls = false)
        return ParsedLink(label = label, url = url, next = closeUrl + 1)
    }

    private fun isQuotedTitle(text: String): Boolean {
        if (text.length < 2) return false
        val first = text.first()
        val last = text.last()
        return (first == '"' && last == '"') ||
            (first == '\'' && last == '\'') ||
            (first == '(' && last == ')')
    }

    private fun countRun(text: String, start: Int, end: Int, marker: Char): Int {
        var j = start
        while (j < end && text[j] == marker) j += 1
        return j - start
    }

    private fun findClosingRun(
        text: String,
        from: Int,
        end: Int,
        marker: Char,
        length: Int,
    ): Int {
        var j = from
        while (j < end) {
            if (text[j] == marker) {
                val run = countRun(text, j, end, marker)
                if (run == length) return j
                j += run
            } else {
                j += 1
            }
        }
        return -1
    }

    private fun findStrikethroughClose(text: String, from: Int, end: Int): Int {
        var j = from
        while (j < end) {
            if (text[j] == '~') {
                val run = countRun(text, j, end, '~')
                if (run >= 2 && j > from && !text[j - 1].isWhitespace()) return j
                j += run
            } else {
                j += 1
            }
        }
        return -1
    }

    private fun findEmphasisClose(
        text: String,
        from: Int,
        end: Int,
        marker: Char,
        delimiter: Int,
    ): Int {
        var j = from
        while (j < end) {
            if (text[j] == marker) {
                val run = countRun(text, j, end, marker)
                // A single emphasis delimiter must skip a doubled run: it opens
                // or closes nested strong emphasis instead of ending the italic.
                val usableRun = run >= delimiter && !(delimiter == 1 && run >= 2)
                if (usableRun) {
                    val precededByText = j > from && !text[j - 1].isWhitespace()
                    val intrawordClosing = marker == '_' &&
                        j + delimiter < end &&
                        text[j + delimiter].isLetterOrDigit()
                    if (precededByText && !intrawordClosing) return j
                }
                j += run
            } else {
                j += 1
            }
        }
        return -1
    }

    private fun isEscapable(c: Char): Boolean = c in "\\`*_{}[]()#+-.!~|<>"

    private fun isWebUrl(text: String): Boolean {
        val http = text.startsWith("http://", ignoreCase = true)
        val https = text.startsWith("https://", ignoreCase = true)
        if (!http && !https) return false
        return text.none { it.isWhitespace() }
    }

    private fun isUrlBoundary(c: Char): Boolean = c.isWhitespace() || c in "([{<\"'>"

    private fun matchBareUrl(text: String, start: Int, end: Int): String? {
        val https = startsWithAt(text, start, end, "https://")
        val http = !https && startsWithAt(text, start, end, "http://")
        if (!https && !http) return null
        var j = start
        while (j < end) {
            val c = text[j]
            if (c.isWhitespace() || c in "<>\"'`") break
            j += 1
        }
        var urlEnd = j
        while (urlEnd > start && text[urlEnd - 1] in ".,;:!?") urlEnd -= 1
        urlEnd = trimUnbalancedClosers(text, start, urlEnd)
        val url = text.substring(start, urlEnd)
        val schemeLength = if (https) 8 else 7
        if (url.length <= schemeLength) return null
        return url
    }

    private fun startsWithAt(text: String, start: Int, end: Int, prefix: String): Boolean =
        start + prefix.length <= end && text.regionMatches(start, prefix, 0, prefix.length, ignoreCase = true)

    private fun trimUnbalancedClosers(text: String, start: Int, end: Int): Int {
        var result = end
        while (result > start && text[result - 1] in ")]}") {
            val close = text[result - 1]
            val open = when (close) {
                ')' -> '('
                ']' -> '['
                else -> '{'
            }
            var opens = 0
            var closes = 0
            for (k in start until result) {
                if (text[k] == open) opens += 1 else if (text[k] == close) closes += 1
            }
            if (closes > opens) result -= 1 else break
        }
        return result
    }
}
