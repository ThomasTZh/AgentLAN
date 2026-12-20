package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.proto.TranscriptItem

/**
 * Pure scroll rules for the chat transcript. The Compose wiring lives in
 * [ChatContent]; these helpers keep "what counts as new content" and when the
 * Jump to latest control is visible unit-testable.
 */
object ChatScrollPolicy {
    /**
     * Identifies the newest transcript content. Appending a message or updating
     * the latest item (streaming text, status, tool output, attachments) changes
     * the marker; changes to older items do not count as new content below the
     * reader. Saved in the transcript so an unseen-update indicator survives a
     * screen recreation.
     */
    fun contentMarker(items: List<TranscriptItem>): String {
        val newest = items.lastOrNull() ?: return "empty"
        return buildString {
            append(newest.id)
            append('|').append(newest.role)
            append('|').append(newest.kind)
            append('|').append(newest.createdAt)
            append('|').append(newest.updatedAt)
            append('|').append(newest.status.orEmpty())
            append('|').append(newest.text.length)
            append('|').append(newest.text.hashCode())
            append('|').append(newest.tool?.status.orEmpty())
            append('|').append(newest.tool?.output?.length ?: 0)
            append('|').append(newest.tool?.output?.hashCode() ?: 0)
            append('|').append(newest.attachments.joinToString(",") { "${it.id}:${it.name}:${it.size}" })
        }
    }

    /**
     * True when the reader is at the bottom of the transcript. The list cannot
     * scroll forward at the true end, and the newest entry is also treated as
     * at the bottom once its end is fully visible, so stopping just inside the
     * 8dp bottom content padding still counts as being at the bottom.
     */
    fun isAtBottom(
        canScrollForward: Boolean,
        totalItems: Int,
        lastVisibleIndex: Int?,
        lastVisibleEnd: Int?,
        viewportEnd: Int,
        tolerancePx: Int = 1,
    ): Boolean {
        if (!canScrollForward) return true
        if (totalItems <= 0 || lastVisibleIndex != totalItems - 1) return false
        return lastVisibleEnd != null && lastVisibleEnd <= viewportEnd + tolerancePx
    }

    /**
     * The transcript follows new content only when the reader was already at
     * the bottom before the change; a reader who scrolled up keeps the viewed
     * content exactly where it is.
     */
    fun shouldFollowLatest(atBottomBeforeChange: Boolean): Boolean = atBottomBeforeChange

    /**
     * The control is shown only while the reader is scrolled away from the
     * bottom and newer content has arrived since the bottom was last seen. It
     * is always hidden when the latest content is at the bottom.
     */
    fun showJumpToLatest(
        hasItems: Boolean,
        atBottom: Boolean,
        contentMarker: String,
        lastSeenMarker: String,
    ): Boolean = hasItems && !atBottom && contentMarker != lastSeenMarker
}
