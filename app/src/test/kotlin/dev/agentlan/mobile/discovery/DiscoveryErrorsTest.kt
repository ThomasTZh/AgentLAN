package dev.agentlan.mobile.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mapped NsdManager start-failure copy and code inclusion for unknown failures. */
class DiscoveryErrorsTest {

    @Test
    fun knownNsdFailureCodesUseMappedMessages() {
        assertEquals(
            "Wi-Fi discovery failed. Check that Wi-Fi is on and try again.",
            DiscoveryErrors.startFailure(DiscoveryErrors.FAILURE_INTERNAL_ERROR),
        )
        assertEquals(
            "Wi-Fi discovery is already running.",
            DiscoveryErrors.startFailure(DiscoveryErrors.FAILURE_ALREADY_ACTIVE),
        )
        assertEquals(
            "Too many discovery requests are open. Try again in a moment.",
            DiscoveryErrors.startFailure(DiscoveryErrors.FAILURE_MAX_LIMIT),
        )
    }

    @Test
    fun unknownFailureCodesAppearInTheMessageForDiagnostics() {
        assertEquals("Wi-Fi discovery could not start (code 99).", DiscoveryErrors.startFailure(99))
        assertTrue(DiscoveryErrors.startFailure(7).contains("code 7"))
    }
}
