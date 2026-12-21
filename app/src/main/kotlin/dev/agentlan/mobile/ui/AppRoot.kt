package dev.agentlan.mobile.ui

import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.agentlan.mobile.AppGraph
import dev.agentlan.mobile.alerts.ChatDeepLink
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.ui.chats.ChatListScreen
import dev.agentlan.mobile.ui.connect.ConnectionEditSheet
import dev.agentlan.mobile.ui.connect.ConnectScreen
import dev.agentlan.mobile.ui.connect.LocalNetworkPermission
import dev.agentlan.mobile.ui.connect.LocalNetworkPermissionRules
import dev.agentlan.mobile.ui.connect.ManualConnectSheet
import dev.agentlan.mobile.ui.scanner.QrScannerScreen
import dev.agentlan.mobile.ui.settings.SettingsScreen
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

/**
 * Root of the Compose tree and owner of app routing:
 *
 * - First launch: no saved connections routes to the connect screen; saved
 *   connections open the chat list of the last-used connection.
 * - The connect screen adds connections (QR, manual, Wi-Fi discovery) and
 *   manages saved ones; every add verifies `/info` and the PIN before saving.
 * - The chat list's connection sheet switches, edits, removes and adds
 *   connections and owns the theme override.
 * - Removing the last connection returns to the connect screen.
 *
 * Sheets live here so a failed add or edit keeps its input and shows the error
 * inline; the active [dev.agentlan.mobile.session.HostConnection] runtime is
 * kept in sync with the active saved connection and restarted on edits.
 */
@Composable
fun AppRoot(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val settings by graph.settingsStore.state.collectAsStateWithLifecycle()
    val connectionsFile by graph.connectionStore.state.collectAsStateWithLifecycle()
    val runtime by graph.active.collectAsStateWithLifecycle()
    val deepLink by graph.deepLink.collectAsStateWithLifecycle()

    var booted by remember { mutableStateOf(false) }
    var route by rememberSaveable { mutableStateOf(AppRoute.Boot.name) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var connectMessage by remember { mutableStateOf<String?>(null) }
    var showManual by remember { mutableStateOf(false) }
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("3083") }
    var addError by remember { mutableStateOf<String?>(null) }
    var editId by remember { mutableStateOf<String?>(null) }
    var editError by remember { mutableStateOf<String?>(null) }
    var editBusy by remember { mutableStateOf(false) }
    var settingsReturn by rememberSaveable { mutableStateOf(AppRoute.Chats.name) }
    var chatTarget by remember { mutableStateOf<ChatDeepLink?>(null) }
    var foregroundTick by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) foregroundTick += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // A returning default network (Wi-Fi reconnect, VPN drop, airplane-mode
    // exit) should wake an offline connection at once instead of waiting out
    // the current backoff step. Registered after the first composition so
    // cold-start frames do not pay for the system callback registration; the
    // callback arrives on a binder thread, so the retry is posted to the main
    // looper because the connection loop state is otherwise touched from the
    // main/IO coroutines.
    val appContext = LocalContext.current.applicationContext
    LaunchedEffect(appContext) {
        // Wait for the first frame before touching the system service.
        withFrameNanos { }
        val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Handler(Looper.getMainLooper()).post { graph.retryActiveIfOffline() }
            }
        }
        val registered = runCatching {
            connectivity?.registerDefaultNetworkCallback(callback)
        }.isSuccess
        try {
            awaitCancellation()
        } finally {
            if (registered) runCatching { connectivity?.unregisterNetworkCallback(callback) }
        }
    }

    LaunchedEffect(Unit) {
        graph.connectionStore.ensureLoaded()
        graph.settingsStore.ensureLoaded()
        val loaded = graph.connectionStore.state.value
        // Android 17+ fresh installs have no local-network grant yet; land on
        // Connect so its rationale/banner can request it before any saved host
        // is contacted. Older Android versions keep the existing route choice.
        val localNetworkMissing = LocalNetworkPermission.runtimePermissionApplicable() &&
            !LocalNetworkPermission.isGranted(appContext)
        route = if (localNetworkMissing) AppRoute.Connect.name else initialRoute(loaded).name
        booted = true
    }

    val activeConnection = connectionsFile.active()
    // Opening AgentLAN (cold start or returning to the foreground) clears a
    // previous Stop AgentLAN and restores the saved connection and alerts.
    LaunchedEffect(booted, foregroundTick) {
        if (booted && foregroundTick > 0) {
            graph.restoreBackgroundWork(
                active = connectionsFile.active(),
                connections = connectionsFile.connections,
            )
        }
    }
    LaunchedEffect(
        booted,
        foregroundTick,
        activeConnection?.id,
        activeConnection?.baseUrl,
        activeConnection?.name,
        activeConnection?.pinSaved,
    ) {
        if (booted) {
            graph.activate(activeConnection)
            // Returning to the app should not wait out the remaining backoff
            // step (up to 8 s) when the host is reachable again.
            if (foregroundTick > 0) graph.retryActiveIfOffline()
        }
    }
    LaunchedEffect(booted, connectionsFile.connections.isEmpty(), route) {
        if (booted && connectionsFile.connections.isEmpty() && route == AppRoute.Chats.name) {
            route = AppRoute.Connect.name
        }
    }
    // One foreground alert service follows every saved connection with alerts on and a saved PIN.
    val alertSignature = connectionsFile.connections.joinToString("|") {
        "${it.id}:${it.alertsEnabled}:${it.pinSaved}:${it.baseUrl}"
    }
    LaunchedEffect(booted, foregroundTick, alertSignature) {
        if (booted) graph.syncAlertService(connectionsFile.connections)
    }
    // Notification deep link: select the connection and open the exact chat (with its pending request ready).
    LaunchedEffect(booted, deepLink) {
        if (!booted) return@LaunchedEffect
        val link = deepLink ?: return@LaunchedEffect
        val saved = connectionsFile.connections.firstOrNull { it.id == link.connectionId }
        if (saved == null) {
            graph.deepLink.value = null
            return@LaunchedEffect
        }
        graph.connectionStore.select(saved.id)
        chatTarget = link
        route = AppRoute.Chats.name
        graph.deepLink.value = null
    }

    fun currentRoute(): AppRoute =
        AppRoute.entries.firstOrNull { it.name == route } ?: AppRoute.Boot

    fun openSettings() {
        val current = currentRoute()
        if (current != AppRoute.Settings) settingsReturn = current.name
        route = AppRoute.Settings.name
    }

    fun runAdd(host: String, port: Int, pin: String, preferredName: String?, fromSheet: Boolean) {
        if (busyLabel != null) return
        // Never wait out a socket timeout when Android 17+ is blocking local
        // network traffic; explain the permission requirement instead.
        if (LocalNetworkPermission.runtimePermissionApplicable() && !LocalNetworkPermission.isGranted(appContext)) {
            val message = LocalNetworkPermissionRules.CONNECT_BLOCKED_MESSAGE
            if (fromSheet) {
                addError = message
            } else {
                connectMessage = message
                route = AppRoute.Connect.name
            }
            return
        }
        addError = null
        connectMessage = null
        busyLabel = "Connecting to $host…"
        scope.launch {
            val outcome = graph.addConnection(host, port, pin, preferredName)
            busyLabel = null
            when (outcome) {
                is AppGraph.AddOutcome.Added -> {
                    addError = null
                    connectMessage = null
                    showManual = false
                    route = AppRoute.Chats.name
                }

                is AppGraph.AddOutcome.Failed -> {
                    if (fromSheet) {
                        addError = outcome.message
                    } else {
                        connectMessage = outcome.message
                        route = AppRoute.Connect.name
                    }
                }
            }
        }
    }

    fun removeConnection(connection: SavedConnection) {
        scope.launch { graph.removeConnection(connection.id) }
    }

    fun saveEdit(
        connection: SavedConnection,
        name: String,
        host: String,
        port: Int,
        pin: String?,
        alertsEnabled: Boolean,
    ) {
        if (editBusy) return
        editBusy = true
        editError = null
        scope.launch {
            when (val outcome = graph.updateConnection(connection.id, name, host, port, pin, alertsEnabled)) {
                is AppGraph.UpdateOutcome.Updated -> {
                    editBusy = false
                    editId = null
                    editError = null
                    if (graph.active.value?.connection?.id == connection.id) graph.reconnectActive()
                }

                is AppGraph.UpdateOutcome.Failed -> {
                    editBusy = false
                    editError = outcome.message
                }
            }
        }
    }

    AgentLanTheme(themeMode = settings.themeMode, textSize = settings.textSize) {
        // Returning from another app (or a recreated activity) must not reopen
        // the keyboard on a text field that still had focus. This root window
        // covers the chat list search, the chat composer and the connect
        // screen; dialog and sheet windows carry their own guard.
        KeepKeyboardClosedOnResume()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            when (currentRoute()) {
                AppRoute.Boot -> BootScreen()

                AppRoute.Connect -> ConnectScreen(
                    connections = connectionsFile,
                    discovery = graph.mdns,
                    busy = busyLabel != null,
                    message = connectMessage,
                    onDismissMessage = { connectMessage = null },
                    onOpenManual = { host, port ->
                        manualHost = host
                        manualPort = port.ifBlank { "3083" }
                        addError = null
                        showManual = true
                    },
                    onScan = {
                        connectMessage = null
                        route = AppRoute.Scanner.name
                    },
                    onSelect = { connection ->
                        scope.launch {
                            graph.connectionStore.select(connection.id)
                            connectMessage = null
                            route = AppRoute.Chats.name
                        }
                    },
                    onEdit = { connection ->
                        editId = connection.id
                        editError = null
                    },
                    onRemove = { connection -> removeConnection(connection) },
                    onOpenSettings = { openSettings() },
                    nearbyPromptSeen = settings.nearbyPermissionPromptSeen,
                    nearbyRequested = settings.nearbyPermissionRequested,
                    onMarkNearbyPromptSeen = {
                        scope.launch { graph.settingsStore.setNearbyPermissionPromptSeen(true) }
                    },
                    onMarkNearbyRequested = {
                        scope.launch { graph.settingsStore.setNearbyPermissionRequested(true) }
                    },
                    localNetworkPromptSeen = settings.localNetworkPermissionPromptSeen,
                    localNetworkRequested = settings.localNetworkPermissionRequested,
                    onMarkLocalNetworkPromptSeen = {
                        scope.launch { graph.settingsStore.setLocalNetworkPermissionPromptSeen(true) }
                    },
                    onMarkLocalNetworkRequested = {
                        scope.launch { graph.settingsStore.setLocalNetworkPermissionRequested(true) }
                    },
                    modalOpen = showManual || editId != null || busyLabel != null,
                )

                AppRoute.Chats -> {
                    val active = runtime
                    if (active != null) {
                        key(active) {
                            ChatListScreen(
                                runtime = active,
                                connection = active.connection,
                                connections = connectionsFile,
                                cache = graph.cache,
                                themeMode = settings.themeMode,
                                workDetailsMode = settings.workDetails,
                                collapseTiming = settings.collapseTiming,
                                onSwitchConnection = { id ->
                                    scope.launch { graph.connectionStore.select(id) }
                                },
                                onEditConnection = { connection ->
                                    editId = connection.id
                                    editError = null
                                },
                                onRemoveConnection = { connection -> removeConnection(connection) },
                                onAddConnection = {
                                    connectMessage = null
                                    route = AppRoute.Connect.name
                                },
                                onReconnect = { graph.reconnectActive() },
                                onThemeChange = { mode ->
                                    scope.launch { graph.settingsStore.setThemeMode(mode) }
                                },
                                onOpenSettings = { openSettings() },
                                deepLink = chatTarget,
                                onDeepLinkConsumed = { chatTarget = null },
                                onChatViewed = { connectionId, sessionId ->
                                    graph.chatViewed(connectionId, sessionId)
                                },
                                onChatLeft = { connectionId, sessionId ->
                                    graph.chatLeft(connectionId, sessionId)
                                },
                            )
                        }
                    } else {
                        BootScreen()
                    }
                }

                AppRoute.Scanner -> QrScannerScreen(
                    onPairing = { pairing ->
                        connectMessage = null
                        route = AppRoute.Connect.name
                        runAdd(
                            host = pairing.host,
                            port = pairing.port,
                            pin = pairing.pin,
                            preferredName = pairing.name,
                            fromSheet = false,
                        )
                    },
                    onCancel = { route = AppRoute.Connect.name },
                )

                AppRoute.Settings -> SettingsScreen(
                    graph = graph,
                    onBack = {
                        route = AppRoute.entries.firstOrNull { it.name == settingsReturn }?.name
                            ?: initialRoute(connectionsFile).name
                    },
                )
            }

            busyLabel?.let { label -> BusyOverlay(label) }
        }

        if (showManual) {
            ManualConnectSheet(
                initialHost = manualHost,
                initialPort = manualPort,
                busy = busyLabel != null,
                error = addError,
                onClearError = { addError = null },
                onDismiss = {
                    if (busyLabel == null) {
                        showManual = false
                        addError = null
                    }
                },
                onSubmit = { host, port, pin ->
                    runAdd(host, port, pin, preferredName = null, fromSheet = true)
                },
            )
        }

        val editConnection = editId?.let { id -> connectionsFile.connections.firstOrNull { it.id == id } }
        if (editId != null && editConnection == null) {
            LaunchedEffect(editId) {
                editId = null
                editError = null
                editBusy = false
            }
        }
        if (editConnection != null) {
            ConnectionEditSheet(
                connection = editConnection,
                busy = editBusy,
                error = editError,
                onClearError = { editError = null },
                onDismiss = {
                    if (!editBusy) {
                        editId = null
                        editError = null
                    }
                },
                onSave = { name, host, port, pin, alertsEnabled ->
                    saveEdit(editConnection, name, host, port, pin, alertsEnabled)
                },
            )
        }
    }
}

@Composable
private fun BootScreen() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "A",
                color = MaterialTheme.colorScheme.onPrimary,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(14.dp))
        Text("AgentLAN", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        CircularProgressIndicator()
    }
}

@Composable
private fun BusyOverlay(label: String) {
    Dialog(onDismissRequest = {}) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
