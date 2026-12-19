package dev.agentlan.mobile.ui.settings

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.ThemeMode

/** Everything the settings screen renders; produced by [SettingsScreen]. */
data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val connections: List<SavedConnection> = emptyList(),
    val alertsSummary: String = "",
    val notificationsAllowed: Boolean = true,
    val notificationsRequestable: Boolean = true,
    val batteryOptimizationIgnored: Boolean = false,
    val showBatteryShortcut: Boolean = false,
)

/** Callbacks for the settings screen. */
data class SettingsActions(
    val onBack: () -> Unit = {},
    val onThemeChange: (ThemeMode) -> Unit = {},
    val onToggleAlerts: (String, Boolean) -> Unit = { _, _ -> },
    val onRequestNotifications: () -> Unit = {},
    val onOpenNotificationSettings: () -> Unit = {},
    val onOpenBatterySettings: () -> Unit = {},
)
