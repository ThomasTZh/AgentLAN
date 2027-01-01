package dev.agentlan.mobile.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.agentlan.mobile.AppGraph
import dev.agentlan.mobile.alerts.AlertSettings
import dev.agentlan.mobile.session.ConnectionPhase
import dev.agentlan.mobile.ui.connect.LocalNetworkPermission
import dev.agentlan.mobile.ui.connect.LocalNetworkPermissionRules
import dev.agentlan.mobile.ui.connect.NearbyPermission
import dev.agentlan.mobile.ui.connect.NearbyPermissionRules
import dev.agentlan.mobile.ui.sandbox.SandboxPolicyUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Settings container: theme override, whole-app text size (Small, Normal,
 * Large with a live preview, persisted device-locally and applied immediately
 * through the theme without restarting the connection), the Chat display
 * section (Work details and When to Collapse Work Details, persisted
 * device-locally), notification permission flow (clear explanation dialog
 * before the system prompt, shortcut to system settings), Nearby devices
 * permission status/request/settings path, per-connection alert toggles, the
 * read-only sandbox-permission policy of the active host, the Background
 * section with the Stop AgentLAN action and the battery-optimization shortcut.
 *
 * Toggling alerts updates the connection store; the alert service follows the
 * saved connections automatically. Granting notification permission triggers
 * an alert resync so pending interactions are posted immediately. Stop
 * AgentLAN runs the complete background stop through [AppGraph.stopAgentLan]
 * and closes the app task. Section order is stable: Appearance, Chat display,
 * Notifications, Local network, Nearby devices, Alerts, Sandbox permissions,
 * Background, Battery.
 */
@Composable
fun SettingsScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settingsStore.state.collectAsStateWithLifecycle()
    val connectionsFile by graph.connectionStore.state.collectAsStateWithLifecycle()
    val activeRuntime by graph.active.collectAsStateWithLifecycle()
    val activePhaseFlow = remember(activeRuntime) {
        activeRuntime?.phase ?: MutableStateFlow<ConnectionPhase>(ConnectionPhase.Idle)
    }
    val activePhase by activePhaseFlow.collectAsStateWithLifecycle()
    var refresh by remember { mutableStateOf(0) }
    var showExplanation by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationsAllowed = remember(refresh) { NotificationPermission.isAllowed(context) }
    val notificationsRequestable = NotificationPermission.runtimePermissionNeeded()
    val batteryIgnored = remember(refresh) { BatteryOptimization.isIgnoring(context) }
    val nearbyGranted = remember(refresh) { NearbyPermission.isGranted(context) }
    val nearbyRationale = remember(refresh) { NearbyPermission.shouldShowRationale(context) }
    val nearbyView = NearbyPermissionRules.view(
        sdkInt = Build.VERSION.SDK_INT,
        granted = nearbyGranted,
        shouldShowRationale = nearbyRationale,
        promptSeen = settings.nearbyPermissionPromptSeen,
        requested = settings.nearbyPermissionRequested,
    )
    val localNetworkGranted = remember(refresh) { LocalNetworkPermission.isGranted(context) }
    val localNetworkRationale = remember(refresh) { LocalNetworkPermission.shouldShowRationale(context) }
    val localNetworkView = LocalNetworkPermissionRules.view(
        sdkInt = Build.VERSION.SDK_INT,
        granted = localNetworkGranted,
        shouldShowRationale = localNetworkRationale,
        promptSeen = settings.localNetworkPermissionPromptSeen,
        requested = settings.localNetworkPermissionRequested,
    )

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh += 1
        if (granted) {
            graph.syncAlertService(graph.connectionStore.state.value.connections, resync = true)
        }
    }
    val nearbyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        refresh += 1
    }
    val localNetworkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        refresh += 1
    }

    val connections = connectionsFile.connections
    val state = SettingsUiState(
        themeMode = settings.themeMode,
        textSize = settings.textSize,
        workDetailsMode = settings.workDetails,
        collapseTiming = settings.collapseTiming,
        sendWhileWorking = settings.sendWhileWorking,
        foldedReplies = settings.foldedReplies,
        connections = connections,
        alertsSummary = AlertSettings.summary(connections),
        notificationsAllowed = notificationsAllowed,
        notificationsRequestable = notificationsRequestable,
        batteryOptimizationIgnored = batteryIgnored,
        showBatteryShortcut = AlertSettings.needsBatteryHint(connections, batteryIgnored),
        backgroundAlertsRunning = AlertSettings.shouldRunService(connections),
        localNetworkPermissionStatus = localNetworkView.status,
        nearbyPermissionStatus = nearbyView.status,
        sandboxPolicy = SandboxPolicyUi.from(
            connectionName = activeRuntime?.connection?.name ?: connectionsFile.active()?.name,
            phase = activePhase,
        ),
    )
    val actions = SettingsActions(
        onBack = onBack,
        onThemeChange = { mode -> scope.launch { graph.settingsStore.setThemeMode(mode) } },
        onTextSizeChange = { preset -> scope.launch { graph.settingsStore.setTextSize(preset) } },
        onWorkDetailsChange = { mode -> scope.launch { graph.settingsStore.setWorkDetails(mode) } },
        onCollapseTimingChange = { timing -> scope.launch { graph.settingsStore.setCollapseTiming(timing) } },
        onSendWhileWorkingChange = { mode -> scope.launch { graph.settingsStore.setSendWhileWorking(mode) } },
        onFoldedRepliesChange = { mode -> scope.launch { graph.settingsStore.setFoldedReplies(mode) } },
        onToggleAlerts = { id, enabled -> scope.launch { graph.connectionStore.setAlertsEnabled(id, enabled) } },
        onRequestNotifications = { showExplanation = true },
        onOpenNotificationSettings = { BatteryOptimization.openNotificationSettings(context) },
        onOpenBatterySettings = { BatteryOptimization.openSettings(context) },
        onStopAgentLan = { graph.stopAgentLan() },
        onAllowLocalNetwork = {
            val started = runCatching { localNetworkLauncher.launch(LocalNetworkPermission.PERMISSION) }.isSuccess
            if (started) {
                scope.launch {
                    graph.settingsStore.setLocalNetworkPermissionPromptSeen(true)
                    graph.settingsStore.setLocalNetworkPermissionRequested(true)
                }
            }
        },
        onOpenLocalNetworkSettings = { LocalNetworkPermission.openAppSettings(context) },
        onAllowNearby = {
            val started = runCatching { nearbyLauncher.launch(NearbyPermission.PERMISSION) }.isSuccess
            if (started) scope.launch { graph.settingsStore.setNearbyPermissionRequested(true) }
        },
        onOpenNearbySettings = { NearbyPermission.openAppSettings(context) },
    )

    BackHandler(onBack = onBack)
    SettingsContent(state = state, actions = actions)

    if (showExplanation) {
        AlertDialog(
            onDismissRequest = { showExplanation = false },
            title = { Text("Allow notifications?") },
            text = {
                Text(
                    "AgentLAN shows approvals, questions, finished runs and errors from your LAN hosts. " +
                        "Each notification includes the connection name, chat title, event kind and a short preview. " +
                        "PINs, session cookies and full transcripts are never included.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showExplanation = false
                    if (Build.VERSION.SDK_INT >= 33) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        BatteryOptimization.openNotificationSettings(context)
                    }
                }) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = { showExplanation = false }) { Text("Not now") }
            },
        )
    }
}
