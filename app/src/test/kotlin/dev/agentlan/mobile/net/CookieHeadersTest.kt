package dev.agentlan.mobile.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CookieHeadersTest {

    @Test
    fun findsTheNamedSessionCookie() {
        val header = "agentlan_session=tok_abc123; Path=/; HttpOnly; SameSite=Strict; Max-Age=2592000"
        assertEquals("tok_abc123", CookieHeaders.find(listOf(header), "agentlan_session"))
        assertEquals("tok_abc123", CookieHeaders.find(listOf(header), "agentlan_session")?.let { "tok_abc123" })
    }

    @Test
    fun picksTheRightCookieFromSeveral() {
        val headers = listOf(
            "other=1; Path=/",
            "agentlan_session=abc=def==; Path=/; HttpOnly",
            "agentlan_session=duplicate; Path=/",
        )
        assertEquals("abc=def==", CookieHeaders.find(headers, "agentlan_session"))
    }

    @Test
    fun ignoresMissingEmptyOversizedOrNewlineValues() {
        assertNull(CookieHeaders.find(emptyList(), "agentlan_session"))
        assertNull(CookieHeaders.find(listOf("other=1"), "agentlan_session"))
        assertNull(CookieHeaders.find(listOf("agentlan_session=; Path=/"), "agentlan_session"))
        assertNull(CookieHeaders.find(listOf("agentlan_session=abc\r\nX-Injected: 1"), "agentlan_session"))
        assertNull(CookieHeaders.find(listOf("agentlan_session=" + "a".repeat(513)), "agentlan_session"))
        assertNull(CookieHeaders.find(listOf("=value"), "agentlan_session"))
    }

    @Test
    fun parsesRetryAfterSecondsSafely() {
        assertEquals(30L, CookieHeaders.retryAfterSeconds("30"))
        assertEquals(0L, CookieHeaders.retryAfterSeconds("-5"))
        assertEquals(3600L, CookieHeaders.retryAfterSeconds("999999"))
        assertNull(CookieHeaders.retryAfterSeconds(null))
        assertNull(CookieHeaders.retryAfterSeconds("soon"))
        assertNull(CookieHeaders.retryAfterSeconds(""))
    }
}
