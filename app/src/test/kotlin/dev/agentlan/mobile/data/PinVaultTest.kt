package dev.agentlan.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PinVaultTest {

    private class MemoryBlobStore : BlobStore {
        val values = LinkedHashMap<String, String>()
        var failWrites = false

        override fun get(key: String): String? = values[key]

        override fun put(key: String, value: String): Boolean {
            if (failWrites) return false
            values[key] = value
            return true
        }

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun clear() {
            values.clear()
        }
    }

    /** Reversible JVM stand-in for the Keystore sealer; the real one is Android-only. */
    private class FakeSealer : PinSealer {
        override fun seal(plaintext: String): String {
            val bytes = ("salt:" + plaintext.reversed()).toByteArray(Charsets.UTF_8)
            return "sealed:" + Base64.getEncoder().encodeToString(bytes)
        }

        override fun open(blob: String): String? {
            if (!blob.startsWith("sealed:")) return null
            return runCatching {
                val decoded = String(Base64.getDecoder().decode(blob.removePrefix("sealed:")), Charsets.UTF_8)
                if (!decoded.startsWith("salt:")) return null
                decoded.removePrefix("salt:").reversed()
            }.getOrNull()
        }
    }

    private class FailingSealer : PinSealer {
        override fun seal(plaintext: String): String? = null
        override fun open(blob: String): String? = null
    }

    private class ThrowingSealer : PinSealer {
        override fun seal(plaintext: String): String = error("keystore unavailable")
        override fun open(blob: String): String = error("keystore unavailable")
    }

    @Test
    fun storesAndReadsPinsThroughTheSealer() {
        val blobs = MemoryBlobStore()
        val vault = PinVault(blobs, FakeSealer())
        assertTrue(vault.put("c1", "123456"))
        assertTrue(vault.has("c1"))
        assertEquals("123456", vault.get("c1"))
        assertNull(vault.get("unknown"))
        assertFalse(vault.has("unknown"))

        assertTrue(vault.put("c1", "000123"))
        assertEquals("000123", vault.get("c1"))
        assertTrue(vault.put("c2", "654321"))
        assertEquals("654321", vault.get("c2"))
        vault.remove("c1")
        assertNull(vault.get("c1"))
        assertFalse(vault.has("c1"))
        assertEquals("654321", vault.get("c2"))
    }

    @Test
    fun storedBlobsNeverContainThePlaintextPin() {
        val blobs = MemoryBlobStore()
        val vault = PinVault(blobs, FakeSealer())
        val pins = listOf("123456", "000000", "987654")
        pins.forEachIndexed { index, pin -> assertTrue(vault.put("c$index", pin)) }
        assertEquals(3, blobs.values.size)
        for ((key, value) in blobs.values.toMap()) {
            assertFalse("key $key", key.contains("123456"))
            assertFalse("value for $key", value.contains("123456"))
            assertFalse("value for $key", value.contains("000000"))
            assertFalse("value for $key", value.contains("987654"))
            assertTrue("value for $key", value.startsWith("sealed:"))
        }
        assertTrue(blobs.values.keys.all { it.startsWith("pin_") })
    }

    @Test
    fun corruptBlobsReadAsMissingInsteadOfCrashing() {
        val blobs = MemoryBlobStore()
        val vault = PinVault(blobs, FakeSealer())
        blobs.values["pin_c1"] = "not-sealed-at-all"
        assertNull(vault.get("c1"))
        assertTrue(vault.has("c1"))
        blobs.values["pin_c2"] = "sealed:!!!not-base64!!!"
        assertNull(vault.get("c2"))
    }

    @Test
    fun failedOrThrowingSealerNeverStoresPlaintext() {
        val blobs = MemoryBlobStore()
        val failing = PinVault(blobs, FailingSealer())
        assertFalse(failing.put("c1", "123456"))
        assertFalse(failing.has("c1"))
        assertTrue(blobs.values.isEmpty())

        val throwing = PinVault(blobs, ThrowingSealer())
        assertFalse(throwing.put("c1", "123456"))
        assertNull(throwing.get("c1"))
        assertTrue(blobs.values.isEmpty())
    }

    @Test
    fun rejectsBlankKeysAndPins() {
        val blobs = MemoryBlobStore()
        val vault = PinVault(blobs, FakeSealer())
        assertFalse(vault.put("", "123456"))
        assertFalse(vault.put("c1", ""))
        assertNull(vault.get(""))
        assertFalse(vault.has(""))
        vault.remove("")
        assertTrue(blobs.values.isEmpty())
    }

    @Test
    fun clearRemovesEverySealedPin() {
        val blobs = MemoryBlobStore()
        val vault = PinVault(blobs, FakeSealer())
        vault.put("c1", "123456")
        vault.put("c2", "654321")
        vault.clear()
        assertNull(vault.get("c1"))
        assertNull(vault.get("c2"))
        assertTrue(blobs.values.isEmpty())
    }

    @Test
    fun writeFailureReportsFalseAndLeavesNothingBehind() {
        val blobs = MemoryBlobStore()
        val vault = PinVault(blobs, FakeSealer())
        blobs.failWrites = true
        assertFalse(vault.put("c1", "123456"))
        assertFalse(vault.has("c1"))
        blobs.failWrites = false
        assertTrue(vault.put("c1", "123456"))
        assertEquals("123456", vault.get("c1"))
        assertNotNull(blobs.values["pin_c1"])
    }
}
