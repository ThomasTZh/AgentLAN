package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TeamTask
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

/**
 * Compact read-only Team chip in the chat top bar. Visibility is gated by
 * [ChatUiState.showTeam] (`capabilities.agentTeams` plus host Team state), so
 * hosts without built-in Agent Teams never see it. Tapping opens the Team
 * sheet; there is no toggle or edit action anywhere in the surface.
 */
@Composable
internal fun TeamStatusChip(
    team: TeamState,
    onClick: () -> Unit,
) {
    val currentOnClick by rememberUpdatedState(onClick)
    val failure = !team.failure.isNullOrBlank()
    val color = when {
        failure -> MaterialTheme.colorScheme.error
        team.enabled -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .testTag("team-chip")
            .pointerInput(team) { detectTapGestures { currentOnClick() } }
            .semantics {
                role = Role.Button
                contentDescription = TeamBoard.chipDescription(team)
                onClick(label = "Open Agent Teams") {
                    currentOnClick()
                    true
                }
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = TeamBoard.chipText(team),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("team-chip-text"),
            )
        }
    }
}

/**
 * Read-only Agent Teams bottom-sheet content (docs/host-protocol.md 8.11):
 * Team mode status (no switch), projection failure banner, optional member
 * roster, counts and the shared task board. Task descriptions are bounded on
 * word boundaries; every piece of host vocabulary is shown verbatim. Task
 * edits and Team mode changes stay in DSH web or agent actions.
 */
@Composable
internal fun TeamSheetContent(
    team: TeamState,
    sessionId: String,
    modifier: Modifier = Modifier,
) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val error = MaterialTheme.colorScheme.error
    val expandedTasks = remember(sessionId) { mutableStateMapOf<String, Boolean>() }
    val fullDescriptions = remember(sessionId) { mutableStateMapOf<String, Boolean>() }
    val tasks = TeamBoard.visibleTasks(team)
    val byId = TeamBoard.tasksById(tasks)
    val failure = team.failure?.trim()?.takeIf { it.isNotEmpty() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp)
            .testTag("team-sheet"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Agent Teams",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (team.enabled) "On" else "Off",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (team.enabled) MaterialTheme.colorScheme.primary else subtle,
                modifier = Modifier.testTag("team-mode"),
            )
        }
        if (!team.enabled) {
            Text(
                text = "Agent Teams is off. Turn it on in DSH web to use shared tasks.",
                style = MaterialTheme.typography.bodySmall,
                color = subtle,
                modifier = Modifier.testTag("team-off-note"),
            )
        }
        if (failure != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("team-failure"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Some saved task records are invalid. Showing the last valid board.",
                    style = MaterialTheme.typography.bodySmall,
                    color = error,
                )
                Text(
                    text = failure,
                    style = MaterialTheme.typography.bodySmall,
                    color = error,
                )
            }
        }
        if (team.members.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Members",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = subtle,
                    modifier = Modifier.testTag("team-members"),
                )
                team.members.forEachIndexed { index, member ->
                    Text(
                        text = TeamBoard.memberLine(member),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("team-member-$index"),
                    )
                }
            }
        }
        if (team.enabled) {
            val counts = TeamBoard.counts(team)
            if (counts.total > 0) {
                Text(
                    text = TeamBoard.countsSummary(team),
                    style = MaterialTheme.typography.labelSmall,
                    color = subtle,
                    modifier = Modifier.testTag("team-counts"),
                )
            }
            if (tasks.isEmpty()) {
                Text(
                    text = "No shared tasks yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = subtle,
                    modifier = Modifier.testTag("team-empty"),
                )
            } else {
                tasks.forEach { task ->
                    TeamTaskRow(
                        task = task,
                        byId = byId,
                        expanded = expandedTasks[task.id] == true,
                        showFullDescription = fullDescriptions[task.id] == true,
                        onToggle = { expandedTasks[task.id] = !(expandedTasks[task.id] ?: false) },
                        onToggleDescription = { fullDescriptions[task.id] = !(fullDescriptions[task.id] ?: false) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TeamTaskRow(
    task: TeamTask,
    byId: Map<String, TeamTask>,
    expanded: Boolean,
    showFullDescription: Boolean,
    onToggle: () -> Unit,
    onToggleDescription: () -> Unit,
) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val error = MaterialTheme.colorScheme.error
    val extra = LocalAgentLanExtraColors.current
    val taskId = task.id
    val subject = TeamBoard.taskSubject(task)
    val warnings = TeamBoard.warnings(task)
    val blocked = TeamBoard.isBlocked(task, byId)
    val pending = task.status.trim().lowercase() == "pending"
    val statusColor = when (TeamBoard.taskStatusTone(task.status)) {
        AgentUpdateTone.ACTIVE -> MaterialTheme.colorScheme.primary
        AgentUpdateTone.COMPLETED -> extra.success
        AgentUpdateTone.FAILED -> error
        AgentUpdateTone.NEUTRAL -> subtle
    }
    val descriptionPreview = if (!expanded) TeamBoard.descriptionPreview(task.description) else null
    val blockers = TeamBoard.blockers(task, byId)
    val collapsedBlockers = if (blocked) TeamBoard.blockedByText(task) else null
    val toggleDescription = TeamBoard.taskToggleDescription(task, byId)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("team-task-$taskId"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("team-task-toggle-$taskId")
                .pointerInput(taskId, expanded) { detectTapGestures { onToggle() } }
                .semantics {
                    role = Role.Button
                    contentDescription = toggleDescription
                    stateDescription = if (expanded) "expanded" else "collapsed"
                    onClick(label = if (expanded) "Collapse task" else "Expand task") {
                        onToggle()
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
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = TeamBoard.taskStatusLabel(task.status),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        maxLines = 1,
                        modifier = Modifier.testTag("team-task-status-$taskId"),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = subject,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("team-task-subject-$taskId"),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Owner: ${TeamBoard.ownerLabel(task)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = subtle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("team-task-owner-$taskId"),
                    )
                    if (pending) {
                        Spacer(Modifier.width(8.dp))
                        val ready = TeamBoard.isReady(task, byId)
                        Text(
                            text = if (ready) "Ready" else "Blocked",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (ready) extra.success else subtle,
                            maxLines = 1,
                            modifier = Modifier.testTag("team-task-ready-$taskId"),
                        )
                    }
                }
                if (collapsedBlockers != null) {
                    Text(
                        text = collapsedBlockers,
                        style = MaterialTheme.typography.labelSmall,
                        color = subtle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("team-task-blockers-$taskId"),
                    )
                }
                if (descriptionPreview != null) {
                    Text(
                        text = descriptionPreview,
                        style = MaterialTheme.typography.bodySmall,
                        color = subtle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("team-task-description-preview-$taskId"),
                    )
                }
                warnings.take(2).forEachIndexed { index, warning ->
                    Text(
                        text = "Warning: $warning",
                        style = MaterialTheme.typography.labelSmall,
                        color = error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("team-task-warning-$taskId-$index"),
                    )
                }
                if (warnings.size > 2) {
                    Text(
                        text = "+${warnings.size - 2} more warnings",
                        style = MaterialTheme.typography.labelSmall,
                        color = error,
                        maxLines = 1,
                        modifier = Modifier.testTag("team-task-more-warnings-$taskId"),
                    )
                }
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, top = 4.dp, bottom = 6.dp)
                    .testTag("team-task-details-$taskId"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val fullDescription = task.description?.trim().orEmpty()
                if (fullDescription.isNotEmpty()) {
                    val bounded = TeamBoard.boundDescription(fullDescription)
                    val clipped = bounded != fullDescription
                    SelectionContainer {
                        Text(
                            text = if (showFullDescription || !clipped) fullDescription else bounded,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("team-task-description-$taskId"),
                        )
                    }
                    if (clipped) {
                        TextButton(
                            onClick = onToggleDescription,
                            modifier = Modifier.testTag("team-task-description-toggle-$taskId"),
                        ) {
                            Text(if (showFullDescription) "Show less" else "Show full description")
                        }
                    }
                }
                if (blockers.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Blocked by",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = subtle,
                        )
                        blockers.forEachIndexed { index, blocker ->
                            Text(
                                text = TeamBoard.blockerLine(blocker),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("team-task-blocker-$taskId-$index"),
                            )
                        }
                    }
                }
                val scopes = task.writeScopes.map { it.trim() }.filter { it.isNotEmpty() }
                if (scopes.isNotEmpty()) {
                    Text(
                        text = "Write scopes: ${scopes.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = subtle,
                        modifier = Modifier.testTag("team-task-scopes-$taskId"),
                    )
                }
                warnings.forEachIndexed { index, warning ->
                    Text(
                        text = "Warning: $warning",
                        style = MaterialTheme.typography.labelSmall,
                        color = error,
                        modifier = Modifier.testTag("team-task-warnings-all-$taskId-$index"),
                    )
                }
                Text(
                    text = TeamBoard.metadataLine(task),
                    style = MaterialTheme.typography.labelSmall,
                    color = subtle,
                    modifier = Modifier.testTag("team-task-meta-$taskId"),
                )
            }
        }
    }
}
