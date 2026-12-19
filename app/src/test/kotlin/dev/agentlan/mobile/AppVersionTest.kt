package dev.agentlan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the public release identity. The 1.1 APK is built from
 * app/build.gradle.kts with versionName "1.1" and versionCode 3, so it
 * installs as an update over the v1.0 build (versionCode 2) and the earlier
 * 0.1.0 builds (versionCode 1). Update these expectations together with the
 * release version.
 */
class AppVersionTest {

    @Test
    fun releaseVersionNameIsOnePointOne() {
        assertEquals("1.1", BuildConfig.VERSION_NAME)
    }

    @Test
    fun versionCodeIsBumpedBeyondV10() {
        assertEquals(3, BuildConfig.VERSION_CODE)
        assertTrue("1.1 must install over the 1.0 build", BuildConfig.VERSION_CODE > 2)
    }

    @Test
    fun packageIdentityIsUnchanged() {
        assertEquals("dev.agentlan.mobile", BuildConfig.APPLICATION_ID)
    }
}
