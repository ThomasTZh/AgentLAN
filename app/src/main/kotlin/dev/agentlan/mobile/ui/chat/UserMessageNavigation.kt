package dev.agentlan.mobile.ui.chat

/**
 * Pure target selection for the floating previous/next user-message arrows.
 * Targets are top-level transcript entry indexes so the chat can align the
 * target user message's top with the viewport top. The first visible entry is
 * the reference: Up selects the closest user message strictly above it (so a
 * long assistant answer leads back to the prompt that produced it), and Down
 * selects the closest user message strictly below it.
 */
object UserMessageNavigation {
    private fun isUserMessage(entry: TranscriptEntry): Boolean =
        entry is TranscriptEntry.Item &&
            entry.item.role == "user" &&
            entry.item.kind == "message"

    /** Index of the previous (older) user message, or null when there is none. */
    fun previousTargetIndex(entries: List<TranscriptEntry>, firstVisibleIndex: Int?): Int? {
        if (entries.isEmpty() || firstVisibleIndex == null) return null
        val anchor = firstVisibleIndex.coerceIn(0, entries.lastIndex)
        for (index in (anchor - 1) downTo 0) {
            if (isUserMessage(entries[index])) return index
        }
        return null
    }

    /** Index of the next (newer) user message, or null when there is none. */
    fun nextTargetIndex(entries: List<TranscriptEntry>, firstVisibleIndex: Int?): Int? {
        if (entries.isEmpty() || firstVisibleIndex == null) return null
        val anchor = firstVisibleIndex.coerceIn(0, entries.lastIndex)
        for (index in (anchor + 1)..entries.lastIndex) {
            if (isUserMessage(entries[index])) return index
        }
        return null
    }
}
