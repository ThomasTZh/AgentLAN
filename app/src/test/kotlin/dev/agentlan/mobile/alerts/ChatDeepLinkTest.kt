package dev.agentlan.mobile.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatDeepLinkTest {

    @Test
    fun buildsAndParsesASimpleChatLink() {
        val link = ChatDeepLink(connectionId = "conn-1", sessionId = "s1")
        assertEquals("agentlan://chat/conn-1/s1", link.toUriString())
        assertEquals(link, ChatDeepLink.parse(link.toUriString()))
        assertNull(ChatDeepLink.parse("agentlan://chat/conn-1/s1")!!.interactionId)
    }

    @Test
    fun roundTripsThePendingInteractionId() {
        val link = ChatDeepLink(connectionId = "conn-1", sessionId = "s1", interactionId = "i7")
        assertEquals("agentlan://chat/conn-1/s1?interaction=i7", link.toUriString())
        val parsed = ChatDeepLink.parse(link.toUriString())
        assertEquals(link, parsed)
        assertEquals("i7", parsed!!.interactionId)
    }

    @Test
    fun percentEncodesIdsAndRoundTripsSpecialCharacters() {
        val link = ChatDeepLink(
            connectionId = "conn 1/a?b&c=d",
            sessionId = "session/with spaces&more=1",
            interactionId = "i/1 2?x",
        )
        val uri = link.toUriString()
        // The path stays two segments: slashes inside ids are encoded.
        assertEquals(2, uri.substringAfter("agentlan://chat/").substringBefore("?").split('/').size)
        assertEquals(link, ChatDeepLink.parse(uri))
    }

    @Test
    fun roundTripsUnicodeIds() {
        val link = ChatDeepLink(connectionId = "连接-1", sessionId = "会话-2", interactionId = "互动-3")
        assertEquals(link, ChatDeepLink.parse(link.toUriString()))
    }

    @Test
    fun schemeAndHostAreCaseInsensitive() {
        val parsed = ChatDeepLink.parse("AgentLAN://Chat/conn-1/s1?interaction=i1")
        assertEquals(ChatDeepLink("conn-1", "s1", "i1"), parsed)
    }

    @Test
    fun unknownQueryKeysAreIgnoredAndEmptyInteractionMeansNone() {
        val parsed = ChatDeepLink.parse("agentlan://chat/c1/s1?foo=bar&interaction=&baz=1")
        assertEquals(ChatDeepLink("c1", "s1", null), parsed)
        val withInteraction = ChatDeepLink.parse("agentlan://chat/c1/s1?foo=bar&interaction=i9&baz=1")
        assertEquals("i9", withInteraction!!.interactionId)
    }

    @Test
    fun rejectsWrongSchemeHostOrMissingParts() {
        assertNull(ChatDeepLink.parse(""))
        assertNull(ChatDeepLink.parse("   "))
        assertNull(ChatDeepLink.parse("https://chat/c1/s1"))
        assertNull(ChatDeepLink.parse("agentlan://pair/c1/s1"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/"))
        assertNull(ChatDeepLink.parse("agentlan://chat//s1"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/s1/extra"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/s1 with space"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/s1\n"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/%ZZ"))
    }

    @Test
    fun rejectsOversizedPartsAndLinks() {
        assertNull(ChatDeepLink.parse("agentlan://chat/${"a".repeat(513)}/s1"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/${"s".repeat(513)}"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/s1?interaction=${"i".repeat(513)}"))
        assertNull(ChatDeepLink.parse("agentlan://chat/c1/s1?x=${"y".repeat(3000)}"))
    }

    @Test
    fun fromPartsValidatesRequiredAndOptionalIds() {
        assertEquals(ChatDeepLink("c1", "s1", null), ChatDeepLink.fromParts("c1", "s1", null))
        assertEquals(ChatDeepLink("c1", "s1", null), ChatDeepLink.fromParts("c1", "s1", ""))
        assertEquals(ChatDeepLink("c1", "s1", "i1"), ChatDeepLink.fromParts("c1", "s1", "i1"))
        assertNull(ChatDeepLink.fromParts(null, "s1", null))
        assertNull(ChatDeepLink.fromParts("c1", null, null))
        assertNull(ChatDeepLink.fromParts("", "s1", null))
        assertNull(ChatDeepLink.fromParts("c1", "", null))
        assertNull(ChatDeepLink.fromParts("c1", "s1", "bad\nid"))
        assertNull(ChatDeepLink.fromParts("c1", "s1", "i".repeat(513)))
        assertNull(ChatDeepLink.fromParts("c".repeat(513), "s1", null))
    }

    @Test
    fun differentTargetsProduceDifferentLinks() {
        val a = ChatDeepLink("c1", "s1", "i1")
        val b = ChatDeepLink("c1", "s1", "i2")
        assertNotEquals(a.toUriString(), b.toUriString())
        assertNotEquals(ChatDeepLink("c1", "s1").toUriString(), ChatDeepLink("c2", "s1").toUriString())
    }
}
