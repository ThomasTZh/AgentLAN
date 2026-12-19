package dev.agentlan.mobile.ui.connect

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import dev.agentlan.mobile.data.ConnectionsFile
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.discovery.DiscoveredHost
import dev.agentlan.mobile.discovery.MdnsDiscovery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Android host for the Connect screen: resolves the nearby-devices permission
 * state, runs the first-run rationale/system-request flow, auto-starts Wi-Fi
 * discovery when the screen is active and a scan is allowed, and renders the
 * pure [ConnectContent].
 *
 * Discovery stops and its job is cancelled when Connect leaves composition
 * (route change, back, app disposed) or when the permission is revoked while
 * connected. Manual address/PIN entry and QR pairing never depend on the
 * permission.
 */
@Composable
fun ConnectScreen(
    connections: ConnectionsFile,
    discovery: MdnsDiscovery,
    busy: Boolean,
    message: String?,
    onDismissMessage: () -> Unit,
    onOpenManual: (host: String, port: String) -> Unit,
    onScan: () -> Unit,
    onSelect: (SavedConnection) -> Unit,
    onEdit: (SavedConnection) -> Unit,
    onRemove: (SavedConnection) -> Unit,
    onOpenSettings: () -> Unit = {},
    nearbyPromptSeen: Boolean = false,
    nearbyRequested: Boolean = false,
    onMarkNearbyPromptSeen: () -> Unit = {},
    onMarkNearbyRequested: () -> Unit = {},
    /** True while a parent-owned modal (manual sheet, edit sheet, busy overlay) covers Connect. */
    modalOpen: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var discovering by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<DiscoveredHost>>(emptyList()) }
    var discoveryNotice by remember { mutableStateOf<String?>(null) }
    var searchCompleted by remember { mutableStateOf(false) }
    var discoveryJob by remember { mutableStateOf<Job?>(null) }
    var autoStarted by remember { mutableStateOf(false) }

    var promptSeenLocally by remember { mutableStateOf(nearbyPromptSeen) }
    var requestedLocally by remember { mutableStateOf(nearbyRequested) }
    var rationaleVisible by remember { mutableStateOf(false) }
    var requestInFlight by remember { mutableStateOf(false) }
    var permissionTick by remember { mutableIntStateOf(0) }
    var foregroundTick by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // Re-checks the grant when returning from the system permission
                // or settings screen, including a revocation while open.
                Lifecycle.Event.ON_RESUME -> {
                    permissionTick += 1
                    foregroundTick += 1
                }

                // Never leave NsdManager discovery running while AgentLAN is in
                // the background; a fresh scan auto-starts when Connect returns.
                Lifecycle.Event.ON_STOP -> {
                    discoveryJob?.cancel()
                    discoveryJob = null
                    discovering = false
                    autoStarted = false
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose { discoveryJob?.cancel() }
    }

    LaunchedEffect(nearbyPromptSeen) { if (nearbyPromptSeen) promptSeenLocally = true }
    LaunchedEffect(nearbyRequested) { if (nearbyRequested) requestedLocally = true }

    val granted = remember(permissionTick) { NearbyPermission.isGranted(context) }
    val shouldShowRationale = remember(permissionTick) { NearbyPermission.shouldShowRationale(context) }
    val permissionView = remember(permissionTick, granted, shouldShowRationale, promptSeenLocally, requestedLocally) {
        NearbyPermissionRules.view(
            sdkInt = Build.VERSION.SDK_INT,
            granted = granted,
            shouldShowRationale = shouldShowRationale,
            promptSeen = promptSeenLocally,
            requested = requestedLocally,
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        requestInFlight = false
        permissionTick += 1
    }

    fun startDiscovery() {
        if (discovering || busy) return
        autoStarted = true
        discovering = true
        searchCompleted = false
        discoveryNotice = null
        discovered = emptyList()
        discoveryJob?.cancel()
        discoveryJob = scope.launch {
            var lastHosts: List<DiscoveredHost> = emptyList()
            try {
                discovery.discover(timeoutMs = 6_000).collect { hosts ->
                    lastHosts = hosts
                    discovered = hosts
                }
                if (lastHosts.isEmpty()) {
                    discoveryNotice = NearbyPermissionRules.EMPTY_RESULT
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                discoveryNotice = error.message?.takeIf { it.isNotBlank() }
                    ?: "Wi-Fi discovery failed. Check that Wi-Fi is on and try again."
            } finally {
                discovering = false
                // A revoked permission (or a request race) must not leave the
                // button offering "Search again" for a scan that was stopped.
                if (lastHosts.isEmpty() && NearbyPermission.isGranted(context)) searchCompleted = true
            }
        }
    }

    fun requestNearbyPermission() {
        if (requestInFlight || !NearbyPermission.runtimePermissionApplicable()) return
        promptSeenLocally = true
        onMarkNearbyPromptSeen()
        requestInFlight = true
        val started = runCatching { permissionLauncher.launch(NearbyPermission.PERMISSION) }.isSuccess
        if (started) {
            requestedLocally = true
            onMarkNearbyRequested()
        } else {
            requestInFlight = false
        }
    }

    // First-run rationale: show once the screen is active, mark it as seen when
    // shown. Back and outside dismissal count as "Not now".
    LaunchedEffect(permissionView.showRationale, requestInFlight, busy, foregroundTick) {
        if (foregroundTick > 0 && permissionView.showRationale && !requestInFlight && !busy && !rationaleVisible) {
            promptSeenLocally = true
            onMarkNearbyPromptSeen()
            rationaleVisible = true
        }
    }

    // A revoked permission stops a running scan, clears a stale discovery
    // notice and parks auto-start until the permission is granted again.
    LaunchedEffect(permissionView.discoveryAllowed) {
        if (!permissionView.discoveryAllowed) {
            autoStarted = false
            discoveryJob?.cancel()
            discoveryJob = null
            discovering = false
            discoveryNotice = null
            searchCompleted = false
        }
    }

    // Auto-discovery on Connect entry, immediately after a grant, and on later
    // entries; never while the rationale, a system request or another modal is open.
    LaunchedEffect(
        permissionView.discoveryAllowed,
        permissionView.showRationale,
        rationaleVisible,
        requestInFlight,
        modalOpen,
        busy,
        foregroundTick,
    ) {
        if (foregroundTick == 0) return@LaunchedEffect
        if (!permissionView.discoveryAllowed) {
            autoStarted = false
            return@LaunchedEffect
        }
        if (NearbyPermissionRules.shouldAutoStartDiscovery(
                view = permissionView,
                alreadyStarted = autoStarted,
                discovering = discovering,
                modalOpen = modalOpen || rationaleVisible,
                requestInFlight = requestInFlight,
                busy = busy,
            )
        ) {
            startDiscovery()
        }
    }

    val state = ConnectUiState(
        connections = connections,
        busy = busy,
        message = message,
        discovering = discovering,
        discovered = discovered,
        discoveryNotice = discoveryNotice,
        searchCompleted = searchCompleted,
        nearby = permissionView,
        rationaleVisible = rationaleVisible,
        requestInFlight = requestInFlight,
    )
    val actions = ConnectActions(
        onDismissMessage = onDismissMessage,
        onOpenManual = onOpenManual,
        onScan = onScan,
        onSelect = onSelect,
        onEdit = onEdit,
        onRemove = onRemove,
        onOpenSettings = onOpenSettings,
        onSearch = {
            when (NearbyPermissionRules.searchAction(permissionView)) {
                NearbySearchAction.START_DISCOVERY -> startDiscovery()
                NearbySearchAction.SHOW_RATIONALE -> {
                    promptSeenLocally = true
                    onMarkNearbyPromptSeen()
                    rationaleVisible = true
                }

                NearbySearchAction.REQUEST_PERMISSION -> requestNearbyPermission()
                NearbySearchAction.OPEN_SETTINGS -> NearbyPermission.openAppSettings(context)
            }
        },
        onRationaleAllow = {
            rationaleVisible = false
            requestNearbyPermission()
        },
        onRationaleDismiss = { rationaleVisible = false },
        onDeniedAllow = {
            // Re-show the rationale; its Allow launches the system request.
            promptSeenLocally = true
            onMarkNearbyPromptSeen()
            rationaleVisible = true
        },
        onOpenNearbySettings = { NearbyPermission.openAppSettings(context) },
    )
    ConnectContent(state = state, actions = actions)
}
