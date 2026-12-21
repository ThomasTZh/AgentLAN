package dev.agentlan.mobile.ui.connect

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.discovery.DiscoveredHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the Connect screen permission and discovery states:
 * first-run rationale (Allow / Not now), denied and permanently-denied inline
 * banners, not-applicable API 29-32 state, discovery button labels, empty and
 * error notices and discovered-host results.
 */
@RunWith(AndroidJUnit4::class)
class ConnectContentTest {

    @get:Rule
    val rule = createComposeRule()

    private fun firstRunView() = NearbyPermissionRules.view(
        sdkInt = 35, granted = false, shouldShowRationale = false, promptSeen = false, requested = false,
    )

    private fun deniedView() = NearbyPermissionRules.view(
        sdkInt = 35, granted = false, shouldShowRationale = true, promptSeen = true, requested = true,
    )

    private fun permanentlyDeniedView() = NearbyPermissionRules.view(
        sdkInt = 35, granted = false, shouldShowRationale = false, promptSeen = true, requested = true,
    )

    private fun notApplicableView() = NearbyPermissionRules.view(
        sdkInt = 29, granted = false, shouldShowRationale = false, promptSeen = false, requested = false,
    )

    private fun localFirstRunView() = LocalNetworkPermissionRules.view(
        sdkInt = 37, granted = false, shouldShowRationale = false, promptSeen = false, requested = false,
    )

    private fun localDeniedView() = LocalNetworkPermissionRules.view(
        sdkInt = 37, granted = false, shouldShowRationale = true, promptSeen = true, requested = true,
    )

    private fun localPermanentlyDeniedView() = LocalNetworkPermissionRules.view(
        sdkInt = 37, granted = false, shouldShowRationale = false, promptSeen = true, requested = true,
    )

    private fun localNotApplicableView() = LocalNetworkPermissionRules.view(
        sdkInt = 29, granted = false, shouldShowRationale = false, promptSeen = false, requested = false,
    )

    private fun state(
        nearby: NearbyPermissionView = NearbyPermissionView(),
        rationaleVisible: Boolean = false,
        requestInFlight: Boolean = false,
        discovering: Boolean = false,
        searchCompleted: Boolean = false,
        discovered: List<DiscoveredHost> = emptyList(),
        discoveryNotice: String? = null,
        busy: Boolean = false,
        localNetwork: LocalNetworkPermissionView = LocalNetworkPermissionView(),
        localRationaleVisible: Boolean = false,
        localRequestInFlight: Boolean = false,
    ) = ConnectUiState(
        nearby = nearby,
        rationaleVisible = rationaleVisible,
        requestInFlight = requestInFlight,
        discovering = discovering,
        searchCompleted = searchCompleted,
        discovered = discovered,
        discoveryNotice = discoveryNotice,
        busy = busy,
        localNetwork = localNetwork,
        localRationaleVisible = localRationaleVisible,
        localRequestInFlight = localRequestInFlight,
    )

    private fun setContent(state: ConnectUiState, actions: ConnectActions = ConnectActions()) {
        rule.setContent { ConnectContent(state = state, actions = actions) }
    }

    @Test
    fun firstRunRationaleShowsExactCopyAndHandlesAllowAndNotNow() {
        var allows = 0
        var dismisses = 0
        setContent(
            state(nearby = firstRunView(), rationaleVisible = true),
            ConnectActions(
                onRationaleAllow = { allows += 1 },
                onRationaleDismiss = { dismisses += 1 },
            ),
        )
        rule.onNodeWithTag("nearby-rationale").assertExists()
        rule.onNodeWithText("Allow nearby devices").assertExists()
        rule.onNodeWithText(
            "AgentLAN uses nearby devices to find AgentLAN hosts on the same Wi-Fi. " +
                "It does not track your location and sends nothing off this network.",
        ).assertExists()
        rule.onNodeWithText("Allow").assertExists()
        rule.onNodeWithText("Not now").assertExists()
        rule.onNodeWithTag("nearby-not-now").performClick()
        assertEquals(1, dismisses)
        assertEquals(0, allows)
        rule.onNodeWithTag("nearby-allow").performClick()
        assertEquals(1, allows)
        assertEquals(1, dismisses)
    }

    @Test
    fun deniedBannerOffersAllowNearbyDevices() {
        var allows = 0
        setContent(
            state(nearby = deniedView()),
            ConnectActions(onDeniedAllow = { allows += 1 }),
        )
        rule.onNodeWithTag("nearby-denied-banner").assertExists()
        rule.onNodeWithText(NearbyPermissionRules.DENIED_BANNER).assertExists()
        rule.onNodeWithText("Allow nearby devices").assertExists()
        rule.onNodeWithTag("nearby-allow").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, allows)
        rule.onNodeWithTag("nearby-rationale").assertDoesNotExist()
    }

    @Test
    fun deniedBannerIsHiddenWhileTheRationaleIsShownAgain() {
        setContent(
            state(nearby = deniedView(), rationaleVisible = true),
            ConnectActions(onDeniedAllow = { }),
        )
        // Only one nearby-allow node exists: the rationale's Allow button.
        rule.onNodeWithTag("nearby-rationale").assertExists()
        rule.onNodeWithTag("nearby-denied-banner").assertDoesNotExist()
        rule.onNodeWithTag("nearby-allow").assertExists()
        rule.onNodeWithText(NearbyPermissionRules.RATIONALE_TITLE).assertExists()
    }

    @Test
    fun permanentlyDeniedBannerOffersOpenSettings() {
        var opened = 0
        setContent(
            state(nearby = permanentlyDeniedView()),
            ConnectActions(onOpenNearbySettings = { opened += 1 }),
        )
        rule.onNodeWithTag("nearby-denied-banner").assertExists()
        rule.onNodeWithText(NearbyPermissionRules.PERMANENTLY_DENIED_BANNER).assertExists()
        rule.onNodeWithText("Open settings").assertExists()
        rule.onNodeWithTag("nearby-open-settings").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun deniedPermissionKeepsManualAndQrEntryActive() {
        var scans = 0
        val manual = mutableListOf<Pair<String, String>>()
        setContent(
            state(nearby = deniedView()),
            ConnectActions(
                onScan = { scans += 1 },
                onOpenManual = { host, port -> manual.add(host to port) },
            ),
        )
        rule.onNodeWithText("Scan pairing code").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, scans)
        rule.onNodeWithText("Enter address and PIN").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("" to "3083"), manual)
        // The denied banner remains visible and no permission dialog is launched by these paths.
        rule.onNodeWithTag("nearby-denied-banner").assertExists()
    }

    @Test
    fun notApplicableAndroidVersionShowsNoRationaleOrBannerAndSearchesNormally() {
        var searches = 0
        setContent(
            state(nearby = notApplicableView()),
            ConnectActions(onSearch = { searches += 1 }),
        )
        rule.onNodeWithTag("nearby-rationale").assertDoesNotExist()
        rule.onNodeWithTag("nearby-denied-banner").assertDoesNotExist()
        rule.onNodeWithText("Find hosts on Wi-Fi").assertExists()
        rule.onNodeWithTag("find-hosts").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, searches)
    }

    @Test
    fun discoveryButtonShowsSearchingAndIsDisabledAgainstDuplicateStarts() {
        setContent(
            state(nearby = notApplicableView(), discovering = true),
            ConnectActions(onSearch = { }),
        )
        rule.onNodeWithText("Searching this Wi-Fi…").assertExists()
        rule.onNodeWithTag("find-hosts").assertIsNotEnabled()
    }

    @Test
    fun emptyResultShowsExactNoticeAndSearchAgainLabel() {
        setContent(
            state(discoveryNotice = NearbyPermissionRules.EMPTY_RESULT, searchCompleted = true),
        )
        rule.onNodeWithTag("discovery-error").performScrollTo().assertExists()
        rule.onNodeWithText(NearbyPermissionRules.EMPTY_RESULT).assertExists()
        rule.onNodeWithText("Search again").assertExists()
        rule.onNodeWithText("Find hosts on Wi-Fi").assertDoesNotExist()
    }

    @Test
    fun discoveryFailureShowsMappedErrorAndKeepsSearchAgainAvailable() {
        var searches = 0
        setContent(
            state(discoveryNotice = "Wi-Fi discovery failed (code 3).", searchCompleted = true),
            ConnectActions(onSearch = { searches += 1 }),
        )
        rule.onNodeWithTag("discovery-error").assertExists()
        rule.onNodeWithText("Wi-Fi discovery failed (code 3).").assertExists()
        rule.onNodeWithTag("find-hosts").performScrollTo().performClick()
        assertEquals(1, searches)
    }

    @Test
    fun discoveredHostsAreDeduplicatedCardsThatPrefillManualEntry() {
        val opened = mutableListOf<Pair<String, String>>()
        val hosts = listOf(
            DiscoveredHost(
                host = "192.168.1.20",
                port = 3083,
                serviceName = "Desk DSH._agentlan._tcp.local.",
                displayName = "Desk DSH",
                harnessHint = "dsh",
            ),
            DiscoveredHost(
                host = "192.168.1.20",
                port = 7691,
                serviceName = "Desk Pi._agentlan._tcp.local.",
                displayName = "Desk Pi",
                harnessHint = "pi",
            ),
        )
        setContent(
            state(nearby = notApplicableView(), discovered = hosts, searchCompleted = true),
            ConnectActions(onOpenManual = { host, port -> opened.add(host to port) }),
        )
        rule.onNodeWithTag("discovery-result-192.168.1.20:3083").assertExists()
        rule.onNodeWithTag("discovery-result-192.168.1.20:7691").assertExists()
        rule.onNodeWithText("Desk DSH").assertExists()
        rule.onNodeWithText("Desk Pi").assertExists()
        rule.onNodeWithText("192.168.1.20:3083 · DSH", substring = true).assertExists()
        rule.onNodeWithTag("discovery-result-192.168.1.20:7691").performScrollTo().performClick()
        assertEquals(listOf("192.168.1.20" to "7691"), opened)
    }

    // ---- Android 17+ local-network permission -------------------------------

    @Test
    fun localNetworkFirstRunRationaleShowsCopyAndHandlesAllowAndNotNow() {
        var allows = 0
        var dismisses = 0
        setContent(
            state(localNetwork = localFirstRunView(), localRationaleVisible = true),
            ConnectActions(
                onLocalRationaleAllow = { allows += 1 },
                onLocalRationaleDismiss = { dismisses += 1 },
            ),
        )
        rule.onNodeWithTag("local-network-rationale").assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.RATIONALE_TITLE).assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.RATIONALE_BODY).assertExists()
        rule.onNodeWithText("Allow").assertExists()
        rule.onNodeWithText("Not now").assertExists()
        rule.onNodeWithTag("nearby-rationale").assertDoesNotExist()
        rule.onNodeWithTag("local-network-not-now").performClick()
        assertEquals(1, dismisses)
        assertEquals(0, allows)
        rule.onNodeWithTag("local-network-allow").performClick()
        assertEquals(1, allows)
        assertEquals(1, dismisses)
    }

    @Test
    fun localNetworkDeniedBannerOffersAllowAndSettingsRecovery() {
        var allows = 0
        setContent(
            state(localNetwork = localDeniedView()),
            ConnectActions(onLocalDeniedAllow = { allows += 1 }),
        )
        rule.onNodeWithTag("local-network-denied-banner").assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.DENIED_BANNER).assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.DENIED_ACTION).assertExists()
        rule.onNodeWithTag("local-network-allow").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, allows)
        rule.onNodeWithTag("local-network-rationale").assertDoesNotExist()
        rule.onNodeWithTag("local-network-open-settings").assertDoesNotExist()
    }

    @Test
    fun localNetworkPermanentlyDeniedBannerOpensAndroidSettings() {
        var opened = 0
        setContent(
            state(localNetwork = localPermanentlyDeniedView()),
            ConnectActions(onOpenLocalNetworkSettings = { opened += 1 }),
        )
        rule.onNodeWithTag("local-network-denied-banner").assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.PERMANENTLY_DENIED_BANNER).assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.PERMANENTLY_DENIED_ACTION).assertExists()
        rule.onNodeWithTag("local-network-open-settings").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, opened)
        rule.onNodeWithTag("local-network-allow").assertDoesNotExist()
    }

    @Test
    fun localNetworkBannerIsHiddenWhileItsRationaleIsShown() {
        setContent(
            state(localNetwork = localDeniedView(), localRationaleVisible = true),
            ConnectActions(),
        )
        rule.onNodeWithTag("local-network-rationale").assertExists()
        rule.onNodeWithTag("local-network-denied-banner").assertDoesNotExist()
        // Only one allow action exists, inside the rationale dialog.
        rule.onNodeWithTag("local-network-allow").assertExists()
        rule.onNodeWithText(LocalNetworkPermissionRules.RATIONALE_TITLE).assertExists()
    }

    @Test
    fun localNetworkDeniedKeepsManualAndQrEntryActive() {
        var scans = 0
        val manual = mutableListOf<Pair<String, String>>()
        setContent(
            state(nearby = notApplicableView(), localNetwork = localDeniedView()),
            ConnectActions(
                onScan = { scans += 1 },
                onOpenManual = { host, port -> manual.add(host to port) },
            ),
        )
        rule.onNodeWithText("Scan pairing code").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, scans)
        rule.onNodeWithText("Enter address and PIN").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("" to "3083"), manual)
        // The Android 17 banner remains visible as clear recovery guidance.
        rule.onNodeWithTag("local-network-denied-banner").assertExists()
    }

    @Test
    fun localNetworkDeniedFindHostsRemainsAvailableForThePermissionFlow() {
        var searches = 0
        setContent(
            state(localNetwork = localDeniedView()),
            ConnectActions(onSearch = { searches += 1 }),
        )
        rule.onNodeWithTag("local-network-denied-banner").assertExists()
        rule.onNodeWithTag("find-hosts").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, searches)
    }

    @Test
    fun allowedLocalNetworkOnAndroid17ShowsNoPermissionUi() {
        setContent(
            state(
                nearby = notApplicableView(),
                localNetwork = LocalNetworkPermissionRules.view(
                    sdkInt = 37, granted = true, shouldShowRationale = false, promptSeen = false, requested = false,
                ),
            ),
            ConnectActions(),
        )
        rule.onNodeWithTag("local-network-rationale").assertDoesNotExist()
        rule.onNodeWithTag("local-network-denied-banner").assertDoesNotExist()
        rule.onNodeWithText("Find hosts on Wi-Fi").assertExists()
    }

    @Test
    fun localNetworkNotApplicableOnOlderAndroidShowsNoPermissionUi() {
        setContent(
            state(nearby = notApplicableView(), localNetwork = localNotApplicableView()),
            ConnectActions(),
        )
        rule.onNodeWithTag("local-network-rationale").assertDoesNotExist()
        rule.onNodeWithTag("local-network-denied-banner").assertDoesNotExist()
        rule.onNodeWithText("Find hosts on Wi-Fi").assertExists()
    }
}
