package dev.agentlan.mobile.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkPolicyTest {

    @Test
    fun acceptsPrivateIpv4Ranges() {
        for (host in listOf(
            "10.0.0.1",
            "10.255.255.254",
            "172.16.0.1",
            "172.31.255.254",
            "192.168.0.1",
            "192.168.255.254",
            "169.254.10.20",
            "127.0.0.1",
        )) {
            assertTrue("expected $host to be private", LocalNetworkPolicy.isPrivateHost(host))
        }
    }

    @Test
    fun rejectsPublicIpv4Addresses() {
        for (host in listOf(
            "8.8.8.8",
            "1.1.1.1",
            "11.0.0.1",
            "172.15.255.255",
            "172.32.0.1",
            "192.169.0.1",
            "203.0.113.10",
            "198.51.100.7",
        )) {
            assertFalse("expected $host to be rejected", LocalNetworkPolicy.isPrivateHost(host))
            val result = LocalNetworkPolicy.normalizeHost(host)
            assertNull(result.host)
            assertNotNull(result.error)
            assertTrue(result.error!!.contains("private LAN", ignoreCase = true))
        }
    }

    @Test
    fun rejectsCarrierGradeNatOverlayAddresses() {
        for (host in listOf("100.64.0.1", "100.100.100.100", "100.127.255.254")) {
            assertFalse(host, LocalNetworkPolicy.isPrivateHost(host))
            assertTrue(LocalNetworkPolicy.normalizeHost(host).error!!.contains("overlay", ignoreCase = true))
        }
    }

    @Test
    fun rejectsMulticastUnspecifiedAndBroadcast() {
        for (host in listOf("224.0.0.1", "239.1.2.3", "0.0.0.0", "255.255.255.255", "240.0.0.1")) {
            assertFalse(host, LocalNetworkPolicy.isPrivateHost(host))
            assertNotNull(LocalNetworkPolicy.normalizeHost(host).error)
        }
    }

    @Test
    fun rejectsMalformedIpv4Literals() {
        for (host in listOf("192.168.1", "192.168.1.256", "192.168.1.1.1", "999.1.1.1", "192.168.1.")) {
            val result = LocalNetworkPolicy.normalizeHost(host)
            assertNull(host, result.host)
            assertNotNull(host, result.error)
        }
    }

    @Test
    fun acceptsPrivateIpv6Ranges() {
        assertEquals("::1", LocalNetworkPolicy.normalizeHost("::1").host)
        assertEquals("fc00::1", LocalNetworkPolicy.normalizeHost("fc00::1").host)
        assertEquals("fd12:3456::1", LocalNetworkPolicy.normalizeHost("FD12:3456::1").host)
        assertEquals("fe80::1", LocalNetworkPolicy.normalizeHost("fe80::1").host)
        assertEquals("fe80::1", LocalNetworkPolicy.normalizeHost("[fe80::1]").host)
        // NsdManager may report a zone id for link-local addresses.
        assertEquals("fe80::1", LocalNetworkPolicy.normalizeHost("fe80::1%wlan0").host)
    }

    @Test
    fun rejectsPublicMulticastAndUnspecifiedIpv6() {
        for (host in listOf("2001:db8::1", "2606:4700::1111", "ff02::1", "::", "fec0::1")) {
            assertFalse(host, LocalNetworkPolicy.isPrivateHost(host))
            assertNotNull(host, LocalNetworkPolicy.normalizeHost(host).error)
        }
    }

    @Test
    fun unwrapsIpv4MappedIpv6Addresses() {
        assertEquals("192.168.1.5", LocalNetworkPolicy.normalizeHost("::ffff:192.168.1.5").host)
        assertEquals("10.0.0.5", LocalNetworkPolicy.normalizeHost("::ffff:10.0.0.5").host)
        assertEquals("127.0.0.1", LocalNetworkPolicy.normalizeHost("::ffff:127.0.0.1").host)
        assertNull(LocalNetworkPolicy.normalizeHost("::ffff:8.8.8.8").host)
        assertNull(LocalNetworkPolicy.normalizeHost("::ffff:100.64.0.1").host)
        assertNull(LocalNetworkPolicy.normalizeHost("::ffff:172.32.0.1").host)
        assertTrue(LocalNetworkPolicy.isPrivateMappedV4("::ffff:192.168.1.5"))
        assertFalse(LocalNetworkPolicy.isPrivateMappedV4("::ffff:8.8.8.8"))
    }

    @Test
    fun acceptsLocalHostNamesAndRejectsPublicNames() {
        assertEquals("desktop", LocalNetworkPolicy.normalizeHost("Desktop.").host)
        assertEquals("desk-dsh.local", LocalNetworkPolicy.normalizeHost("Desk-DSH.local").host)
        assertEquals("localhost", LocalNetworkPolicy.normalizeHost("localhost").host)
        assertEquals("printer_1", LocalNetworkPolicy.normalizeHost("printer_1").host)

        for (host in listOf("example.com", "192.168.1.5.evil.com", "host.lan", "my.router")) {
            val result = LocalNetworkPolicy.normalizeHost(host)
            assertNull(host, result.host)
            assertNotNull(host, result.error)
        }
    }

    @Test
    fun rejectsInvalidHostSyntax() {
        for (host in listOf("", "bad host", "bad\nhost", "[fd00::1", "-bad.local", "bad!.local")) {
            assertNull(host, LocalNetworkPolicy.normalizeHost(host).host)
        }
    }

    @Test
    fun parseEntryAcceptsHostAndPortFields() {
        val entry = LocalNetworkPolicy.parseEntry("192.168.1.20", "3083")
        assertEquals("192.168.1.20", entry.endpoint!!.host)
        assertEquals(3083, entry.endpoint!!.port)
        assertEquals("http://192.168.1.20:3083", entry.endpoint!!.baseUrl)

        val withPort = LocalNetworkPolicy.parseEntry("192.168.1.20:7691", "")
        assertEquals(7691, withPort.endpoint!!.port)

        val defaulted = LocalNetworkPolicy.parseEntry("192.168.1.20", "")
        assertEquals(3083, defaulted.endpoint!!.port)

        val withScheme = LocalNetworkPolicy.parseEntry("http://192.168.1.20:3083/", "")
        assertEquals("192.168.1.20", withScheme.endpoint!!.host)
        assertEquals(3083, withScheme.endpoint!!.port)

        val hostname = LocalNetworkPolicy.parseEntry("desk-dsh.local", "7691")
        assertEquals("desk-dsh.local", hostname.endpoint!!.host)
        assertEquals(7691, hostname.endpoint!!.port)
    }

    @Test
    fun parseEntryHandlesIpv6Literals() {
        val bare = LocalNetworkPolicy.parseEntry("fd00::5", "7691")
        assertEquals("fd00::5", bare.endpoint!!.host)
        assertEquals(7691, bare.endpoint!!.port)
        assertEquals("http://[fd00::5]:7691", bare.endpoint!!.baseUrl)

        val bracketed = LocalNetworkPolicy.parseEntry("[fd00::5]:7691", "")
        assertEquals("fd00::5", bracketed.endpoint!!.host)
        assertEquals(7691, bracketed.endpoint!!.port)

        val bracketedWithField = LocalNetworkPolicy.parseEntry("[fd00::5]", "3083")
        assertEquals("fd00::5", bracketedWithField.endpoint!!.host)
        assertEquals(3083, bracketedWithField.endpoint!!.port)
    }

    @Test
    fun parseEntryRejectsPublicAddressesBeforeAnyConnection() {
        val result = LocalNetworkPolicy.parseEntry("8.8.8.8", "3083")
        assertNull(result.endpoint)
        assertTrue(result.error!!.contains("private LAN", ignoreCase = true))
        assertNull(LocalNetworkPolicy.parseEntry("example.com", "3083").endpoint)
        assertNull(LocalNetworkPolicy.parseEntry("100.64.1.2", "3083").endpoint)
    }

    @Test
    fun parseEntryReportsConflictingOrInvalidPorts() {
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20:7691", "3083").error!!.contains("written twice"))
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20", "0").error!!.contains("between 1 and 65535"))
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20", "65536").error!!.contains("between 1 and 65535"))
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20", "abc").error!!.contains("between 1 and 65535"))
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20:abc", "").error!!.contains("between 1 and 65535"))
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20:", "").error!!.contains("port is missing"))
    }

    @Test
    fun parseEntryRejectsUnsupportedSchemesAndPaths() {
        assertTrue(LocalNetworkPolicy.parseEntry("https://192.168.1.20:3083", "").error!!.contains("plain http"))
        assertTrue(LocalNetworkPolicy.parseEntry("ftp://192.168.1.20", "").error!!.contains("plain http"))
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20/status", "3083").error!!.contains("only the host and port"))
        assertTrue(LocalNetworkPolicy.parseEntry("192.168.1.20?x=1", "3083").error!!.contains("only the host and port"))
        assertTrue(LocalNetworkPolicy.parseEntry("user@192.168.1.20", "3083").error!!.contains("username or password"))
        assertTrue(LocalNetworkPolicy.parseEntry("", "3083").error!!.contains("Enter the host address"))
    }

    @Test
    fun embeddedPortExtractsOnlyExplicitPorts() {
        assertEquals("7691", LocalNetworkPolicy.embeddedPort("192.168.1.20:7691"))
        assertEquals("7691", LocalNetworkPolicy.embeddedPort("http://192.168.1.20:7691"))
        assertEquals("7691", LocalNetworkPolicy.embeddedPort("[fd00::5]:7691"))
        assertEquals("7691", LocalNetworkPolicy.embeddedPort("192.168.1.20:7691/"))
        assertNull(LocalNetworkPolicy.embeddedPort("192.168.1.20"))
        assertNull(LocalNetworkPolicy.embeddedPort("fd00::5"))
        assertNull(LocalNetworkPolicy.embeddedPort("[fd00::5]"))
        assertNull(LocalNetworkPolicy.embeddedPort("192.168.1.20:abc"))
    }

    @Test
    fun normalizeBaseUrlRequiresPrivateHttp() {
        assertEquals("http://192.168.1.20:3083", LocalNetworkPolicy.normalizeBaseUrl("http://192.168.1.20:3083").endpoint!!.baseUrl)
        assertNull(LocalNetworkPolicy.normalizeBaseUrl("http://8.8.8.8:3083").endpoint)
        assertNull(LocalNetworkPolicy.normalizeBaseUrl("https://192.168.1.20:3083").endpoint)
        assertNull(LocalNetworkPolicy.normalizeBaseUrl("192.168.1.20:3083").endpoint)
        assertNull(LocalNetworkPolicy.normalizeBaseUrl("").endpoint)
        assertEquals("http://[fd00::5]:7691", LocalNetworkPolicy.normalizeBaseUrl("http://[fd00::5]:7691").endpoint!!.baseUrl)
    }

    @Test
    fun normalizePathKeepsOnlySameOriginPaths() {
        assertEquals("/agentlan/v1/ws", LocalNetworkPolicy.normalizePath("/agentlan/v1/ws", "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath(null, "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath("", "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath("http://evil.example/ws", "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath("//evil.example/ws", "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath("/ws?next=evil", "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath("/ws#frag", "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath("/w s", "/fallback"))
        assertEquals("/fallback", LocalNetworkPolicy.normalizePath("relative", "/fallback"))
    }

    @Test
    fun wsUrlBracketsIpv6AndKeepsPath() {
        assertEquals("ws://192.168.1.20:3083/agentlan/v1/ws", LocalNetworkPolicy.wsUrl("192.168.1.20", 3083, "/agentlan/v1/ws"))
        assertEquals("ws://[fd00::5]:7691/agentlan/v1/ws", LocalNetworkPolicy.wsUrl("fd00::5", 7691, "/agentlan/v1/ws"))
        assertEquals("ws://localhost:9000/agentlan/v1/ws", LocalNetworkPolicy.wsUrl("localhost", 9000, "relative"))
    }
}
