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
 * Android host for the Connect screen: resolves the Android 17+ local-network
 * permission and the nearby-devices permission, runs their first-run
 * rationale/system-request flows, auto-starts Wi-Fi discovery when the screen
 * is active and both permissions allow it, and renders the pure
 * [ConnectContent].
 *
 * On Android 17+ local-network access is requested first because it gates every
 * connection path (saved hosts, manual address/PIN, QR pairing and discovery);
 * the nearby-devices discovery flow then runs as before. Local-network and
 * discovery jobs stop and park when their permission is revoked or the screen
 * leaves composition. Manual entry and QR pairing never require the
 * nearby-devices permission; on API 29-36 there is no local-network permission.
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
    localNetworkPromptSeen: Boolean = false,
    localNetworkRequested: Boolean = false,
    onMarkLocalNetworkPromptSeen: () -> Unit = {},
    onMarkLocalNetworkRequested: () -> Unit = {},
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
    var localPromptSeenLocally by remember { mutableStateOf(localNetworkPromptSeen) }
    var localRequestedLocally by remember { mutableStateOf(localNetworkRequested) }
    var localRationaleVisible by remember { mutableStateOf(false) }
    var localRequestInFlight by remember { mutableStateOf(false) }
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
    // If Connect enters composition while the host activity is already
    // resumed (for example returning from Settings), its ON_RESUME event has
    // already happened: treat the screen as active immediately so the first-run
    // rationale and discovery auto-start do not wait for a future resume.
    LaunchedEffect(lifecycleOwner) {
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            foregroundTick += 1
        }
    }
    DisposableEffect(Unit) {
        onDispose { discoveryJob?.cancel() }
    }

    LaunchedEffect(nearbyPromptSeen) { if (nearbyPromptSeen) promptSeenLocally = true }
    LaunchedEffect(nearbyRequested) { if (nearbyRequested) requestedLocally = true }
    LaunchedEffect(localNetworkPromptSeen) { if (localNetworkPromptSeen) localPromptSeenLocally = true }
    LaunchedEffect(localNetworkRequested) { if (localNetworkRequested) localRequestedLocally = true }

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
    val localNetworkGranted = remember(permissionTick) { LocalNetworkPermission.isGranted(context) }
    val localNetworkShouldShowRationale = remember(permissionTick) {
        LocalNetworkPermission.shouldShowRationale(context)
    }
    val localNetworkView = remember(
        permissionTick,
        localNetworkGranted,
        localNetworkShouldShowRationale,
        localPromptSeenLocally,
        localRequestedLocally,
    ) {
        LocalNetworkPermissionRules.view(
            sdkInt = Build.VERSION.SDK_INT,
            granted = localNetworkGranted,
            shouldShowRationale = localNetworkShouldShowRationale,
            promptSeen = localPromptSeenLocally,
            requested = localRequestedLocally,
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        requestInFlight = false
        permissionTick += 1
    }
    val localNetworkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        localRequestInFlight = false
        permissionTick += 1
    }

    fun startDiscovery() {
        if (discovering || busy || !localNetworkView.allowed) return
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

    fun requestLocalNetworkPermission() {
        if (localRequestInFlight || !LocalNetworkPermission.runtimePermissionApplicable()) return
        localPromptSeenLocally = true
        onMarkLocalNetworkPromptSeen()
        localRequestInFlight = true
        val started = runCatching { localNetworkLauncher.launch(LocalNetworkPermission.PERMISSION) }.isSuccess
        if (started) {
            localRequestedLocally = true
            onMarkLocalNetworkRequested()
        } else {
            localRequestInFlight = false
        }
    }

    // A blocked Android 17+ local-network permission re-shows its rationale
    // (next Allow launches the system dialog) or opens Android settings once it
    // can no longer be requested. Every connection path calls this first.
    fun requestLocalNetworkFlow() {
        if (localNetworkView.allowed) return
        if (localNetworkView.showPermanentlyDeniedBanner) {
            LocalNetworkPermission.openAppSettings(context)
        } else {
            localPromptSeenLocally = true
            onMarkLocalNetworkPromptSeen()
            localRationaleVisible = true
        }
    }

    fun requireLocalNetwork(action: () -> Unit) {
        if (localNetworkView.allowed) action() else requestLocalNetworkFlow()
    }

    // Android 17+ first-run local-network rationale. It is shown before the
    // nearby-devices rationale because local-network access gates every
    // connection path, including manual entry, QR pairing and discovery.
    LaunchedEffect(localNetworkView.showRationale, localRequestInFlight, busy, foregroundTick, rationaleVisible) {
        if (foregroundTick > 0 && localNetworkView.showRationale && !localRequestInFlight && !busy &&
            !localRationaleVisible && !rationaleVisible) {
            localPromptSeenLocally = true
            onMarkLocalNetworkPromptSeen()
            localRationaleVisible = true
        }
    }

    // Nearby first-run rationale: show once the screen is active and local
    // network access is allowed (on Android 17+ it waits for that grant so the
    // two required permissions are requested in a clear order). On API 29-36
    // localNetworkView.allowed is always true, preserving the existing flow.
    LaunchedEffect(
        permissionView.showRationale,
        requestInFlight,
        busy,
        foregroundTick,
        localNetworkView.allowed,
        localRationaleVisible,
        localRequestInFlight,
    ) {
        if (foregroundTick > 0 && permissionView.showRationale && !requestInFlight && !busy && !rationaleVisible &&
            localNetworkView.allowed && !localRationaleVisible && !localRequestInFlight) {
            promptSeenLocally = true
            onMarkNearbyPromptSeen()
            rationaleVisible = true
        }
    }

    // A revoked permission stops a running scan, clears a stale discovery
    // notice and parks auto-start until both permissions are allowed again.
    LaunchedEffect(permissionView.discoveryAllowed, localNetworkView.allowed) {
        if (!permissionView.discoveryAllowed || !localNetworkView.allowed) {
            autoStarted = false
            discoveryJob?.cancel()
            discoveryJob = null
            discovering = false
            discoveryNotice = null
            searchCompleted = false
        }
    }

    // Auto-discovery on Connect entry, immediately after a grant, and on later
    // entries; never while either rationale, a system request or another modal
    // is open, and only once local-network access is allowed.
    LaunchedEffect(
        permissionView.discoveryAllowed,
        permissionView.showRationale,
        rationaleVisible,
        requestInFlight,
        modalOpen,
        busy,
        foregroundTick,
        localNetworkView.allowed,
        localRationaleVisible,
        localRequestInFlight,
    ) {
        if (foregroundTick == 0) return@LaunchedEffect
        if (!permissionView.discoveryAllowed || !localNetworkView.allowed) {
            autoStarted = false
            return@LaunchedEffect
        }
        if (NearbyPermissionRules.shouldAutoStartDiscovery(
                view = permissionView,
                alreadyStarted = autoStarted,
                discovering = discovering,
                modalOpen = modalOpen || rationaleVisible || localRationaleVisible || localRequestInFlight,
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
        localNetwork = localNetworkView,
        localRationaleVisible = localRationaleVisible,
        localRequestInFlight = localRequestInFlight,
    )
    val actions = ConnectActions(
        onDismissMessage = onDismissMessage,
        onOpenManual = { host, port -> requireLocalNetwork { onOpenManual(host, port) } },
        onScan = { requireLocalNetwork(onScan) },
        onSelect = { connection -> requireLocalNetwork { onSelect(connection) } },
        onEdit = onEdit,
        onRemove = onRemove,
        onOpenSettings = onOpenSettings,
        onSearch = {
            if (!localNetworkView.allowed) {
                requestLocalNetworkFlow()
            } else {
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
        onLocalRationaleAllow = {
            localRationaleVisible = false
            requestLocalNetworkPermission()
        },
        onLocalRationaleDismiss = { localRationaleVisible = false },
        onLocalDeniedAllow = {
            // Re-show the rationale; its Allow launches the system request.
            localPromptSeenLocally = true
            onMarkLocalNetworkPromptSeen()
            localRationaleVisible = true
        },
        onOpenLocalNetworkSettings = { LocalNetworkPermission.openAppSettings(context) },
    )
    ConnectContent(state = state, actions = actions)
}
