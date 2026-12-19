package dev.agentlan.mobile.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

/** Callbacks for every chat-screen interaction; the container wires them to [ChatController]. */
data class ChatActions(
    val onBack: () -> Unit = {},
    val onRetryOpen: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onUpdatePin: () -> Unit = {},
    val onCopyMessage: (TranscriptItem) -> Unit = {},
    val onCopyCode: (String) -> Unit = {},
    val onEdit: (TranscriptItem) -> Unit = {},
    val onRetry: (TranscriptItem) -> Unit = {},
    val onComposerTextChange: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onPickImage: () -> Unit = {},
    val onTakePhoto: () -> Unit = {},
    val onPickFile: () -> Unit = {},
    val onRemoveAttachment: (String) -> Unit = {},
    val onRetryAttachment: (String) -> Unit = {},
    val onCancelEdit: () -> Unit = {},
    val onModelClick: () -> Unit = {},
    val onThinkingClick: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    val onDismissRunError: () -> Unit = {},
    val onOpenApproval: () -> Unit = {},
)

/**
 * Pure chat screen rendering: a function of [ChatUiState] and [ChatActions].
 * It renders the normalized transcript (user bubbles, assistant Markdown,
 * collapsible thinking, tool cards, notices/errors), per-item copy/edit/retry
 * actions gated by capabilities, Pi delivery ticks (only when the host
 * advertises `deliveryTicks`), the composer with attachments and model/thinking
 * chips, offline/read-only banners, drafts and the approval waiting banner.
 *
 * Long-press on message text uses Android's native selection through
 * [SelectionContainer]; there is no custom long-press context menu.
 */
@Composable
fun ChatContent(
    state: ChatUiState,
    actions: ChatActions,
    modifier: Modifier = Modifier,
    approvalVisible: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        ChatTopBar(state = state, actions = actions)
        if (state.connection is ChatConnectionUi.Connecting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        when (val connection = state.connection) {
            is ChatConnectionUi.AuthProblem -> Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("The host needs attention", style = MaterialTheme.typography.titleSmall)
                    Text(
                        connection.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = { actions.onUpdatePin() },
                            modifier = Modifier.testTag("auth-update-pin"),
                        ) { Text("Update PIN") }
                        Button(
                            onClick = { actions.onReconnect() },
                            modifier = Modifier.testTag("auth-retry"),
                        ) { Text("Retry") }
                    }
                }
            }

            is ChatConnectionUi.Offline -> Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("offline-banner"),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Offline · read-only", style = MaterialTheme.typography.titleSmall)
                        Text(
                            connection.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Drafts are kept. Nothing is sent until you reconnect.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { actions.onReconnect() },
                        modifier = Modifier.testTag("offline-retry"),
                    ) { Text("Retry") }
                }
            }

            else -> Unit
        }
        state.notice?.let { notice ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("notice-card"),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { actions.onDismissNotice() },
                        modifier = Modifier.testTag("dismiss-notice"),
                    ) { Text("Dismiss") }
                }
            }
        }
        state.runError?.let { message ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("run-error"),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Run failed: $message",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { actions.onDismissRunError() },
                        modifier = Modifier.testTag("dismiss-run-error"),
                    ) {
                        Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }
        state.error?.let { message ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { actions.onRetryOpen() },
                    modifier = Modifier.testTag("retry-open"),
                ) { Text("Retry") }
            }
        }
        if (state.pendingCount > 0 && !approvalVisible) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("approval-waiting-banner"),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (state.online) {
                            "${state.pendingCount} approval${if (state.pendingCount == 1) "" else "s"} waiting"
                        } else {
                            "${state.pendingCount} waiting · reconnect to answer"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.online) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.online) {
                        TextButton(onClick = { actions.onOpenApproval() }) { Text("Review") }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            ChatTranscript(state = state, actions = actions)
        }
        ChatComposer(state = state, actions = actions)
    }
}

@Composable
private fun ChatTopBar(state: ChatUiState, actions: ChatActions) {
    val status = when (state.connection) {
        is ChatConnectionUi.Online -> "Connected"
        is ChatConnectionUi.Connecting -> "Connecting…"
        is ChatConnectionUi.Offline -> "Offline"
        is ChatConnectionUi.AuthProblem -> "PIN needed"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 10.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { actions.onBack() }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to chats")
        }
        Column(Modifier.weight(1f)) {
            Text(
                state.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("chat-title"),
            )
            Text(
                "${state.connectionName} · $status",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("chat-subtitle"),
            )
        }
        if (state.pendingCount > 0) {
            Text(
                "${state.pendingCount} waiting",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("top-waiting"),
            )
        } else if (state.running) {
            Text(
                "Working",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("top-working"),
            )
        }
    }
}

@Composable
private fun ChatTranscript(state: ChatUiState, actions: ChatActions) {
    val listState = rememberLazyListState()
    val count = state.items.size
    val newestId = state.items.lastOrNull()?.id
    // Jump (not animate) so a freshly loaded or deep-linked chat lands on the newest
    // message even when the viewport changes or the frame clock resumes late.
    LaunchedEffect(count, newestId) {
        if (count > 0) listState.scrollToItem(count - 1)
    }
    if (state.items.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.loading) {
                CircularProgressIndicator()
            } else {
                Text(
                    if (state.online) "No messages yet" else "No saved messages yet",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (state.online) {
                        "Say something to start the chat."
                    } else {
                        "Messages you have seen stay readable here while you are offline."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("chat-transcript"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(state.items, key = { it.id }) { item ->
                TranscriptItemRow(item = item, state = state, actions = actions)
            }
        }
    }
}

@Composable
private fun TranscriptItemRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    when {
        item.kind == "thinking" -> ThinkingRow(item = item, state = state, actions = actions)
        item.kind == "tool" -> ToolRow(item = item, state = state, actions = actions)
        item.kind == "notice" || item.kind == "error" -> SystemRow(item = item, state = state, actions = actions)
        item.role == "user" -> UserRow(item = item, state = state, actions = actions)
        else -> AssistantRow(item = item, state = state, actions = actions)
    }
}

@Composable
private fun UserRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
        horizontalAlignment = Alignment.End,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            SelectionContainer {
                Text(
                    item.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        if (item.attachments.isNotEmpty()) {
            Text(
                "Attached: " + item.attachments.joinToString(" · ") { it.name.ifBlank { "attachment" } },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (state.capabilities.deliveryTicks) {
            DeliveryTicks(delivery = effectiveDelivery(item, state.deliveries), itemId = item.id)
        }
        MessageActionRow(item = item, state = state, actions = actions)
    }
}

@Composable
private fun DeliveryTicks(delivery: DeliveryState?, itemId: String) {
    val label: String = when {
        delivery == null -> return
        delivery.readAt != null -> "Read"
        delivery.failedAt != null -> "Delivery failed"
        delivery.sentAt != null -> "Sent"
        else -> return
    }
    val symbol = when (label) {
        "Read" -> "✓✓"
        "Sent" -> "✓"
        else -> "!"
    }
    val color = when (label) {
        "Read" -> MaterialTheme.colorScheme.primary
        "Sent" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.error
    }
    Row(
        modifier = Modifier
            .padding(top = 2.dp)
            .semantics { contentDescription = label }
            .testTag("ticks-$itemId"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(symbol, style = MaterialTheme.typography.labelSmall, color = color)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun AssistantRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        if (item.text.isNotBlank()) {
            MarkdownView(text = item.text, onCopyCode = actions.onCopyCode)
        } else if (item.status == "streaming") {
            Text("…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (item.status == "streaming") {
            Text(
                "Streaming…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        MessageActionRow(item = item, state = state, actions = actions)
    }
}

@Composable
private fun ThinkingRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Thinking",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.status == "streaming") {
                        Text("thinking…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("thinking-toggle-${item.id}"),
                    ) { Text(if (expanded) "Hide thinking" else "Show thinking") }
                }
                if (expanded && item.text.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            item.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                        )
                    }
                }
            }
        }
        MessageActionRow(item = item, state = state, actions = actions)
    }
}

@Composable
private fun ToolRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    val tool = item.tool
    val output = item.text.ifBlank { tool?.output.orEmpty() }
    val status = tool?.status ?: item.status
    val statusLabel = when (status) {
        "running" -> "Running"
        "completed" -> "Completed"
        "error" -> "Error"
        null -> null
        else -> status
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Tool · ${tool?.name?.takeIf { it.isNotBlank() } ?: "tool"}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (statusLabel != null) {
                        Text(
                            statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (status == "error") {
                                MaterialTheme.colorScheme.error
                            } else if (status == "running") {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                if (output.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    SelectionContainer {
                        Text(
                            output,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        MessageActionRow(item = item, state = state, actions = actions)
    }
}

@Composable
private fun SystemRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    val isError = item.kind == "error"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    if (isError) "Error" else "Notice",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (item.text.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    SelectionContainer {
                        Text(
                            item.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        MessageActionRow(item = item, state = state, actions = actions)
    }
}

@Composable
private fun MessageActionRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    val isUserMessage = item.role == "user" && item.kind == "message"
    val isAssistantMessage = item.role == "assistant" && item.kind == "message"
    val showEdit = isUserMessage && state.capabilities.editMessage
    val showRetry = isAssistantMessage && state.capabilities.retryMessage
    val writeEnabled = state.canWrite && state.activeRun == null && !state.composer.sending
    val extra = LocalAgentLanExtraColors.current
    val actionColors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText)
    Row(
        modifier = Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = { actions.onCopyMessage(item) },
            colors = actionColors,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            modifier = Modifier.testTag("copy-${item.id}"),
        ) { Text("Copy", style = MaterialTheme.typography.labelSmall) }
        if (showEdit) {
            TextButton(
                onClick = { actions.onEdit(item) },
                enabled = writeEnabled,
                colors = actionColors,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.testTag("edit-${item.id}"),
            ) { Text("Edit", style = MaterialTheme.typography.labelSmall) }
        }
        if (showRetry) {
            TextButton(
                onClick = { actions.onRetry(item) },
                enabled = writeEnabled,
                colors = actionColors,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.testTag("retry-${item.id}"),
            ) { Text("Retry", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
private fun ChatComposer(state: ChatUiState, actions: ChatActions) {
    val extra = LocalAgentLanExtraColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (state.showModelPicker || state.showThinkingPicker) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.showModelPicker) {
                    PickerChip(
                        label = "Model: ${state.currentModelLabel}",
                        enabled = state.canWrite && !state.composer.sending,
                        tag = "model-chip",
                        onClick = actions.onModelClick,
                    )
                }
                if (state.showThinkingPicker) {
                    PickerChip(
                        label = "Thinking: ${state.currentThinkingLabel}",
                        enabled = state.canWrite && !state.composer.sending,
                        tag = "thinking-chip",
                        onClick = actions.onThinkingClick,
                    )
                }
            }
        }
        if (state.composer.editing != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit-banner"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Editing message",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = actions.onCancelEdit,
                    enabled = !state.composer.sending,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                ) { Text("Cancel edit") }
            }
        }
        if (state.composer.attachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                state.composer.attachments.forEach { attachment ->
                    AttachmentChip(
                        attachment = attachment,
                        enabledRemove = !state.composer.sending,
                        onRemove = { actions.onRemoveAttachment(attachment.localId) },
                        onRetry = { actions.onRetryAttachment(attachment.localId) },
                    )
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("composer"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                if (state.capabilities.images || state.capabilities.files) {
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(
                            onClick = { menuOpen = true },
                            enabled = state.canAttach,
                            colors = IconButtonDefaults.iconButtonColors(disabledContentColor = extra.disabledText),
                            modifier = Modifier.testTag("attach-button"),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add attachment")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            val itemColors = MenuDefaults.itemColors(
                                disabledTextColor = extra.disabledText,
                                disabledLeadingIconColor = extra.disabledText,
                                disabledTrailingIconColor = extra.disabledText,
                            )
                            if (state.capabilities.images) {
                                DropdownMenuItem(
                                    text = { Text("Photo from gallery") },
                                    onClick = {
                                        menuOpen = false
                                        actions.onPickImage()
                                    },
                                    enabled = state.canAttach,
                                    colors = itemColors,
                                )
                                DropdownMenuItem(
                                    text = { Text("Take photo") },
                                    onClick = {
                                        menuOpen = false
                                        actions.onTakePhoto()
                                    },
                                    enabled = state.canAttach,
                                    colors = itemColors,
                                )
                            }
                            if (state.capabilities.files) {
                                DropdownMenuItem(
                                    text = { Text("Choose file") },
                                    onClick = {
                                        menuOpen = false
                                        actions.onPickFile()
                                    },
                                    enabled = state.canAttach,
                                    colors = itemColors,
                                )
                            }
                        }
                    }
                }
                TextField(
                    value = state.composer.text,
                    onValueChange = actions.onComposerTextChange,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("composer-input"),
                    enabled = !state.sessionDeleted,
                    placeholder = {
                        Text(if (state.composer.editing != null) "Edit message" else "Message")
                    },
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        disabledTextColor = extra.disabledText,
                        disabledLabelColor = extra.disabledText,
                        disabledPlaceholderColor = extra.disabledText,
                        disabledLeadingIconColor = extra.disabledText,
                        disabledTrailingIconColor = extra.disabledText,
                        disabledSupportingTextColor = extra.disabledText,
                    ),
                )
                if (state.running) {
                    Button(
                        onClick = actions.onStop,
                        enabled = state.canStop,
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = extra.disabledContainer,
                            disabledContentColor = extra.disabledText,
                        ),
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .testTag("stop-button"),
                    ) {
                        if (state.stopping) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Stop")
                        }
                    }
                } else {
                    IconButton(
                        onClick = actions.onSend,
                        enabled = state.canSend,
                        colors = IconButtonDefaults.iconButtonColors(disabledContentColor = extra.disabledText),
                        modifier = Modifier
                            .padding(bottom = 2.dp)
                            .testTag("send-button"),
                    ) {
                        if (state.composer.sending) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerChip(
    label: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(enabled = enabled) { onClick() }
            .testTag(tag),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                extra.disabledText
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun AttachmentChip(
    attachment: ComposerAttachment,
    enabledRemove: Boolean,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .widthIn(max = 240.dp)
            .testTag("attachment-${attachment.localId}"),
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (attachment.kind == "image" && attachment.preview != null) {
                val bitmap = remember(attachment.localId, attachment.preview) {
                    runCatching { BitmapFactory.decodeByteArray(attachment.preview, 0, attachment.preview.size) }.getOrNull()
                }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = attachment.name,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    attachment.name,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when (val status = attachment.status) {
                    is AttachmentStatus.Uploading -> Text(
                        "Uploading ${(attachment.progress.coerceIn(0f, 1f) * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    is AttachmentStatus.Ready -> Text(
                        if (attachment.kind == "image") "Image ready" else "File ready",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    is AttachmentStatus.Failed -> {
                        Text(
                            status.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(
                            onClick = onRetry,
                            enabled = enabledRemove,
                            colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier.testTag("retry-attachment-${attachment.localId}"),
                        ) { Text("Retry", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
            IconButton(
                onClick = onRemove,
                enabled = enabledRemove,
                colors = IconButtonDefaults.iconButtonColors(disabledContentColor = extra.disabledText),
                modifier = Modifier.testTag("remove-attachment-${attachment.localId}"),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Remove ${attachment.name}")
            }
        }
    }
}

/** Model/thinking option list shown in the compact picker sheets. */
@Composable
fun SelectionPickerContent(
    title: String,
    options: List<Pair<String, String>>,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        val extra = LocalAgentLanExtraColors.current
        options.forEach { (id, label) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { onSelect(id) }
                    .testTag("picker-option-$id")
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = id == selectedId,
                    onClick = { if (enabled) onSelect(id) },
                    enabled = enabled,
                    colors = RadioButtonDefaults.colors(
                        disabledSelectedColor = extra.disabledText,
                        disabledUnselectedColor = extra.disabledOutline,
                    ),
                )
                Text(
                    label.ifBlank { id },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}
