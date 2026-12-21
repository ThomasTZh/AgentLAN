package dev.agentlan.mobile.ui.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * JVM tests for the Android 17+ local-network permission state table, the
 * Settings section actions, the user-facing copy and the manifest/build
 * declarations that make the permission requestable on API 37+.
 */
class LocalNetworkPermissionTest {

    private fun view(
        sdkInt: Int = 37,
        granted: Boolean = false,
        shouldShowRationale: Boolean = false,
        promptSeen: Boolean = false,
        requested: Boolean = false,
    ) = LocalNetworkPermissionRules.view(
        sdkInt = sdkInt,
        granted = granted,
        shouldShowRationale = shouldShowRationale,
        promptSeen = promptSeen,
        requested = requested,
    )

    @Test
    fun api29to36NeedNoLocalNetworkPermissionAndAreAlwaysAllowed() {
        for (sdk in listOf(29, 30, 31, 32, 33, 34, 35, 36)) {
            val v = view(sdkInt = sdk, granted = false, promptSeen = true, requested = true)
            assertEquals(LocalNetworkPermissionStatus.NOT_APPLICABLE, v.status)
            assertTrue(v.allowed)
            assertFalse(v.showRationale)
            assertFalse(v.showDeniedBanner)
            assertFalse(v.showPermanentlyDeniedBanner)
            assertEquals(LocalNetworkSettingsAction.NONE, LocalNetworkPermissionRules.settingsAction(v.status))
            assertEquals(
                "No local-network permission is needed on this Android version.",
                LocalNetworkPermissionRules.statusText(v.status),
            )
        }
        assertFalse(LocalNetworkPermissionRules.applicable(36))
        assertTrue(LocalNetworkPermissionRules.applicable(37))
    }

    @Test
    fun grantedOnAndroid17AllowsConnectionsWithNoPromptOrBanner() {
        val v = view(sdkInt = 37, granted = true)
        assertEquals(LocalNetworkPermissionStatus.GRANTED, v.status)
        assertTrue(v.allowed)
        assertFalse(v.showRationale)
        assertFalse(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertEquals(LocalNetworkSettingsAction.NONE, LocalNetworkPermissionRules.settingsAction(v.status))
        assertEquals("Local network access is allowed.", LocalNetworkPermissionRules.statusText(v.status))
    }

    @Test
    fun firstRunOnAndroid17ShowsTheRationaleBeforeAnyRequest() {
        val v = view(sdkInt = 37, granted = false, shouldShowRationale = false, promptSeen = false, requested = false)
        assertEquals(LocalNetworkPermissionStatus.NOT_REQUESTED, v.status)
        assertFalse(v.allowed)
        assertTrue(v.showRationale)
        assertFalse(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertEquals(LocalNetworkSettingsAction.ALLOW, LocalNetworkPermissionRules.settingsAction(v.status))
        assertEquals("Local network access is off.", LocalNetworkPermissionRules.statusText(v.status))
    }

    @Test
    fun notNowDismissedKeepsTheDeniedBannerForClearRecovery() {
        // Rationale shown (promptSeen) but the system dialog was not launched.
        val v = view(sdkInt = 37, granted = false, shouldShowRationale = false, promptSeen = true, requested = false)
        assertEquals(LocalNetworkPermissionStatus.DISMISSED, v.status)
        assertFalse(v.allowed)
        assertFalse(v.showRationale)
        assertTrue(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertEquals(LocalNetworkSettingsAction.ALLOW, LocalNetworkPermissionRules.settingsAction(v.status))
        assertEquals("Local network access is off.", LocalNetworkPermissionRules.statusText(v.status))
    }

    @Test
    fun deniedButCanAskAgainShowsTheDeniedBanner() {
        val v = view(sdkInt = 37, granted = false, shouldShowRationale = true, promptSeen = true, requested = true)
        assertEquals(LocalNetworkPermissionStatus.DENIED_CAN_ASK, v.status)
        assertFalse(v.allowed)
        assertFalse(v.showRationale)
        assertTrue(v.showDeniedBanner)
        assertFalse(v.showPermanentlyDeniedBanner)
        assertEquals(LocalNetworkSettingsAction.ALLOW, LocalNetworkPermissionRules.settingsAction(v.status))
    }

    @Test
    fun permanentlyDeniedShowsOpenSettingsRecovery() {
        val v = view(sdkInt = 37, granted = false, shouldShowRationale = false, promptSeen = true, requested = true)
        assertEquals(LocalNetworkPermissionStatus.DENIED_PERMANENTLY, v.status)
        assertFalse(v.allowed)
        assertFalse(v.showRationale)
        assertFalse(v.showDeniedBanner)
        assertTrue(v.showPermanentlyDeniedBanner)
        assertEquals(
            LocalNetworkSettingsAction.OPEN_SETTINGS,
            LocalNetworkPermissionRules.settingsAction(v.status),
        )
        assertEquals("Local network access is off.", LocalNetworkPermissionRules.statusText(v.status))
    }

    @Test
    fun revokedPermissionWhileOpenReturnsToDeniedRecovery() {
        val canAsk = view(sdkInt = 37, granted = false, shouldShowRationale = true, promptSeen = true, requested = true)
        assertFalse(canAsk.allowed)
        assertTrue(canAsk.showDeniedBanner)
        val permanent = view(sdkInt = 37, granted = false, shouldShowRationale = false, promptSeen = true, requested = true)
        assertFalse(permanent.allowed)
        assertTrue(permanent.showPermanentlyDeniedBanner)
    }

    @Test
    fun copyClearlyExplainsAndroid17LocalNetworkAccessAndRecovery() {
        assertEquals("Allow local network access", LocalNetworkPermissionRules.RATIONALE_TITLE)
        assertTrue(LocalNetworkPermissionRules.RATIONALE_BODY.contains("Android 17"))
        assertTrue(LocalNetworkPermissionRules.RATIONALE_BODY.contains("local network access"))
        assertTrue(LocalNetworkPermissionRules.RATIONALE_BODY.contains("does not track your location"))
        assertEquals("Allow", LocalNetworkPermissionRules.RATIONALE_ALLOW)
        assertEquals("Not now", LocalNetworkPermissionRules.RATIONALE_NOT_NOW)
        assertTrue(LocalNetworkPermissionRules.DENIED_BANNER.contains("Local network access is off"))
        assertTrue(LocalNetworkPermissionRules.DENIED_BANNER.contains("Allow it to connect"))
        assertEquals("Allow local network", LocalNetworkPermissionRules.DENIED_ACTION)
        assertTrue(LocalNetworkPermissionRules.PERMANENTLY_DENIED_BANNER.contains("Turn it on in Android settings"))
        assertEquals("Open settings", LocalNetworkPermissionRules.PERMANENTLY_DENIED_ACTION)
        assertEquals("Local network access is allowed.", LocalNetworkPermissionRules.SETTINGS_STATUS_ALLOWED)
        assertEquals("Local network access is off.", LocalNetworkPermissionRules.SETTINGS_STATUS_OFF)
        assertTrue(LocalNetworkPermissionRules.CONNECT_BLOCKED_MESSAGE.contains("Local network access is off"))
    }

    @Test
    fun manifestDeclaresAccessLocalNetworkAndBuildTargetsAndroid17() {
        val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
            .firstOrNull { it.isFile }
            ?: error("AndroidManifest.xml not found from ${File(".").absolutePath}")
        val text = manifest.readText()
        assertTrue(text.contains("android.permission.ACCESS_LOCAL_NETWORK"))
        assertTrue(text.contains("""tools:targetApi="37""""))

        val gradle = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
            .firstOrNull { it.isFile }
            ?: error("build.gradle.kts not found from ${File(".").absolutePath}")
        val build = gradle.readText()
        assertTrue("targetSdk must be 37 so ACCESS_LOCAL_NETWORK is explicitly requestable", build.contains("targetSdk = 37"))
        assertTrue("compileSdk must support ACCESS_LOCAL_NETWORK", build.contains("compileSdk = 37"))
    }
}
