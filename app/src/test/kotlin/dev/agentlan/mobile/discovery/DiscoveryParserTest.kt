package dev.agentlan.mobile.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryParserTest {

    private fun txt(vararg pairs: Pair<String, String>): Map<String, ByteArray> =
        pairs.associate { (key, value) -> key to value.toByteArray(Charsets.UTF_8) }

    private val fullTxt = txt("version" to "1", "harness" to "dsh", "name" to "Desk DSH")

    @Test
    fun parsesTheThreeRequiredTxtKeys() {
        val record = DiscoveryParser.parseTxt(fullTxt)
        assertEquals("1", record.version)
        assertEquals("dsh", record.harness)
        assertEquals("Desk DSH", record.name)
        assertEquals(DiscoveryParser.SERVICE_TYPE, "_agentlan._tcp.")
    }

    @Test
    fun missingTxtKeysAreHintsNotFailures() {
        val empty = DiscoveryParser.parseTxt(emptyMap())
        assertNull(empty.version)
        assertNull(empty.harness)
        assertNull(empty.name)

        val partial = DiscoveryParser.parseTxt(txt("version" to "1"))
        assertEquals("1", partial.version)
        assertNull(partial.harness)
        assertNull(partial.name)
    }

    @Test
    fun invalidTxtValuesAreDroppedSafely() {
        val record = DiscoveryParser.parseTxt(
            txt(
                "version" to "v-one",
                "harness" to "DSH",
                "name" to "x".repeat(200),
            ),
        )
        assertNull(record.version)
        assertNull("harness ids are lowercase", record.harness)
        assertNull("names over 128 characters are ignored", record.name)

        val valid = DiscoveryParser.parseTxt(txt("version" to " 1 ", "harness" to "pi", "name" to "  Desk Pi  \u0000"))
        assertEquals("1", valid.version)
        assertEquals("pi", valid.harness)
        assertEquals("Desk Pi", valid.name)
    }

    @Test
    fun decodesUtf8TxtNames() {
        val record = DiscoveryParser.parseTxt(txt("version" to "1", "harness" to "pi", "name" to "Büro Pi"))
        assertEquals("Büro Pi", record.name)
    }

    @Test
    fun instanceNameStripsTheServiceSuffix() {
        assertEquals("Desk DSH", DiscoveryParser.instanceName("Desk DSH._agentlan._tcp.local."))
        assertEquals("Desk DSH", DiscoveryParser.instanceName("Desk DSH._agentlan._tcp.local"))
        assertEquals("Desk DSH", DiscoveryParser.instanceName("Desk DSH"))
        assertEquals("Desk DSH", DiscoveryParser.instanceName("Desk DSH._agentlan._tcp"))
        assertEquals("AgentLAN host", DiscoveryParser.instanceName("   "))
        assertEquals("AgentLAN host", DiscoveryParser.instanceName("._agentlan._tcp.local."))
    }

    @Test
    fun buildsACandidateFromAResolvedService() {
        val result = DiscoveryParser.candidate("Desk DSH._agentlan._tcp.local.", "192.168.1.20", 3083, fullTxt)
        assertTrue(result.error, result.ok)
        val host = result.host!!
        assertEquals("192.168.1.20", host.host)
        assertEquals(3083, host.port)
        assertEquals("Desk DSH", host.displayName)
        assertEquals("dsh", host.harnessHint)
        assertEquals("http://192.168.1.20:3083", host.baseUrl)
        assertEquals("192.168.1.20:3083", host.endpointKey)
    }

    @Test
    fun fallsBackToTheInstanceNameWhenTxtNameIsMissing() {
        val result = DiscoveryParser.candidate(
            serviceName = "Lab Pi._agentlan._tcp.local.",
            hostAddress = "192.168.1.30",
            port = 7691,
            attributes = txt("version" to "1", "harness" to "pi"),
        )
        assertEquals("Lab Pi", result.host!!.displayName)
        assertEquals("pi", result.host!!.harnessHint)
    }

    @Test
    fun rejectsPublicAndOverlayAddressesFromDiscovery() {
        for (address in listOf("8.8.8.8", "100.64.0.9", "2001:db8::1", "example.com", "")) {
            val result = DiscoveryParser.candidate("Host._agentlan._tcp.local.", address, 3083, fullTxt)
            assertNull("address $address must be rejected", result.host)
            assertNotNull("address $address needs an error", result.error)
        }
    }

    @Test
    fun acceptsLocalHostNamesIpv6AndZoneIds() {
        val hostname = DiscoveryParser.candidate("Desk", "desk-dsh.local", 3083, fullTxt)
        assertEquals("desk-dsh.local", hostname.host!!.host)

        val v6 = DiscoveryParser.candidate("Desk", "fd00::5", 3083, fullTxt)
        assertEquals("fd00::5", v6.host!!.host)
        assertEquals("http://[fd00::5]:3083", v6.host!!.baseUrl)

        val zoned = DiscoveryParser.candidate("Desk", "fe80::1%wlan0", 3083, fullTxt)
        assertEquals("fe80::1", zoned.host!!.host)
    }

    @Test
    fun rejectsMissingHostInvalidPortAndUnsupportedProtocolVersion() {
        val noHost = DiscoveryParser.candidate("Desk", null, 3083, fullTxt)
        assertNull(noHost.host)
        assertNotNull(noHost.error)

        for (port in listOf(0, 65536, -1)) {
            val badPort = DiscoveryParser.candidate("Desk", "192.168.1.20", port, fullTxt)
            assertNull("port $port", badPort.host)
            assertNotNull(badPort.error)
        }

        val future = DiscoveryParser.candidate(
            "Desk", "192.168.1.20", 3083,
            txt("version" to "2", "harness" to "future", "name" to "Desk"),
        )
        assertNull(future.host)
        assertTrue(future.error!!.contains("protocol 2"))

        val current = DiscoveryParser.candidate(
            "Desk", "192.168.1.20", 3083,
            txt("version" to "1", "harness" to "future", "name" to "Desk"),
        )
        assertEquals("future", current.host!!.harnessHint)
        assertFalse(current.host!!.displayName.isBlank())
    }

    @Test
    fun unknownTxtKeysAreIgnored() {
        val result = DiscoveryParser.candidate(
            "Desk", "192.168.1.20", 3083,
            txt("version" to "1", "harness" to "pi", "name" to "Desk Pi", "future" to "value"),
        )
        assertEquals("Desk Pi", result.host!!.displayName)
    }

    @Test
    fun multipleResolvedAddressesPreferPrivateIpv4AndSkipPublicOverlayAndLinkLocal() {
        val result = DiscoveryParser.candidate(
            serviceName = "Desk DSH._agentlan._tcp.local.",
            hostAddresses = listOf("fe80::1%wlan0", "8.8.8.8", "100.64.0.9", "192.168.1.20"),
            port = 3083,
            attributes = fullTxt,
        )
        assertTrue(result.error, result.ok)
        assertEquals("192.168.1.20", result.host!!.host)
        assertEquals("Desk DSH", result.host!!.displayName)
        assertEquals("dsh", result.host!!.harnessHint)
    }

    @Test
    fun multipleResolvedAddressesAreRejectedOnlyWhenNoneIsOnThePrivateLan() {
        val rejected = DiscoveryParser.candidate(
            "Desk", listOf("8.8.8.8", "100.64.0.9", "", null), 3083, fullTxt,
        )
        assertNull(rejected.host)
        assertNotNull(rejected.error)

        val empty = DiscoveryParser.candidate("Desk", emptyList<String?>(), 3083, fullTxt)
        assertNull(empty.host)
        assertNotNull(empty.error)
    }

    @Test
    fun aPrivateIpv6OrLocalHostnameIsUsedWhenNoIpv4AddressIsAvailable() {
        val v6 = DiscoveryParser.candidate("Desk", listOf("fd00::5"), 3083, fullTxt)
        assertEquals("fd00::5", v6.host!!.host)

        val hostname = DiscoveryParser.candidate("Desk", listOf("desk-dsh.local"), 3083, fullTxt)
        assertEquals("desk-dsh.local", hostname.host!!.host)
    }
}
