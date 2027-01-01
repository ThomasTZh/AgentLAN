package dev.agentlan.mobile.ui.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.alerts.AlertSettings
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.ui.connect.LocalNetworkPermissionRules
import dev.agentlan.mobile.ui.connect.LocalNetworkPermissionStatus
import dev.agentlan.mobile.ui.connect.NearbyPermissionRules
import dev.agentlan.mobile.ui.connect.NearbyPermissionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the settings screen: theme override, whole-app text
 * size options and live preview, notification permission states,
 * per-connection alert toggles, battery-optimization shortcut and back
 * navigation.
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
        textSize: TextSizePreset = TextSizePreset.SMALL,
        workDetailsMode: WorkDetailsMode = WorkDetailsMode.DETAILED,
        collapseTiming: CollapseTiming = CollapseTiming.ON_COMPLETION,
        sendWhileWorking: FollowUpMode = FollowUpMode.QUEUE,
        foldedReplies: FoldedReplies = FoldedReplies.FINAL,
        connections: List<SavedConnection> = listOf(
            connection("c1", "Desk DSH"),
            connection("c2", "Desk Pi", alertsEnabled = false),
        ),
        notificationsAllowed: Boolean = true,
        notificationsRequestable: Boolean = true,
        batteryOptimizationIgnored: Boolean = false,
        showBatteryShortcut: Boolean = AlertSettings.needsBatteryHint(connections, batteryOptimizationIgnored),
        localNetworkPermissionStatus: LocalNetworkPermissionStatus = LocalNetworkPermissionStatus.NOT_APPLICABLE,
        nearbyPermissionStatus: NearbyPermissionStatus = NearbyPermissionStatus.NOT_APPLICABLE,
    ) = SettingsUiState(
        themeMode = themeMode,
        textSize = textSize,
        workDetailsMode = workDetailsMode,
        collapseTiming = collapseTiming,
        sendWhileWorking = sendWhileWorking,
        foldedReplies = foldedReplies,
        connections = connections,
        alertsSummary = AlertSettings.summary(connections),
        notificationsAllowed = notificationsAllowed,
        notificationsRequestable = notificationsRequestable,
        batteryOptimizationIgnored = batteryOptimizationIgnored,
        showBatteryShortcut = showBatteryShortcut,
        localNetworkPermissionStatus = localNetworkPermissionStatus,
        nearbyPermissionStatus = nearbyPermissionStatus,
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
    fun textSizeOptionsShowSmallNormalLargeAndInvokeTheCallback() {
        val changes = mutableListOf<TextSizePreset>()
        setContent(
            state(textSize = TextSizePreset.SMALL),
            SettingsActions(onTextSizeChange = { changes.add(it) }),
        )
        rule.onNodeWithTag("text-size-heading").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Choose how large text appears across AgentLAN. Small is the current default.")
            .assertExists()
        rule.onNodeWithTag("text-size-small").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("text-size-normal").assertExists()
        rule.onNodeWithTag("text-size-large").assertExists()
        rule.onNodeWithText("Small").assertExists()
        rule.onNodeWithText("Normal").assertExists()
        rule.onNodeWithText("Large").assertExists()

        rule.onNodeWithTag("text-size-normal").performClick()
        rule.onNodeWithTag("text-size-large").performClick()
        rule.onNodeWithTag("text-size-small").performClick()
        assertEquals(
            listOf(TextSizePreset.NORMAL, TextSizePreset.LARGE, TextSizePreset.SMALL),
            changes,
        )
    }

    @Test
    fun textSizePreviewReflectsTheSelectedPreset() {
        val holder = mutableStateOf(state(textSize = TextSizePreset.SMALL))
        rule.setContent { SettingsContent(state = holder.value, actions = SettingsActions()) }
        rule.onNodeWithTag("text-size-preview").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("text-size-preview-label").assertTextEquals("Preview · Small")
        rule.onNodeWithTag("text-size-preview-body").assertTextEquals("Chat text sample")
        rule.onNodeWithTag("text-size-preview-code").assertTextEquals("val textSize = \"Small\"")
        rule.onNodeWithTag("text-size-preview-caption")
            .assertTextEquals("Messages, lists, settings labels, dialogs and controls scale together.")

        holder.value = state(textSize = TextSizePreset.LARGE)
        rule.waitForIdle()
        rule.onNodeWithTag("text-size-preview-label").assertTextEquals("Preview · Large")
        rule.onNodeWithTag("text-size-preview-code").assertTextEquals("val textSize = \"Large\"")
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
        rule.onNodeWithTag("background-status").assertExists()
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
        rule.onNodeWithTag("background-status").assertExists()
        rule.onNodeWithText("Background alerts are off.").assertExists()
        rule.onNodeWithText("Add a host connection first.").assertExists()
        rule.onNodeWithTag("stop-agentlan").assertDoesNotExist()
    }

    @Test
    fun backgroundSectionShowsRunningStatusSupportAndStopAction() {
        var stops = 0
        setContent(
            state(
                connections = listOf(
                    connection("c1", "Desk DSH"),
                    connection("c2", "Desk Pi", alertsEnabled = false),
                ),
            ),
            SettingsActions(onStopAgentLan = { stops += 1 }),
        )
        rule.onNodeWithText("Background").assertExists()
        rule.onNodeWithTag("background-status").assertExists()
        rule.onNodeWithText("Background alerts are running for 1 connection.").assertExists()
        rule.onNodeWithText(
            "Going back or pressing Home keeps alerts running. " +
                "Swiping AgentLAN away from Recents stops it.",
        ).assertExists()
        rule.onNodeWithText(
            "Stopping turns off background alerts and closes all connections. " +
                "AgentLAN stays stopped until you open it again.",
        ).assertExists()
        rule.onNodeWithText("Stop AgentLAN").assertExists()
        rule.onNodeWithTag("stop-agentlan").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, stops)
    }

    @Test
    fun backgroundStatusUsesCorrectPluralAndStopIsShownWhileRunning() {
        var stops = 0
        setContent(
            state(
                connections = listOf(
                    connection("c1", "Desk DSH"),
                    connection("c2", "Desk Pi"),
                ),
            ),
            SettingsActions(onStopAgentLan = { stops += 1 }),
        )
        rule.onNodeWithText("Background alerts are running for 2 connections.").assertExists()
        rule.onNodeWithTag("stop-agentlan").performScrollTo().performClick()
        assertEquals(1, stops)
    }

    @Test
    fun stopActionIsHiddenWhenNoConnectionCanRunBackgroundAlerts() {
        setContent(
            state(
                connections = listOf(
                    connection("c1", "Desk DSH", alertsEnabled = false),
                    connection("c2", "Pi Old", alertsEnabled = true, pinSaved = false),
                ),
            ),
            SettingsActions(onStopAgentLan = { }),
        )
        rule.onNodeWithText("Background alerts are off.").assertExists()
        rule.onNodeWithTag("stop-agentlan").assertDoesNotExist()
        rule.onNodeWithText("Stop AgentLAN").assertDoesNotExist()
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
        rule.onNodeWithTag("background-status").assertExists()
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("Desk DSH")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun chatDisplayRowsShowDshLabelsDescriptionsAndDefaults() {
        setContent(state())
        rule.onNodeWithText("Chat display").assertExists()
        rule.onNodeWithText("Work details").assertExists()
        rule.onNodeWithText("Choose how much detail to show for tool calls").assertExists()
        rule.onNodeWithTag("work-details-row").assertExists()
        rule.onNodeWithTag("work-details-value").assertTextEquals("Detailed")
        rule.onNodeWithText("When to Collapse Work Details").assertExists()
        rule.onNodeWithText("Choose when to automatically collapse work details").assertExists()
        rule.onNodeWithTag("collapse-timing-row").assertExists()
        rule.onNodeWithTag("collapse-timing-value").assertTextEquals("On completion")
    }

    @Test
    fun workDetailsPickerListsAllFourOptionsAndSavesImmediately() {
        val changes = mutableListOf<WorkDetailsMode>()
        setContent(state(), SettingsActions(onWorkDetailsChange = { changes.add(it) }))
        rule.onNodeWithTag("work-details-row").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-option-compact").assertExists()
        rule.onNodeWithTag("work-details-option-standard").assertExists()
        rule.onNodeWithTag("work-details-option-detailed").assertExists()
        rule.onNodeWithTag("work-details-option-verbose").assertExists()
        rule.onNodeWithText("Compact").assertExists()
        rule.onNodeWithText("Standard").assertExists()
        rule.onNodeWithText("Verbose").assertExists()
        rule.onNodeWithTag("work-details-option-verbose").performClick()
        rule.waitForIdle()
        assertEquals(listOf(WorkDetailsMode.VERBOSE), changes)
        rule.onNodeWithTag("work-details-option-verbose").assertDoesNotExist()
    }

    @Test
    fun collapseTimingPickerListsBothOptionsAndSavesImmediately() {
        val changes = mutableListOf<CollapseTiming>()
        setContent(state(), SettingsActions(onCollapseTimingChange = { changes.add(it) }))
        rule.onNodeWithTag("collapse-timing-row").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("collapse-timing-option-completion").assertExists()
        rule.onNodeWithTag("collapse-timing-option-next-input").assertExists()
        rule.onNodeWithText("On next message").assertExists()
        rule.onNodeWithTag("collapse-timing-option-next-input").performClick()
        rule.waitForIdle()
        assertEquals(listOf(CollapseTiming.ON_NEXT_MESSAGE), changes)
        rule.onNodeWithTag("collapse-timing-option-next-input").assertDoesNotExist()
    }

    @Test
    fun pickerSelectionWithNonDefaultInitialValuesAndStateRecomposition() {
        val holder = mutableStateOf(state(workDetailsMode = WorkDetailsMode.COMPACT, collapseTiming = CollapseTiming.ON_NEXT_MESSAGE))
        val changes = mutableListOf<WorkDetailsMode>()
        rule.setContent {
            SettingsContent(
                state = holder.value,
                actions = SettingsActions(onWorkDetailsChange = { changes.add(it) }),
            )
        }
        rule.onNodeWithTag("work-details-value").performScrollTo().assertTextEquals("Compact")
        rule.onNodeWithTag("collapse-timing-value").assertTextEquals("On next message")
        rule.onNodeWithTag("work-details-row").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-option-standard").performClick()
        rule.waitForIdle()
        assertEquals(listOf(WorkDetailsMode.STANDARD), changes)
        holder.value = state(workDetailsMode = WorkDetailsMode.STANDARD)
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-value").assertTextEquals("Standard")
    }

    @Test
    fun sendWhileWorkingRowShowsQueueDefaultAndPickerSavesImmediately() {
        val changes = mutableListOf<FollowUpMode>()
        setContent(state(), SettingsActions(onSendWhileWorkingChange = { changes.add(it) }))
        rule.onNodeWithText("Composer").assertExists()
        rule.onNodeWithText("Send while working").assertExists()
        rule.onNodeWithText(
            "Queue sends after the current reply; Steer redirects the running reply now. Long-press Send to choose for one message.",
        ).assertExists()
        rule.onNodeWithTag("send-while-working-row").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("send-while-working-value").assertTextEquals("Queue")

        rule.onNodeWithTag("send-while-working-row").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("send-while-working-option-queue").assertExists()
        rule.onNodeWithTag("send-while-working-option-steer").assertExists()
        rule.onNodeWithTag("send-while-working-option-steer").performClick()
        rule.waitForIdle()
        assertEquals(listOf(FollowUpMode.STEER), changes)
        rule.onNodeWithTag("send-while-working-option-steer").assertDoesNotExist()
    }

    @Test
    fun sendWhileWorkingRowShowsTheSelectedSteerValue() {
        setContent(state(sendWhileWorking = FollowUpMode.STEER))
        rule.onNodeWithTag("send-while-working-value").performScrollTo().assertTextEquals("Steer")
        rule.onNodeWithTag("send-while-working-row").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("send-while-working-option-queue").assertExists()
        rule.onNodeWithTag("send-while-working-option-steer").assertExists()
        rule.onNodeWithTag("send-while-working-option-queue").performClick()
        rule.waitForIdle()
    }

    @Test
    fun repliesAfterCollapseRowShowsFinalAnswerOnlyDefaultAndPickerSavesImmediately() {
        val changes = mutableListOf<FoldedReplies>()
        setContent(state(), SettingsActions(onFoldedRepliesChange = { changes.add(it) }))
        rule.onNodeWithText("Replies After Collapse").assertExists()
        rule.onNodeWithText(
            "Choose which assistant replies stay visible when work details collapse",
        ).assertExists()
        rule.onNodeWithTag("folded-replies-row").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("folded-replies-value").assertTextEquals("Final answer only")

        rule.onNodeWithTag("folded-replies-row").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("folded-replies-option-all").assertExists()
        rule.onNodeWithTag("folded-replies-option-final").assertExists()
        rule.onNodeWithTag("folded-replies-option-all").performClick()
        rule.waitForIdle()
        assertEquals(listOf(FoldedReplies.ALL), changes)
        rule.onNodeWithTag("folded-replies-option-all").assertDoesNotExist()
    }

    @Test
    fun repliesAfterCollapseRowShowsAllRepliesAndIsHiddenInVerbose() {
        val holder = mutableStateOf(state(foldedReplies = FoldedReplies.ALL, workDetailsMode = WorkDetailsMode.DETAILED))
        rule.setContent { SettingsContent(state = holder.value, actions = SettingsActions()) }
        rule.onNodeWithTag("folded-replies-value").performScrollTo().assertTextEquals("All replies")

        holder.value = state(foldedReplies = FoldedReplies.ALL, workDetailsMode = WorkDetailsMode.VERBOSE)
        rule.waitForIdle()
        rule.onNodeWithTag("folded-replies-row").assertDoesNotExist()
        // The saved value is kept; leaving Verbose shows it again.
        holder.value = state(foldedReplies = FoldedReplies.ALL, workDetailsMode = WorkDetailsMode.DETAILED)
        rule.waitForIdle()
        rule.onNodeWithTag("folded-replies-value").performScrollTo().assertTextEquals("All replies")
    }

    @Test
    fun nearbySectionShowsAllowedStatusWithoutAnyAction() {
        setContent(state(nearbyPermissionStatus = NearbyPermissionStatus.GRANTED))
        rule.onNodeWithText("Nearby devices").assertExists()
        rule.onNodeWithTag("nearby-status").assertExists()
        rule.onNodeWithText(NearbyPermissionRules.SETTINGS_STATUS_ALLOWED).assertExists()
        rule.onNodeWithText(NearbyPermissionRules.SETTINGS_DESCRIPTION).assertExists()
        rule.onNodeWithTag("nearby-allow").assertDoesNotExist()
        rule.onNodeWithTag("nearby-open-settings").assertDoesNotExist()
    }

    @Test
    fun nearbySectionOffersAllowWhileThePermissionIsRequestable() {
        var allows = 0
        setContent(
            state(nearbyPermissionStatus = NearbyPermissionStatus.DISMISSED),
            SettingsActions(onAllowNearby = { allows += 1 }),
        )
        rule.onNodeWithTag("nearby-status").assertExists()
        rule.onNodeWithText(NearbyPermissionRules.SETTINGS_STATUS_OFF).assertExists()
        rule.onNodeWithText("Allow nearby devices").assertExists()
        rule.onNodeWithTag("nearby-allow").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, allows)
        rule.onNodeWithTag("nearby-open-settings").assertDoesNotExist()
    }

    @Test
    fun nearbySectionOffersOpenSettingsWhenPermanentlyDenied() {
        var opened = 0
        setContent(
            state(nearbyPermissionStatus = NearbyPermissionStatus.DENIED_PERMANENTLY),
            SettingsActions(onOpenNearbySettings = { opened += 1 }),
        )
        rule.onNodeWithText(NearbyPermissionRules.SETTINGS_STATUS_OFF).assertExists()
        rule.onNodeWithText("Open settings").assertExists()
        rule.onNodeWithTag("nearby-open-settings").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, opened)
        rule.onNodeWithTag("nearby-allow").assertDoesNotExist()
    }

    @Test
    fun nearbySectionShowsNotApplicableOnOlderAndroidWithoutActions() {
        setContent(state(nearbyPermissionStatus = NearbyPermissionStatus.NOT_APPLICABLE))
        rule.onNodeWithTag("nearby-status").assertExists()
        rule.onNodeWithText(NearbyPermissionRules.SETTINGS_STATUS_NOT_APPLICABLE).assertExists()
        rule.onNodeWithText(NearbyPermissionRules.SETTINGS_DESCRIPTION).assertExists()
        rule.onNodeWithTag("nearby-allow").assertDoesNotExist()
        rule.onNodeWithTag("nearby-open-settings").assertDoesNotExist()
    }

    @Test
    fun localNetworkSectionShowsAllowedStatusWithoutAnyAction() {
        setContent(state(localNetworkPermissionStatus = LocalNetworkPermissionStatus.GRANTED))
        rule.onNodeWithText("Local network").assertExists()
        rule.onNodeWithTag("local-network-status").assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.SETTINGS_STATUS_ALLOWED).assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.SETTINGS_DESCRIPTION).assertExists()
        rule.onNodeWithTag("local-network-allow").assertDoesNotExist()
        rule.onNodeWithTag("local-network-open-settings").assertDoesNotExist()
    }

    @Test
    fun localNetworkSectionOffersAllowWhileThePermissionIsRequestable() {
        var allows = 0
        setContent(
            state(localNetworkPermissionStatus = LocalNetworkPermissionStatus.DISMISSED),
            SettingsActions(onAllowLocalNetwork = { allows += 1 }),
        )
        rule.onNodeWithTag("local-network-status").assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.SETTINGS_STATUS_OFF).assertExists()
        rule.onNodeWithText("Allow local network").assertExists()
        rule.onNodeWithTag("local-network-allow").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, allows)
        rule.onNodeWithTag("local-network-open-settings").assertDoesNotExist()
    }

    @Test
    fun localNetworkSectionOffersOpenSettingsWhenPermanentlyDenied() {
        var opened = 0
        setContent(
            state(localNetworkPermissionStatus = LocalNetworkPermissionStatus.DENIED_PERMANENTLY),
            SettingsActions(onOpenLocalNetworkSettings = { opened += 1 }),
        )
        rule.onNodeWithText(LocalNetworkPermissionRules.SETTINGS_STATUS_OFF).assertExists()
        rule.onNodeWithTag("local-network-open-settings").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, opened)
        rule.onNodeWithTag("local-network-allow").assertDoesNotExist()
    }

    @Test
    fun localNetworkSectionShowsNotApplicableOnOlderAndroidWithoutActions() {
        setContent(state(localNetworkPermissionStatus = LocalNetworkPermissionStatus.NOT_APPLICABLE))
        rule.onNodeWithTag("local-network-status").assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.SETTINGS_STATUS_NOT_APPLICABLE).assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.SETTINGS_DESCRIPTION).assertExists()
        rule.onNodeWithTag("local-network-allow").assertDoesNotExist()
        rule.onNodeWithTag("local-network-open-settings").assertDoesNotExist()
    }
}
