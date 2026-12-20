package dev.agentlan.mobile.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.R
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import dev.agentlan.mobile.ui.theme.agentLanChatTextRoles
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
 * It renders the normalized transcript in DSH style: the existing right-aligned
 * user bubble with WhatsApp / pi-mobile style sent/read ticks drawn at its
 * bottom-right (only when the host advertises deliveryTicks and has a delivery
 * signal), unlabelled assistant Markdown, one collapsible/unboxed Work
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
 * The transcript opens at the bottom and follows new or streamed content only
 * while the reader is already there. Scrolled up, incoming updates leave the
 * viewed content in place and a small Jump to latest control appears once newer
 * content is unseen; sending a prompt always returns to the latest content (see
 * [ChatScrollPolicy]).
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
    val entries = layout.entries
    val entryCount = entries.size
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val contentMarker = remember(state.items) { ChatScrollPolicy.contentMarker(state.items) }
    // "At the bottom" is read during composition, before a content, inset or
    // configuration change is laid out, so a reader already at the bottom
    // follows the latest content while a scrolled-up reader keeps their place.
    // A fully visible newest entry counts as bottom even if the 8dp content
    // padding below it is not scrolled into view.
    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()
            ChatScrollPolicy.isAtBottom(
                canScrollForward = listState.canScrollForward,
                totalItems = info.totalItemsCount,
                lastVisibleIndex = lastVisible?.index,
                lastVisibleEnd = lastVisible?.let { it.offset + it.size },
                viewportEnd = info.viewportEndOffset,
            )
        }
    }
    val followOnChange = ChatScrollPolicy.shouldFollowLatest(atBottom)
    var lastSeenMarker by rememberSaveable { mutableStateOf(contentMarker) }
    var initialScrollDone by rememberSaveable { mutableStateOf(false) }
    var handledPromptCount by remember { mutableIntStateOf(state.promptSubmitCount) }
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)

    // A newly opened chat starts at the bottom. While following, appended and
    // streamed content, an IME resize or a configuration change keeps the
    // newest entry pinned to the bottom. Scrolled up, none of these changes
    // scroll the list, so the viewed content stays exactly where it is.
    LaunchedEffect(
        contentMarker,
        entryCount,
        state.activeRun,
        state.runOutcomes,
        imeBottom,
        containerSize.width,
        containerSize.height,
        configuration.orientation,
        configuration.fontScale,
    ) {
        if (entryCount == 0) return@LaunchedEffect
        if (!initialScrollDone) {
            listState.scrollToItem(entryCount - 1)
            initialScrollDone = true
            lastSeenMarker = contentMarker
        } else if (followOnChange) {
            listState.scrollToItem(entryCount - 1)
            lastSeenMarker = contentMarker
        }
    }

    // Returning to the bottom (manual scroll or a completed Jump to latest)
    // acknowledges the newest content and hides the jump control.
    LaunchedEffect(atBottom, contentMarker) {
        if (atBottom) lastSeenMarker = contentMarker
    }

    // Sending or retrying always returns to the latest content, even while
    // scrolled up; the host's new user message then stays pinned there.
    LaunchedEffect(state.promptSubmitCount) {
        if (state.promptSubmitCount == handledPromptCount) return@LaunchedEffect
        handledPromptCount = state.promptSubmitCount
        lastSeenMarker = contentMarker
        if (entryCount > 0) listState.scrollToItem(entryCount - 1)
    }

    val showJumpToLatest = ChatScrollPolicy.showJumpToLatest(
        hasItems = state.items.isNotEmpty(),
        atBottom = atBottom,
        contentMarker = contentMarker,
        lastSeenMarker = lastSeenMarker,
    )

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
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("chat-transcript"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(
                    items = entries,
                    key = { _, entry ->
                        when (entry) {
                            is TranscriptEntry.Item -> entry.item.id
                            is TranscriptEntry.WorkGroup -> "work-details-${entry.group.key}"
                        }
                    },
                ) { _, entry ->
                    when (entry) {
                        is TranscriptEntry.Item -> TranscriptItemRow(
                            item = entry.item,
                            state = state,
                            actions = actions,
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
                            val status = WorkDetailsBuilder.groupStatus(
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
            if (showJumpToLatest) {
                JumpToLatestButton(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                    onClick = {
                        lastSeenMarker = contentMarker
                        scope.launch {
                            if (entryCount > 0) listState.animateScrollToItem(entryCount - 1)
                        }
                    },
                )
            }
        }
    }
}

/**
 * Small floating control shown while the reader is scrolled up and newer
 * content has arrived below. It scrolls to the latest entry on tap and is
 * hidden again as soon as the list is at the bottom.
 */
@Composable
private fun JumpToLatestButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.testTag("jump-to-latest"),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("Jump to latest", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun TranscriptItemRow(
    item: TranscriptItem,
    state: ChatUiState,
    actions: ChatActions,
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
        else -> AssistantRow(item = item, state = state, actions = actions)
    }
}

@Composable
private fun UserRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    val chatRoles = agentLanChatTextRoles()
    // Ticks follow the host's delivery state only: they are hidden for hosts
    // that do not advertise deliveryTicks and absent while the host has no
    // signal for this item (sending, legacy hosts, or omitted history).
    val tick = if (state.capabilities.deliveryTicks) {
        deliveryTickState(effectiveDelivery(item, state.deliveries))
    } else {
        null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
        horizontalAlignment = Alignment.End,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = chatRoles.userBubble,
            modifier = Modifier
                .widthIn(max = 340.dp)
                .testTag("bubble-${item.id}"),
        ) {
            // WhatsApp / pi-mobile convention: a drawn check mark sits at the
            // bottom-right inside the bubble without taking a line of its own.
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                SelectionContainer(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = chatRoles.userBubbleText,
                    )
                }
                if (tick != null) {
                    DeliveryTick(
                        state = tick,
                        itemId = item.id,
                        modifier = Modifier.padding(start = 6.dp, bottom = 2.dp),
                    )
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

/**
 * WhatsApp / pi-mobile style delivery tick drawn inside the user bubble: one
 * check for Sent, two overlapping checks for Read, and a small exclamation for
 * a failed delivery. The glyph is drawn instead of set as text so its fixed
 * 11dp height sits at the bottom-right without competing with the prompt for a
 * line of its own. Sent uses Subtle, Read uses Success and failure uses Error.
 */
@Composable
private fun DeliveryTick(
    state: DeliveryTickState,
    itemId: String,
    modifier: Modifier = Modifier,
) {
    val label = when (state) {
        DeliveryTickState.READ -> "Read"
        DeliveryTickState.SENT -> "Sent"
        DeliveryTickState.FAILED -> "Delivery failed"
    }
    val color = when (state) {
        DeliveryTickState.READ -> LocalAgentLanExtraColors.current.success
        DeliveryTickState.SENT -> MaterialTheme.colorScheme.onSurfaceVariant
        DeliveryTickState.FAILED -> MaterialTheme.colorScheme.error
    }
    val double = state == DeliveryTickState.READ
    Canvas(
        modifier = modifier
            .size(width = if (double) 18.dp else 12.dp, height = 11.dp)
            .semantics { contentDescription = label }
            .testTag("ticks-$itemId"),
    ) {
        // Round caps reach half a stroke past the path, so the checks are drawn
        // inside an inset box to keep both tips whole.
        val stroke = size.height * 0.17f
        val inset = stroke * 0.5f
        val width = size.width - stroke
        val height = size.height - stroke
        when (state) {
            DeliveryTickState.SENT -> drawTickCheck(
                color = color,
                stroke = stroke,
                left = inset,
                top = inset,
                width = width,
                height = height,
            )

            DeliveryTickState.READ -> {
                drawTickCheck(
                    color = color,
                    stroke = stroke,
                    left = inset,
                    top = inset + height * 0.12f,
                    width = width * 0.58f,
                    height = height * 0.88f,
                )
                drawTickCheck(
                    color = color,
                    stroke = stroke,
                    left = inset + width * 0.40f,
                    top = inset,
                    width = width * 0.60f,
                    height = height * 0.88f,
                )
            }

            DeliveryTickState.FAILED -> drawTickExclamation(color = color, stroke = stroke)
        }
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
private fun AssistantRow(item: TranscriptItem, state: ChatUiState, actions: ChatActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("item-${item.id}"),
    ) {
        if (item.text.isNotBlank()) {
            MarkdownView(
                text = item.text,
                onCopyCode = actions.onCopyCode,
                showCodeCopy = item.status != "streaming",
            )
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
    val showEdit = hasText && state.capabilities.editMessage
    if (!hasText) return
    val writeEnabled = state.canWrite && state.activeRun == null && !state.composer.sending
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CopyIconButton(
            description = "Copy message",
            tag = "copy-${item.id}",
            onClick = { actions.onCopyMessage(item) },
        )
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
    if (!showCopy && !showRetry) return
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
                .size(ChatActionSizing.ContentGlyph)
                .testTag("$tag-glyph"),
        )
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
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = "Add attachment",
                                modifier = Modifier
                                    .size(ChatActionSizing.ComposerGlyph)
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
                if (state.running && state.capabilities.stop) {
                    // Symbol-only Stop: replaces Send exactly while a run is active
                    // and the host advertises stop. While stopping it is disabled
                    // and shows a 16dp Accent spinner with the same description.
                    IconButton(
                        onClick = actions.onStop,
                        enabled = state.canStop,
                        colors = IconButtonDefaults.iconButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary,
                            disabledContentColor = extra.disabledText,
                        ),
                        modifier = Modifier
                            .padding(bottom = 2.dp)
                            .testTag("stop-button")
                            .semantics { contentDescription = "Stop response" },
                    ) {
                        if (state.stopping) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_stop),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(ChatActionSizing.ComposerGlyph)
                                    .testTag("stop-button-glyph"),
                            )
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
                            Icon(
                                Icons.Filled.Send,
                                contentDescription = "Send",
                                modifier = Modifier
                                    .size(ChatActionSizing.ComposerGlyph)
                                    .testTag("send-button-glyph"),
                            )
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
                        .size(ChatActionSizing.ComposerGlyph)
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
