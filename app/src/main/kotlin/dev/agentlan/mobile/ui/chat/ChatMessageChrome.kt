package dev.agentlan.mobile.ui.chat

/**
 * Pure message-chrome placement rules for the chat transcript. The Compose
 * wiring lives in [ChatContent] / [WorkDetailsView].
 */
object ChatMessageChrome {
    /**
     * True when a thin neutral-gray separator belongs above the top-level entry
     * at [index]: only for an assistant output answer (`role == assistant`,
     * `kind == message`) immediately following a Work details group. The group
     * is unboxed, so the separator is the only line between its disclosure
     * rows and the answer; an answer without a preceding group, a group with
     * no following answer, and any entry between them do not get a line.
     */
    fun showWorkDetailsSeparator(entries: List<TranscriptEntry>, index: Int): Boolean {
        if (index <= 0 || index >= entries.size) return false
        val current = entries[index] as? TranscriptEntry.Item ?: return false
        if (current.item.role != "assistant" || current.item.kind != "message") return false
        return entries[index - 1] is TranscriptEntry.WorkGroup
    }
}
