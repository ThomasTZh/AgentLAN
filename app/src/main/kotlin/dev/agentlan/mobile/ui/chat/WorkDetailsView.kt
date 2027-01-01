package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.R
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import dev.agentlan.mobile.ui.theme.LocalAgentLanTextScale

/**
 * DSH-style Work details rendering (spec 3.5, host-protocol section 8.7): one
 * unboxed group header per assistant turn and unboxed thinking/tool member rows
 * inside an expanded group. The header text is DSH-style: the live activity
 * title while running, `Completed in <duration>` when finished with real host
 * timing (or `Completed` without a duration when timing is unknown), and
 * `Stopped` / `Failed` for stopped or failed turns. The settled header stays
 * Subtle and is never marked as success or failure; only the live activity
 * uses Accent. Neither the group nor its member rows use a Card, Surface,
 * background, border or elevation; expanded content sits directly on the page
 * background. Member rows exist only while the group is expanded.
 */
@Composable
internal fun WorkDetailsGroupRow(
    group: WorkDetailsGroup,
    status: WorkDetailsGroupStatus,
    headerText: String,
    expanded: Boolean,
    mode: WorkDetailsMode,
    uiState: WorkDetailsUiState,
    actions: ChatActions,
    onToggleGroup: () -> Unit,
    onToggleMember: (groupKey: String, itemId: String, currentlyExpanded: Boolean) -> Unit,
) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val verbose = mode == WorkDetailsMode.VERBOSE
    val headerDescription = buildString {
        append("Work details, $headerText")
        if (!expanded) append(", collapsed")
    }
    val currentToggle by rememberUpdatedState(onToggleGroup)
    val headerModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("work-details-toggle-${group.key}")
        .then(
            if (verbose) {
                Modifier.semantics {
                    contentDescription = headerDescription
                    stateDescription = "expanded"
                }
            } else {
                Modifier
                    .pointerInput(group.key, expanded, verbose) {
                        detectTapGestures { currentToggle() }
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = headerDescription
                        stateDescription = if (expanded) "expanded" else "collapsed"
                        onClick(label = if (expanded) "Collapse Work details" else "Expand Work details") {
                            currentToggle()
                            true
                        }
                    }
            },
        )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("work-details-group-${group.key}"),
    ) {
        Row(
            modifier = headerModifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!verbose) {
                Icon(
                    painter = painterResource(
                        if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                    ),
                    contentDescription = null,
                    tint = subtle,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = headerText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = when (WorkDetailsHeader.tone(status)) {
                    WorkDetailsHeader.Tone.ACTIVE -> MaterialTheme.colorScheme.primary
                    WorkDetailsHeader.Tone.NEUTRAL -> subtle
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("work-details-status-${group.key}"),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                group.items.forEach { item ->
                    val memberExpanded = WorkDetailsStateMachine.isMemberExpanded(uiState, group.key, item.id, mode)
                    WorkDetailsMemberRow(
                        groupKey = group.key,
                        item = item,
                        mode = mode,
                        expanded = memberExpanded,
                        actions = actions,
                        onToggle = { onToggleMember(group.key, item.id, memberExpanded) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkDetailsMemberRow(
    groupKey: String,
    item: TranscriptItem,
    mode: WorkDetailsMode,
    expanded: Boolean,
    actions: ChatActions,
    onToggle: () -> Unit,
) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val thinking = item.kind == "thinking"
    val toolName = item.tool?.name?.trim().orEmpty()
    val title = when {
        thinking -> "Think"
        toolName.isEmpty() -> "Tool"
        else -> "Tool · $toolName"
    }
    val statusLabel = if (thinking) thinkingStatus(item) else toolStatusLabel(toolStatus(item))
    val brief = if (!expanded && mode != WorkDetailsMode.COMPACT) {
        if (thinking) ToolText.thinkingBrief(item.text) else ToolText.brief(item)
    } else {
        ""
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(if (thinking) "thinking-toggle-${item.id}" else "tool-toggle-${item.id}")
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (expanded) "expanded" else "collapsed" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(
                    if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                ),
                contentDescription = null,
                tint = subtle,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = subtle,
            )
            if (brief.isNotBlank()) {
                Text(
                    text = " · $brief",
                    style = MaterialTheme.typography.labelSmall,
                    color = subtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (statusLabel != null) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (thinking) thinkingStatusColor(item) else toolStatusColor(item),
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .testTag("member-status-${item.id}"),
                )
            }
        }
        if (expanded && (!thinking || item.text.isNotBlank())) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, top = 4.dp, bottom = 6.dp),
            ) {
                if (thinking) {
                    ThinkingMemberBody(item = item, actions = actions)
                } else {
                    ToolMemberBody(item = item, mode = mode, actions = actions)
                }
            }
        }
    }
}

@Composable
private fun ThinkingMemberBody(item: TranscriptItem, actions: ChatActions) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    if (item.text.isBlank()) return
    SelectionContainer {
        Text(
            text = item.text,
            style = MaterialTheme.typography.bodySmall,
            color = subtle,
        )
    }
    if (item.status != "streaming") {
        CopyIconButton(
            description = "Copy thought process",
            tag = "copy-thinking-${item.id}",
            onClick = { actions.onCopyMessage(item) },
        )
    }
}

@Composable
private fun ToolMemberBody(item: TranscriptItem, mode: WorkDetailsMode, actions: ChatActions) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val bodyColor = MaterialTheme.colorScheme.onSurface
    val palette = rememberCodePalette()
    val rawStatus = toolStatus(item)
    val output = ToolText.displayOutput(item)
    val codeStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    val arguments = if (mode == WorkDetailsMode.DETAILED || mode == WorkDetailsMode.VERBOSE) {
        ToolText.arguments(item)
    } else {
        null
    }
    val brief = if (mode == WorkDetailsMode.COMPACT || mode == WorkDetailsMode.STANDARD) {
        ToolText.brief(item)
    } else {
        ""
    }
    val outputIsDiff = remember(output) { output.isNotBlank() && CodeHighlighter.isUnifiedDiff(output) }
    val diffOutput = remember(output, outputIsDiff, palette) {
        if (outputIsDiff) CodeHighlighter.highlightDiff(output, palette) else null
    }
    var showAllArguments by remember(item.id) { mutableStateOf(false) }
    var showAllOutput by remember(item.id) { mutableStateOf(false) }
    val attachments = item.tool?.attachments.orEmpty()

    if (arguments != null) {
        ToolSectionLabel("Arguments", subtle)
        val argumentsClipped = arguments.length > ToolText.ARGUMENT_PREVIEW_CHARS
        val shownArguments = if (showAllArguments || !argumentsClipped) {
            arguments
        } else {
            ToolText.preview(arguments, ToolText.ARGUMENT_PREVIEW_CHARS)
        }
        SelectionContainer {
            Text(
                text = shownArguments,
                style = codeStyle,
                color = bodyColor,
                modifier = Modifier.testTag("tool-arguments-${item.id}"),
            )
        }
        if (argumentsClipped) {
            TextButton(
                onClick = { showAllArguments = !showAllArguments },
                modifier = Modifier.testTag("tool-arguments-more-${item.id}"),
            ) {
                Text(if (showAllArguments) "Show less" else "Show all")
            }
        }
    }
    if (brief.isNotBlank()) {
        if (arguments != null) Spacer(Modifier.height(6.dp))
        ToolSectionLabel("Summary", subtle)
        Text(text = brief, style = MaterialTheme.typography.bodySmall, color = bodyColor)
    }

    val hasOutput = output.isNotBlank()
    val truncationNotice = ToolText.truncationNotice(item.tool, output)
    when {
        hasOutput -> {
            if (arguments != null || brief.isNotBlank()) Spacer(Modifier.height(6.dp))
            ToolSectionLabel("Output", subtle)
            if (truncationNotice != null) {
                Text(
                    text = truncationNotice,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .padding(bottom = 2.dp)
                        .testTag("tool-truncated-${item.id}"),
                )
            }
            val outputClipped = output.length > ToolText.OUTPUT_PREVIEW_CHARS
            val shownOutput = if (showAllOutput || !outputClipped) {
                output
            } else {
                ToolText.preview(output, ToolText.OUTPUT_PREVIEW_CHARS)
            }
            SelectionContainer {
                if (diffOutput != null && rawStatus != "error" && (showAllOutput || !outputClipped)) {
                    // Diff highlighting stays intact for the normal full-output
                    // path; a clipped preview falls back to bounded plain text.
                    Text(
                        text = diffOutput,
                        style = codeStyle,
                        color = palette.punctuation,
                        modifier = Modifier.testTag("tool-output-${item.id}"),
                    )
                } else {
                    Text(
                        text = shownOutput,
                        style = codeStyle,
                        color = if (rawStatus == "error") MaterialTheme.colorScheme.error else bodyColor,
                        modifier = Modifier.testTag("tool-output-${item.id}"),
                    )
                }
            }
            if (outputClipped) {
                TextButton(
                    onClick = { showAllOutput = !showAllOutput },
                    modifier = Modifier.testTag("tool-output-more-${item.id}"),
                ) {
                    Text(if (showAllOutput) "Show less" else "Show all")
                }
            }
        }

        rawStatus == "completed" && attachments.isEmpty() -> {
            if (arguments != null || brief.isNotBlank()) Spacer(Modifier.height(6.dp))
            ToolSectionLabel("Output", subtle)
            Text("No output", style = MaterialTheme.typography.bodySmall, color = subtle)
        }

        rawStatus == "error" -> {
            if (arguments != null || brief.isNotBlank()) Spacer(Modifier.height(6.dp))
            ToolSectionLabel("Output", subtle)
            Text("Tool failed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        rawStatus == "stopped" -> {
            if (arguments != null || brief.isNotBlank()) Spacer(Modifier.height(6.dp))
            ToolSectionLabel("Output", subtle)
            Text("Stopped", style = MaterialTheme.typography.bodySmall, color = subtle)
        }

        else -> Unit
    }

    if (attachments.isNotEmpty()) {
        if (hasOutput || arguments != null || brief.isNotBlank()) Spacer(Modifier.height(6.dp))
        ToolSectionLabel("Attachments", subtle)
        attachments.forEachIndexed { index, attachment ->
            Text(
                text = ToolText.attachmentLabel(attachment),
                style = MaterialTheme.typography.bodySmall,
                color = bodyColor,
                modifier = Modifier.testTag("tool-attachment-${item.id}-$index"),
            )
        }
    }

    if (rawStatus in SETTLED_TOOL_STATUSES && hasOutput) {
        CopyIconButton(
            description = "Copy tool output",
            tag = "copy-tool-${item.id}",
            onClick = { actions.onCopyMessage(item) },
        )
    }
}

private val SETTLED_TOOL_STATUSES = setOf("completed", "error", "stopped")

@Composable
private fun ToolSectionLabel(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier.padding(bottom = 2.dp),
    )
}

/** Symbol-only Copy action shared by message rows, code blocks and work-detail member rows. */
@Composable
internal fun CopyIconButton(description: String, tag: String, onClick: () -> Unit) {
    val contentGlyph = ChatActionSizing.scaled(ChatActionSizing.ContentGlyph, LocalAgentLanTextScale.current)
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            disabledContentColor = LocalAgentLanExtraColors.current.disabledText,
        ),
        modifier = Modifier.testTag(tag),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_copy),
            contentDescription = description,
            modifier = Modifier
                .size(contentGlyph)
                .testTag("$tag-glyph"),
        )
    }
}

private fun thinkingStatus(item: TranscriptItem): String? = when (item.status) {
    "streaming" -> "thinking…"
    "failed" -> "Failed"
    "stopped" -> "Stopped"
    else -> null
}

@Composable
private fun thinkingStatusColor(item: TranscriptItem) = when (item.status) {
    "streaming" -> MaterialTheme.colorScheme.primary
    "failed" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun toolStatus(item: TranscriptItem): String? =
    item.tool?.status?.takeIf { it.isNotBlank() } ?: item.status?.takeIf { it.isNotBlank() }

private fun toolStatusLabel(status: String?): String? = when (status) {
    null -> null
    "running" -> "Running"
    "completed" -> "Completed"
    "error" -> "Error"
    "stopped" -> "Stopped"
    else -> status
}

@Composable
private fun toolStatusColor(item: TranscriptItem) = when (toolStatus(item)) {
    "running" -> MaterialTheme.colorScheme.primary
    "completed" -> LocalAgentLanExtraColors.current.success
    "error" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
