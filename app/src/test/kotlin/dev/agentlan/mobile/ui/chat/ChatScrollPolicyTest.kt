package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.Attachment
import dev.agentlan.mobile.proto.TranscriptItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure scroll rules behind the ChatGPT/Gemini-style transcript:
 * - the content marker changes when newer content arrives or the latest item
 *   streams, but not when an older item changes;
 * - Jump to latest is visible only while scrolled up with unseen newer content;
 * - new content keeps the chat pinned only when the reader was at the bottom.
 */
class ChatScrollPolicyTest {

    private fun user(id: String = "u1", text: String = "Hello", createdAt: Long = 10) =
        TranscriptItem(id = id, role = "user", kind = "message", text = text, createdAt = createdAt)

    private fun assistant(
        id: String = "a1",
        text: String = "Reply",
        createdAt: Long = 20,
        status: String? = "complete",
    ) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "message",
        text = text,
        createdAt = createdAt,
        status = status,
    )

    @Test
    fun emptyTranscriptHasAStableMarker() {
        assertEquals(ChatScrollPolicy.contentMarker(emptyList()), ChatScrollPolicy.contentMarker(emptyList()))
    }

    @Test
    fun identicalTranscriptsKeepTheSameMarker() {
        val first = listOf(user(), assistant())
        val second = listOf(user(), assistant())
        assertEquals(ChatScrollPolicy.contentMarker(first), ChatScrollPolicy.contentMarker(second))
    }

    @Test
    fun appendingAMessageChangesTheMarker() {
        val before = listOf(user(), assistant(id = "a1", createdAt = 20))
        val after = before + assistant(id = "a2", text = "Later", createdAt = 30)
        assertNotEquals(ChatScrollPolicy.contentMarker(before), ChatScrollPolicy.contentMarker(after))
    }

    @Test
    fun streamingTheNewestItemChangesTheMarker() {
        val before = listOf(user(), assistant(text = "Hel", status = "streaming"))
        val after = listOf(user(), assistant(text = "Hello world", status = "streaming"))
        assertNotEquals(ChatScrollPolicy.contentMarker(before), ChatScrollPolicy.contentMarker(after))
    }

    @Test
    fun settlingTheNewestItemOrItsToolOutputChangesTheMarker() {
        val streaming = listOf(user(), assistant(text = "Done", status = "streaming"))
        val complete = listOf(user(), assistant(text = "Done", status = "complete"))
        assertNotEquals(ChatScrollPolicy.contentMarker(streaming), ChatScrollPolicy.contentMarker(complete))

        val tool = TranscriptItem(
            id = "t1",
            role = "assistant",
            kind = "tool",
            status = "running",
            tool = dev.agentlan.mobile.proto.ToolState(
                callId = "c1",
                name = "bash",
                output = "line 1",
                status = "running",
            ),
            createdAt = 20,
        )
        val toolDone = tool.copy(tool = tool.tool!!.copy(output = "line 1\nline 2", status = "completed"))
        assertNotEquals(
            ChatScrollPolicy.contentMarker(listOf(user(), tool)),
            ChatScrollPolicy.contentMarker(listOf(user(), toolDone)),
        )
    }

    @Test
    fun attachmentChangesOnTheNewestItemChangeTheMarker() {
        val without = listOf(user(), assistant())
        val with = listOf(
            user(),
            assistant().copy(attachments = listOf(Attachment(id = "up_1", name = "note.txt"))),
        )
        assertNotEquals(ChatScrollPolicy.contentMarker(without), ChatScrollPolicy.contentMarker(with))
    }

    @Test
    fun changingAnOlderItemDoesNotCountAsNewLatestContent() {
        val before = listOf(user(text = "first"), assistant(text = "newest reply"))
        val after = listOf(user(text = "first, edited long ago"), assistant(text = "newest reply"))
        assertEquals(ChatScrollPolicy.contentMarker(before), ChatScrollPolicy.contentMarker(after))
    }

    @Test
    fun jumpToLatestIsHiddenAtTheBottomEvenWhenContentChanged() {
        assertFalse(
            ChatScrollPolicy.showJumpToLatest(
                hasItems = true,
                atBottom = true,
                contentMarker = "new",
                lastSeenMarker = "old",
            ),
        )
    }

    @Test
    fun jumpToLatestIsHiddenWhileScrolledUpWithoutNewContent() {
        assertFalse(
            ChatScrollPolicy.showJumpToLatest(
                hasItems = true,
                atBottom = false,
                contentMarker = "same",
                lastSeenMarker = "same",
            ),
        )
    }

    @Test
    fun jumpToLatestIsShownWhileScrolledUpWithUnseenNewContent() {
        assertTrue(
            ChatScrollPolicy.showJumpToLatest(
                hasItems = true,
                atBottom = false,
                contentMarker = "new",
                lastSeenMarker = "old",
            ),
        )
    }

    @Test
    fun jumpToLatestIsNeverShownForAnEmptyTranscript() {
        assertFalse(
            ChatScrollPolicy.showJumpToLatest(
                hasItems = false,
                atBottom = false,
                contentMarker = "new",
                lastSeenMarker = "old",
            ),
        )
    }

    @Test
    fun onlyAReaderAlreadyAtTheBottomFollowsNewContent() {
        assertTrue(ChatScrollPolicy.shouldFollowLatest(atBottomBeforeChange = true))
        assertFalse(ChatScrollPolicy.shouldFollowLatest(atBottomBeforeChange = false))
    }

    @Test
    fun atTheBottomWhenTheListCannotScrollForward() {
        assertTrue(
            ChatScrollPolicy.isAtBottom(
                canScrollForward = false,
                totalItems = 30,
                lastVisibleIndex = 20,
                lastVisibleEnd = 900,
                viewportEnd = 1000,
            ),
        )
    }

    @Test
    fun aFullyVisibleNewestEntryInsideTheBottomPaddingCountsAsAtTheBottom() {
        assertTrue(
            ChatScrollPolicy.isAtBottom(
                canScrollForward = true,
                totalItems = 30,
                lastVisibleIndex = 29,
                lastVisibleEnd = 990,
                viewportEnd = 1000,
            ),
        )
    }

    @Test
    fun scrolledUpAwayFromTheNewestEntryIsNotAtTheBottom() {
        assertFalse(
            ChatScrollPolicy.isAtBottom(
                canScrollForward = true,
                totalItems = 30,
                lastVisibleIndex = 12,
                lastVisibleEnd = 980,
                viewportEnd = 1000,
            ),
        )
    }

    @Test
    fun aNewestEntryCutOffBelowTheViewportIsNotAtTheBottom() {
        assertFalse(
            ChatScrollPolicy.isAtBottom(
                canScrollForward = true,
                totalItems = 30,
                lastVisibleIndex = 29,
                lastVisibleEnd = 1040,
                viewportEnd = 1000,
            ),
        )
    }

    @Test
    fun anEmptyListCannotBeScrolledAwayFromTheBottom() {
        assertTrue(
            ChatScrollPolicy.isAtBottom(
                canScrollForward = false,
                totalItems = 0,
                lastVisibleIndex = null,
                lastVisibleEnd = null,
                viewportEnd = 1000,
            ),
        )
        assertFalse(
            ChatScrollPolicy.isAtBottom(
                canScrollForward = true,
                totalItems = 0,
                lastVisibleIndex = null,
                lastVisibleEnd = null,
                viewportEnd = 1000,
            ),
        )
    }
}
