package dev.agentlan.mobile.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.R
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.proto.AutocompleteCandidate
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import dev.agentlan.mobile.ui.theme.LocalAgentLanTextScale
import dev.agentlan.mobile.ui.theme.agentLanChatTextRoles
import dev.agentlan.mobile.ui.theme.agentLanDeliveryTickColors
import dev.agentlan.mobile.ui.theme.agentLanUserNavColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    /**
     * Fetches `/` autocomplete candidates for [query] (the raw text after `/`
     * up to the caret). The composer calls this only while the host advertises
     * `capabilities.autocomplete`, the chat is online and writable, and the
     * caret is in the first `/` token; hosts without the capability never see
     * `session.autocomplete`.
     */
    val onAutocompleteRequest: suspend (String) -> AutocompleteFetchResult = {
        AutocompleteFetchResult()
    },
    val onSend: () -> Unit = {},
    /** Long-press menu Queue/Steer action; only hosts advertising the mode send it. */
    val onFollowUp: (FollowUpMode) -> Unit = {},
    val onStop: () -> Unit = {},
    val onPickImage: () -> Unit = {},
    val onTakePhoto: () -> Unit = {},
    val onPickFile: () -> Unit = {},
    val onRemoveAttachment: (String) -> Unit = {},
    val onRetryAttachment: (String) -> Unit = {},
    val onCancelEdit: () -> Unit = {},
    val onModelClick: () -> Unit = {},
    val onThinkingClick: () -> Unit = {},
    /** Opens the read-only built-in Agent Teams sheet (capability/state gated). */
    val onTeamClick: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    val onDismissRunError: () -> Unit = {},
    val onOpenApproval: () -> Unit = {},
    /** Returns true when the link was consumed (local-file download flow). */
    val onLinkClick: (String) -> Boolean = { false },
    val onDownloadConfirm: () -> Unit = {},
    val onDownloadCancel: () -> Unit = {},
    val onDownloadDismiss: () -> Unit = {},
)

/**
 * Pure chat screen rendering: a function of [ChatUiState] and [ChatActions].
 * It renders the normalized transcript in DSH style: the existing right-aligned
 * user bubble with always-visible Sent and Read indicators drawn at its
 * bottom-right (gray off, Accent blue on, red exclamation for a failed send),
 * unlabelled assistant Markdown, one collapsible/unboxed Work
 * details group per assistant turn (all thinking/tool items as secondary
 * unboxed member rows; see [WorkDetailsBuilder] and [WorkDetailsView]) with a
 * DSH-style header (live activity title while running, Completed in duration
 * when finished from real host timing, Stopped/Failed without duration) and
 * the existing notice/error cards. Message and work-detail content actions are
 * symbol-only with exact accessibility labels and follow the fully-shown /
 * settled visibility rules; edit/retry/stop stay capability-gated. It also
 * renders the composer with attachments and model/thinking chips,
 * offline/read-only banners, drafts and the approval waiting banner.
 *
 * The transcript opens at the bottom and follows new messages, thinking, tool
 * calls, work details and dynamic row heights only while the reader is already
 * at the bottom. Scrolled up, incoming updates leave the viewed content and
 * position unchanged; an icon-only Jump to latest downward arrow appears once
 * the reader is roughly half a visible viewport or more above the bottom,
 * whether or not new content has arrived, and hides again near the bottom.
 * Tapping the arrow or sending a prompt returns to the latest content and pins
 * it (see [ChatScrollPolicy]). Two minimal background-less floating arrows on
 * the right edge, vertically centred and overlaid on full-width chat content
 * (black glyphs in light mode, white in dark mode, with no visible surface or
 * reserved gutter), navigate between user messages: Up selects the closest
 * older user message (the prompt behind a long assistant answer when that
 * answer is on screen) and Down the closest newer one, aligning the target
 * bubble's top with the viewport top; an arrow with no target stays visible
 * but disabled and dimmed (see [UserMessageNavigation]).
 *
 * The root pads the bottom by the platform IME inset (`imePadding` with the
 * edge-to-edge window), so the composer and the transcript viewport move up
 * together when the keyboard opens. While pinned, the transcript re-scrolls to
 * the true bottom of the newest entry (even when that entry is taller than the
 * viewport), keeping the bottom history visible above the composer; a reader
 * who scrolled up keeps their exact position. The lift depends on the platform
 * reporting `WindowInsets.ime`: a floating keyboard or a hardware keyboard
 * that reports no IME inset leaves the layout in place, which is the best
 * available behavior there. Returning from another app still never reopens the
 * keyboard (v1.3 rule, see [KeepKeyboardClosedOnResume]).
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
            // Edge-to-edge IME handling: the root pads the bottom by the IME
            // inset so the composer and the transcript viewport move up
            // together. At the bottom the scroll observer then pins the newest
            // entry's end just above the composer.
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
                    Text(
                        "The host needs attention",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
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
                        Text(
                            "Offline · read-only",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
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
                        color = MaterialTheme.colorScheme.onSurface,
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
    state.download?.let { download ->
        DownloadDialog(state = download, actions = actions)
    }
}

/**
 * Confirmation/progress/result dialog for local host-file downloads:
 * - CONFIRM shows filename, host path and the Downloads destination; nothing
 *   is requested until Download is pressed, and Cancel makes no request.
 * - DOWNLOADING shows bytes/total progress (indeterminate if the host sent no
 *   Content-Length) with a Cancel that aborts the stream and pending file.
 * - SUCCESS reports the actual saved name and size in Downloads.
 * - FAILED/UNAVAILABLE explain host/local errors, offline hosts, unsupported
 *   hosts or invalid local links and offer only Close (no download action).
 */
@Composable
private fun DownloadDialog(state: ChatDownloadUiState, actions: ChatActions) {
    val status = state.status
    val title = when (status) {
        DownloadStatus.CONFIRM -> "Download file?"
        DownloadStatus.UNAVAILABLE -> "Download unavailable"
        DownloadStatus.DOWNLOADING -> "Downloading…"
        DownloadStatus.SUCCESS -> "Download complete"
        DownloadStatus.FAILED -> "Download failed"
    }
    val dismissAction = when (status) {
        DownloadStatus.CONFIRM, DownloadStatus.DOWNLOADING -> actions.onDownloadCancel
        DownloadStatus.SUCCESS, DownloadStatus.FAILED, DownloadStatus.UNAVAILABLE -> actions.onDownloadDismiss
    }
    AlertDialog(
        onDismissRequest = dismissAction,
        modifier = Modifier.testTag("download-dialog"),
        title = {
            Text(title, modifier = Modifier.testTag("download-title"))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (status) {
                    DownloadStatus.CONFIRM -> {
                        Text(
                            state.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.testTag("download-filename"),
                        )
                        Text(
                            state.path,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("download-path"),
                        )
                        Text(
                            "Save to Downloads",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("download-destination"),
                        )
                    }

                    DownloadStatus.UNAVAILABLE -> {
                        if (state.path.isNotBlank()) {
                            Text(
                                state.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.testTag("download-filename"),
                            )
                            Text(
                                state.path,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("download-path"),
                            )
                        }
                        Text(
                            state.message ?: "Downloads are unavailable on this host.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("download-message"),
                        )
                    }

                    DownloadStatus.DOWNLOADING -> {
                        Text(
                            state.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.testTag("download-filename"),
                        )
                        Text(
                            state.path,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("download-path"),
                        )
                        val total = state.totalBytes
                        if (total != null && total > 0L) {
                            val fraction = (state.bytesDownloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("download-progress"),
                            )
                            Text(
                                "${formatDownloadSize(state.bytesDownloaded)} of ${formatDownloadSize(total)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("download-progress-text"),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("download-progress"),
                            )
                            Text(
                                "${formatDownloadSize(state.bytesDownloaded)} downloaded",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("download-progress-text"),
                            )
                        }
                    }

                    DownloadStatus.SUCCESS -> {
                        Text(
                            state.savedName ?: state.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.testTag("download-filename"),
                        )
                        Text(
                            "Saved to Downloads",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("download-success"),
                        )
                        state.savedSizeBytes?.let { size ->
                            Text(
                                formatDownloadSize(size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("download-size"),
                            )
                        }
                        Text(
                            "Find it in the Downloads app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    DownloadStatus.FAILED -> {
                        Text(
                            state.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.testTag("download-filename"),
                        )
                        Text(
                            state.message ?: "The file could not be downloaded.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("download-message"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (status) {
                DownloadStatus.CONFIRM -> Button(
                    onClick = actions.onDownloadConfirm,
                    modifier = Modifier.testTag("download-confirm"),
                ) { Text("Download") }

                DownloadStatus.DOWNLOADING -> TextButton(
                    onClick = actions.onDownloadCancel,
                    modifier = Modifier.testTag("download-cancel"),
                ) { Text("Cancel") }

                DownloadStatus.SUCCESS -> Button(
                    onClick = actions.onDownloadDismiss,
                    modifier = Modifier.testTag("download-done"),
                ) { Text("Done") }

                DownloadStatus.FAILED, DownloadStatus.UNAVAILABLE -> TextButton(
                    onClick = actions.onDownloadDismiss,
                    modifier = Modifier.testTag("download-close"),
                ) { Text("Close") }
            }
        },
        dismissButton = if (status == DownloadStatus.CONFIRM) {
            {
                TextButton(
                    onClick = actions.onDownloadCancel,
                    modifier = Modifier.testTag("download-cancel"),
                ) { Text("Cancel") }
            }
        } else {
            null
        },
    )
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
            // Connection name is Subtle; the status role carries success
            // (Connected), active (Connecting…), neutral (Offline) or error
            // (PIN needed). Kept as one Text so the subtitle text is unchanged.
            val extra = LocalAgentLanExtraColors.current
            val statusColor = when (state.connection) {
                is ChatConnectionUi.Online -> extra.success
                is ChatConnectionUi.Connecting -> MaterialTheme.colorScheme.primary
                is ChatConnectionUi.Offline -> MaterialTheme.colorScheme.onSurfaceVariant
                is ChatConnectionUi.AuthProblem -> MaterialTheme.colorScheme.error
            }
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                        append(state.connectionName)
                        append(" · ")
                    }
                    withStyle(SpanStyle(color = statusColor)) { append(status) }
                },
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("chat-subtitle"),
            )
        }
        if (state.showTeam) {
            state.team?.let { team ->
                TeamStatusChip(team = team, onClick = actions.onTeamClick)
            }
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
    val layout = remember(state.items) { WorkDetailsBuilder.build(state.items) }
    var workDetailsState by remember { mutableStateOf(WorkDetailsUiState()) }
    // Agent/team updates start collapsed and expand inline. Expansion is
    // view-local, survives scroll/recomposition and live additions, and resets
    // when the chat session changes; a reopened history starts collapsed.
    var expandedAgentUpdates by remember(state.sessionId) { mutableStateOf(emptySet<String>()) }
    // View-lifetime group/member overrides plus automatic collapse on terminal
    // runs (On completion), prompt submissions (On next message) and mode changes.
    LaunchedEffect(
        layout,
        state.workDetailsMode,
        state.collapseTiming,
        state.foldedReplies,
        state.activeRun,
        state.runOutcomes,
        state.promptSubmitCount,
    ) {
        workDetailsState = WorkDetailsStateMachine.reduce(
            state = workDetailsState,
            layout = layout,
            mode = state.workDetailsMode,
            timing = state.collapseTiming,
            activeRun = state.activeRun,
            runOutcomes = state.runOutcomes,
            promptSubmitCount = state.promptSubmitCount,
        )
    }
    // Chronological split groups (v1.6.1): resolve each group's status and
    // expansion first so the fold plan can decide which temporary replies are
    // hidden (owner collapsed) before building the visible entry list.
    val groupStatuses = remember(layout, state.activeRun, state.runOutcomes) {
        layout.groups.associate { group ->
            group.key to WorkDetailsBuilder.groupStatus(
                group = group,
                activeRun = state.activeRun,
                runOutcomes = state.runOutcomes,
                isCurrentTurn = group.turnIndex == layout.currentTurnIndex,
            )
        }
    }
    val expandedGroupKeys = remember(layout, workDetailsState, state.workDetailsMode, groupStatuses) {
        layout.groups.mapNotNull { group ->
            val status = groupStatuses[group.key] ?: return@mapNotNull null
            val expanded = WorkDetailsStateMachine.isGroupExpanded(
                state = workDetailsState,
                key = group.key,
                status = status,
                mode = state.workDetailsMode,
            )
            if (expanded) group.key else null
        }.toSet()
    }
    val foldPlan = remember(
        layout,
        state.foldedReplies,
        state.workDetailsMode,
        state.collapseTiming,
        state.activeRun,
        state.runOutcomes,
        expandedGroupKeys,
    ) {
        WorkDetailsFold.plan(
            layout = layout,
            foldedReplies = state.foldedReplies,
            mode = state.workDetailsMode,
            timing = state.collapseTiming,
            activeRun = state.activeRun,
            runOutcomes = state.runOutcomes,
            expandedGroupKeys = expandedGroupKeys,
        )
    }
    val entries = remember(layout.entries, foldPlan.hiddenEntryKeys) {
        if (foldPlan.hiddenEntryKeys.isEmpty()) {
            layout.entries
        } else {
            layout.entries.filter { entry ->
                !(entry is TranscriptEntry.Item && entry.item.id in foldPlan.hiddenEntryKeys)
            }
        }
    }
    val entryCount = entries.size
    // Entry keys only change when the transcript structure changes; this
    // distinguishes a reader scroll from LazyColumn re-anchoring after a new
    // entry or Work details group was inserted.
    val entrySignature = remember(entries) { entries.map { entryKey(it) } }
    val currentEntrySignature = rememberUpdatedState(entrySignature)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Heights of the top-level entries, measured as they are composed. When
    // the newest entry is off screen they measure how far the reader has
    // scrolled up from the bottom; entries that arrived while scrolled up and
    // have not been composed yet use a fallback height.
    val entryHeights = remember(state.sessionId) { mutableStateMapOf<String, Int>() }
    val density = LocalDensity.current
    val itemSpacingPx = with(density) { EntrySpacing.roundToPx() }
    val estimatedEntryHeightPx = with(density) { EstimatedEntryHeight.roundToPx() }
    val currentEntries = rememberUpdatedState(entries)
    // "At the bottom" is read during composition, before a content, inset or
    // configuration change is laid out, so a reader already at the bottom
    // follows the latest content while a scrolled-up reader keeps their place.
    // A fully visible newest entry counts as bottom even if the 8dp content
    // padding below it is not scrolled into view.
    val atBottom by remember { derivedStateOf { listState.isAtBottomNow() } }

    // The view is pinned to the bottom while the reader is there, or after
    // tapping the arrow or sending a prompt. Pinning is positional rather than
    // content-marker driven: appended or streamed lines from any source, work
    // details growth, dynamic row heights, IME changes and rotation keep a
    // pinned view on the newest entry, while a reader who scrolled up is never
    // moved. The state survives recreation.
    var pinned by rememberSaveable(state.sessionId) { mutableStateOf(true) }
    var initialScrollDone by rememberSaveable(state.sessionId) { mutableStateOf(false) }
    var handledPromptCount by remember(state.sessionId) { mutableIntStateOf(state.promptSubmitCount) }
    // True while the app itself scrolls the list (initial jump, arrow, prompt
    // or pinning to growth) so those scrolls never count as a reader scroll.
    val autoScrolling = remember(state.sessionId) { mutableStateOf(false) }
    // Anchor reached by the last app scroll. The observer consumes it so a
    // programmatic scroll that finishes between two frames is never mistaken
    // for the reader scrolling away.
    val programmaticAnchor = remember(state.sessionId) { mutableStateOf<ScrollAnchor?>(null) }

    // One observer handles both sides of the pin:
    // - reaching the bottom pins new content; any scroll the app did not make
    //   (finger, fling, accessibility or test scroll) unpins the view. Content
    //   growth and viewport changes are not reader scrolls, so a pinned view
    //   keeps following while a scrolled-up reader is left exactly where they
    //   are;
    // - while pinned, any layout growth below the viewport (new lines from any
    //   source, work details, dynamic rows, IME or rotation) is followed to the
    //   new bottom. The layout observation itself is the trigger, so no
    //   content-marker list can miss a source.
    LaunchedEffect(listState, state.sessionId) {
        var lastAnchor: ScrollAnchor? = null
        var lastEntries: List<String> = emptyList()
        snapshotFlow {
            val info = listState.layoutInfo
            val signature = currentEntrySignature.value
            ScrollObservation(
                anchor = ScrollAnchor(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset),
                entries = signature,
                totalItems = info.totalItemsCount,
                // True once the measured list actually contains the current
                // entries. A frame where the entry list has changed but the
                // layout still shows the previous list is transitional and
                // must not be mistaken for a reader scroll.
                layoutMatchesEntries = info.totalItemsCount == signature.size &&
                    info.visibleItemsInfo.all { item -> item.key == signature.getOrNull(item.index) },
                atBottom = listState.isAtBottomNow(),
                scrolling = listState.isScrollInProgress,
                autoScrolling = autoScrolling.value,
            )
        }.collect { observation ->
            val expected = programmaticAnchor.value
            val matchesProgrammatic = expected != null && observation.anchor == expected
            val movedByProgrammatic = observation.autoScrolling || matchesProgrammatic
            if (matchesProgrammatic) programmaticAnchor.value = null

            if (!observation.layoutMatchesEntries) {
                // The layout still describes the previous entry list (or has
                // not run yet after recreation). Its at-bottom value is stale,
                // so it can neither pin nor settle the view; only an ongoing
                // non-programmatic scroll counts while the layout catches up.
                val nextPinned = ChatScrollPolicy.pinnedAfterChange(
                    pinned = pinned,
                    atBottom = false,
                    readerScrolling = !movedByProgrammatic && observation.scrolling,
                )
                if (nextPinned != pinned) pinned = nextPinned
                return@collect
            }

            val entriesChanged = observation.entries != lastEntries
            val anchorMoved = lastAnchor != null && observation.anchor != lastAnchor
            val activeReaderScroll = !movedByProgrammatic && observation.scrolling
            val settledReaderScrollAway = !movedByProgrammatic &&
                !observation.scrolling &&
                !observation.atBottom &&
                anchorMoved &&
                !entriesChanged
            val nextPinned = ChatScrollPolicy.pinnedAfterChange(
                pinned = pinned,
                atBottom = observation.atBottom,
                readerScrolling = activeReaderScroll,
                settledAwayFromBottom = settledReaderScrollAway,
                // A previous/next user-message jump sets pinned=false before
                // scrolling; its first at-bottom frame must not re-pin while the
                // app-driven scroll is in flight or it would snap back to the
                // newest entry when the jump finishes.
                autoScrolling = observation.autoScrolling,
            )
            if (nextPinned != pinned) pinned = nextPinned
            lastAnchor = observation.anchor
            lastEntries = observation.entries

            if (observation.autoScrolling) return@collect
            if (observation.totalItems <= 0) return@collect
            if (
                !ChatScrollPolicy.shouldPinToBottom(
                    pinned = pinned,
                    atBottom = observation.atBottom,
                    scrolling = observation.scrolling,
                )
            ) {
                return@collect
            }
            listState.scrollProgrammatically(
                targetIndex = observation.totalItems - 1,
                autoScrolling = autoScrolling,
                programmaticAnchor = programmaticAnchor,
            )
        }
    }

    // A newly opened chat starts at the bottom.
    LaunchedEffect(entryCount, state.sessionId) {
        if (initialScrollDone || entryCount <= 0) return@LaunchedEffect
        listState.scrollProgrammatically(
            targetIndex = entryCount - 1,
            autoScrolling = autoScrolling,
            programmaticAnchor = programmaticAnchor,
        )
        initialScrollDone = true
    }

    // Sending or retrying always returns to the latest content, even while
    // scrolled up; the host's new user message then stays pinned there.
    LaunchedEffect(state.promptSubmitCount) {
        if (state.promptSubmitCount == handledPromptCount) return@LaunchedEffect
        handledPromptCount = state.promptSubmitCount
        pinned = true
        if (entryCount > 0) {
            listState.scrollProgrammatically(
                targetIndex = entryCount - 1,
                autoScrolling = autoScrolling,
                programmaticAnchor = programmaticAnchor,
            )
        }
    }

    // The arrow depends only on the reader's position: at least roughly half
    // a visible viewport above the bottom, and never while pinned at or
    // following the bottom. New content does not decide it.
    val showJumpToLatest by remember(state.sessionId, itemSpacingPx, estimatedEntryHeightPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()
            val viewportHeight = info.viewportSize.height
            val distance = ChatScrollPolicy.distanceFromBottomPx(
                totalItems = total,
                lastVisibleIndex = lastVisible?.index,
                lastVisibleEnd = lastVisible?.let { it.offset + it.size },
                viewportEnd = info.viewportEndOffset,
                estimatedEntryHeightPx = estimatedEntryHeightPx,
                itemSpacingPx = itemSpacingPx,
                stopAtDistancePx = viewportHeight,
                hiddenEntryHeightAt = { index ->
                    currentEntries.value.getOrNull(index)?.let { entryHeights[entryKey(it)] }
                },
            )
            ChatScrollPolicy.showJumpToLatest(
                hasItems = currentEntries.value.isNotEmpty() && initialScrollDone,
                pinnedToBottom = pinned,
                atBottom = atBottom,
                distanceFromBottomPx = distance,
                viewportHeightPx = viewportHeight,
            )
        }
    }

    // Floating up/down targets depend on the first visible entry: Up goes to
    // the closest older user message (the prompt that produced a long answer
    // when that answer is on screen), Down to the closest newer one. Both stay
    // disabled until the initial bottom scroll has settled, so no arrow flashes
    // an invalid target while a chat opens.
    val previousUserTarget by remember(state.sessionId, entries) {
        derivedStateOf {
            UserMessageNavigation.previousTargetIndex(
                entries = entries,
                firstVisibleIndex = listState.firstVisibleItemIndex.takeIf { initialScrollDone },
            )
        }
    }
    val nextUserTarget by remember(state.sessionId, entries) {
        derivedStateOf {
            UserMessageNavigation.nextTargetIndex(
                entries = entries,
                firstVisibleIndex = listState.firstVisibleItemIndex.takeIf { initialScrollDone },
            )
        }
    }
    val navigateToUserMessage: (Int) -> Unit = { targetIndex ->
        if (targetIndex in entries.indices) {
            // Navigation leaves the bottom: the target's top becomes the viewed
            // position and later growth must not pull the reader back down.
            pinned = false
            scope.launch {
                listState.scrollToUserMessageTop(
                    targetIndex = targetIndex,
                    autoScrolling = autoScrolling,
                    programmaticAnchor = programmaticAnchor,
                )
            }
        }
    }

    if (state.items.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize()) {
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
            UserMessageNavigator(
                canGoPrevious = previousUserTarget != null,
                canGoNext = nextUserTarget != null,
                onPrevious = { previousUserTarget?.let(navigateToUserMessage) },
                onNext = { nextUserTarget?.let(navigateToUserMessage) },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 8.dp),
            )
        }
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            // Content uses the full width (12dp side padding only); the two
            // floating user-message arrows are background-less and overlay the
            // chat, so no end gutter or extra layout space is reserved for them.
            // The top padding is zero so scrolling a user message to item offset
            // 0 aligns its top exactly with the viewport top; the 8dp bottom
            // padding stays for the pinned-at-bottom layout.
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("chat-transcript"),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(EntrySpacing),
            ) {
                itemsIndexed(
                    items = entries,
                    key = { _, entry -> entryKey(entry) },
                ) { index, entry ->
                    Box(
                        modifier = Modifier.onGloballyPositioned { coordinates ->
                            val key = entryKey(entry)
                            val height = coordinates.size.height
                            if (entryHeights[key] != height) entryHeights[key] = height
                        },
                    ) {
                        when (entry) {
                            is TranscriptEntry.Item -> TranscriptItemRow(
                                item = entry.item,
                                state = state,
                                actions = actions,
                                showWorkDetailsSeparator = ChatMessageChrome.showWorkDetailsSeparator(entries, index),
                                agentUpdateExpanded = entry.item.id in expandedAgentUpdates,
                                onToggleAgentUpdate = { id ->
                                    expandedAgentUpdates = if (id in expandedAgentUpdates) {
                                        expandedAgentUpdates - id
                                    } else {
                                        expandedAgentUpdates + id
                                    }
                                },
                            )

                            is TranscriptEntry.WorkGroup -> {
                                val group = entry.group
                                val isCurrentTurn = group.turnIndex == layout.currentTurnIndex
                                val status = groupStatuses[group.key] ?: WorkDetailsBuilder.groupStatus(
                                    group = group,
                                    activeRun = state.activeRun,
                                    runOutcomes = state.runOutcomes,
                                    isCurrentTurn = isCurrentTurn,
                                )
                                val expanded = WorkDetailsStateMachine.isGroupExpanded(
                                    state = workDetailsState,
                                    key = group.key,
                                    status = status,
                                    mode = state.workDetailsMode,
                                )
                                val headerText = WorkDetailsHeader.headerText(
                                    group = group,
                                    status = status,
                                    runOutcomes = state.runOutcomes,
                                    runTimings = state.runTimings,
                                )
                                WorkDetailsGroupRow(
                                    group = group,
                                    status = status,
                                    headerText = headerText,
                                    expanded = expanded,
                                    mode = state.workDetailsMode,
                                    uiState = workDetailsState,
                                    actions = actions,
                                    onToggleGroup = {
                                        workDetailsState = WorkDetailsStateMachine.toggleGroup(
                                            state = workDetailsState,
                                            key = group.key,
                                            currentlyExpanded = expanded,
                                            mode = state.workDetailsMode,
                                        )
                                    },
                                    onToggleMember = { groupKey, itemId, currentlyExpanded ->
                                        workDetailsState = WorkDetailsStateMachine.toggleMember(
                                            state = workDetailsState,
                                            groupKey = groupKey,
                                            memberId = itemId,
                                            currentlyExpanded = currentlyExpanded,
                                            mode = state.workDetailsMode,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (showJumpToLatest) {
                JumpToLatestButton(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                    onClick = {
                        pinned = true
                        scope.launch {
                            if (entryCount > 0) {
                                listState.scrollProgrammatically(
                                    targetIndex = entryCount - 1,
                                    autoScrolling = autoScrolling,
                                    programmaticAnchor = programmaticAnchor,
                                    animate = true,
                                )
                            }
                        }
                    },
                )
            }
            UserMessageNavigator(
                canGoPrevious = previousUserTarget != null,
                canGoNext = nextUserTarget != null,
                onPrevious = { previousUserTarget?.let(navigateToUserMessage) },
                onNext = { nextUserTarget?.let(navigateToUserMessage) },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 8.dp),
            )
        }
    }
}

/**
 * Floating icon-only Jump to latest arrow. It appears only while the reader is
 * roughly half a visible viewport or more above the bottom, has no visible
 * text, keeps the accessible label "Jump to latest" and a 48dp touch target,
 * and scrolls to the newest content on tap; the view is pinned there from
 * then on.
 */
@Composable
private fun JumpToLatestButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .size(ChatActionSizing.TouchTarget)
            .testTag("jump-to-latest")
            .semantics { contentDescription = "Jump to latest" },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.primary,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/**
 * Two minimal background-less icon-only arrows at the right edge, vertically
 * centred as a pair: Up jumps to the previous user message and Down to the
 * next, each aligning the target bubble's top with the transcript top. Only
 * the glyph is visible over the chat content (black in light mode, white in
 * dark mode); both keep a 48dp touch target and accessible labels, and an
 * arrow with no target stays visible but disabled and dimmed. No surface,
 * background, gutter or extra layout space is reserved for the arrows.
 */
@Composable
private fun UserMessageNavigator(
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.testTag("user-message-nav"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        UserMessageNavButton(
            up = true,
            enabled = canGoPrevious,
            label = "Previous user message",
            tag = "previous-user-message",
            onClick = onPrevious,
        )
        UserMessageNavButton(
            up = false,
            enabled = canGoNext,
            label = "Next user message",
            tag = "next-user-message",
            onClick = onNext,
        )
    }
}

@Composable
private fun UserMessageNavButton(
    up: Boolean,
    enabled: Boolean,
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    // The arrow is a bare clickable 48dp box with only the wide custom chevron
    // painted: no Surface, background, border, ripple or elevation, so chat
    // content shows through around it. Enabled glyphs are pure black (light) /
    // pure white (dark); a disabled arrow dims to the explicit disabledText
    // token.
    val colors = agentLanUserNavColors()
    val iconColor = if (enabled) colors.enabled else colors.disabled
    Box(
        modifier = Modifier
            .size(ChatActionSizing.TouchTarget)
            .testTag(tag)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Wide, shallow chevron: full visible width 36dp (3x the former ~12dp
        // Material keyboard-arrow glyph), height 7.5dp (kept from the former
        // ~7.4dp glyph) and a 2dp round stroke (kept thickness). The path is
        // inset by half the stroke so round caps/joins end exactly at the
        // 36x7.5dp canvas bounds and never clip inside the 48dp button.
        //
        // Label/disabled semantics live on the glyph child so the clickable
        // Box's merged accessibility node carries the button label and state
        // in one node (a separate semantics modifier on the Box split into a
        // clickable node with no description plus a non-clickable label node).
        Canvas(
            modifier = Modifier
                .size(width = UserMessageNavGlyphWidth, height = UserMessageNavGlyphHeight)
                .semantics {
                    contentDescription = label
                    if (!enabled) disabled()
                }
                .testTag("$tag-glyph"),
        ) {
            val stroke = UserMessageNavGlyphStroke.toPx()
            val halfStroke = stroke / 2f
            val left = halfStroke
            val right = size.width - halfStroke
            val top = halfStroke
            val bottom = size.height - halfStroke
            val centerX = size.width / 2f
            val path = Path().apply {
                if (up) {
                    moveTo(left, bottom)
                    lineTo(centerX, top)
                    lineTo(right, bottom)
                } else {
                    moveTo(left, top)
                    lineTo(centerX, bottom)
                    lineTo(right, top)
                }
            }
            drawPath(
                path = path,
                color = iconColor,
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

/** Visible width of a floating user-message arrow; 3x the former ~12dp glyph. */
private val UserMessageNavGlyphWidth = 36.dp

/** Visible height of a floating user-message arrow, kept close to the former ~7.4dp glyph. */
private val UserMessageNavGlyphHeight = 7.5.dp

/** Arrow stroke thickness, kept at the former 2dp Material chevron band. */
private val UserMessageNavGlyphStroke = 2.dp

/** Height of a top-level transcript entry, cached while it is composed. */
private val EstimatedEntryHeight = 56.dp

/** Vertical gap between top-level transcript entries; matches the LazyColumn arrangement. */
private val EntrySpacing = 6.dp

/** First visible entry and its pixel offset: the anchor LazyColumn keeps while content changes. */
private data class ScrollAnchor(val index: Int, val offset: Int)

private data class ScrollObservation(
    val anchor: ScrollAnchor,
    val entries: List<String>,
    val totalItems: Int,
    val layoutMatchesEntries: Boolean,
    val atBottom: Boolean,
    val scrolling: Boolean,
    val autoScrolling: Boolean,
)

/**
 * Scrolls the list from the app itself (initial open, arrow, prompt or pinning
 * to growth). [autoScrolling] marks the scroll so the observer never treats it
 * as a reader scroll; [programmaticAnchor] records where it landed so a scroll
 * that finishes between frames is recognised too.
 *
 * The newest transcript entry is often taller than the chat viewport (a long
 * reply). Scrolling to its index with offset 0 would place its TOP at the
 * viewport start and show the beginning of the reply instead of the newest
 * lines. A large positive offset targets the end of that entry, and the list
 * clamps at the true bottom; for short entries this is the same bottom as
 * before. This also keeps the bottom history above the composer when the
 * keyboard shrinks the viewport.
 */
private suspend fun LazyListState.scrollProgrammatically(
    targetIndex: Int,
    autoScrolling: MutableState<Boolean>,
    programmaticAnchor: MutableState<ScrollAnchor?>,
    animate: Boolean = false,
) {
    autoScrolling.value = true
    try {
        if (animate) {
            animateScrollToItem(targetIndex, BottomScrollOffsetPx)
        } else {
            scrollToItem(targetIndex, BottomScrollOffsetPx)
        }
    } finally {
        programmaticAnchor.value = ScrollAnchor(firstVisibleItemIndex, firstVisibleItemScrollOffset)
        autoScrolling.value = false
    }
}

/**
 * Scrolls a user-message target so its top aligns with the transcript viewport
 * top (the transcript's top content padding is zero, so item offset 0 is
 * exact). [autoScrolling] and [programmaticAnchor] mark this as an app scroll
 * like [scrollProgrammatically], so the bottom-pin observer never mistakes the
 * jump for the reader scrolling away.
 */
private suspend fun LazyListState.scrollToUserMessageTop(
    targetIndex: Int,
    autoScrolling: MutableState<Boolean>,
    programmaticAnchor: MutableState<ScrollAnchor?>,
) {
    autoScrolling.value = true
    try {
        animateScrollToItem(targetIndex, 0)
    } finally {
        programmaticAnchor.value = ScrollAnchor(firstVisibleItemIndex, firstVisibleItemScrollOffset)
        autoScrolling.value = false
    }
}

/** Far past any single entry, so an item-index scroll reaches that entry's end and clamps at the bottom. */
private const val BottomScrollOffsetPx = 1_000_000_000

private fun entryKey(entry: TranscriptEntry): String = when (entry) {
    is TranscriptEntry.Item -> entry.item.id
    is TranscriptEntry.WorkGroup -> "work-details-${entry.group.key}"
}

private fun LazyListState.isAtBottomNow(): Boolean {
    val info = layoutInfo
    val lastVisible = info.visibleItemsInfo.lastOrNull()
    return ChatScrollPolicy.isAtBottom(
        canScrollForward = canScrollForward,
        totalItems = info.totalItemsCount,
        lastVisibleIndex = lastVisible?.index,
        lastVisibleEnd = lastVisible?.let { it.offset + it.size },
        viewportEnd = info.viewportEndOffset,
    )
}

@Composable
private fun TranscriptItemRow(
    item: TranscriptItem,
    state: ChatUiState,
    actions: ChatActions,
    showWorkDetailsSeparator: Boolean = false,
    agentUpdateExpanded: Boolean = false,
    onToggleAgentUpdate: (String) -> Unit = {},
) {
    val update = item.agentUpdate
    when {
        AgentUpdateDisplay.isAgentUpdate(item, state.capabilities) && update != null ->
            AgentUpdateRow(
                item = item,
                update = update,
                expanded = agentUpdateExpanded,
                onToggle = { onToggleAgentUpdate(item.id) },
                actions = actions,
            )

        // Plain notices/errors, and agent-update notices on hosts that do not
        // advertise agentUpdates, keep the existing notice rendering.
        item.kind == "notice" || item.kind == "error" -> SystemRow(item = item, state = state, actions = actions)
        item.role == "user" -> UserRow(item = item, state = state, actions = actions)
        else -> {
            // A plan-mode tool that presents the whole plan renders the plan
            // Markdown at its transcript position instead of a raw tool row.
            val plan = PlanMarkdown.planOf(item)
            if (plan != null) {
                PlanRow(item = item, plan = plan, actions = actions)
            } else {
                AssistantRow(
                    item = item,
                    state = state,
                    actions = actions,
                    showWorkDetailsSeparator = showWorkDetailsSeparator,
                )
            }
        }
    }
}

/**
 * A complete plan presented by a plan-mode tool (`exit_plan_mode`, protocol
 * 8.4/8.10): the plan Markdown rendered with the same MarkdownView as an
 * assistant answer. Raw JSON arguments, the tool output string and the tool
 * name are never shown.
 */
@Composable
private fun PlanRow(item: TranscriptItem, plan: PlanDocument, actions: ChatActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("plan-${item.id}"),
    ) {
        MarkdownView(
            text = plan.markdown,
            onCopyCode = actions.onCopyCode,
            onLinkClick = actions.onLinkClick,
            modifier = Modifier.testTag("plan-markdown-${item.id}"),
        )
    }
}

private val UserBubbleHorizontalPadding = 14.dp
private val UserBubbleVerticalPadding = 10.dp
private val UserBubbleTickGap = 6.dp

@Composable
private fun UserRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    val chatRoles = agentLanChatTextRoles()
    // Both Sent and Read indicators are always drawn for every user message.
    // The host capability still gates whether delivery events/snapshot state
    // are honored: a host without deliveryTicks (or an item before any event)
    // shows both indicators off/gray instead of hiding them.
    val ticks = userDeliveryTicks(
        hostSupportsDeliveryTicks = state.capabilities.deliveryTicks,
        delivery = effectiveDelivery(item, state.deliveries),
    )
    val density = LocalDensity.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
        horizontalAlignment = Alignment.End,
    ) {
        // Available width is the transcript content width (screen width minus
        // the LazyColumn side margins). Long bubbles may grow to 17/20 (85%)
        // of it; short messages wrap their own content instead.
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            val maxBubbleWidth = with(density) {
                UserBubbleLayout.maxBubbleWidthPx(maxWidth.toPx()).toDp()
            }
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = chatRoles.userBubble,
                modifier = Modifier
                    .widthIn(max = maxBubbleWidth)
                    .testTag("bubble-${item.id}"),
            ) {
                BoxWithConstraints {
                    val maxTextWidthPx = with(density) {
                        (maxWidth - UserBubbleHorizontalPadding * 2f)
                            .coerceAtLeast(0.dp)
                            .roundToPx()
                    }
                    val textStyle = MaterialTheme.typography.bodyMedium
                    val textMeasurer = rememberTextMeasurer()
                    val textLayout = remember(textMeasurer, item.text, textStyle, maxTextWidthPx) {
                        textMeasurer.measure(
                            text = item.text,
                            style = textStyle,
                            constraints = Constraints(maxWidth = maxTextWidthPx),
                        )
                    }
                    val ticksWidthDp = if (ticks.failed) FailedTickWidth else DeliveryTicksPairWidth
                    val ticksWidthPx = with(density) { ticksWidthDp.toPx() }
                    val tickGapPx = with(density) { UserBubbleTickGap.toPx() }
                    val lastLineRight = if (textLayout.lineCount > 0) {
                        textLayout.getLineRight(textLayout.lineCount - 1)
                    } else {
                        0f
                    }
                    val content = UserBubbleLayout.content(
                        textWidthPx = textLayout.size.width.toFloat(),
                        lineCount = textLayout.lineCount,
                        lastLineRightPx = lastLineRight,
                        maxTextWidthPx = maxTextWidthPx.toFloat(),
                        ticksWidthPx = ticksWidthPx,
                        tickGapPx = tickGapPx,
                    )
                    val contentWidth = with(density) { content.widthPx.toDp() }
                    Box(
                        modifier = Modifier.padding(
                            horizontal = UserBubbleHorizontalPadding,
                            vertical = UserBubbleVerticalPadding,
                        ),
                    ) {
                        if (content.ticksInline) {
                            // Ticks sit at the end of the last text line in space
                            // the text already leaves; no side column is reserved,
                            // so earlier lines use the full bubble width.
                            Box(
                                modifier = Modifier
                                    .width(contentWidth)
                                    .testTag("bubble-content-${item.id}"),
                            ) {
                                UserBubbleText(
                                    item = item,
                                    style = textStyle,
                                    color = chatRoles.userBubbleText,
                                )
                                DeliveryTicksView(
                                    ticks = ticks,
                                    itemId = item.id,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(bottom = 2.dp),
                                )
                            }
                        } else {
                            // The last line has no room for the ticks within the
                            // resolved width: keep the full-width text and move
                            // the ticks to a bottom-right row instead of narrowing
                            // every line.
                            Column(
                                modifier = Modifier
                                    .width(contentWidth)
                                    .testTag("bubble-content-${item.id}"),
                            ) {
                                UserBubbleText(
                                    item = item,
                                    style = textStyle,
                                    color = chatRoles.userBubbleText,
                                )
                                DeliveryTicksView(
                                    ticks = ticks,
                                    itemId = item.id,
                                    modifier = Modifier
                                        .align(Alignment.End)
                                        .padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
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
        UserActionRow(item = item, state = state, actions = actions)
    }
}

/** User message text with selection preserved and a stable tag for layout checks. */
@Composable
private fun UserBubbleText(item: TranscriptItem, style: TextStyle, color: Color) {
    SelectionContainer {
        Text(
            text = item.text,
            style = style,
            color = color,
            modifier = Modifier.testTag("bubble-text-${item.id}"),
        )
    }
}

/**
 * Always-visible delivery indicators drawn inside the user bubble: two check
 * marks for Sent then Read, placed close together with a slight 3dp horizontal
 * overlap (19dp pair width for two 11dp glyphs), WhatsApp-style. Each check is
 * Subtle gray while off and Accent blue while on; a failed send replaces both
 * with the red Error exclamation. The glyphs are drawn instead of set as text
 * so their fixed 11dp height sits at the bottom-right without competing with
 * the prompt for a line of its own. Each check exposes its own content
 * description and On/Off state for accessibility and tests; the outer pair
 * keeps the stable ticks-<id> tag and each glyph its own tag.
 */
@Composable
private fun DeliveryTicksView(
    ticks: DeliveryTicks,
    itemId: String,
    modifier: Modifier = Modifier,
) {
    val colors = agentLanDeliveryTickColors()
    Box(
        modifier = modifier
            .size(
                width = if (ticks.failed) FailedTickWidth else DeliveryTicksPairWidth,
                height = DeliveryTickHeight,
            )
            .testTag("ticks-$itemId"),
    ) {
        if (ticks.failed) {
            Canvas(
                modifier = Modifier
                    .size(width = FailedTickWidth, height = DeliveryTickHeight)
                    .semantics { contentDescription = "Delivery failed" }
                    .testTag("failed-tick-$itemId"),
            ) {
                drawTickExclamation(color = colors.failed, stroke = size.height * 0.17f)
            }
        } else {
            // Sent starts at the left edge; Read starts 3dp before Sent ends,
            // so the two checks overlap slightly like WhatsApp's tick pair.
            DeliveryTickGlyph(
                on = ticks.sent,
                color = if (ticks.sent) colors.on else colors.off,
                label = "Sent",
                tag = "sent-tick-$itemId",
                modifier = Modifier.align(Alignment.CenterStart),
            )
            DeliveryTickGlyph(
                on = ticks.read,
                color = if (ticks.read) colors.on else colors.off,
                label = "Read",
                tag = "read-tick-$itemId",
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = DeliveryTickWidth - DeliveryTickOverlap),
            )
        }
    }
}

/** Width of one drawn Sent/Read check glyph; both stay full-size while overlapping. */
private val DeliveryTickWidth = 11.dp

/** Height of the delivery tick pair/exclamation; unchanged from the earlier glyphs. */
private val DeliveryTickHeight = 11.dp

/** Horizontal overlap between the Sent and Read checks (slight WhatsApp-like overlap). */
private val DeliveryTickOverlap = 3.dp

/** Width of the two overlapping checks: 11 + 11 - 3 = 19dp (previously 23dp with a gap). */
private val DeliveryTicksPairWidth = 19.dp

/** Width of the failed-delivery exclamation, unchanged from the earlier failed tick. */
private val FailedTickWidth = 12.dp

/** One always-visible Sent or Read check mark with its On/Off accessibility state. */
@Composable
private fun DeliveryTickGlyph(
    on: Boolean,
    color: Color,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .size(width = DeliveryTickWidth, height = DeliveryTickHeight)
            .semantics {
                contentDescription = label
                stateDescription = if (on) "On" else "Off"
            }
            .testTag(tag),
    ) {
        // Round caps reach half a stroke past the path, so the check is drawn
        // inside an inset box to keep both tips whole.
        val stroke = size.height * 0.17f
        val inset = stroke * 0.5f
        drawTickCheck(
            color = color,
            stroke = stroke,
            left = inset,
            top = inset,
            width = size.width - stroke,
            height = size.height - stroke,
        )
    }
}

/** One check mark inside the tick box. */
private fun DrawScope.drawTickCheck(
    color: Color,
    stroke: Float,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
) {
    val path = Path().apply {
        moveTo(left, top + height * 0.58f)
        lineTo(left + width * 0.34f, top + height * 0.94f)
        lineTo(left + width, top + height * 0.06f)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/** A compact exclamation mark for a failed delivery. */
private fun DrawScope.drawTickExclamation(color: Color, stroke: Float) {
    val centerX = size.width * 0.5f
    val top = stroke
    val bottom = size.height - stroke
    drawLine(
        color = color,
        start = Offset(centerX, top + (bottom - top) * 0.05f),
        end = Offset(centerX, top + (bottom - top) * 0.60f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
    drawCircle(
        color = color,
        radius = stroke * 0.62f,
        center = Offset(centerX, bottom - stroke * 0.55f),
    )
}

@Composable
private fun AssistantRow(
    item: TranscriptItem,
    state: ChatUiState,
    actions: ChatActions,
    showWorkDetailsSeparator: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        if (showWorkDetailsSeparator) {
            // Thin neutral-gray line between the unboxed Work details group and
            // the assistant answer that follows it; the 8dp spacer below keeps
            // the line clear of the Markdown without changing the 6dp entry
            // spacing above it.
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("work-details-separator"),
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
        if (item.text.isNotBlank()) {
            MarkdownView(
                text = item.text,
                onCopyCode = actions.onCopyCode,
                showCodeCopy = item.status != "streaming",
                onLinkClick = actions.onLinkClick,
            )
        } else if (item.status == "streaming") {
            Text("…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (item.status == "streaming") {
            // Streaming rows have no action symbols yet, but a real timestamp
            // still appears to the right of the "Streaming…" status, matching
            // the assistant row's actions-left / time-right layout.
            val time = ChatMessageTime.format(item.createdAt)
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Streaming…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (time != null) {
                    MessageTimeText(
                        time = time,
                        itemId = item.id,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        } else {
            AssistantActionRow(item = item, state = state, actions = actions)
        }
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
        if (item.text.isNotBlank()) {
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CopyIconButton(
                    description = if (isError) "Copy error" else "Copy notice",
                    tag = "copy-${item.id}",
                    onClick = { actions.onCopyMessage(item) },
                )
            }
        }
    }
}

@Composable
private fun UserActionRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    val hasText = item.text.isNotBlank()
    val showCopy = hasText
    val showEdit = hasText && state.capabilities.editMessage
    // A real createdAt drives the DSH-web-like clock; a missing timestamp omits
    // the text instead of inventing one. Time appears even when there are no
    // Copy/Edit actions, so every user message row carries its time.
    val time = ChatMessageTime.format(item.createdAt)
    val hasActions = showCopy || showEdit
    if (!hasActions && time == null) return
    val writeEnabled = state.canWrite && state.activeRun == null && !state.composer.sending
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Right-aligned row: the time sits on the left of Copy/Edit, toward the
        // centre, like DSH web's user message clock ("start").
        if (time != null) {
            MessageTimeText(
                time = time,
                itemId = item.id,
                modifier = Modifier.padding(end = if (hasActions) 8.dp else 0.dp),
            )
        }
        if (showCopy) {
            CopyIconButton(
                description = "Copy message",
                tag = "copy-${item.id}",
                onClick = { actions.onCopyMessage(item) },
            )
        }
        if (showEdit) {
            MessageActionButton(
                imageVector = Icons.Filled.Edit,
                description = "Edit message",
                tag = "edit-${item.id}",
                enabled = writeEnabled,
                onClick = { actions.onEdit(item) },
            )
        }
    }
}

@Composable
private fun AssistantActionRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    // Settled assistant messages only; streaming rows have no symbols.
    if (item.status == "streaming") return
    val showCopy = item.text.isNotBlank()
    val showRetry = state.capabilities.retryMessage
    // A real createdAt drives the DSH-web-like clock; a missing timestamp omits
    // the text instead of inventing one. Time appears even when there are no
    // Copy/Retry actions, so every settled assistant message carries its time.
    val time = ChatMessageTime.format(item.createdAt)
    val hasActions = showCopy || showRetry
    if (!hasActions && time == null) return
    val writeEnabled = state.canWrite && state.activeRun == null && !state.composer.sending
    Row(
        modifier = Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showCopy) {
            CopyIconButton(
                description = "Copy response",
                tag = "copy-${item.id}",
                onClick = { actions.onCopyMessage(item) },
            )
        }
        if (showRetry) {
            MessageActionButton(
                imageVector = Icons.Filled.Refresh,
                description = "Retry response",
                tag = "retry-${item.id}",
                enabled = writeEnabled,
                onClick = { actions.onRetry(item) },
            )
        }
        // Left-aligned row: the time sits on the right of Copy/Retry, toward
        // the centre, like DSH web's assistant turn-tail clock ("end").
        if (time != null) {
            MessageTimeText(
                time = time,
                itemId = item.id,
                modifier = Modifier.padding(start = if (hasActions) 8.dp else 0.dp),
            )
        }
    }
}

/** Visible Subtle timestamp in a message action row; the text is read as-is. */
@Composable
private fun MessageTimeText(
    time: String,
    itemId: String,
    modifier: Modifier = Modifier,
) {
    // The row gap lives on the wrapper so the tagged text bounds are the visible
    // clock itself (not padding), keeping layout tests and accessibility aligned.
    Box(modifier = modifier) {
        Text(
            text = time,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.testTag("time-$itemId"),
        )
    }
}

@Composable
private fun MessageActionButton(
    imageVector: ImageVector,
    description: String,
    tag: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val extra = LocalAgentLanExtraColors.current
    val contentGlyph = ChatActionSizing.scaled(ChatActionSizing.ContentGlyph, LocalAgentLanTextScale.current)
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            disabledContentColor = extra.disabledText,
        ),
        modifier = Modifier.testTag(tag),
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = description,
            modifier = Modifier
                .size(contentGlyph)
                .testTag("$tag-glyph"),
        )
    }
}

private const val ExpandedComposerHeightFraction = 0.75f

/**
 * Upper height for the expanded composer input. Expansion uses at most 75% of
 * the vertical space still available for the input Surface so Send/Add and the
 * transcript stay usable, but it never drops below the compact five-row height:
 * in a short window (for example with the IME open in a bounded or landscape
 * window) the 75% cap alone would make Expand *shrink* the input. If available
 * space is genuinely shorter than the compact height, the floor still keeps
 * the expanded input at least as tall as the compact input instead of shrinking.
 */
internal fun expandedComposerInputCap(availableHeight: Dp, compactHeight: Dp): Dp =
    maxOf(availableHeight * ExpandedComposerHeightFraction, compactHeight)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatComposer(state: ChatUiState, actions: ChatActions) {
    val extra = LocalAgentLanExtraColors.current
    val composerGlyph = ChatActionSizing.scaled(ChatActionSizing.ComposerGlyph, LocalAgentLanTextScale.current)
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val inputTextStyle = MaterialTheme.typography.bodyMedium
    val compactRowLimit = 5
    var inputWidthPx by remember { mutableIntStateOf(0) }
    // The measured compact (five-row-capped) TextField height, used as the floor
    // for the expanded cap so tapping Expand can never make the input shorter.
    var compactInputHeightPx by remember { mutableIntStateOf(0) }
    // The composer keeps a local TextFieldValue so the caret position drives
    // the `/` autocomplete trigger and candidate insertion. The controller
    // still stores only the draft text; external text changes (send, edit,
    // draft load) reset the caret to the end of the new text.
    var inputValue by remember(state.sessionId) {
        mutableStateOf(
            TextFieldValue(
                text = state.composer.text,
                selection = TextRange(state.composer.text.length),
            ),
        )
    }
    LaunchedEffect(state.composer.text) {
        if (inputValue.text != state.composer.text) {
            inputValue = TextFieldValue(
                text = state.composer.text,
                selection = TextRange(state.composer.text.length),
            )
        }
    }
    // Material3 TextField reserves 16dp of horizontal content padding on each
    // side when it has no label or leading/trailing icons.
    val inputHorizontalContentPaddingPx = with(density) { 32.dp.roundToPx() }
    var expanded by rememberSaveable(state.sessionId) { mutableStateOf(false) }
    var dismissedQuery by remember(state.sessionId) { mutableStateOf<String?>(null) }
    var autocompletePanel by remember(state.sessionId) {
        mutableStateOf<AutocompletePanel>(AutocompletePanel.Hidden)
    }
    var selectedCandidate by remember(state.sessionId) { mutableIntStateOf(0) }
    val activeAutocomplete = ComposerAutocomplete.activeQuery(inputValue.text, inputValue.selection)
    val activeQuery = activeAutocomplete?.query
    LaunchedEffect(activeQuery) {
        if (dismissedQuery != null && dismissedQuery != activeQuery) dismissedQuery = null
    }
    val autocompleteVisible = state.capabilities.autocomplete &&
        state.canWrite &&
        activeQuery != null &&
        dismissedQuery != activeQuery
    val currentOnAutocompleteRequest by rememberUpdatedState(actions.onAutocompleteRequest)
    val latestAutocompleteQuery by rememberUpdatedState(activeQuery)
    val requestQuery = if (autocompleteVisible) activeQuery else null
    LaunchedEffect(requestQuery) {
        val query = requestQuery
        if (query == null) {
            autocompletePanel = AutocompletePanel.Hidden
            return@LaunchedEffect
        }
        autocompletePanel = AutocompletePanel.Loading
        val result = try {
            currentOnAutocompleteRequest(query)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AutocompleteFetchResult(error = "Autocomplete unavailable")
        }
        if (latestAutocompleteQuery == query) {
            autocompletePanel = if (result.error != null) {
                AutocompletePanel.Unavailable
            } else {
                AutocompletePanel.Results(result.candidates)
            }
            selectedCandidate = 0
        }
    }
    val autocompleteCandidates = (autocompletePanel as? AutocompletePanel.Results)?.candidates.orEmpty()

    fun applyAutocompleteCandidate(candidate: AutocompleteCandidate) {
        val edit = ComposerAutocomplete.insert(inputValue.text, inputValue.selection, candidate.insertText) ?: return
        val newValue = TextFieldValue(text = edit.text, selection = edit.selection)
        inputValue = newValue
        actions.onComposerTextChange(edit.text)
        // Keep the menu closed until the query changes even if a host candidate
        // omitted its trailing space; a contract-following insertText ends the
        // first token and closes the menu by itself.
        dismissedQuery = ComposerAutocomplete.activeQuery(newValue.text, newValue.selection)?.query
        selectedCandidate = 0
    }

    // Count visual rows in the same text style and text width the input uses.
    // A long wrapped paragraph counts as more than five rows just like six
    // explicit newline-separated lines, so either one can expand the input.
    val inputRows = remember(inputValue.text, inputTextStyle, inputWidthPx, density, textMeasurer) {
        val textWidthPx = inputWidthPx - inputHorizontalContentPaddingPx
        if (inputValue.text.isEmpty() || textWidthPx <= 0) {
            1
        } else {
            textMeasurer.measure(
                text = inputValue.text,
                style = inputTextStyle,
                constraints = Constraints(maxWidth = textWidthPx),
            ).lineCount
        }
    }
    val inputRowsKnown = inputWidthPx > 0
    val showExpander = inputRows > compactRowLimit
    LaunchedEffect(showExpander, inputRowsKnown) {
        // A draft that drops back to five rows or fewer returns to the compact
        // cap automatically instead of staying stuck in expanded mode. Wait
        // for the first width measurement first, so a restored expanded draft
        // is not collapsed before its rows can be counted.
        if (inputRowsKnown && !showExpander) expanded = false
    }
    LaunchedEffect(expanded, compactInputHeightPx) {
        // A restored expanded draft has no measured compact floor yet; collapse
        // it once so the compact height is measured before expanding again.
        if (expanded && compactInputHeightPx <= 0) expanded = false
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (state.showModelPicker || state.showThinkingPicker) {
            // Chips keep their full labels at Normal/Large and wrap onto a
            // second line instead of clipping past the composer edge.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (state.showModelPicker) {
                    PickerChip(
                        label = "Model: ${state.currentModelLabel}",
                        enabled = state.canWrite && !state.composer.sending && !state.running,
                        tag = "model-chip",
                        onClick = actions.onModelClick,
                    )
                }
                if (state.showThinkingPicker) {
                    PickerChip(
                        label = "Thinking: ${state.currentThinkingLabel}",
                        enabled = state.canWrite && !state.composer.sending && !state.running,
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
        if (showExpander) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("composer-expand-toggle"),
                ) {
                    Text(if (expanded) "Collapse" else "Expand")
                }
            }
        }
        if (autocompleteVisible) {
            AutocompleteMenu(
                panel = autocompletePanel,
                emptyMessage = if (activeQuery.isNullOrEmpty()) {
                    "No skills or commands available"
                } else {
                    "No matching skills or commands"
                },
                selectedIndex = selectedCandidate,
                onSelect = { candidate -> applyAutocompleteCandidate(candidate) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val expandedMaxInputHeight = if (maxHeight.value.isFinite() && compactInputHeightPx > 0) {
                expandedComposerInputCap(
                    availableHeight = maxHeight,
                    compactHeight = with(density) { compactInputHeightPx.toDp() },
                )
            } else {
                null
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
                    // Center the 48dp action targets on the message input box. Equal
                    // vertical padding keeps the row center on the rounded composer's
                    // center, and the symmetric Add/Send/Stop glyphs center optically
                    // inside their targets (no extra bottom offset on Send/Stop).
                    verticalAlignment = Alignment.CenterVertically,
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
                                Icon(
                                    Icons.Filled.Add,
                                    contentDescription = "Add attachment",
                                    modifier = Modifier
                                        .size(composerGlyph)
                                        .testTag("attach-button-glyph"),
                                )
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
                        value = inputValue,
                        onValueChange = { value ->
                            inputValue = value
                            actions.onComposerTextChange(value.text)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .onSizeChanged { size ->
                                inputWidthPx = size.width
                                // Only the compact layout defines the floor; while
                                // expanded the field is taller than that baseline.
                                if (!expanded) compactInputHeightPx = size.height
                            }
                            .onPreviewKeyEvent { event ->
                                if (!autocompleteVisible || event.type != KeyEventType.KeyDown) {
                                    return@onPreviewKeyEvent false
                                }
                                when (event.key) {
                                    Key.DirectionDown -> {
                                        if (autocompleteCandidates.isEmpty()) {
                                            false
                                        } else {
                                            selectedCandidate =
                                                (selectedCandidate + 1) % autocompleteCandidates.size
                                            true
                                        }
                                    }

                                    Key.DirectionUp -> {
                                        if (autocompleteCandidates.isEmpty()) {
                                            false
                                        } else {
                                            selectedCandidate =
                                                (selectedCandidate - 1 + autocompleteCandidates.size) %
                                                    autocompleteCandidates.size
                                            true
                                        }
                                    }

                                    Key.Enter, Key.NumPadEnter, Key.Tab -> {
                                        val candidate = autocompleteCandidates.getOrNull(selectedCandidate)
                                            ?: return@onPreviewKeyEvent false
                                        applyAutocompleteCandidate(candidate)
                                        true
                                    }

                                    Key.Escape -> {
                                        dismissedQuery = activeQuery
                                        true
                                    }

                                    else -> false
                                }
                            }
                            .then(
                                if (expanded && expandedMaxInputHeight != null) {
                                    Modifier.heightIn(max = expandedMaxInputHeight)
                                } else {
                                    Modifier
                                },
                            )
                            .testTag("composer-input"),
                        enabled = !state.sessionDeleted,
                        maxLines = if (expanded) Int.MAX_VALUE else compactRowLimit,
                        textStyle = inputTextStyle,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            disabledTextColor = extra.disabledText,
                            disabledLabelColor = extra.disabledText,
                            disabledLeadingIconColor = extra.disabledText,
                            disabledTrailingIconColor = extra.disabledText,
                            disabledSupportingTextColor = extra.disabledText,
                        ),
                    )
                    ComposerPrimaryButton(
                        state = state,
                        actions = actions,
                        composerGlyph = composerGlyph,
                    )
                }
            }
        }
    }
}
/**
 * Primary composer action (v1.6.1): Send or Stop resolved by the pure
 * [composerButton] matrix, with a long-press [DropdownMenu] of the host's
 * follow-up modes (Queue/Steer) and Stop, plus matching accessibility custom
 * actions. The 48dp touch target and glyph sizes are unchanged; disabled state
 * and busy spinners follow the resolved action.
 */
@Composable
private fun ComposerPrimaryButton(
    state: ChatUiState,
    actions: ChatActions,
    composerGlyph: Dp,
) {
    val extra = LocalAgentLanExtraColors.current
    val action = composerButton(state)
    val menuItems = composerMenu(state)
    val menuAvailable = menuItems.isNotEmpty()
    var menuOpen by remember(state.sessionId) { mutableStateOf(false) }
    LaunchedEffect(menuAvailable) {
        if (!menuAvailable) menuOpen = false
    }
    val primaryEnabled = action.enabled
    val isStop = action.kind == ComposerButtonKind.STOP
    val description = when {
        isStop -> "Stop response"
        action.followUpMode == FollowUpMode.QUEUE -> "Send, queue for after the current reply"
        action.followUpMode == FollowUpMode.STEER -> "Send, steer the running reply"
        else -> "Send"
    }
    val primaryAction: () -> Unit = { if (isStop) actions.onStop() else actions.onSend() }
    val currentPrimary = rememberUpdatedState(primaryAction)
    val currentActions = rememberUpdatedState(actions)
    val currentMenuItems = rememberUpdatedState(menuItems)
    fun performMenu(menuAction: ComposerMenuAction): Boolean {
        val item = currentMenuItems.value.firstOrNull { it.action == menuAction } ?: return false
        if (!item.enabled) return false
        when (menuAction) {
            ComposerMenuAction.QUEUE -> currentActions.value.onFollowUp(FollowUpMode.QUEUE)
            ComposerMenuAction.STEER -> currentActions.value.onFollowUp(FollowUpMode.STEER)
            ComposerMenuAction.STOP -> currentActions.value.onStop()
        }
        return true
    }
    Box {
        Box(
            modifier = Modifier
                .size(48.dp)
                .testTag(if (isStop) "stop-button" else "send-button")
                .pointerInput(primaryEnabled, menuAvailable, isStop) {
                    detectTapGestures(
                        onTap = { if (primaryEnabled) currentPrimary.value() },
                        onLongPress = { if (menuAvailable) menuOpen = true },
                    )
                }
                .semantics {
                    role = Role.Button
                    contentDescription = description
                    if (primaryEnabled) {
                        onClick(label = description) {
                            currentPrimary.value()
                            true
                        }
                    } else {
                        disabled()
                    }
                    if (menuAvailable) {
                        onLongClick(label = "Send options") {
                            menuOpen = true
                            true
                        }
                        customActions = menuItems.map { item ->
                            val label = when (item.action) {
                                ComposerMenuAction.QUEUE -> "Queue"
                                ComposerMenuAction.STEER -> "Steer"
                                ComposerMenuAction.STOP -> "Stop"
                            }
                            CustomAccessibilityAction(label) { performMenu(item.action) }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (isStop) {
                if (action.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_stop),
                        contentDescription = null,
                        tint = if (primaryEnabled) MaterialTheme.colorScheme.primary else extra.disabledText,
                        modifier = Modifier
                            .size(composerGlyph)
                            .testTag("stop-button-glyph"),
                    )
                }
            } else {
                if (action.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        Icons.Filled.Send,
                        contentDescription = null,
                        tint = if (primaryEnabled) MaterialTheme.colorScheme.onSurface else extra.disabledText,
                        modifier = Modifier
                            .size(composerGlyph)
                            .testTag("send-button-glyph"),
                    )
                }
            }
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            modifier = Modifier.testTag("composer-action-menu"),
        ) {
            val itemColors = MenuDefaults.itemColors(
                disabledTextColor = extra.disabledText,
                disabledLeadingIconColor = extra.disabledText,
                disabledTrailingIconColor = extra.disabledText,
            )
            menuItems.forEach { item ->
                val tag = when (item.action) {
                    ComposerMenuAction.QUEUE -> "composer-menu-queue"
                    ComposerMenuAction.STEER -> "composer-menu-steer"
                    ComposerMenuAction.STOP -> "composer-menu-stop"
                }
                DropdownMenuItem(
                    text = { Text(item.label) },
                    onClick = {
                        menuOpen = false
                        performMenu(item.action)
                    },
                    enabled = item.enabled,
                    colors = itemColors,
                    modifier = Modifier
                        .testTag(tag)
                        .semantics { contentDescription = item.description },
                )
            }
        }
    }
}

/** Composer `/` autocomplete panel state; [Results] can legitimately be empty (no match). */
private sealed interface AutocompletePanel {
    data object Hidden : AutocompletePanel
    data object Loading : AutocompletePanel
    data object Unavailable : AutocompletePanel
    data class Results(val candidates: List<AutocompleteCandidate>) : AutocompletePanel
}

/**
 * Candidate menu shown directly above the composer while the `/` trigger is
 * active. The list keeps the host's rank order, scrolls inside a bounded
 * height (catalogs can hold over a hundred entries), renders unknown
 * candidate kinds generically and shows explicit loading, unavailable and
 * no-match states instead of leaving the composer silent.
 */
@Composable
private fun AutocompleteMenu(
    panel: AutocompletePanel,
    emptyMessage: String,
    selectedIndex: Int,
    onSelect: (AutocompleteCandidate) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.testTag("autocomplete-menu"),
    ) {
        when (panel) {
            AutocompletePanel.Hidden, AutocompletePanel.Loading ->
                AutocompleteStatusRow("Searching skills and commands…")

            AutocompletePanel.Unavailable -> AutocompleteStatusRow("Autocomplete unavailable")
            is AutocompletePanel.Results -> if (panel.candidates.isEmpty()) {
                AutocompleteStatusRow(emptyMessage)
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 216.dp)
                        .testTag("autocomplete-list"),
                ) {
                    itemsIndexed(panel.candidates) { index, candidate ->
                        AutocompleteCandidateRow(
                            candidate = candidate,
                            selected = index == selectedIndex,
                            index = index,
                            onClick = { onSelect(candidate) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutocompleteStatusRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("autocomplete-status")
            .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

@Composable
private fun AutocompleteCandidateRow(
    candidate: AutocompleteCandidate,
    selected: Boolean,
    index: Int,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .testTag("autocomplete-candidate-$index")
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            // Host command faces carry a visible title (for example "Plan");
            // otherwise the candidate name is the row title. Unknown kinds keep
            // rendering generically.
            text = candidate.label?.takeIf { it.isNotBlank() }
                ?: candidate.name.ifBlank { candidate.insertText.ifBlank { "Suggestion" } },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.SemiBold else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val description = candidate.description?.trim().orEmpty()
        if (description.isNotEmpty()) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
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
    val composerGlyph = ChatActionSizing.scaled(ChatActionSizing.ComposerGlyph, LocalAgentLanTextScale.current)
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledContentColor = extra.disabledText,
                ),
                modifier = Modifier.testTag("remove-attachment-${attachment.localId}"),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Remove ${attachment.name}",
                    modifier = Modifier
                        .size(composerGlyph)
                        .testTag("remove-attachment-${attachment.localId}-glyph"),
                )
            }
        }
    }
}

/**
 * Option list shown in the compact picker sheets (model/thinking and the
 * Settings Work details / When to Collapse Work Details sheets). The caller
 * chooses the option-tag prefix so Settings rows can use the spec tags
 * `work-details-option-<id>` and `collapse-timing-option-<id>`.
 */
@Composable
fun SelectionPickerContent(
    title: String,
    options: List<Pair<String, String>>,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    optionTagPrefix: String = "picker-option",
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
                    .testTag("$optionTagPrefix-$id")
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = id == selectedId,
                    onClick = { if (enabled) onSelect(id) },
                    enabled = enabled,
                    colors = RadioButtonDefaults.colors(
                        unselectedColor = MaterialTheme.colorScheme.outline,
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
