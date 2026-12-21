package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TranscriptItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure placement tests for the Work details / assistant-answer separator:
 * the thin line appears only above an assistant output answer immediately
 * following a Work details group. An answer with no work details, a group with
 * no following answer, a notice between them, and out-of-range indexes do not
 * get a separator.
 */
class ChatMessageChromeTest {

    private fun user(id: String) =
        TranscriptItem(id = id, role = "user", kind = "message", text = "prompt $id")

    private fun assistant(id: String, status: String = "complete") =
        TranscriptItem(id = id, role = "assistant", kind = "message", text = "answer $id", status = status)

    private fun thinking(id: String) =
        TranscriptItem(id = id, role = "assistant", kind = "thinking", text = "reasoning $id", status = "complete")

    private fun notice(id: String) =
        TranscriptItem(id = id, role = "assistant", kind = "notice", text = "notice $id")

    private fun entries(vararg items: TranscriptItem): List<TranscriptEntry> =
        WorkDetailsBuilder.build(items.toList()).entries

    private fun List<TranscriptEntry>.indexOfItem(id: String): Int =
        indexOfFirst { it is TranscriptEntry.Item && it.item.id == id }

    private fun List<TranscriptEntry>.indexOfWorkGroup(key: String): Int =
        indexOfFirst { it is TranscriptEntry.WorkGroup && it.group.key == key }

    private fun separatorAt(entries: List<TranscriptEntry>, index: Int): Boolean =
        ChatMessageChrome.showWorkDetailsSeparator(entries, index)

    @Test
    fun separatorIsOnlyAboveAnAssistantAnswerImmediatelyAfterAWorkDetailsGroup() {
        val entries = entries(
            user("u1"),
            thinking("th1"),
            assistant("a1"),
            user("u2"),
            assistant("a2"),
        )
        val group = entries.indexOfWorkGroup("th1")
        val u1 = entries.indexOfItem("u1")
        val a1 = entries.indexOfItem("a1")
        val u2 = entries.indexOfItem("u2")
        val a2 = entries.indexOfItem("a2")

        assertEquals(listOf("u1", "work-details-th1", "a1", "u2", "a2"), entries.map { entry ->
            when (entry) {
                is TranscriptEntry.Item -> entry.item.id
                is TranscriptEntry.WorkGroup -> "work-details-${entry.group.key}"
            }
        })
        assertTrue(separatorAt(entries, a1))
        assertFalse(separatorAt(entries, u1))
        assertFalse(separatorAt(entries, group))
        assertFalse(separatorAt(entries, u2))
        // A later assistant answer without a preceding Work details group has
        // no separator.
        assertFalse(separatorAt(entries, a2))
    }

    @Test
    fun assistantAnswersBeforeAGroupAndAfterNoticesGetNoSeparator() {
        val beforeGroup = entries(
            user("u1"),
            assistant("a-pre"),
            thinking("th1"),
            assistant("a-post"),
        )
        assertFalse(separatorAt(beforeGroup, beforeGroup.indexOfItem("a-pre")))
        assertFalse(separatorAt(beforeGroup, beforeGroup.indexOfWorkGroup("th1")))
        assertTrue(separatorAt(beforeGroup, beforeGroup.indexOfItem("a-post")))

        // A notice between the group and the answer breaks adjacency: the line
        // is between the group and the answer, never between a notice/answer.
        val withNotice = entries(
            user("u1"),
            thinking("th1"),
            notice("n1"),
            assistant("a1"),
        )
        assertFalse(separatorAt(withNotice, withNotice.indexOfItem("n1")))
        assertFalse(separatorAt(withNotice, withNotice.indexOfItem("a1")))
    }

    @Test
    fun everyWorkGroupFollowedDirectlyByAnAssistantAnswerGetsOneSeparator() {
        val entries = entries(
            user("u1"),
            thinking("th1"),
            assistant("a1"),
            user("u2"),
            thinking("th2"),
            assistant("a2"),
            user("u3"),
            assistant("a3"),
        )
        assertTrue(separatorAt(entries, entries.indexOfItem("a1")))
        assertTrue(separatorAt(entries, entries.indexOfItem("a2")))
        assertFalse(separatorAt(entries, entries.indexOfItem("a3")))
        assertFalse(separatorAt(entries, entries.indexOfItem("u1")))
        assertFalse(separatorAt(entries, entries.indexOfItem("u2")))
        assertFalse(separatorAt(entries, entries.indexOfItem("u3")))
    }

    @Test
    fun aStreamingAssistantAnswerStillFollowsTheGroupWithASeparator() {
        val entries = entries(
            user("u1"),
            thinking("th1"),
            assistant("a-streaming", status = "streaming"),
        )
        assertTrue(separatorAt(entries, entries.indexOfItem("a-streaming")))
    }

    @Test
    fun noSeparatorForGroupsWithoutAFollowingAnswerOrOutOfRangeIndexes() {
        val groupLast = entries(
            user("u1"),
            thinking("th1"),
        )
        val groupIndex = groupLast.indexOfWorkGroup("th1")
        assertFalse(separatorAt(groupLast, groupIndex))
        assertFalse(separatorAt(groupLast, groupLast.indexOfItem("u1")))

        val onlyAnswer = entries(assistant("a1"))
        assertFalse(separatorAt(onlyAnswer, onlyAnswer.indexOfItem("a1")))

        val entries = entries(user("u1"), thinking("th1"), assistant("a1"))
        assertFalse(separatorAt(emptyList(), 0))
        assertFalse(separatorAt(entries, -1))
        assertFalse(separatorAt(entries, entries.size))
        assertFalse(separatorAt(entries, entries.size + 5))
    }
}
