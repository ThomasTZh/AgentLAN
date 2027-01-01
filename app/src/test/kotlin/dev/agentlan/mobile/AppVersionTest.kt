package dev.agentlan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the app release identity. The 1.6.1 build is built from
 * app/build.gradle.kts with versionName "1.6.1" and versionCode 11, so it
 * installs as an update over the v1.6.0 build (versionCode 10) and all earlier
 * builds (v1.5.2 versionCode 9, v1.5.1 versionCode 8, v1.5 versionCode 7,
 * v1.4 versionCode 6, v1.3 versionCode 5, v1.2 versionCode 4, v1.1 versionCode
 * 3, v1.0 versionCode 2 and the earlier 0.1.0 builds versionCode 1). Update
 * these expectations together with the app version.
 */
class AppVersionTest {

    @Test
    fun releaseVersionNameIsOnePointSixOne() {
        assertEquals("1.6.1", BuildConfig.VERSION_NAME)
    }

    @Test
    fun versionCodeIsBumpedBeyondV160() {
        assertEquals(11, BuildConfig.VERSION_CODE)
        assertTrue("1.6.1 must install over the 1.6.0 build", BuildConfig.VERSION_CODE > 10)
    }

    @Test
    fun packageIdentityIsUnchanged() {
        assertEquals("dev.agentlan.mobile", BuildConfig.APPLICATION_ID)
    }
}
