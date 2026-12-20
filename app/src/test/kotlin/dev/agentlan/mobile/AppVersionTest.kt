package dev.agentlan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the public release identity. The 1.4 APK is built from
 * app/build.gradle.kts with versionName "1.4" and versionCode 6, so it
 * installs as an update over the v1.3 build (versionCode 5), the v1.2 build
 * (versionCode 4), the v1.1 build (versionCode 3), the v1.0 build (versionCode
 * 2) and the earlier 0.1.0 builds (versionCode 1). Update these expectations
 * together with the release version.
 */
class AppVersionTest {

    @Test
    fun releaseVersionNameIsOnePointFour() {
        assertEquals("1.4", BuildConfig.VERSION_NAME)
    }

    @Test
    fun versionCodeIsBumpedBeyondV13() {
        assertEquals(6, BuildConfig.VERSION_CODE)
        assertTrue("1.4 must install over the 1.3 build", BuildConfig.VERSION_CODE > 5)
    }

    @Test
    fun packageIdentityIsUnchanged() {
        assertEquals("dev.agentlan.mobile", BuildConfig.APPLICATION_ID)
    }
}
