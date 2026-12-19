package dev.agentlan.mobile.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PinRulesTest {

    @Test
    fun normalizesSixDigitsAndKeepsLeadingZeros() {
        assertEquals("123456", PinRules.normalize("123456"))
        assertEquals("000123", PinRules.normalize("000123"))
        assertEquals("123456", PinRules.normalize("123 456"))
        assertEquals("123456", PinRules.normalize(" 123-456 "))
        assertEquals("000000", PinRules.normalize("000 000"))
    }

    @Test
    fun rejectsAnythingThatIsNotSixAsciiDigits() {
        for (raw in listOf("", "1", "12345", "1234567", "12345a", "abcdef", "１２３４５６", "123\n456")) {
            assertNull(raw, PinRules.normalize(raw))
            assertNotNull(raw, PinRules.validate(raw))
        }
    }

    @Test
    fun validateGivesFriendlyMessages() {
        assertNull(PinRules.validate("123456"))
        assertNull(PinRules.validate("123 456"))
        assertEquals("Enter the 6-digit PIN.", PinRules.validate(""))
        assertEquals("The PIN is six digits.", PinRules.validate("12345"))
        assertEquals("The PIN is six digits.", PinRules.validate("12345a"))
        assertEquals("The PIN contains unsupported characters.", PinRules.validate("123\u0000456"))
    }

    @Test
    fun formatGroupsCompletePins() {
        assertEquals("123 456", PinRules.format("123456"))
        assertEquals("000 123", PinRules.format("000123"))
        assertEquals("12345", PinRules.format("12345"))
    }

    @Test
    fun maskedAndMaskDisplayNeverContainDigits() {
        for (pin in listOf("123456", "000000", "987 654")) {
            val masked = PinRules.masked(pin)
            assertFalse(masked, masked.any { it.isDigit() })
            assertFalse(masked, masked.contains(pin))
        }
        assertEquals("", PinRules.masked(""))
        assertEquals("••• •••", PinRules.maskDisplay("123 456"))
        assertFalse("123 456".let { PinRules.maskDisplay(it).any { ch -> ch.isDigit() } })
    }
}
