package dev.agentlan.mobile.ui.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.alerts.AlertSettings
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the settings screen: theme override, notification
 * permission states, per-connection alert toggles, battery-optimization
 * shortcut and back navigation.
 */
@RunWith(AndroidJUnit4::class)
class SettingsContentTest {

    @get:Rule
    val rule = createComposeRule()

    private fun connection(
        id: String,
        name: String,
        alertsEnabled: Boolean = true,
        pinSaved: Boolean = true,
    ) = SavedConnection(
        id = id,
        name = name,
        host = "192.168.1.20",
        port = 3083,
        harness = "dsh",
        hostName = name,
        pinSaved = pinSaved,
        alertsEnabled = alertsEnabled,
    )

    private fun state(
        themeMode: ThemeMode = ThemeMode.SYSTEM,
        connections: List<SavedConnection> = listOf(
            connection("c1", "Desk DSH"),
            connection("c2", "Desk Pi", alertsEnabled = false),
        ),
        notificationsAllowed: Boolean = true,
        notificationsRequestable: Boolean = true,
        batteryOptimizationIgnored: Boolean = false,
        showBatteryShortcut: Boolean = AlertSettings.needsBatteryHint(connections, batteryOptimizationIgnored),
    ) = SettingsUiState(
        themeMode = themeMode,
        connections = connections,
        alertsSummary = AlertSettings.summary(connections),
        notificationsAllowed = notificationsAllowed,
        notificationsRequestable = notificationsRequestable,
        batteryOptimizationIgnored = batteryOptimizationIgnored,
        showBatteryShortcut = showBatteryShortcut,
    )

    private fun setContent(state: SettingsUiState, actions: SettingsActions = SettingsActions()) {
        rule.setContent { SettingsContent(state = state, actions = actions) }
    }

    @Test
    fun themeOptionsInvokeTheThemeCallback() {
        val changes = mutableListOf<ThemeMode>()
        setContent(state(themeMode = ThemeMode.SYSTEM), SettingsActions(onThemeChange = { changes.add(it) }))
        rule.onNodeWithText("System").assertExists()
        rule.onNodeWithText("Light").assertExists()
        rule.onNodeWithText("Dark").assertExists()
        rule.onNodeWithTag("theme-dark").performScrollTo().performClick()
        rule.onNodeWithTag("theme-light").performClick()
        rule.onNodeWithTag("theme-system").performClick()
        assertEquals(listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM), changes)
    }

    @Test
    fun perConnectionSwitchesShowCurrentStateAndInvokeToggles() {
        val toggles = mutableListOf<Pair<String, Boolean>>()
        val connections = listOf(
            connection("c1", "Desk DSH", alertsEnabled = true),
            connection("c2", "Desk Pi", alertsEnabled = false),
            connection("c3", "Pi Old", alertsEnabled = true, pinSaved = false),
        )
        setContent(state(connections = connections), SettingsActions(onToggleAlerts = { id, enabled -> toggles.add(id to enabled) }))
        rule.onNodeWithTag("alerts-summary").assertExists()
        rule.onNodeWithText(AlertSettings.summary(connections)).assertExists()
        rule.onNodeWithText("Desk DSH").assertExists()
        rule.onNodeWithText("Desk Pi").assertExists()
        rule.onNodeWithText("Pi Old").assertExists()
        rule.onNodeWithText("Alerts need a saved PIN for this host.").assertExists()

        rule.onNodeWithTag("alerts-toggle-c1").performScrollTo().performClick()
        rule.onNodeWithTag("alerts-toggle-c2").performScrollTo().performClick()
        assertEquals(listOf("c1" to false, "c2" to true), toggles)
    }

    @Test
    fun emptyConnectionsShowTheOffSummaryAndHint() {
        setContent(state(connections = emptyList()))
        rule.onNodeWithTag("alerts-summary").assertExists()
        rule.onNodeWithText("Background alerts are off. Turn on alerts for at least one connection.").assertExists()
        rule.onNodeWithText("Add a host connection first.").assertExists()
    }

    @Test
    fun deniedNotificationsOfferTheExplanationButtonAndSystemSettings() {
        var requests = 0
        var opened = 0
        setContent(
            state(notificationsAllowed = false, notificationsRequestable = true),
            SettingsActions(
                onRequestNotifications = { requests += 1 },
                onOpenNotificationSettings = { opened += 1 },
            ),
        )
        rule.onNodeWithText("Notifications are off.").assertExists()
        rule.onNodeWithText("never included", substring = true).assertExists()
        rule.onNodeWithTag("allow-notifications").performScrollTo().performClick()
        assertEquals(1, requests)
        rule.onNodeWithTag("open-notification-settings").performScrollTo().performClick()
        assertEquals(1, opened)
        rule.onNodeWithText("Open notification settings").assertExists()
    }

    @Test
    fun allowedNotificationsShowStatusAndHideTheAllowButton() {
        var opened = 0
        setContent(
            state(notificationsAllowed = true),
            SettingsActions(onOpenNotificationSettings = { opened += 1 }),
        )
        rule.onNodeWithText("Notifications are allowed.").assertExists()
        rule.onNodeWithTag("allow-notifications").assertDoesNotExist()
        rule.onNodeWithTag("open-notification-settings").performScrollTo().performClick()
        assertEquals(1, opened)
        rule.onNodeWithText("Notification settings").assertExists()
    }

    @Test
    fun deniedWithoutRuntimeRequestOnlyOffersSystemSettings() {
        setContent(state(notificationsAllowed = false, notificationsRequestable = false))
        rule.onNodeWithText("Notifications are off.").assertExists()
        rule.onNodeWithTag("allow-notifications").assertDoesNotExist()
        rule.onNodeWithTag("open-notification-settings").assertExists()
    }

    @Test
    fun batteryShortcutAppearsWhenAlertsRunWithoutBatteryExemption() {
        var batteryClicks = 0
        setContent(
            state(notificationsAllowed = true, batteryOptimizationIgnored = false),
            SettingsActions(onOpenBatterySettings = { batteryClicks += 1 }),
        )
        rule.onNodeWithText("Android may pause background alerts", substring = true).assertExists()
        rule.onNodeWithTag("battery-settings").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, batteryClicks)
    }

    @Test
    fun batteryOkMessageReplacesTheShortcutWhenOptimizationIsIgnored() {
        setContent(
            state(batteryOptimizationIgnored = true),
        )
        rule.onNodeWithTag("battery-settings").assertDoesNotExist()
        rule.onNodeWithTag("battery-ok").performScrollTo().assertExists()
        rule.onNodeWithText("Battery optimization is not restricting alerts.").assertExists()
    }

    @Test
    fun batteryShortcutHiddenWhenNoAlertsAreEligible() {
        val connections = listOf(connection("c1", "Desk DSH", alertsEnabled = false))
        setContent(state(connections = connections, batteryOptimizationIgnored = false))
        rule.onNodeWithTag("battery-settings").assertDoesNotExist()
        rule.onNodeWithText("Battery optimization only matters while alerts are on.").assertExists()
    }

    @Test
    fun backButtonInvokesTheCallback() {
        var backs = 0
        setContent(state(), SettingsActions(onBack = { backs += 1 }))
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun stateChangesRecomposeSummaryAndNotificationStatus() {
        val holder = mutableStateOf(state(notificationsAllowed = false, notificationsRequestable = true, connections = emptyList()))
        rule.setContent { SettingsContent(state = holder.value, actions = SettingsActions()) }
        rule.onNodeWithText("Notifications are off.").assertExists()
        rule.onNodeWithTag("allow-notifications").assertExists()

        holder.value = state(
            notificationsAllowed = true,
            connections = listOf(connection("c1", "Desk DSH")),
            showBatteryShortcut = false,
        )
        rule.waitForIdle()
        rule.onNodeWithText("Notifications are allowed.").assertExists()
        rule.onNodeWithTag("allow-notifications").assertDoesNotExist()
        rule.onNodeWithTag("alerts-summary").assertExists()
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("Desk DSH")).fetchSemanticsNodes().isNotEmpty())
    }
}
