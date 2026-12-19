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
import kotlinx.coroutines.launch

/**
 * Settings container: theme override, notification permission flow (clear
 * explanation dialog before the system prompt, shortcut to system settings),
 * per-connection alert toggles and the battery-optimization shortcut.
 *
 * Toggling alerts updates the connection store; the alert service follows the
 * saved connections automatically. Granting notification permission triggers
 * an alert resync so pending interactions are posted immediately.
 */
@Composable
fun SettingsScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settingsStore.state.collectAsStateWithLifecycle()
    val connectionsFile by graph.connectionStore.state.collectAsStateWithLifecycle()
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

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh += 1
        if (granted) {
            graph.syncAlertService(graph.connectionStore.state.value.connections, resync = true)
        }
    }

    val connections = connectionsFile.connections
    val state = SettingsUiState(
        themeMode = settings.themeMode,
        connections = connections,
        alertsSummary = AlertSettings.summary(connections),
        notificationsAllowed = notificationsAllowed,
        notificationsRequestable = notificationsRequestable,
        batteryOptimizationIgnored = batteryIgnored,
        showBatteryShortcut = AlertSettings.needsBatteryHint(connections, batteryIgnored),
    )
    val actions = SettingsActions(
        onBack = onBack,
        onThemeChange = { mode -> scope.launch { graph.settingsStore.setThemeMode(mode) } },
        onToggleAlerts = { id, enabled -> scope.launch { graph.connectionStore.setAlertsEnabled(id, enabled) } },
        onRequestNotifications = { showExplanation = true },
        onOpenNotificationSettings = { BatteryOptimization.openNotificationSettings(context) },
        onOpenBatterySettings = { BatteryOptimization.openSettings(context) },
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
