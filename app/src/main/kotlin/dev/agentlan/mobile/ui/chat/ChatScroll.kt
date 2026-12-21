package dev.agentlan.mobile.ui.chat

/**
 * Pure scroll rules for the chat transcript. The Compose wiring lives in
 * [ChatContent]; these helpers keep at-bottom detection, the scrolled-up
 * distance that reveals the Jump to latest arrow, and the bottom-pinning
 * state unit-testable.
 */
object ChatScrollPolicy {
    /**
     * The Jump to latest arrow becomes visible once the reader has scrolled up
     * by at least half of the visible chat viewport height. It depends only on
     * the reader's position, never on whether new content has arrived.
     */
    const val JUMP_TO_LATEST_VIEWPORT_FRACTION = 2

    /**
     * True when the reader is at the bottom of the transcript. The list cannot
     * scroll forward at the true bottom, and the newest entry is also treated
     * as at the bottom once its end is fully visible, so stopping just inside
     * the 8dp bottom content padding still counts as being at the bottom.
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
     * Distance in pixels the reader has scrolled up from the true bottom.
     *
     * When the newest entry is composed, its end offset relative to the
     * viewport end is the exact distance. When it is off screen, the distance
     * is the visible overshoot of the last visible entry plus the heights of
     * every entry below it and the spacing between them. Entries that have not
     * been measured yet (new content that arrived while scrolled up) fall back
     * to [estimatedEntryHeightPx], which keeps the half-viewport threshold
     * "roughly half" even when the newest entry is not composed.
     */
    fun distanceFromBottomPx(
        totalItems: Int,
        lastVisibleIndex: Int?,
        lastVisibleEnd: Int?,
        viewportEnd: Int,
        estimatedEntryHeightPx: Int = 0,
        itemSpacingPx: Int = 0,
        stopAtDistancePx: Int = Int.MAX_VALUE,
        hiddenEntryHeightAt: (index: Int) -> Int? = { null },
    ): Int {
        if (totalItems <= 0 || lastVisibleIndex == null || lastVisibleEnd == null) return 0
        var distance = (lastVisibleEnd - viewportEnd).coerceAtLeast(0).toLong()
        if (lastVisibleIndex >= totalItems - 1) return distance.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val spacing = itemSpacingPx.coerceAtLeast(0).toLong()
        for (index in (lastVisibleIndex + 1) until totalItems) {
            val height = (hiddenEntryHeightAt(index) ?: estimatedEntryHeightPx).coerceAtLeast(0).toLong()
            distance += height + spacing
            if (distance >= stopAtDistancePx) break
        }
        return distance.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * The icon-only Jump to latest arrow is shown only for a reader who is not
     * pinned to the bottom and has scrolled up by at least roughly half of the
     * visible viewport height. At or near the bottom, while the pinned view is
     * catching up with new content, and for an empty transcript it stays
     * hidden. New content never changes the result on its own.
     */
    fun showJumpToLatest(
        hasItems: Boolean,
        pinnedToBottom: Boolean,
        atBottom: Boolean,
        distanceFromBottomPx: Int,
        viewportHeightPx: Int,
    ): Boolean {
        if (!hasItems || pinnedToBottom || atBottom || viewportHeightPx <= 0) return false
        return distanceFromBottomPx.toLong() * JUMP_TO_LATEST_VIEWPORT_FRACTION >= viewportHeightPx.toLong()
    }

    /**
     * New bottom-pinning state after a layout or scroll change:
     * - an active scroll started by the reader unpins immediately, even before
     *   the at-bottom check settles; once the scroll stops at the bottom the
     *   view pins again;
     * - reaching the bottom pins the view to new content;
     * - a reader scroll that settled above the bottom unpins;
     * - content growth while scrolled up is not a reader scroll, so a pinned
     *   view keeps following the latest lines while an unpinned reader keeps
     *   their exact position;
     * - while an app-driven scroll is in flight ([autoScrolling]), a transient
     *   at-bottom frame does not change the pin: the caller sets the intended
     *   pin before starting the scroll, so the previous/next user-message jump
     *   from the pinned bottom cannot be re-pinned by its initial frame (and
     *   pinned app scrolls keep following the bottom).
     */
    fun pinnedAfterChange(
        pinned: Boolean,
        atBottom: Boolean,
        readerScrolling: Boolean,
        settledAwayFromBottom: Boolean = false,
        autoScrolling: Boolean = false,
    ): Boolean = when {
        readerScrolling -> false
        autoScrolling -> pinned
        atBottom -> true
        settledAwayFromBottom -> false
        else -> pinned
    }

    /**
     * True when a pinned view needs a programmatic scroll to catch up with
     * growth that happened away from the bottom (new lines from any source,
     * changed row heights, IME or viewport changes). A reader who scrolled up
     * is never moved.
     */
    fun shouldPinToBottom(
        pinned: Boolean,
        atBottom: Boolean,
        scrolling: Boolean,
    ): Boolean = pinned && !atBottom && !scrolling
}
