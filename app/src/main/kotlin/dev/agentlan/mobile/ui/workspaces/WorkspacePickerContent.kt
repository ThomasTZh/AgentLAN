package dev.agentlan.mobile.ui.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.proto.Workspace
import dev.agentlan.mobile.proto.WorkspaceEntry
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

/** Callbacks for the workspace picker; the container wires them to the picker controller. */
data class WorkspacePickerActions(
    val onBack: () -> Unit = {},
    val onRetryKnown: () -> Unit = {},
    val onRetryBrowse: () -> Unit = {},
    val onBrowseUp: () -> Unit = {},
    val onEnterEntry: (WorkspaceEntry) -> Unit = {},
    val onStartInPath: (String) -> Unit = {},
    val onDismissCreateError: () -> Unit = {},
)

/**
 * Pure "new chat" workspace picker. A new chat always starts by choosing a
 * workspace: the host's known workspaces (`workspace.list`) and, when the host
 * advertises `browse`, a read-only folder browser (`workspace.browse`) that can
 * only move inside the host's allowed roots (the host rejects paths outside
 * them). Both known rows and the current browse folder start a chat in that
 * folder. Browsing and starting are gated by capabilities only.
 */
@Composable
fun WorkspacePickerContent(
    state: WorkspacePickerState,
    actions: WorkspacePickerActions,
    modifier: Modifier = Modifier,
) {
    val extra = LocalAgentLanExtraColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { actions.onBack() },
                enabled = !state.creating,
                colors = IconButtonDefaults.iconButtonColors(disabledContentColor = extra.disabledText),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text("New chat", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Choose a workspace folder",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!state.canCreate) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text(
                    "Not supported yet: this host cannot create chats.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        state.createError?.let { message ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { actions.onDismissCreateError() }) {
                        Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        if (state.browseLoading && state.browseLoaded) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("workspace-list"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            item("known-header") { PickerHeader("Known workspaces") }
            when {
                state.knownLoading && state.known.isEmpty() -> item("known-loading") {
                    LoadingRow("Loading workspaces…")
                }

                state.knownError != null -> item("known-error") {
                    ErrorRow(message = state.knownError, onRetry = actions.onRetryKnown)
                }

                state.knownLoaded && state.known.isEmpty() -> item("known-empty") {
                    HintRow(
                        if (state.canBrowse) {
                            "This host has no recent workspaces. Browse computer folders to choose one."
                        } else {
                            "This host has no recent workspaces."
                        },
                    )
                }

                else -> items(state.known, key = { "workspace-${it.id}" }) { workspace ->
                    KnownWorkspaceRow(
                        workspace = workspace,
                        canCreate = state.canCreate,
                        enabled = !state.creating,
                        onClick = { actions.onStartInPath(workspace.id) },
                    )
                }
            }

            if (state.canBrowse) {
                item("browse-header") { PickerHeader("Browse computer folders") }
                state.browseError?.let { message ->
                    item("browse-error") {
                        ErrorRow(message = message, onRetry = actions.onRetryBrowse)
                    }
                }
                if (state.browseLoading && !state.browseLoaded) {
                    item("browse-loading") { LoadingRow("Loading folders…") }
                }
                val path = state.browsePath
                if (path != null) {
                    item("browse-current") {
                        CurrentFolderCard(
                            path = path,
                            canGoUp = state.browseParent != null,
                            canStart = state.canCreate && !state.creating && state.browseError == null,
                            onUp = actions.onBrowseUp,
                            onStart = { actions.onStartInPath(path) },
                        )
                    }
                }
                if (state.browseLoaded && state.browseError == null) {
                    if (state.browseEntries.isEmpty()) {
                        item("browse-empty") { HintRow("No folders inside this folder.") }
                    } else {
                        items(state.browseEntries, key = { "entry-${it.path}" }) { entry ->
                            FolderRow(
                                entry = entry,
                                enabled = !state.browseLoading && !state.creating,
                                onClick = { actions.onEnterEntry(entry) },
                            )
                        }
                    }
                    if (state.browseTruncated) {
                        item("browse-truncated") {
                            HintRow("Only the first folders are shown. Open a folder above or browse deeper.")
                        }
                    }
                }
            }

            item("bottom-space") { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun PickerHeader(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 6.dp),
    )
}

@Composable
private fun KnownWorkspaceRow(
    workspace: Workspace,
    canCreate: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable(enabled = canCreate && enabled && workspace.exists != false, onClick = onClick)
            .testTag("workspace-${workspace.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    workspace.name.ifBlank { workspace.path.ifBlank { workspace.id } },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    workspace.path.ifBlank { workspace.id },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (workspace.exists == false) {
                    Text(
                        "This folder no longer exists on the host.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (canCreate) {
                Text(
                    "Start",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun CurrentFolderCard(
    path: String,
    canGoUp: Boolean,
    canStart: Boolean,
    onUp: () -> Unit,
    onStart: () -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Current folder",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        path,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("browse-path"),
                    )
                }
                TextButton(
                    onClick = onUp,
                    enabled = canGoUp,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    modifier = Modifier.testTag("browse-up"),
                ) {
                    Text("Up")
                }
            }
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = onStart,
                enabled = canStart,
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = extra.disabledContainer,
                    disabledContentColor = extra.disabledText,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("use-folder"),
            ) {
                Text("Use this folder")
            }
        }
    }
}

@Composable
private fun FolderRow(
    entry: WorkspaceEntry,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("browse-entry-${entry.path}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                "Open",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun LoadingRow(label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ErrorRow(message: String, onRetry: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) {
                Text("Retry", color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

@Composable
private fun HintRow(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
