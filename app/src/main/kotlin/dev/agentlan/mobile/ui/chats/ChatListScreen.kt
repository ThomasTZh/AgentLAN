package dev.agentlan.mobile.ui.chats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.agentlan.mobile.alerts.ChatDeepLink
import dev.agentlan.mobile.data.ConnectionsFile
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.session.ConnectionPhase
import dev.agentlan.mobile.session.HostConnection
import dev.agentlan.mobile.ui.KeepKeyboardClosedOnResume
import dev.agentlan.mobile.ui.chat.ChatScreen
import dev.agentlan.mobile.ui.connect.connectionSummary
import dev.agentlan.mobile.ui.connect.displayEndpoint
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import dev.agentlan.mobile.ui.workspaces.WorkspacePickerActions
import dev.agentlan.mobile.ui.workspaces.WorkspacePickerContent
import dev.agentlan.mobile.ui.workspaces.WorkspacePickerController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Chat list container for the active connection. It wires the connection's
 * runtime into [ChatListController] and [WorkspacePickerController], owns
 * navigation (list -> chat, list -> workspace picker -> new chat -> chat),
 * dialogs (rename, delete, remove connection) and the connections sheet.
 *
 * Only this connection's chats are shown. Search, new chat, rename, delete,
 * pin and archive are all capability-gated through [ChatListState.capabilities]
 * and the controllers; nothing here branches on a harness name. A new chat
 * always opens the workspace picker first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    runtime: HostConnection,
    connection: SavedConnection,
    connections: ConnectionsFile,
    cache: OfflineCache,
    themeMode: ThemeMode,
    workDetailsMode: WorkDetailsMode = WorkDetailsMode.DETAILED,
    collapseTiming: CollapseTiming = CollapseTiming.ON_COMPLETION,
    onSwitchConnection: (String) -> Unit,
    onEditConnection: (SavedConnection) -> Unit,
    onRemoveConnection: (SavedConnection) -> Unit,
    onAddConnection: () -> Unit,
    onReconnect: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onOpenSettings: () -> Unit = {},
    deepLink: ChatDeepLink? = null,
    onDeepLinkConsumed: () -> Unit = {},
    onChatViewed: (connectionId: String, sessionId: String) -> Unit = { _, _ -> },
    onChatLeft: (connectionId: String, sessionId: String) -> Unit = { _, _ -> },
) {
    val phase by runtime.phase.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val controller = remember(runtime) { ChatListController(connection.id, runtime.commands, cache) }
    val picker = remember(runtime) { WorkspacePickerController(runtime.commands) }
    val state by controller.state.collectAsStateWithLifecycle()
    val pickerState by picker.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val extra = LocalAgentLanExtraColors.current

    var showConnections by remember { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<SavedConnection?>(null) }
    var openSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var focusInteractionId by rememberSaveable { mutableStateOf<String?>(null) }
    var showWorkspacePicker by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var renameText by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var renameBusy by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var deleteBusy by remember { mutableStateOf(false) }

    val online = phase is ConnectionPhase.Online
    // One connection epoch is one successful handshake; catalog/phase value
    // updates within the same epoch are not reconnects and must not trigger
    // another host list refresh.
    var lastRefreshedEpoch by remember(runtime, controller) { mutableLongStateOf(-1L) }

    // Show the cached list immediately, once per controller. Phase changes
    // (Connecting/Authenticating/Offline and backoff retries) must not re-read
    // and re-group the cached list from disk every time.
    LaunchedEffect(runtime, controller) {
        controller.loadCached()
    }

    LaunchedEffect(runtime, phase, controller) {
        val capabilities = runtime.capabilities()
        controller.setCapabilities(capabilities, authoritative = online)
        picker.setCapabilities(capabilities)
        controller.setConnection(connectionUi(phase))
        if (online && lastRefreshedEpoch != runtime.connectionEpoch) {
            lastRefreshedEpoch = runtime.connectionEpoch
            controller.refresh()
        }
    }

    LaunchedEffect(runtime) {
        runtime.events.collect { event -> controller.onHostEvent(event) }
    }

    // Debounced host search: titles and message text are searched by the host.
    LaunchedEffect(state.query, online) {
        if (state.query.isNotBlank()) delay(250)
        controller.search(state.query)
    }

    LaunchedEffect(showWorkspacePicker) {
        if (showWorkspacePicker) {
            picker.reset()
            picker.load()
        }
    }

    // Notification deep link: open the exact chat; the pending request is shown ready.
    LaunchedEffect(deepLink?.connectionId, deepLink?.sessionId, deepLink?.interactionId) {
        val link = deepLink ?: return@LaunchedEffect
        if (link.connectionId != connection.id) return@LaunchedEffect
        showWorkspacePicker = false
        openSessionId = link.sessionId
        focusInteractionId = link.interactionId
        // A notification opens the chat at its newest content: drop any composer
        // focus kept from before backgrounding and keep the keyboard down.
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onDeepLinkConsumed()
    }

    // Viewing a chat auto-dismisses its alert notifications. The chat counts as
    // viewed while it is the open chat (opened from the list, a deep link, a new
    // chat or a notification) and the app is at least STARTED: opening it clears
    // its posted notifications, returning from the background clears any that
    // arrived meanwhile, and leaving the chat or backgrounding lets later new
    // alerts notify again. Other chats' notifications stay untouched.
    val lifecycleOwner = LocalLifecycleOwner.current
    // Returning to the foreground refreshes the list (refresh on focus and on
    // reconnect), so runs that settled while AgentLAN was in the background
    // leave Working even for chats this connection never opened.
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                scope.launch { controller.refresh() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val currentOnChatViewed by rememberUpdatedState(onChatViewed)
    val currentOnChatLeft by rememberUpdatedState(onChatLeft)
    // The viewed chat is tracked as state, not as "effect entered/exited":
    // if the effect is re-registered for the same still-open chat (for example
    // when the lifecycle owner identity changes), no chatLeft/chatViewed churn
    // is emitted and the viewed mark never clears transiently. Only leaving
    // the screen (key Unit) withdraws it on disposal; lifecycle ON_STOP and
    // leaving/backgrounding the chat move the state to null through sync.
    val viewedChat = remember { ViewedChatTracker() }
    DisposableEffect(Unit) {
        onDispose { viewedChat.clear(currentOnChatLeft) }
    }
    DisposableEffect(connection.id, openSessionId, lifecycleOwner) {
        val viewedConnectionId = connection.id
        val viewedSessionId = openSessionId
        var started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        fun syncViewed() {
            val target = if (started && viewedSessionId != null) {
                viewedConnectionId to viewedSessionId
            } else {
                null
            }
            viewedChat.sync(target, currentOnChatViewed, currentOnChatLeft)
        }
        syncViewed()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    started = true
                    syncViewed()
                }

                Lifecycle.Event.ON_STOP -> {
                    started = false
                    syncViewed()
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val openChatId = openSessionId
    if (openChatId != null) {
        ChatScreen(
            runtime = runtime,
            connection = connection,
            sessionId = openChatId,
            cache = cache,
            onBack = {
                openSessionId = null
                focusInteractionId = null
                scope.launch {
                    controller.loadDrafts()
                    // Returning to the list is a focus refresh: pick up run
                    // states that changed while the chat was open.
                    controller.refresh()
                }
            },
            onUpdatePin = { onEditConnection(connection) },
            onReconnect = onReconnect,
            focusInteractionId = focusInteractionId,
            workDetailsMode = workDetailsMode,
            collapseTiming = collapseTiming,
            onSessionHistory = { sessionId, summary, activeRun ->
                controller.observeHistory(sessionId, summary, activeRun)
            },
        )
        return
    }

    if (showWorkspacePicker) {
        BackHandler(enabled = !pickerState.creating) {
            picker.clearCreateError()
            showWorkspacePicker = false
        }
        val pickerActions = WorkspacePickerActions(
            onBack = {
                if (!pickerState.creating) {
                    picker.clearCreateError()
                    showWorkspacePicker = false
                }
            },
            onRetryKnown = { scope.launch { picker.loadKnown() } },
            onRetryBrowse = { scope.launch { picker.openBrowse(picker.state.value.browsePath) } },
            onBrowseUp = { scope.launch { picker.up() } },
            onEnterEntry = { entry -> scope.launch { picker.enter(entry) } },
            onStartInPath = { path ->
                if (!pickerState.creating) {
                    scope.launch {
                        val created = picker.create(path)
                        if (created != null) {
                            controller.onSessionCreated(created)
                            picker.clearCreateError()
                            showWorkspacePicker = false
                            openSessionId = created.id
                        }
                    }
                }
            },
            onDismissCreateError = { picker.clearCreateError() },
        )
        WorkspacePickerContent(state = pickerState, actions = pickerActions)
        return
    }

    val chatActions = ChatListActions(
        onOpenConnections = { showConnections = true },
        onRefresh = { scope.launch { controller.refresh() } },
        onReconnect = onReconnect,
        onUpdatePin = { onEditConnection(connection) },
        onSearchQueryChange = { query -> controller.setQuery(query) },
        onSearchSubmit = { scope.launch { controller.search(controller.state.value.query) } },
        onClearSearch = { controller.setQuery("") },
        onRetrySearch = { scope.launch { controller.search(controller.state.value.query) } },
        onOpenSession = { session ->
            focusInteractionId = null
            openSessionId = session.id
        },
        onRename = { session ->
            renameTarget = session
            renameText = session.title
            renameError = null
        },
        onDelete = { session ->
            deleteTarget = session
            deleteError = null
        },
        onTogglePin = { session ->
            scope.launch {
                val error = controller.setPinned(session.id, !session.pinned)
                controller.postNotice(error)
            }
        },
        onToggleArchive = { session ->
            scope.launch {
                val error = controller.setArchived(session.id, !session.archived)
                controller.postNotice(error)
            }
        },
        onNewChat = {
            if (state.capabilities.create) showWorkspacePicker = true
        },
        onDismissNotice = { controller.postNotice(null) },
    )

    val unsupportedMessage = when (val current = phase) {
        is ConnectionPhase.Unsupported -> Protocol.unsupportedHarnessMessage(current.harness, current.name)
        is ConnectionPhase.Incompatible -> current.message
        else -> null
    }
    if (unsupportedMessage != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Not supported yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                unsupportedMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "No chat is attempted with this host. Remove the connection or manage your connections.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { showConnections = true }) { Text("Manage connections") }
        }
    } else {
        ChatListContent(
            state = state,
            connectionName = connection.name,
            connectionSummary = connectionSummary(connection),
            actions = chatActions,
        )
    }

    if (showConnections) {
        ModalBottomSheet(
            onDismissRequest = { showConnections = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp),
            ) {
                Text("Connections", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(6.dp))
                connections.connections.sortedByDescending { it.lastUsedAt }.forEach { saved ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = saved.id == connections.resolvedActiveId(),
                            onClick = {
                                showConnections = false
                                if (saved.id != connection.id) onSwitchConnection(saved.id)
                            },
                            colors = RadioButtonDefaults.colors(
                                unselectedColor = MaterialTheme.colorScheme.outline,
                            ),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                saved.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${displayEndpoint(saved.host, saved.port)}${saved.harness?.let { " · ${Protocol.harnessLabel(it)}" }.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = {
                            showConnections = false
                            onEditConnection(saved)
                        }) {
                            Icon(Icons.Filled.Edit, contentDescription = "Edit ${saved.name}")
                        }
                        IconButton(onClick = { removeTarget = saved }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Remove ${saved.name}")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        showConnections = false
                        onAddConnection()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp),
                ) {
                    Text("Add connection")
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    "Theme",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThemeMode.entries.forEach { mode ->
                        val selected = mode == themeMode
                        val label = when (mode) {
                            ThemeMode.SYSTEM -> "System"
                            ThemeMode.LIGHT -> "Light"
                            ThemeMode.DARK -> "Dark"
                        }
                        TextButton(
                            onClick = { onThemeChange(mode) },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            ),
                        ) {
                            Text(
                                if (selected) "● $label" else label,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        showConnections = false
                        onOpenSettings()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open-settings"),
                ) { Text("Settings") }
            }
        }
    }

    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove ${target.name}?") },
            text = {
                Text("The saved PIN and any offline chats for this connection are removed from this phone.")
            },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    if (target.id == connection.id) showConnections = false
                    onRemoveConnection(target)
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("Cancel") }
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!renameBusy) { renameTarget = null; renameError = null } },
            title = { Text("Rename chat") },
            text = {
                Column {
                    // The dialog is its own window: returning from another app
                    // must not reopen the keyboard on the half-typed title.
                    KeepKeyboardClosedOnResume()
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = {
                            renameText = it
                            renameError = null
                        },
                        label = { Text("Title") },
                        singleLine = true,
                        enabled = !renameBusy,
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rename-field"),
                    )
                    renameError?.let { message ->
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !renameBusy,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    onClick = {
                        if (renameBusy) return@TextButton
                        renameBusy = true
                        scope.launch {
                            val error = controller.rename(target.id, renameText)
                            renameBusy = false
                            if (error == null) {
                                renameTarget = null
                                renameError = null
                            } else {
                                renameError = error
                            }
                        }
                    },
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(
                    enabled = !renameBusy,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    onClick = { renameTarget = null; renameError = null },
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!deleteBusy) { deleteTarget = null; deleteError = null } },
            title = { Text("Delete \"${target.title.ifBlank { "Untitled chat" }}\"?") },
            text = {
                Column {
                    Text("This removes the chat from the host and clears its offline copy on this phone.")
                    deleteError?.let { message ->
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !deleteBusy,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    onClick = {
                        if (deleteBusy) return@TextButton
                        deleteBusy = true
                        scope.launch {
                            val error = controller.delete(target.id)
                            deleteBusy = false
                            if (error == null) {
                                deleteTarget = null
                                deleteError = null
                            } else {
                                deleteError = error
                            }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(
                    enabled = !deleteBusy,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    onClick = { deleteTarget = null; deleteError = null },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}
