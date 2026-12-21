package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TranscriptItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure target selection tests for the floating previous/next user-message
 * arrows: the target is always the closest user message above or below the
 * first visible entry, including long/grouped assistant turns; missing
 * entries, empty chats, chats without user messages and the first/last user
 * message yield no target instead of wrapping or inventing one.
 */
class UserMessageNavigationTest {

    private fun user(id: String, createdAt: Long = 0) =
        TranscriptItem(id = id, role = "user", kind = "message", text = "prompt $id", createdAt = createdAt)

    private fun assistant(id: String, createdAt: Long = 0, text: String = "answer $id") =
        TranscriptItem(id = id, role = "assistant", kind = "message", text = text, createdAt = createdAt)

    private fun thinking(id: String, createdAt: Long = 0) =
        TranscriptItem(id = id, role = "assistant", kind = "thinking", text = "reasoning $id", createdAt = createdAt)

    private fun notice(id: String, createdAt: Long = 0) =
        TranscriptItem(id = id, role = "assistant", kind = "notice", text = "notice $id", createdAt = createdAt)

    private fun entries(vararg items: TranscriptItem): List<TranscriptEntry> =
        WorkDetailsBuilder.build(items.toList()).entries

    private inline fun <reified T : TranscriptEntry> List<TranscriptEntry>.indexOfFirstEntry(
        predicate: (T) -> Boolean,
    ): Int = indexOfFirst { it is T && predicate(it) }

    private fun List<TranscriptEntry>.indexOfItem(id: String): Int =
        indexOfFirstEntry<TranscriptEntry.Item> { it.item.id == id }

    private fun previous(entries: List<TranscriptEntry>, firstVisibleIndex: Int?): Int? =
        UserMessageNavigation.previousTargetIndex(entries, firstVisibleIndex)

    private fun next(entries: List<TranscriptEntry>, firstVisibleIndex: Int?): Int? =
        UserMessageNavigation.nextTargetIndex(entries, firstVisibleIndex)

    @Test
    fun previousAndNextTargetsFollowTheUserMessagesAcrossAssistantAnswers() {
        val entries = entries(
            user("u1", 1),
            assistant("a1", 2),
            user("u2", 3),
            assistant("a2", 4),
            user("u3", 5),
            assistant("a3", 6),
        )
        val u1 = entries.indexOfItem("u1")
        val a1 = entries.indexOfItem("a1")
        val u2 = entries.indexOfItem("u2")
        val a2 = entries.indexOfItem("a2")
        val u3 = entries.indexOfItem("u3")
        val a3 = entries.indexOfItem("a3")

        // First user message: only a newer target exists.
        assertNull(previous(entries, u1))
        assertEquals(u2, next(entries, u1))

        // Viewing an assistant answer: Up returns to its prompt, Down advances
        // to the next user message.
        assertEquals(u1, previous(entries, a1))
        assertEquals(u2, next(entries, a1))
        assertEquals(u2, previous(entries, a2))
        assertEquals(u3, next(entries, a2))
        assertEquals(u3, previous(entries, a3))
        assertNull(next(entries, a3))

        // Aligned at a user message: Up goes to the older user message and
        // Down to the newer one (never staying on the current message).
        assertEquals(u1, previous(entries, u2))
        assertEquals(u3, next(entries, u2))
        assertEquals(u2, previous(entries, u3))
        assertNull(next(entries, u3))
    }

    @Test
    fun longAssistantAnswersAndWorkDetailsGroupsStillTargetThePromptingUserMessage() {
        val longAnswer = "Start of a long answer\n\n" + "paragraph ".repeat(200) + "\n\nEnd"
        val entries = entries(
            user("u1", 1),
            thinking("th1", 2),
            assistant("a1-long", 3, text = longAnswer),
            user("u2", 4),
            thinking("th2", 5),
            assistant("a2-long", 6, text = longAnswer),
            user("u3", 7),
            thinking("th3", 8),
            assistant("a3", 9, text = "short answer"),
        )
        val group1 = entries.indexOfFirstEntry<TranscriptEntry.WorkGroup> { it.group.key == "th1" }
        val a1 = entries.indexOfItem("a1-long")
        val u2 = entries.indexOfItem("u2")
        val group2 = entries.indexOfFirstEntry<TranscriptEntry.WorkGroup> { it.group.key == "th2" }
        val a2 = entries.indexOfItem("a2-long")
        val u3 = entries.indexOfItem("u3")

        // The long answer itself is a single top-level entry. While its top (or
        // any of the turn's work) is first visible, Up resolves the user message
        // that prompted it and Down resolves the next modern user message.
        assertEquals(u2, previous(entries, a2))
        assertEquals(u3, next(entries, a2))
        assertEquals(u2, previous(entries, group2))
        assertEquals(u3, next(entries, group2))
        assertEquals(entries.indexOfItem("u1"), previous(entries, group1))
        assertEquals(u2, next(entries, group1))
        assertEquals(entries.indexOfItem("u1"), previous(entries, a1))
        assertEquals(u2, next(entries, a1))

        // Aligned at the last user message: Up goes to the older prompt and
        // Down has no newer user message; viewing its answer still resolves
        // the last user message as Up and no Down target.
        val u1 = entries.indexOfItem("u1")
        val u3Answer = entries.indexOfItem("a3")
        assertEquals(u1, previous(entries, u2))
        assertEquals(entries.indexOfItem("u3"), next(entries, u2))
        assertEquals(u3, previous(entries, u3Answer))
        assertNull(next(entries, u3Answer))
        assertNull(previous(entries, u1))
        assertEquals(u2, next(entries, u1))
    }

    @Test
    fun noTargetsForMissingEntriesEmptyChatsOrChatsWithoutUserMessages() {
        val noUsers = entries(
            notice("n1", 1),
            assistant("a1", 2),
            notice("n2", 3),
            assistant("a2", 4),
        )
        assertTrueNullForEveryAnchor(noUsers)

        assertNull(previous(emptyList(), 0))
        assertNull(next(emptyList(), 0))
        assertNull(previous(noUsers, null))
        assertNull(next(noUsers, null))
    }

    private fun assertTrueNullForEveryAnchor(entries: List<TranscriptEntry>) {
        for (anchor in entries.indices) {
            assertNull("anchor $anchor has no previous user message", previous(entries, anchor))
            assertNull("anchor $anchor has no next user message", next(entries, anchor))
        }
    }

    @Test
    fun firstAndLastUserMessageBoundariesAndSingleUserChatsDisableTheRightArrow() {
        // Leading non-user entries before the first user message: Down reaches
        // it, Up has no target.
        val leading = entries(
            notice("n1", 1),
            assistant("a0", 2),
            user("u1", 3),
            assistant("a1", 4),
        )
        val n1 = leading.indexOfItem("n1")
        val a0 = leading.indexOfItem("a0")
        val u1 = leading.indexOfItem("u1")
        val a1 = leading.indexOfItem("a1")
        assertNull(previous(leading, n1))
        assertEquals(u1, next(leading, n1))
        assertNull(previous(leading, a0))
        assertEquals(u1, next(leading, a0))
        assertNull(previous(leading, u1))
        assertNull(next(leading, u1))
        assertEquals(u1, previous(leading, a1))
        assertNull(next(leading, a1))

        // A single user message and its answer never expose the other user
        // message as a target.
        val single = entries(user("only", 1), assistant("only-answer", 2))
        val only = single.indexOfItem("only")
        val onlyAnswer = single.indexOfItem("only-answer")
        assertNull(previous(single, only))
        assertNull(next(single, only))
        assertEquals(only, previous(single, onlyAnswer))
        assertNull(next(single, onlyAnswer))
    }

    @Test
    fun outOfRangeAnchorsClampToTheFirstOrLastEntry() {
        val entries = entries(user("u1", 1), assistant("a1", 2), user("u2", 3), assistant("a2", 4))
        val u1 = entries.indexOfItem("u1")
        val u2 = entries.indexOfItem("u2")

        assertNull(previous(entries, -5))
        assertEquals(u2, next(entries, -5))
        assertEquals(u2, previous(entries, 99))
        assertNull(next(entries, 99))
        // Clamping a valid boundary anchor behaves identically.
        assertNull(previous(entries, u1))
        assertEquals(u1, previous(entries, u2))
    }

    @Test
    fun nonMessageUserItemsAreNotNavigationTargets() {
        val userNotice = TranscriptItem(id = "un1", role = "user", kind = "notice", text = "not a prompt")
        val entries = entries(
            user("u1", 1),
            userNotice,
            user("u2", 2),
        )
        assertEquals(listOf("u1", "un1", "u2"), entries.map { (it as TranscriptEntry.Item).item.id })
        val u1 = entries.indexOfItem("u1")
        val u2 = entries.indexOfItem("u2")
        assertEquals(u2, next(entries, u1))
        assertEquals(u1, previous(entries, u2))
    }
}
