package dev.agentlan.mobile.ui.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * JVM tests for every row of the first-run nearby-devices permission table
 * (docs/v1.1-interaction-spec.md 4.2/4.4), the Settings section states, the
 * auto-discovery gate and the manifest declarations.
 */
class NearbyPermissionTest {

    private fun view(
        sdkInt: Int = 35,
        granted: Boolean = false,
        shouldShowRationale: Boolean = false,
        promptSeen: Boolean = false,
        requested: Boolean = false,
    ) = NearbyPermissionRules.view(
        sdkInt = sdkInt,
        granted = granted,
        shouldShowRationale = shouldShowRationale,
        promptSeen = promptSeen,
        requested = requested,
    )

    @Test
    fun api29to32NeedNoRuntimePermissionAndAutoStartDiscovery() {
        for (sdk in listOf(29, 30, 31, 32)) {
            val v = view(sdkInt = sdk, granted = false, promptSeen = true, requested = true)
            assertEquals(NearbyPermissionStatus.NOT_APPLICABLE, v.status)
            assertTrue(v.discoveryAllowed)
            assertFalse(v.showRationale)
            assertFalse(v.showDeniedBanner)
            assertFalse(v.showPermanentlyDeniedBanner)
            assertEquals(NearbySearchAction.START_DISCOVERY, NearbyPermissionRules.searchAction(v))
            assertEquals(NearbySettingsAction.NONE, NearbyPermissionRules.settingsAction(v.status))
            assertEquals(
                "No nearby-devices permission is needed on this Android version.",
                NearbyPermissionRules.statusText(v.status),
            )
            assertTrue(
                NearbyPermissionRules.shouldAutoStartDiscovery(
                    v, alreadyStarted = false, discovering = false, modalOpen = false, requestInFlight = false,
                ),
            )
        }
        assertFalse(NearbyPermissionRules.applicable(29))
        assertFalse(NearbyPermissionRules.applicable(32))
        assertTrue(NearbyPermissionRules.applicable(33))
    }

    @Test
    fun grantedPermissionAllowsDiscoveryWithNoRationaleOrBanner() {
        val v = view(sdkInt = 33, granted = true)
        assertEquals(NearbyPermissionStatus.GRANTED, v.status)
        assertTrue(v.discoveryAllowed)
        assertFalse(v.showRationale)
        assertFalse(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertEquals(NearbySearchAction.START_DISCOVERY, NearbyPermissionRules.searchAction(v))
        assertEquals(NearbySettingsAction.NONE, NearbyPermissionRules.settingsAction(v.status))
        assertEquals("Nearby devices permission is allowed.", NearbyPermissionRules.statusText(v.status))
        assertTrue(
            NearbyPermissionRules.shouldAutoStartDiscovery(
                v, alreadyStarted = false, discovering = false, modalOpen = false, requestInFlight = false,
            ),
        )
    }

    @Test
    fun firstRunShowsTheRationaleAndDoesNotStartDiscoveryYet() {
        val v = view(sdkInt = 35, granted = false, shouldShowRationale = false, promptSeen = false, requested = false)
        assertEquals(NearbyPermissionStatus.NOT_REQUESTED, v.status)
        assertTrue(v.showRationale)
        assertFalse(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertFalse(v.discoveryAllowed)
        assertEquals(NearbySearchAction.SHOW_RATIONALE, NearbyPermissionRules.searchAction(v))
        assertEquals(NearbySettingsAction.ALLOW, NearbyPermissionRules.settingsAction(v.status))
        assertEquals("Nearby devices permission is off.", NearbyPermissionRules.statusText(v.status))
        assertFalse(
            NearbyPermissionRules.shouldAutoStartDiscovery(
                v, alreadyStarted = false, discovering = false, modalOpen = false, requestInFlight = false,
            ),
        )
    }

    @Test
    fun notNowHidesTheRationaleAndTheNextSearchRequestsTheSystemDialogDirectly() {
        // The rationale has been shown (promptSeen) but the system dialog has not been launched.
        val v = view(sdkInt = 35, granted = false, promptSeen = true, requested = false)
        assertEquals(NearbyPermissionStatus.DISMISSED, v.status)
        assertFalse(v.showRationale)
        assertFalse(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertFalse(v.discoveryAllowed)
        assertEquals(NearbySearchAction.REQUEST_PERMISSION, NearbyPermissionRules.searchAction(v))
        assertEquals(NearbySettingsAction.ALLOW, NearbyPermissionRules.settingsAction(v.status))
        assertEquals("Nearby devices permission is off.", NearbyPermissionRules.statusText(v.status))
    }

    @Test
    fun deniedButCanAskAgainShowsTheDeniedBannerAndReRationaleAction() {
        val v = view(sdkInt = 35, granted = false, shouldShowRationale = true, promptSeen = true, requested = true)
        assertEquals(NearbyPermissionStatus.DENIED_CAN_ASK, v.status)
        assertFalse(v.showRationale)
        assertTrue(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertFalse(v.discoveryAllowed)
        assertEquals(NearbySearchAction.REQUEST_PERMISSION, NearbyPermissionRules.searchAction(v))
        assertEquals(NearbySearchAction.SHOW_RATIONALE, NearbyPermissionRules.bannerAction(v))
        assertEquals(NearbySettingsAction.ALLOW, NearbyPermissionRules.settingsAction(v.status))
        assertEquals("Nearby devices permission is off.", NearbyPermissionRules.statusText(v.status))
    }

    @Test
    fun permanentlyDeniedShowsOpenSettingsAndNeverRequestsTheDialogAgain() {
        val v = view(sdkInt = 35, granted = false, shouldShowRationale = false, promptSeen = true, requested = true)
        assertEquals(NearbyPermissionStatus.DENIED_PERMANENTLY, v.status)
        assertFalse(v.showRationale)
        assertFalse(v.showDeniedBanner)
        assertTrue(v.showPermanentlyDeniedBanner)
        assertFalse(v.discoveryAllowed)
        assertEquals(NearbySearchAction.OPEN_SETTINGS, NearbyPermissionRules.searchAction(v))
        assertEquals(NearbySearchAction.OPEN_SETTINGS, NearbyPermissionRules.bannerAction(v))
        assertEquals(NearbySettingsAction.OPEN_SETTINGS, NearbyPermissionRules.settingsAction(v.status))
        assertEquals("Nearby devices permission is off.", NearbyPermissionRules.statusText(v.status))
    }

    @Test
    fun revokedPermissionWhileOpenStopsDiscoveryAndShowsTheDeniedRecovery() {
        // Granted before, then revoked in Android settings: requested stays true.
        val canAsk = view(sdkInt = 35, granted = false, shouldShowRationale = true, promptSeen = true, requested = true)
        assertFalse(canAsk.discoveryAllowed)
        assertTrue(canAsk.showDeniedBanner)
        assertTrue(
            !NearbyPermissionRules.shouldAutoStartDiscovery(
                canAsk, alreadyStarted = false, discovering = false, modalOpen = false, requestInFlight = false,
            ),
        )
        val permanent = view(sdkInt = 35, granted = false, shouldShowRationale = false, promptSeen = true, requested = true)
        assertFalse(permanent.discoveryAllowed)
        assertTrue(permanent.showPermanentlyDeniedBanner)
        assertEquals(NearbySearchAction.OPEN_SETTINGS, NearbyPermissionRules.bannerAction(permanent))
    }

    @Test
    fun autoStartRequiresAllowedPermissionNoModalNoRequestAndNoEarlierStart() {
        val granted = view(sdkInt = 35, granted = true)
        assertTrue(NearbyPermissionRules.shouldAutoStartDiscovery(granted, false, false, false, false))
        assertFalse("already auto-started this entry", NearbyPermissionRules.shouldAutoStartDiscovery(granted, true, false, false, false))
        assertFalse("a scan is running", NearbyPermissionRules.shouldAutoStartDiscovery(granted, false, true, false, false))
        assertFalse("modal sheet open", NearbyPermissionRules.shouldAutoStartDiscovery(granted, false, false, true, false))
        assertFalse("system permission request in flight", NearbyPermissionRules.shouldAutoStartDiscovery(granted, false, false, false, true))
        assertFalse("busy overlay open", NearbyPermissionRules.shouldAutoStartDiscovery(granted, false, false, false, false, busy = true))
        val firstRun = view(sdkInt = 35, granted = false, promptSeen = false, requested = false)
        assertFalse("rationale not answered", NearbyPermissionRules.shouldAutoStartDiscovery(firstRun, false, false, false, false))
        val denied = view(sdkInt = 35, granted = false, shouldShowRationale = true, promptSeen = true, requested = true)
        assertFalse("permission denied", NearbyPermissionRules.shouldAutoStartDiscovery(denied, false, false, false, false))
        val notApplicable = view(sdkInt = 29, granted = false)
        assertTrue(NearbyPermissionRules.shouldAutoStartDiscovery(notApplicable, false, false, false, false))
    }

    @Test
    fun bannerActionIsDerivedFromTheVisibleBanner() {
        val none = view(sdkInt = 35, granted = true)
        assertEquals(null, NearbyPermissionRules.bannerAction(none))
        val firstRun = view(sdkInt = 35, granted = false, promptSeen = false, requested = false)
        assertEquals(null, NearbyPermissionRules.bannerAction(firstRun))
        val canAsk = view(sdkInt = 35, granted = false, shouldShowRationale = true, requested = true)
        assertEquals(NearbySearchAction.SHOW_RATIONALE, NearbyPermissionRules.bannerAction(canAsk))
        val permanent = view(sdkInt = 35, granted = false, shouldShowRationale = false, requested = true)
        assertEquals(NearbySearchAction.OPEN_SETTINGS, NearbyPermissionRules.bannerAction(permanent))
    }

    @Test
    fun exactCopyMatchesTheV11Specification() {
        assertEquals("Allow nearby devices", NearbyPermissionRules.RATIONALE_TITLE)
        assertEquals(
            "AgentLAN uses nearby devices to find AgentLAN hosts on the same Wi-Fi. " +
                "It does not track your location and sends nothing off this network.",
            NearbyPermissionRules.RATIONALE_BODY,
        )
        assertEquals("Allow", NearbyPermissionRules.RATIONALE_ALLOW)
        assertEquals("Not now", NearbyPermissionRules.RATIONALE_NOT_NOW)
        assertEquals("Find hosts on Wi-Fi", NearbyPermissionRules.DISCOVERY_IDLE)
        assertEquals("Searching this Wi-Fi…", NearbyPermissionRules.DISCOVERY_SEARCHING)
        assertEquals("Search again", NearbyPermissionRules.DISCOVERY_SEARCH_AGAIN)
        assertEquals(
            "No AgentLAN host answered on this Wi-Fi. Check that the host is running and the phone is on the same network.",
            NearbyPermissionRules.EMPTY_RESULT,
        )
        assertEquals(
            "Nearby devices permission is off. Allow it to find hosts automatically.",
            NearbyPermissionRules.DENIED_BANNER,
        )
        assertEquals("Allow nearby devices", NearbyPermissionRules.DENIED_ACTION)
        assertEquals(
            "Nearby devices permission is off. Turn it on in Android settings to find hosts automatically.",
            NearbyPermissionRules.PERMANENTLY_DENIED_BANNER,
        )
        assertEquals("Open settings", NearbyPermissionRules.PERMANENTLY_DENIED_ACTION)
        assertEquals("Nearby devices permission is allowed.", NearbyPermissionRules.SETTINGS_STATUS_ALLOWED)
        assertEquals("Nearby devices permission is off.", NearbyPermissionRules.SETTINGS_STATUS_OFF)
        assertEquals(
            "No nearby-devices permission is needed on this Android version.",
            NearbyPermissionRules.SETTINGS_STATUS_NOT_APPLICABLE,
        )
        assertEquals(
            "Finding hosts on Wi-Fi needs nearby devices. AgentLAN never uses your location.",
            NearbyPermissionRules.SETTINGS_DESCRIPTION,
        )
    }

    @Test
    fun manifestDeclaresNearbyWifiDevicesNeverForLocationAndTheMulticastLockPermission() {
        val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
            .firstOrNull { it.isFile }
            ?: error("AndroidManifest.xml not found from ${File(".").absolutePath}")
        val text = manifest.readText()
        assertTrue(text.contains("android.permission.NEARBY_WIFI_DEVICES"))
        assertTrue(text.contains("""android:usesPermissionFlags="neverForLocation""""))
        assertTrue(text.contains("android.permission.CHANGE_WIFI_MULTICAST_STATE"))
        assertTrue(text.contains("android.permission.ACCESS_LOCAL_NETWORK"))
        assertTrue(text.contains("""tools:targetApi="37""""))
    }
}
