package dev.agentlan.mobile.ui.settings

import dev.agentlan.mobile.alerts.AlertSettings
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.ui.connect.LocalNetworkPermissionStatus
import dev.agentlan.mobile.ui.connect.NearbyPermissionStatus
import dev.agentlan.mobile.ui.sandbox.SandboxPolicyUi

/** Everything the settings screen renders; produced by [SettingsScreen]. */
data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Device-local whole-app text-size preset (default Small, the current size). */
    val textSize: TextSizePreset = TextSizePreset.SMALL,
    /** Device-local Work details mode (default Detailed). */
    val workDetailsMode: WorkDetailsMode = WorkDetailsMode.DETAILED,
    /** Device-local When to Collapse Work Details timing (default On completion). */
    val collapseTiming: CollapseTiming = CollapseTiming.ON_COMPLETION,
    /** Device-local normal Send while a run is active (v1.6.1, default Queue). */
    val sendWhileWorking: FollowUpMode = FollowUpMode.QUEUE,
    /** Device-local Replies After Collapse setting (v1.6.1, default Final answer only). */
    val foldedReplies: FoldedReplies = FoldedReplies.FINAL,
    val connections: List<SavedConnection> = emptyList(),
    val alertsSummary: String = "",
    val notificationsAllowed: Boolean = true,
    val notificationsRequestable: Boolean = true,
    val batteryOptimizationIgnored: Boolean = false,
    val showBatteryShortcut: Boolean = false,
    /** True while at least one connection is eligible for the background alert service. */
    val backgroundAlertsRunning: Boolean = AlertSettings.shouldRunService(connections),
    /** Android 17+ local-network access permission state (API 37+ runtime grant; not applicable below). */
    val localNetworkPermissionStatus: LocalNetworkPermissionStatus = LocalNetworkPermissionStatus.NOT_APPLICABLE,
    /** Nearby-devices discovery permission state (API 33+ runtime grant; not applicable below). */
    val nearbyPermissionStatus: NearbyPermissionStatus = NearbyPermissionStatus.NOT_APPLICABLE,
    /** Read-only sandbox policy state of the active host connection. */
    val sandboxPolicy: SandboxPolicyUi = SandboxPolicyUi(),
)

/** Callbacks for the settings screen. */
data class SettingsActions(
    val onBack: () -> Unit = {},
    val onThemeChange: (ThemeMode) -> Unit = {},
    /** Save and apply the selected whole-app text-size preset immediately. */
    val onTextSizeChange: (TextSizePreset) -> Unit = {},
    /** Save the selected Work details mode immediately. */
    val onWorkDetailsChange: (WorkDetailsMode) -> Unit = {},
    /** Save the selected When to Collapse Work Details timing immediately. */
    val onCollapseTimingChange: (CollapseTiming) -> Unit = {},
    /** Save the selected Send while working mode immediately. */
    val onSendWhileWorkingChange: (FollowUpMode) -> Unit = {},
    /** Save the selected Replies After Collapse mode immediately. */
    val onFoldedRepliesChange: (FoldedReplies) -> Unit = {},
    val onToggleAlerts: (String, Boolean) -> Unit = { _, _ -> },
    val onRequestNotifications: () -> Unit = {},
    val onOpenNotificationSettings: () -> Unit = {},
    val onOpenBatterySettings: () -> Unit = {},
    /** Complete stop: background alerts, connections, pending alerts and the app task. */
    val onStopAgentLan: () -> Unit = {},
    /** Launch the Android 17+ local-network permission request (API 37+). */
    val onAllowLocalNetwork: () -> Unit = {},
    /** Open the app's Android settings page to turn local-network access on. */
    val onOpenLocalNetworkSettings: () -> Unit = {},
    /** Launch the nearby-devices permission request (API 33+). */
    val onAllowNearby: () -> Unit = {},
    /** Open the app's Android settings page to turn the nearby-devices permission on. */
    val onOpenNearbySettings: () -> Unit = {},
)
