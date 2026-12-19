package dev.agentlan.mobile.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the sanitized Wi-Fi discovery diagnostics: fixed event tokens plus
 * optional numeric NSD error codes and counts only. Host/service names, IP
 * addresses, ports, PINs and cookies can never be passed to the logger.
 */
class DiscoveryDiagnosticsTest {

    @Test
    fun formatContainsOnlyTheFixedEventTokenAndNumericDetails() {
        assertEquals("event=resolve_failed", DiscoveryDiagnostics.format(DiscoveryEvent.RESOLVE_FAILED))
        assertEquals(
            "event=resolve_failed code=3 count=2",
            DiscoveryDiagnostics.format(DiscoveryEvent.RESOLVE_FAILED, code = 3, count = 2),
        )
        assertEquals(
            "event=discovery_started",
            DiscoveryDiagnostics.format(DiscoveryEvent.DISCOVERY_STARTED),
        )
        assertEquals(
            "event=discovery_start_failed code=0",
            DiscoveryDiagnostics.format(DiscoveryEvent.DISCOVERY_START_FAILED, code = 0),
        )
    }

    @Test
    fun eventTokensAreUniqueFixedIdentifiers() {
        val wires = DiscoveryEvent.entries.map { it.wire }
        assertEquals(DiscoveryEvent.entries.size, wires.toSet().size)
        for (wire in wires) {
            assertTrue("$wire must not be empty", wire.isNotEmpty())
            assertTrue("$wire must be a fixed token", wire.all { it.isLetterOrDigit() || it == '_' })
            assertFalse("$wire must not carry a URL or address", wire.contains("http"))
        }
    }

    @Test
    fun recordedEventsAreSanitizedAndCanBeReadBack() {
        DiscoveryDiagnostics.clear()
        try {
            DiscoveryDiagnostics.record(DiscoveryEvent.WIFI_NETWORK_SELECTED)
            DiscoveryDiagnostics.record(DiscoveryEvent.SERVICE_FOUND, count = 1)
            val snapshot = DiscoveryDiagnostics.snapshot()
            assertEquals(
                listOf("event=wifi_network_selected", "event=service_found count=1"),
                snapshot.takeLast(2),
            )
            for (line in snapshot) {
                assertFalse("no IPv4 address: $line", line.contains("192.168."))
                assertFalse("no URL: $line", line.contains("http"))
                assertFalse("no endpoint: $line", line.contains(":"))
                assertFalse("no host name: $line", line.contains(".local"))
            }
        } finally {
            DiscoveryDiagnostics.clear()
        }
        assertTrue(DiscoveryDiagnostics.snapshot().isEmpty())
    }

    @Test
    fun onlyTheMostRecentHundredEventsAreKept() {
        DiscoveryDiagnostics.clear()
        try {
            repeat(105) { index -> DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_STARTED, count = index) }
            val snapshot = DiscoveryDiagnostics.snapshot()
            assertEquals(100, snapshot.size)
            assertEquals("event=discovery_started count=5", snapshot.first())
            assertEquals("event=discovery_started count=104", snapshot.last())
        } finally {
            DiscoveryDiagnostics.clear()
        }
    }
}
