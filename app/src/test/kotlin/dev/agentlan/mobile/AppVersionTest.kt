package dev.agentlan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the app release identity. The 1.5 build is built from
 * app/build.gradle.kts with versionName "1.5" and versionCode 7, so it
 * installs as an update over the v1.4 build (versionCode 6) and all earlier
 * builds (v1.3 versionCode 5, v1.2 versionCode 4, v1.1 versionCode 3, v1.0
 * versionCode 2 and the earlier 0.1.0 builds versionCode 1). Update these
 * expectations together with the app version.
 */
class AppVersionTest {

    @Test
    fun releaseVersionNameIsOnePointFive() {
        assertEquals("1.5", BuildConfig.VERSION_NAME)
    }

    @Test
    fun versionCodeIsBumpedBeyondV14() {
        assertEquals(7, BuildConfig.VERSION_CODE)
        assertTrue("1.5 must install over the 1.4 build", BuildConfig.VERSION_CODE > 6)
    }

    @Test
    fun packageIdentityIsUnchanged() {
        assertEquals("dev.agentlan.mobile", BuildConfig.APPLICATION_ID)
    }
}
