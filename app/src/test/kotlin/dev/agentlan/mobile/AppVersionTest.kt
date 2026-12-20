package dev.agentlan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the public release identity. The 1.3 APK is built from
 * app/build.gradle.kts with versionName "1.3" and versionCode 5, so it
 * installs as an update over the v1.2 build (versionCode 4), the v1.1 build
 * (versionCode 3), the v1.0 build (versionCode 2) and the earlier 0.1.0 builds
 * (versionCode 1). Update these expectations together with the release version.
 */
class AppVersionTest {

    @Test
    fun releaseVersionNameIsOnePointThree() {
        assertEquals("1.3", BuildConfig.VERSION_NAME)
    }

    @Test
    fun versionCodeIsBumpedBeyondV12() {
        assertEquals(5, BuildConfig.VERSION_CODE)
        assertTrue("1.3 must install over the 1.2 build", BuildConfig.VERSION_CODE > 4)
    }

    @Test
    fun packageIdentityIsUnchanged() {
        assertEquals("dev.agentlan.mobile", BuildConfig.APPLICATION_ID)
    }
}
