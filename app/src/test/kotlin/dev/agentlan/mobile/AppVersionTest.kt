package dev.agentlan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the public release identity. The 1.0 APK is built from
 * app/build.gradle.kts with versionName "1.0" and a versionCode bumped past
 * the earlier 0.1.0 builds (versionCode 1), so it installs as an update over
 * them. Update these expectations together with the release version.
 */
class AppVersionTest {

    @Test
    fun releaseVersionNameIsOnePointZero() {
        assertEquals("1.0", BuildConfig.VERSION_NAME)
    }

    @Test
    fun versionCodeIsBumpedBeyondTheInitialBuild() {
        assertEquals(2, BuildConfig.VERSION_CODE)
        assertTrue("1.0 must install over the 0.1.0 build", BuildConfig.VERSION_CODE > 1)
    }

    @Test
    fun packageIdentityIsUnchanged() {
        assertEquals("dev.agentlan.mobile", BuildConfig.APPLICATION_ID)
    }
}
