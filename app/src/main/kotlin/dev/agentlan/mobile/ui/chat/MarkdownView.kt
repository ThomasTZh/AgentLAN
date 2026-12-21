package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import dev.agentlan.mobile.ui.theme.LocalAgentLanTextScale
import dev.agentlan.mobile.ui.theme.agentLanChatTextRoles

/**
 * Renders Markdown from [MarkdownParser]: headings, paragraphs, nested and task
 * lists, block quotes, horizontal rules, inline code/emphasis/strong/
 * strikethrough/links and GFM tables. Prose (paragraphs, headings, list text
 * and markers, table cells and quotes) uses the Body colour via
 * [agentLanChatTextRoles]'s `assistantProse`; links stay Accent underlined,
 * inline code is `codePunctuation` on `surfaceVariant`, and block quotes use a
 * `surfaceVariant` card with an `outline` bar. Tables size their columns with
 * [MarkdownTableLayout] and scroll horizontally when wider than the viewport,
 * so long cells stay readable on a phone. Fenced code stays syntax-highlighted
 * on `codeBackground` with a 1dp `outlineVariant` border, a Muted line-number
 * gutter for blocks of two or more lines, and its own Copy action. Each
 * logical source line is its own Row with its own gutter number, so a long
 * line that soft-wraps onto continuation rows keeps one number aligned with
 * its first row and continuation rows stay unnumbered under the code column.
 * From v1.4 the table width plan and the line-number gutter scale with the
 * whole-app text-size preset so cells and line numbers stay readable at Large.
 * All prose is inside a [SelectionContainer], so long-press uses Android's
 * native text selection instead of any custom context menu; the code gutter is
 * excluded from that selection so copied text never contains line numbers.
 */
@Composable
fun MarkdownView(
    text: String,
    onCopyCode: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** False while the assistant message is streaming: code blocks then show no Copy symbol. */
    showCodeCopy: Boolean = true,
    /**
     * Optional link interceptor. Returning true consumes the click (for
     * example a local-file download confirmation); returning false opens the
     * URL through the platform UriHandler exactly like the default link
     * behavior, so http(s) links keep opening as before.
     */
    onLinkClick: ((String) -> Boolean)? = null,
) {
    val blocks = remember(text) { MarkdownParser.parse(text) }
    val extra = LocalAgentLanExtraColors.current
    val colors = MarkdownTextColors(
        prose = agentLanChatTextRoles().assistantProse,
        link = MaterialTheme.colorScheme.primary,
        codeBackground = MaterialTheme.colorScheme.surfaceVariant,
        codeText = extra.codePunctuation,
    )
    val palette = rememberCodePalette()
    val uriHandler = LocalUriHandler.current
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val linkHandler = remember(uriHandler) {
        MarkdownLinkHandler(
            onLinkClick = { url -> currentOnLinkClick?.invoke(url) ?: false },
            uriHandler = uriHandler,
        )
    }
    MarkdownBlocks(
        blocks = blocks,
        onCopyCode = onCopyCode,
        showCodeCopy = showCodeCopy,
        palette = palette,
        colors = colors,
        linkHandler = linkHandler,
        modifier = modifier.fillMaxWidth(),
        compact = false,
    )
}

private data class MarkdownTextColors(
    val prose: Color,
    val link: Color,
    val codeBackground: Color,
    val codeText: Color,
)

/**
 * Routes a Markdown link click through [onLinkClick] first; external/false
 * results open through the platform [uriHandler], preserving the previous
 * behavior for http(s), mailto and other links.
 */
private class MarkdownLinkHandler(
    private val onLinkClick: (String) -> Boolean,
    private val uriHandler: UriHandler,
) {
    fun listener(): LinkInteractionListener = LinkInteractionListener { annotation ->
        val url = (annotation as? LinkAnnotation.Url)?.url ?: return@LinkInteractionListener
        if (!onLinkClick(url)) uriHandler.openUri(url)
    }
}

@Composable
private fun MarkdownBlocks(
    blocks: List<MarkdownBlock>,
    onCopyCode: (String) -> Unit,
    showCodeCopy: Boolean,
    palette: CodePalette,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    spacing: Dp = 6.dp,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
        blocks.forEach { block ->
            MarkdownBlockView(
                block = block,
                onCopyCode = onCopyCode,
                showCodeCopy = showCodeCopy,
                palette = palette,
                colors = colors,
                linkHandler = linkHandler,
                compact = compact,
            )
        }
    }
}

@Composable
private fun MarkdownBlockView(
    block: MarkdownBlock,
    onCopyCode: (String) -> Unit,
    showCodeCopy: Boolean,
    palette: CodePalette,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
    compact: Boolean,
) {
    val bodyStyle = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    when (block) {
        is MarkdownBlock.Paragraph -> SelectionContainer {
            Text(
                text = annotate(block.spans, colors, linkHandler),
                style = bodyStyle,
                color = colors.prose,
            )
        }

        is MarkdownBlock.Heading -> SelectionContainer {
            Text(
                text = annotate(block.spans, colors, linkHandler),
                style = headingTextStyle(block.level, compact),
                fontWeight = FontWeight.SemiBold,
                color = colors.prose,
            )
        }

        is MarkdownBlock.CodeBlock -> CodeBlockView(
            block = block,
            onCopyCode = onCopyCode,
            palette = palette,
            showCopy = showCodeCopy && block.code.isNotBlank(),
        )

        is MarkdownBlock.ListBlock -> ListBlockView(
            block = block,
            depth = 0,
            colors = colors,
            linkHandler = linkHandler,
            compact = compact,
        )

        is MarkdownBlock.Quote -> QuoteView(
            block = block,
            onCopyCode = onCopyCode,
            showCodeCopy = showCodeCopy,
            palette = palette,
            colors = colors,
            linkHandler = linkHandler,
        )

        is MarkdownBlock.Table -> TableView(
            block = block,
            colors = colors,
            linkHandler = linkHandler,
            compact = compact,
        )

        MarkdownBlock.HorizontalRule -> HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            thickness = 1.dp,
            modifier = Modifier.padding(vertical = 2.dp),
        )
    }
}

@Composable
private fun headingTextStyle(level: Int, compact: Boolean): TextStyle {
    val typography = MaterialTheme.typography
    if (compact) {
        return when (level) {
            1 -> typography.titleMedium
            2 -> typography.titleSmall
            else -> typography.bodyMedium
        }
    }
    return when (level) {
        1 -> typography.titleLarge
        2 -> typography.titleMedium
        3 -> typography.titleSmall
        4 -> typography.bodyLarge
        5 -> typography.bodyMedium
        else -> typography.bodySmall
    }
}

@Composable
private fun QuoteView(
    block: MarkdownBlock.Quote,
    onCopyCode: (String) -> Unit,
    showCodeCopy: Boolean,
    palette: CodePalette,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
) {
    val barColor = MaterialTheme.colorScheme.outline
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        MarkdownBlocks(
            blocks = block.blocks,
            onCopyCode = onCopyCode,
            showCodeCopy = showCodeCopy,
            palette = palette,
            colors = colors,
            linkHandler = linkHandler,
            compact = true,
            spacing = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        color = barColor,
                        topLeft = Offset.Zero,
                        size = Size(3.dp.toPx(), size.height),
                    )
                }
                .padding(start = 15.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        )
    }
}

@Composable
private fun ListBlockView(
    block: MarkdownBlock.ListBlock,
    depth: Int,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
    compact: Boolean,
) {
    SelectionContainer {
        ListBlockColumn(
            block = block,
            depth = depth,
            colors = colors,
            linkHandler = linkHandler,
            compact = compact,
        )
    }
}

@Composable
private fun ListBlockColumn(
    block: MarkdownBlock.ListBlock,
    depth: Int,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
    compact: Boolean,
) {
    val bodyStyle = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        block.items.forEachIndexed { index, item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (depth * 16).dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    if (item.task != null) {
                        Box(
                            modifier = Modifier.width(24.dp),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            TaskCheckbox(item.task)
                        }
                    } else {
                        Text(
                            text = if (block.ordered) "${block.start + index}." else "•",
                            style = bodyStyle,
                            color = colors.prose,
                            modifier = Modifier.width(24.dp),
                        )
                    }
                    Text(
                        text = annotate(item.spans, colors, linkHandler),
                        style = bodyStyle,
                        color = colors.prose,
                        modifier = Modifier.weight(1f),
                    )
                }
                item.children.forEach { child ->
                    ListBlockColumn(
                        block = child,
                        depth = depth + 1,
                        colors = colors,
                        linkHandler = linkHandler,
                        compact = compact,
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskCheckbox(task: TaskState) {
    val checked = task == TaskState.CHECKED
    val accent = MaterialTheme.colorScheme.primary
    val borderColor = if (checked) accent else MaterialTheme.colorScheme.outline
    val description = if (checked) "Completed task" else "Not completed task"
    Box(
        modifier = Modifier
            .padding(top = 3.dp)
            .size(14.dp)
            .border(1.dp, borderColor, RoundedCornerShape(3.dp))
            .background(if (checked) accent else Color.Transparent, RoundedCornerShape(3.dp))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(10.dp),
            )
        }
    }
}

@Composable
private fun TableView(
    block: MarkdownBlock.Table,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
    compact: Boolean,
) {
    val columnCount = block.columnCount
    if (columnCount == 0) return
    val maxCellChars = remember(block) {
        val counts = MutableList(columnCount) { 0 }
        fun record(cells: List<List<InlineSpan>>) {
            cells.take(columnCount).forEachIndexed { index, spans ->
                counts[index] = maxOf(counts[index], maxLineLength(spans))
            }
        }
        record(block.header)
        block.rows.forEach { record(it) }
        counts.toList()
    }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    val headerBackground = MaterialTheme.colorScheme.surfaceVariant
    val evenRowBackground = MaterialTheme.colorScheme.background
    val oddRowBackground = MaterialTheme.colorScheme.surface
    val textScale = LocalAgentLanTextScale.current
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // An unbounded width (for example a table measured inside a scrollable
        // row) falls back to the columns' natural widths instead of infinite dp.
        val viewportWidthDp = if (constraints.hasBoundedWidth) maxWidth.value else 0f
        val widths = remember(maxCellChars, viewportWidthDp, textScale) {
            MarkdownTableLayout.columnWidths(columnCount, maxCellChars, viewportWidthDp, textScale)
        }
        val tableWidthDp = remember(widths) { MarkdownTableLayout.totalWidth(widths) }
        val scrollState = rememberScrollState()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .testTag("markdown-table"),
        ) {
            Column(
                modifier = Modifier
                    .width(tableWidthDp.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, dividerColor, RoundedCornerShape(8.dp)),
            ) {
                SelectionContainer {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        TableRow(
                            cells = block.header,
                            columnCount = columnCount,
                            widths = widths,
                            alignments = block.alignments,
                            background = headerBackground,
                            header = true,
                            topDivider = false,
                            dividerColor = dividerColor,
                            colors = colors,
                            linkHandler = linkHandler,
                            compact = compact,
                        )
                        block.rows.forEachIndexed { rowIndex, row ->
                            TableRow(
                                cells = row,
                                columnCount = columnCount,
                                widths = widths,
                                alignments = block.alignments,
                                background = if (rowIndex % 2 == 0) evenRowBackground else oddRowBackground,
                                header = false,
                                topDivider = true,
                                dividerColor = dividerColor,
                                colors = colors,
                                linkHandler = linkHandler,
                                compact = compact,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRow(
    cells: List<List<InlineSpan>>,
    columnCount: Int,
    widths: List<Float>,
    alignments: List<TableAlignment>,
    background: Color,
    header: Boolean,
    topDivider: Boolean,
    dividerColor: Color,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
    compact: Boolean,
) {
    val bodyStyle = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .drawBehind {
                val stroke = 1.dp.toPx()
                if (topDivider) {
                    drawLine(dividerColor, Offset(0f, 0f), Offset(size.width, 0f), stroke)
                }
                var x = 0f
                for (index in 0 until columnCount - 1) {
                    x += (widths.getOrElse(index) { 0f }).dp.toPx()
                    drawLine(dividerColor, Offset(x, 0f), Offset(x, size.height), stroke)
                }
            },
    ) {
        for (index in 0 until columnCount) {
            val width = widths.getOrElse(index) { MarkdownTableLayout.MinColumnWidthDp }
            val alignment = alignments.getOrElse(index) { TableAlignment.START }
            Text(
                text = annotate(cells.getOrElse(index) { emptyList() }, colors, linkHandler),
                style = bodyStyle,
                fontWeight = if (header) FontWeight.SemiBold else null,
                color = colors.prose,
                textAlign = when (alignment) {
                    TableAlignment.START -> TextAlign.Start
                    TableAlignment.CENTER -> TextAlign.Center
                    TableAlignment.END -> TextAlign.End
                },
                modifier = Modifier
                    .width(width.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * Theme-derived colours for the code highlighter. Kept as a Composable here so
 * both fenced code and the tool-output diff path use the same token roles.
 */
@Composable
internal fun rememberCodePalette(): CodePalette {
    val extra = LocalAgentLanExtraColors.current
    val scheme = MaterialTheme.colorScheme
    return remember(extra, scheme) {
        CodePalette(
            keyword = extra.codeKeyword,
            string = extra.codeString,
            function = extra.codeFunction,
            variable = extra.codeVariable,
            punctuation = extra.codePunctuation,
            comment = extra.muted,
            accent = scheme.primary,
            success = extra.success,
            error = scheme.error,
            subtle = scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CodeBlockView(
    block: MarkdownBlock.CodeBlock,
    onCopyCode: (String) -> Unit,
    palette: CodePalette,
    showCopy: Boolean,
) {
    val extra = LocalAgentLanExtraColors.current
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val textScale = LocalAgentLanTextScale.current
    // One highlighted entry per logical source line. Each line gets its own
    // row below; a soft-wrapped line grows taller inside its row without ever
    // consuming or shifting the gutter number of the following logical line.
    val highlightedLines = remember(block.code, block.language, palette) {
        CodeHighlighter.highlightLines(block.code, block.language, palette)
    }
    val lineCount = highlightedLines.size
    val showGutter = lineCount >= 2
    val gutterWidth = ((lineCount.toString().length * 8 + 4).dp) * textScale
    val codeStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    Card(
        colors = CardDefaults.cardColors(containerColor = extra.codeBackground),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = CodeHighlighter.label(block.language),
                    style = MaterialTheme.typography.labelSmall,
                    color = subtle,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                )
                if (showCopy) {
                    CopyIconButton(
                        description = "Copy code",
                        tag = "code-copy",
                        onClick = { onCopyCode(block.code) },
                    )
                }
            }
            // One Row per logical source line: the gutter number shares the
            // row with the code text, so it stays on that line's first visual
            // row while any soft-wrapped continuation rows sit beneath the
            // code column without a number. A single SelectionContainer keeps
            // cross-line selection working; DisableSelection keeps the gutter
            // out of the selected/copied text.
            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                ) {
                    highlightedLines.forEachIndexed { index, line ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            if (showGutter) {
                                DisableSelection {
                                    Text(
                                        text = (index + 1).toString(),
                                        style = codeStyle,
                                        color = extra.muted,
                                        textAlign = TextAlign.End,
                                        modifier = Modifier
                                            .width(gutterWidth)
                                            .testTag("code-gutter"),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(
                                text = line,
                                style = codeStyle,
                                color = palette.punctuation,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("code-text"),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun annotate(
    spans: List<InlineSpan>,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
): AnnotatedString = buildAnnotatedString {
    appendSpans(spans, colors, linkHandler)
}

private fun AnnotatedString.Builder.appendSpans(
    spans: List<InlineSpan>,
    colors: MarkdownTextColors,
    linkHandler: MarkdownLinkHandler,
) {
    for (span in spans) {
        when (span) {
            is InlineSpan.Text -> append(span.text)
            is InlineSpan.Code -> withStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = colors.codeBackground,
                    color = colors.codeText,
                ),
            ) { append(span.text) }

            is InlineSpan.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                appendSpans(span.spans, colors, linkHandler)
            }

            is InlineSpan.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                appendSpans(span.spans, colors, linkHandler)
            }

            is InlineSpan.Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                appendSpans(span.spans, colors, linkHandler)
            }

            is InlineSpan.Link -> {
                val link = LinkAnnotation.Url(
                    url = span.url,
                    styles = TextLinkStyles(
                        style = SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline),
                    ),
                    linkInteractionListener = linkHandler.listener(),
                )
                withLink(link) {
                    appendSpans(span.label, colors, linkHandler)
                }
            }
        }
    }
}

private fun maxLineLength(spans: List<InlineSpan>): Int {
    val text = buildString { appendPlain(spans) }
    return text.split('\n').maxOfOrNull { it.length } ?: 0
}

private fun StringBuilder.appendPlain(spans: List<InlineSpan>) {
    for (span in spans) {
        when (span) {
            is InlineSpan.Text -> append(span.text)
            is InlineSpan.Code -> append(span.text)
            is InlineSpan.Bold -> appendPlain(span.spans)
            is InlineSpan.Italic -> appendPlain(span.spans)
            is InlineSpan.Strikethrough -> appendPlain(span.spans)
            is InlineSpan.Link -> appendPlain(span.label)
        }
    }
}
