package dev.agentlan.mobile.net

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectBackoffTest {

    @Test
    fun followsTheDocumentedScheduleAndHoldsAtEightSeconds() {
        val backoff = ReconnectBackoff()
        assertEquals(500L, backoff.delayFor(0))
        assertEquals(1_000L, backoff.delayFor(1))
        assertEquals(2_000L, backoff.delayFor(2))
        assertEquals(4_000L, backoff.delayFor(3))
        assertEquals(8_000L, backoff.delayFor(4))
        assertEquals(8_000L, backoff.delayFor(5))
        assertEquals(8_000L, backoff.delayFor(100))
    }

    @Test
    fun supportsCustomSteps() {
        val backoff = ReconnectBackoff(listOf(10L, 20L))
        assertEquals(10L, backoff.delayFor(0))
        assertEquals(20L, backoff.delayFor(1))
        assertEquals(20L, backoff.delayFor(9))
        assertEquals("0.01s", backoff.label(0))
    }
}
