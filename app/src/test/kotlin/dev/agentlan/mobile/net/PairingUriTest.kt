package dev.agentlan.mobile.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingUriTest {

    @Test
    fun parsesTheDocumentedPairingUri() {
        val result = PairingUri.parse(
            "agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=Desk%20DSH",
        )
        val pairing = result.pairing
        assertNotNull(result.error, pairing)
        assertEquals("192.168.0.15", pairing!!.host)
        assertEquals(3083, pairing.port)
        assertEquals("123456", pairing.pin)
        assertEquals("dsh", pairing.harness)
        assertEquals("Desk DSH", pairing.name)
        assertEquals("http://192.168.0.15:3083", pairing.baseUrl)
    }

    @Test
    fun decodesPlusEncodedNamesAndPercentEncoding() {
        val plus = PairingUri.parse("agentlan://pair?v=1&host=192.168.0.15&port=7691&pin=000123&harness=pi&name=Desk+Pi")
        assertEquals("Desk Pi", plus.pairing!!.name)
        assertEquals(7691, plus.pairing!!.port)
        // Leading zeros are significant.
        assertEquals("000123", plus.pairing!!.pin)

        val encoded = PairingUri.parse(
            "agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=Desk%20%26%20Lab",
        )
        assertEquals("Desk & Lab", encoded.pairing!!.name)
    }

    @Test
    fun acceptsIpv6InBracketsAndLocalHostNames() {
        val v6 = PairingUri.parse("agentlan://pair?v=1&host=%5Bfd00%3A%3A5%5D&port=3083&pin=123456&harness=dsh")
        assertEquals("fd00::5", v6.pairing!!.host)
        assertEquals("http://[fd00::5]:3083", v6.pairing!!.baseUrl)

        val name = PairingUri.parse("agentlan://pair?v=1&host=desk.local&port=7691&pin=654321&harness=pi")
        assertEquals("desk.local", name.pairing!!.host)
        assertNull(name.pairing!!.name)
    }

    @Test
    fun keepsUnknownHarnessesForTheNotSupportedMessage() {
        val result = PairingUri.parse("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=future-harness")
        assertEquals("future-harness", result.pairing!!.harness)
    }

    @Test
    fun rejectsWrongVersionAndScheme() {
        assertTrue(PairingUri.parse("agentlan://pair?v=2&host=192.168.0.15&port=3083&pin=123456&harness=dsh").error!!.contains("version"))
        assertTrue(PairingUri.parse("agentlan://pair?host=192.168.0.15&port=3083&pin=123456&harness=dsh").error!!.contains("version"))
        assertTrue(PairingUri.parse("http://192.168.0.15:3083").error!!.contains("not an AgentLAN pairing code"))
        assertTrue(PairingUri.parse("agentlan://other?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh").error!!.contains("not an AgentLAN pairing code"))
        assertTrue(PairingUri.parse("agentlan://pair").error!!.contains("no fields"))
        assertTrue(PairingUri.parse("agentlan://pair?").error!!.contains("no fields"))
        assertTrue(PairingUri.parse("").error!!.contains("empty"))
    }

    @Test
    fun rejectsMissingOrInvalidFields() {
        fun errorOf(uri: String) = PairingUri.parse(uri).error
        assertNotNull(errorOf("agentlan://pair?v=1&port=3083&pin=123456&harness=dsh"))
        assertNotNull(errorOf("agentlan://pair?v=1&host=192.168.0.15&pin=123456&harness=dsh"))
        assertNotNull(errorOf("agentlan://pair?v=1&host=192.168.0.15&port=3083&harness=dsh"))
        assertNotNull(errorOf("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456"))
        for (port in listOf("0", "65536", "abc", "-1", "3083.0")) {
            assertNotNull("port $port", errorOf("agentlan://pair?v=1&host=192.168.0.15&port=$port&pin=123456&harness=dsh"))
        }
        for (pin in listOf("12345", "1234567", "12345a", "", " 123456")) {
            assertNotNull("pin $pin", errorOf("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=$pin&harness=dsh"))
        }
        for (harness in listOf("DSH", "-dsh", "dsh_", "toolong".repeat(10), "")) {
            assertNotNull("harness $harness", errorOf("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=$harness"))
        }
    }

    @Test
    fun rejectsPublicAndOverlayHostsBeforeAnyConnection() {
        val public = PairingUri.parse("agentlan://pair?v=1&host=8.8.8.8&port=3083&pin=123456&harness=dsh")
        assertNull(public.pairing)
        assertTrue(public.error!!.contains("private LAN", ignoreCase = true))

        assertNull(PairingUri.parse("agentlan://pair?v=1&host=100.64.0.5&port=3083&pin=123456&harness=dsh").pairing)
        assertNull(PairingUri.parse("agentlan://pair?v=1&host=example.com&port=3083&pin=123456&harness=dsh").pairing)
        assertNull(PairingUri.parse("agentlan://pair?v=1&host=2001:db8::1&port=3083&pin=123456&harness=dsh").pairing)
    }

    @Test
    fun rejectsInvalidHostSyntaxControlCharactersAndOversizedInput() {
        assertNull(PairingUri.parse("agentlan://pair?v=1&host=bad%20host&port=3083&pin=123456&harness=dsh").pairing)
        assertNull(PairingUri.parse("agentlan://pair?v=1&host=192.168.0.15%0A&port=3083&pin=123456&harness=dsh").pairing)
        val control = PairingUri.parse("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh" + "\u0001")
        assertNotNull(control.error)
        val huge = "agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=" + "a".repeat(5000)
        assertTrue(PairingUri.parse(huge).error!!.contains("too large"))
    }

    @Test
    fun trimsNameAndRejectsOverlongNames() {
        val trimmed = PairingUri.parse("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=%20Desk%20")
        assertEquals("Desk", trimmed.pairing!!.name)

        val blank = PairingUri.parse("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=%20%20")
        assertNull(blank.pairing!!.name)

        val long = "agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=" + "a".repeat(129)
        assertTrue(PairingUri.parse(long).error!!.contains("too long"))
    }

    @Test
    fun firstDuplicateKeyWins() {
        val result = PairingUri.parse("agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&pin=999999")
        assertEquals("123456", result.pairing!!.pin)
    }
}
