package dev.agentlan.mobile.ui.chats

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.proto.SearchResultItem
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import java.text.DateFormat
import java.util.Date

/** Callbacks for every chat-list interaction; the container wires them to controllers. */
data class ChatListActions(
    val onOpenConnections: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onUpdatePin: () -> Unit = {},
    val onSearchQueryChange: (String) -> Unit = {},
    val onSearchSubmit: () -> Unit = {},
    val onClearSearch: () -> Unit = {},
    val onRetrySearch: () -> Unit = {},
    val onOpenSession: (SessionSummary) -> Unit = {},
    val onRename: (SessionSummary) -> Unit = {},
    val onDelete: (SessionSummary) -> Unit = {},
    val onTogglePin: (SessionSummary) -> Unit = {},
    val onToggleArchive: (SessionSummary) -> Unit = {},
    val onNewChat: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
)

/**
 * Pure chat-list rendering: a function of [ChatListState] and [ChatListActions]
 * only, so capability gating, search and offline states are covered by Compose
 * UI tests without a host. Pinned/archived sections and row actions come from
 * capabilities, never from a harness name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListContent(
    state: ChatListState,
    connectionName: String,
    connectionSummary: String,
    actions: ChatListActions,
    modifier: Modifier = Modifier,
    now: () -> Long = { System.currentTimeMillis() },
) {
    val extra = LocalAgentLanExtraColors.current
    var lastPullRefreshAt by remember { mutableStateOf<Long?>(null) }
    val syncing = state.refreshing || state.loading
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { actions.onOpenConnections() }
                        .testTag("connection-chip"),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            connectionName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = "Connections")
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = { actions.onRefresh() },
                    enabled = state.online && !state.loading && !state.refreshing,
                    colors = IconButtonDefaults.iconButtonColors(disabledContentColor = extra.disabledText),
                    modifier = Modifier
                        .testTag("refresh-button")
                        .semantics {
                            if (syncing) stateDescription = "Syncing"
                        },
                ) {
                    RefreshArrowIcon(syncing = syncing)
                }
            }

            val stateText = when (val connection = state.connection) {
                is ChatConnectionUi.Online -> "Connected · $connectionSummary"
                is ChatConnectionUi.Connecting -> "Connecting…"
                is ChatConnectionUi.Offline -> "Offline · showing saved chats"
                is ChatConnectionUi.AuthProblem -> "PIN needed"
            }
            val stateColor = when (state.connection) {
                is ChatConnectionUi.Online -> extra.success
                is ChatConnectionUi.Connecting -> MaterialTheme.colorScheme.primary
                is ChatConnectionUi.Offline -> MaterialTheme.colorScheme.onSurfaceVariant
                is ChatConnectionUi.AuthProblem -> MaterialTheme.colorScheme.error
            }
            Text(
                stateText,
                style = MaterialTheme.typography.bodySmall,
                color = stateColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )

            if (state.capabilities.search) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = { actions.onSearchQueryChange(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("search-field"),
                    placeholder = { Text("Search chats") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { actions.onClearSearch() }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.onSearchSubmit() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        disabledTextColor = extra.disabledText,
                        disabledContainerColor = Color.Transparent,
                        disabledBorderColor = extra.disabledOutline,
                        disabledLabelColor = extra.disabledText,
                        disabledPlaceholderColor = extra.disabledText,
                        disabledLeadingIconColor = extra.disabledText,
                        disabledTrailingIconColor = extra.disabledText,
                        disabledSupportingTextColor = extra.disabledText,
                    ),
                )
            }

            state.notice?.let { notice ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("notice-card"),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { actions.onDismissNotice() }) { Text("Dismiss") }
                    }
                }
            }

            when (val connection = state.connection) {
                is ChatConnectionUi.Connecting -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                is ChatConnectionUi.AuthProblem -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Column(Modifier.padding(14.dp)) {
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
                                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                                ) { Text("Update PIN") }
                                Spacer(Modifier.width(4.dp))
                                Button(
                                    onClick = { actions.onReconnect() },
                                    colors = ButtonDefaults.buttonColors(
                                        disabledContainerColor = extra.disabledContainer,
                                        disabledContentColor = extra.disabledText,
                                    ),
                                ) { Text("Retry") }
                            }
                        }
                    }
                }

                is ChatConnectionUi.Offline -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Offline",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    connection.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = { actions.onReconnect() },
                                colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                            ) { Text("Retry") }
                        }
                    }
                }

                is ChatConnectionUi.Online -> Unit
            }

            state.error?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { actions.onRefresh() },
                        colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    ) { Text("Retry") }
                }
            }

            val pullEnabled = state.online && !state.showingSearch
            if (pullEnabled) {
                val pullState = rememberPullToRefreshState()
                val isPullRefreshing = state.refreshing && !state.loading
                val onPullRefresh: () -> Unit = {
                    val acceptedAt = ChatListRefreshGate.acceptedAt(state, now(), lastPullRefreshAt)
                    if (acceptedAt != null) {
                        lastPullRefreshAt = acceptedAt
                        actions.onRefresh()
                    }
                }
                PullToRefreshBox(
                    isRefreshing = isPullRefreshing,
                    onRefresh = onPullRefresh,
                    state = pullState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullState,
                            isRefreshing = isPullRefreshing,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .testTag("pull-refresh-indicator"),
                        )
                    },
                ) {
                    if (!state.hasSessions) {
                        EmptyBody(state = state)
                    } else {
                        SessionsList(state = state, actions = actions)
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when {
                        state.showingSearch -> SearchBody(state = state, actions = actions)
                        !state.hasSessions -> EmptyBody(state = state)
                        else -> SessionsList(state = state, actions = actions)
                    }
                }
            }
        }

        if (state.capabilities.create && state.online) {
            ExtendedFloatingActionButton(
                onClick = { actions.onNewChat() },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("New chat") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .testTag("new-chat-fab"),
            )
        }
    }
}

/**
 * Top-right refresh glyph: rotates 0→360 degrees over 800ms, linear and
 * infinite only while syncing, otherwise static at 0 degrees. The animation is
 * tied to the glyph so the 48dp touch target stays fixed, and it only composes
 * the infinite transition while syncing.
 */
@Composable
private fun RefreshArrowIcon(syncing: Boolean) {
    val angle = if (syncing) {
        val transition = rememberInfiniteTransition(label = "refresh-rotation")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 800, easing = LinearEasing),
            ),
            label = "refresh-angle",
        )
        animated
    } else {
        0f
    }
    Icon(
        Icons.Filled.Refresh,
        contentDescription = if (syncing) "Refreshing chats" else "Refresh chats",
        modifier = Modifier
            .graphicsLayer { rotationZ = angle }
            .testTag("refresh-icon"),
    )
}

@Composable
private fun EmptyBody(state: ChatListState) {
    // Scrollable content so the pull-to-refresh nested-scroll gesture also
    // works on the empty body while online.
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Column(
                modifier = Modifier
                    .fillParentMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state.loading || state.connection is ChatConnectionUi.Connecting) {
                    CircularProgressIndicator()
                } else {
                    Text(
                        if (state.online) "No chats yet" else "No saved chats yet",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (state.online) {
                            "Chats on this host will appear here."
                        } else {
                            "Connect to the host to load its chats. Chats you open stay readable offline."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionsList(state: ChatListState, actions: ChatListActions) {
    val sections = state.sections
    val showChatsHeader = sections.pinned.isNotEmpty() || sections.archived.isNotEmpty()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("chat-list"),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 92.dp),
    ) {
        if (sections.pinned.isNotEmpty()) {
            item("header-pinned") { SectionHeader("Pinned") }
            items(sections.pinned, key = { "pinned-${it.id}" }) { session ->
                SessionRow(session = session, state = state, actions = actions)
            }
        }
        if (sections.chats.isNotEmpty()) {
            if (showChatsHeader) {
                item("header-chats") { SectionHeader("Chats") }
            }
            items(sections.chats, key = { "chat-${it.id}" }) { session ->
                SessionRow(session = session, state = state, actions = actions)
            }
        }
        if (sections.archived.isNotEmpty()) {
            item("header-archived") { SectionHeader("Archived") }
            items(sections.archived, key = { "archived-${it.id}" }) { session ->
                SessionRow(session = session, state = state, actions = actions)
            }
        }
        state.cachedAt?.let { stamp ->
            item("saved-at") {
                Text(
                    (if (state.online) "Updated " else "Saved ") + formatTime(stamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 12.dp)
                        .testTag("cached-at"),
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 8.dp, top = 10.dp, bottom = 4.dp)
            .testTag("section-${label.lowercase()}"),
    )
}

@Composable
private fun SessionRow(
    session: SessionSummary,
    state: ChatListState,
    actions: ChatListActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val title = session.title.ifBlank { "Untitled chat" }
    val draft = state.drafts[session.id]
    val actionsAvailable = sessionMenuActions(state.capabilities, session)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable { actions.onOpenSession(session) }
            .testTag("chat-row-${session.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 2.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (session.running) {
                        Text(
                            "  Working",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else if (session.pendingInteractions > 0) {
                        Text(
                            "  ${session.pendingInteractions} waiting",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                val meta = listOfNotNull(
                    session.workspaceName?.takeIf { it.isNotBlank() },
                    session.preview?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (draft != null) {
                    Text(
                        "Draft: " + draft.lineSequence().first().take(80),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp).testTag("draft-${session.id}"),
                    )
                }
                if (session.updatedAt > 0) {
                    Text(
                        formatTime(session.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            if (actionsAvailable.isNotEmpty()) {
                Box {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.testTag("chat-actions-${session.id}"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Chat actions for $title")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        actionsAvailable.forEach { action ->
                            DropdownMenuItem(
                                text = { Text(actionLabel(action)) },
                                onClick = {
                                    menuOpen = false
                                    when (action) {
                                        SessionAction.RENAME -> actions.onRename(session)
                                        SessionAction.PIN, SessionAction.UNPIN -> actions.onTogglePin(session)
                                        SessionAction.ARCHIVE, SessionAction.UNARCHIVE -> actions.onToggleArchive(session)
                                        SessionAction.DELETE -> actions.onDelete(session)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBody(state: ChatListState, actions: ChatListActions) {
    val search = state.search
    when {
        search.error != null -> Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Search failed", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                search.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { actions.onRetrySearch() }) { Text("Retry") }
        }

        search.searching && search.results.isEmpty() -> Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
            Spacer(Modifier.height(10.dp))
            Text("Searching chats…", style = MaterialTheme.typography.bodyMedium)
        }

        search.results.isEmpty() && search.performed -> Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "No chats match \"${state.query.trim()}\"",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Search looks at chat titles and message text on the host.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        else -> LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("search-results"),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 92.dp),
        ) {
            item("search-count") {
                Text(
                    "${search.results.size} result${if (search.results.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            items(search.results, key = { "result-${it.session.id}" }) { result ->
                SearchResultRow(
                    result = result,
                    onClick = { actions.onOpenSession(result.session) },
                )
            }
        }
    }
}

@Composable
private fun SearchResultRow(result: SearchResultItem, onClick: () -> Unit) {
    val title = result.session.title.ifBlank { "Untitled chat" }
    val matchLabel = when (result.match) {
        "title" -> "Title match"
        "content" -> "Message match"
        "prompt", "response" -> "Message match"
        "thinking" -> "Thinking match"
        "tool-call" -> "Tool call match"
        "tool-result" -> "Tool result match"
        else -> result.match.ifBlank { "Match" }
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable(onClick = onClick)
            .testTag("search-result-${result.session.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    matchLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (result.snippet.isNotBlank()) {
                Text(
                    result.snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            result.session.workspaceName?.takeIf { it.isNotBlank() }?.let { workspace ->
                Text(
                    workspace,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

internal fun formatTime(epochMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epochMs))
