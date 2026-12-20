package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.R
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

/**
 * DSH web-style collapsed inline row for a subagent or Agent Teams update.
 * Unboxed like Work details: the header shows the host title, label/summary
 * and status; tapping expands the full durable text plus any roster/task
 * snapshot inline. Agent updates stay top-level transcript rows and are never
 * folded into Work details groups. Collapsed rows expose no content actions;
 * the expanded body keeps the existing notice Copy action.
 */
@Composable
internal fun AgentUpdateRow(
    item: TranscriptItem,
    update: AgentUpdate,
    expanded: Boolean,
    onToggle: () -> Unit,
    actions: ChatActions,
) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val extra = LocalAgentLanExtraColors.current
    val title = AgentUpdateDisplay.title(update)
    val headerLine = AgentUpdateDisplay.headerLine(item, update)
    val statusText = AgentUpdateDisplay.statusText(update)
    val statusColor = when (AgentUpdateDisplay.statusTone(update)) {
        AgentUpdateTone.ACTIVE -> MaterialTheme.colorScheme.primary
        AgentUpdateTone.COMPLETED -> extra.success
        AgentUpdateTone.FAILED -> MaterialTheme.colorScheme.error
        AgentUpdateTone.NEUTRAL -> subtle
    }
    val headerDescription = buildString {
        append("Agent update, $title")
        AgentUpdateDisplay.label(update)?.let { append(", $it") }
        statusText?.let { append(", $it") }
        if (!expanded) append(", collapsed")
    }
    val currentToggle by rememberUpdatedState(onToggle)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("agent-update-toggle-${item.id}")
                .pointerInput(item.id, expanded) {
                    detectTapGestures { currentToggle() }
                }
                .semantics {
                    role = Role.Button
                    contentDescription = headerDescription
                    stateDescription = if (expanded) "expanded" else "collapsed"
                    onClick(label = AgentUpdateDisplay.toggleLabel(expanded)) {
                        currentToggle()
                        true
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(
                    if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                ),
                contentDescription = null,
                tint = subtle,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("agent-update-title-${item.id}"),
                )
                if (headerLine != null) {
                    Text(
                        text = headerLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = subtle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("agent-update-summary-${item.id}"),
                    )
                }
            }
            if (statusText != null) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .testTag("agent-update-status-${item.id}"),
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, top = 4.dp, bottom = 6.dp)
                    .testTag("agent-update-body-${item.id}"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (item.text.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("agent-update-text-${item.id}"),
                        )
                    }
                }
                if (update.members.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Members",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = subtle,
                            modifier = Modifier.testTag("agent-update-members-${item.id}"),
                        )
                        update.members.forEachIndexed { index, member ->
                            Text(
                                text = AgentUpdateDisplay.memberLine(member),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("agent-update-member-${item.id}-$index"),
                            )
                        }
                    }
                }
                if (update.tasks.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Tasks",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = subtle,
                            modifier = Modifier.testTag("agent-update-tasks-${item.id}"),
                        )
                        update.tasks.forEachIndexed { index, task ->
                            Text(
                                text = AgentUpdateDisplay.taskLine(task),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("agent-update-task-${item.id}-$index"),
                            )
                        }
                    }
                }
                if (item.text.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CopyIconButton(
                            description = "Copy notice",
                            tag = "copy-${item.id}",
                            onClick = { actions.onCopyMessage(item) },
                        )
                    }
                }
            }
        }
    }
}
