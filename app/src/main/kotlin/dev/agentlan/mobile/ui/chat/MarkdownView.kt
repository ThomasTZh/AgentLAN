package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import dev.agentlan.mobile.ui.theme.agentLanChatTextRoles

/**
 * Renders assistant Markdown from [MarkdownParser]: headings, paragraphs,
 * lists, quotes, inline code/bold/italic/links and fenced code blocks. All
 * prose uses the Success role (links Accent underlined, inline code
 * codePunctuation on surfaceVariant, quotes Success on surfaceVariant); fenced
 * code is syntax-highlighted on `codeBackground` with a 1dp `outlineVariant`
 * border, a Muted line-number gutter for blocks of two or more lines, and its
 * own Copy action. All prose is inside a [SelectionContainer], so long-press
 * uses Android's native text selection instead of any custom context menu.
 */
@Composable
fun MarkdownView(
    text: String,
    onCopyCode: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** False while the assistant message is streaming: code blocks then show no Copy symbol. */
    showCodeCopy: Boolean = true,
) {
    val blocks = remember(text) { MarkdownParser.parse(text) }
    val extra = LocalAgentLanExtraColors.current
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    val codeTextColor = extra.codePunctuation
    val proseColor = agentLanChatTextRoles().assistantProse
    val palette = rememberCodePalette()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> SelectionContainer {
                    Text(
                        text = annotate(block.spans, linkColor, codeBackground, codeTextColor),
                        style = MaterialTheme.typography.bodyMedium,
                        color = proseColor,
                    )
                }

                is MarkdownBlock.Heading -> SelectionContainer {
                    Text(
                        text = annotate(block.spans, linkColor, codeBackground, codeTextColor),
                        style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        },
                        fontWeight = FontWeight.SemiBold,
                        color = proseColor,
                    )
                }

                is MarkdownBlock.CodeBlock -> CodeBlockView(
                    block = block,
                    onCopyCode = onCopyCode,
                    palette = palette,
                    showCopy = showCodeCopy && block.code.isNotBlank(),
                )

                is MarkdownBlock.ListBlock -> SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        block.items.forEachIndexed { index, spans ->
                            Row {
                                Text(
                                    text = if (block.ordered) "${index + 1}." else "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = proseColor,
                                    modifier = Modifier.width(24.dp),
                                )
                                Text(
                                    text = annotate(spans, linkColor, codeBackground, codeTextColor),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = proseColor,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                is MarkdownBlock.Quote -> Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = annotate(block.spans, linkColor, codeBackground, codeTextColor),
                            style = MaterialTheme.typography.bodySmall,
                            color = proseColor,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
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
    val highlighted = remember(block.code, block.language, palette) {
        CodeHighlighter.highlight(block.code, block.language, palette)
    }
    val lineCount = remember(block.code) { block.code.split('\n').size }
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            ) {
                if (lineCount >= 2) {
                    val digits = lineCount.toString().length
                    Text(
                        text = (1..lineCount).joinToString("\n"),
                        style = codeStyle,
                        color = extra.muted,
                        textAlign = TextAlign.End,
                        modifier = Modifier
                            .width((digits * 8 + 4).dp)
                            .testTag("code-gutter"),
                    )
                    Spacer(Modifier.width(12.dp))
                }
                SelectionContainer {
                    Text(
                        text = highlighted,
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

private fun annotate(
    spans: List<InlineSpan>,
    linkColor: Color,
    codeBackground: Color,
    codeTextColor: Color,
): AnnotatedString = buildAnnotatedString {
    appendSpans(spans, linkColor, codeBackground, codeTextColor)
}

private fun AnnotatedString.Builder.appendSpans(
    spans: List<InlineSpan>,
    linkColor: Color,
    codeBackground: Color,
    codeTextColor: Color,
) {
    for (span in spans) {
        when (span) {
            is InlineSpan.Text -> append(span.text)
            is InlineSpan.Code -> withStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = codeBackground,
                    color = codeTextColor,
                ),
            ) { append(span.text) }

            is InlineSpan.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                appendSpans(span.spans, linkColor, codeBackground, codeTextColor)
            }

            is InlineSpan.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                appendSpans(span.spans, linkColor, codeBackground, codeTextColor)
            }

            is InlineSpan.Link -> {
                val link = LinkAnnotation.Url(
                    url = span.url,
                    styles = TextLinkStyles(
                        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    ),
                )
                withLink(link) {
                    appendSpans(span.label, linkColor, codeBackground, codeTextColor)
                }
            }
        }
    }
}
