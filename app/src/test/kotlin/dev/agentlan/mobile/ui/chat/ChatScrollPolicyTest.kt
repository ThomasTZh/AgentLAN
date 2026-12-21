package dev.agentlan.mobile.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure scroll rules behind the v1.4 transcript:
 * - at-bottom detection at the true end and just inside the bottom padding;
 * - the scrolled-up distance used by the half-viewport Jump to latest arrow,
 *   exact when the newest entry is visible and height-based when it is off
 *   screen;
 * - the arrow threshold: shown at half a visible viewport or more, hidden at
 *   the bottom, closer than half a viewport, while pinned, or when empty, and
 *   independent of whether new content has arrived;
 * - the bottom-pinning state: reaching the bottom pins any new source, a
 *   reader scroll away unpins, and content growth while scrolled up never
 *   moves the reader.
 */
class ChatScrollPolicyTest {

    private fun distance(
        totalItems: Int,
        lastVisibleIndex: Int?,
        lastVisibleEnd: Int?,
        viewportEnd: Int,
        estimatedEntryHeightPx: Int = 0,
        itemSpacingPx: Int = 0,
        stopAtDistancePx: Int = Int.MAX_VALUE,
        hiddenEntryHeightAt: (Int) -> Int? = { null },
    ): Int = ChatScrollPolicy.distanceFromBottomPx(
        totalItems = totalItems,
        lastVisibleIndex = lastVisibleIndex,
        lastVisibleEnd = lastVisibleEnd,
        viewportEnd = viewportEnd,
        estimatedEntryHeightPx = estimatedEntryHeightPx,
        itemSpacingPx = itemSpacingPx,
        stopAtDistancePx = stopAtDistancePx,
        hiddenEntryHeightAt = hiddenEntryHeightAt,
    )

    private fun show(
        hasItems: Boolean = true,
        pinnedToBottom: Boolean = false,
        atBottom: Boolean = false,
        distanceFromBottomPx: Int,
        viewportHeightPx: Int,
    ): Boolean = ChatScrollPolicy.showJumpToLatest(
        hasItems = hasItems,
        pinnedToBottom = pinnedToBottom,
        atBottom = atBottom,
        distanceFromBottomPx = distanceFromBottomPx,
        viewportHeightPx = viewportHeightPx,
    )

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

    @Test
    fun distanceIsZeroAtTheTrueBottom() {
        assertEquals(
            0,
            distance(totalItems = 30, lastVisibleIndex = 29, lastVisibleEnd = 1000, viewportEnd = 1000),
        )
    }

    @Test
    fun distanceUsesTheNewestEntryEndWhenItIsVisible() {
        assertEquals(
            250,
            distance(totalItems = 30, lastVisibleIndex = 29, lastVisibleEnd = 1250, viewportEnd = 1000),
        )
    }

    @Test
    fun distanceIsZeroWhenTheNewestEntryEndsAboveTheViewportEnd() {
        assertEquals(
            0,
            distance(totalItems = 30, lastVisibleIndex = 29, lastVisibleEnd = 980, viewportEnd = 1000),
        )
    }

    @Test
    fun distanceIgnoresOffScreenHeightsWhenTheNewestEntryIsVisible() {
        assertEquals(
            250,
            distance(
                totalItems = 3,
                lastVisibleIndex = 2,
                lastVisibleEnd = 1250,
                viewportEnd = 1000,
                hiddenEntryHeightAt = { error("no entry is hidden below a visible newest entry") },
            ),
        )
    }

    @Test
    fun distanceIsZeroWithoutALayoutOrItems() {
        assertEquals(0, distance(totalItems = 0, lastVisibleIndex = null, lastVisibleEnd = null, viewportEnd = 1000))
        assertEquals(0, distance(totalItems = 5, lastVisibleIndex = null, lastVisibleEnd = null, viewportEnd = 1000))
        assertEquals(0, distance(totalItems = 5, lastVisibleIndex = 2, lastVisibleEnd = null, viewportEnd = 1000))
    }

    @Test
    fun distanceSumsHiddenEntryHeightsAndItemSpacing() {
        val heights = mapOf(3 to 50, 4 to 60, 5 to 70)
        assertEquals(
            // 100px visible overshoot + 50 + 60 + 70 hidden heights + 3 * 6px spacing.
            100 + 50 + 60 + 70 + 18,
            distance(
                totalItems = 6,
                lastVisibleIndex = 2,
                lastVisibleEnd = 1100,
                viewportEnd = 1000,
                itemSpacingPx = 6,
                hiddenEntryHeightAt = { index -> heights[index] },
            ),
        )
    }

    @Test
    fun distanceUsesTheFallbackHeightForUnmeasuredHiddenEntries() {
        val heights = mapOf(3 to 50, 5 to 70)
        assertEquals(
            // Entry 4 arrived while scrolled up and has not been composed yet.
            100 + 50 + 40 + 70 + 3 * 6,
            distance(
                totalItems = 6,
                lastVisibleIndex = 2,
                lastVisibleEnd = 1100,
                viewportEnd = 1000,
                estimatedEntryHeightPx = 40,
                itemSpacingPx = 6,
                hiddenEntryHeightAt = { index -> heights[index] },
            ),
        )
    }

    @Test
    fun distanceStopsAccumulatingOnceTheStopDistanceIsReached() {
        // 100px hidden entries: one entry reaches 100, two reach 200 and stop.
        assertEquals(
            200,
            distance(
                totalItems = 100,
                lastVisibleIndex = 0,
                lastVisibleEnd = 1000,
                viewportEnd = 1000,
                stopAtDistancePx = 150,
                hiddenEntryHeightAt = { 100 },
            ),
        )
    }

    @Test
    fun arrowIsHiddenAtTheBottom() {
        assertFalse(show(atBottom = true, distanceFromBottomPx = 0, viewportHeightPx = 1000))
        // Even a stale large distance never overrides being at the bottom.
        assertFalse(show(atBottom = true, distanceFromBottomPx = 800, viewportHeightPx = 1000))
    }

    @Test
    fun arrowIsHiddenWhileThePinnedViewIsFollowingGrowth() {
        // New content made the pinned view transiently away from the bottom;
        // the arrow must not appear while the view is about to pin again.
        assertFalse(
            show(
                pinnedToBottom = true,
                atBottom = false,
                distanceFromBottomPx = 800,
                viewportHeightPx = 1000,
            ),
        )
    }

    @Test
    fun arrowIsHiddenCloserThanHalfTheVisibleViewport() {
        assertFalse(
            show(
                pinnedToBottom = false,
                atBottom = false,
                distanceFromBottomPx = 499,
                viewportHeightPx = 1000,
            ),
        )
    }

    @Test
    fun arrowIsShownAtExactlyHalfTheVisibleViewport() {
        assertTrue(
            show(
                pinnedToBottom = false,
                atBottom = false,
                distanceFromBottomPx = 500,
                viewportHeightPx = 1000,
            ),
        )
    }

    @Test
    fun arrowIsShownBeyondHalfTheVisibleViewportWithoutAnyNewContent() {
        // The policy has no content input: a reader half a viewport or more
        // above the bottom sees the arrow even when nothing new has arrived.
        assertTrue(
            show(
                pinnedToBottom = false,
                atBottom = false,
                distanceFromBottomPx = 501,
                viewportHeightPx = 1000,
            ),
        )
    }

    @Test
    fun arrowThresholdRoundsHalfAnOddViewportDown() {
        assertFalse(
            show(
                pinnedToBottom = false,
                atBottom = false,
                distanceFromBottomPx = 499,
                viewportHeightPx = 999,
            ),
        )
        assertTrue(
            show(
                pinnedToBottom = false,
                atBottom = false,
                distanceFromBottomPx = 500,
                viewportHeightPx = 999,
            ),
        )
    }

    @Test
    fun arrowIsNeverShownForAnEmptyTranscriptOrZeroHeightViewport() {
        assertFalse(
            show(
                hasItems = false,
                pinnedToBottom = false,
                atBottom = false,
                distanceFromBottomPx = 800,
                viewportHeightPx = 1000,
            ),
        )
        assertFalse(
            show(
                pinnedToBottom = false,
                atBottom = false,
                distanceFromBottomPx = 800,
                viewportHeightPx = 0,
            ),
        )
    }

    @Test
    fun reachingTheBottomAlwaysPins() {
        assertTrue(ChatScrollPolicy.pinnedAfterChange(pinned = false, atBottom = true, readerScrolling = false))
        assertTrue(ChatScrollPolicy.pinnedAfterChange(pinned = true, atBottom = true, readerScrolling = false))
    }

    @Test
    fun aProgrammaticJumpAwayFromTheBottomDoesNotRepinOnItsTransientAtBottomFrame() {
        // Previous/next user-message jump from the pinned bottom: the caller
        // sets pinned=false before starting the app-driven scroll. The initial
        // at-bottom frame arrives while autoScrolling=true and must leave the
        // pin false, otherwise the jump's final frame sees pinned=true and snaps
        // back to the newest entry.
        assertFalse(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = false,
                atBottom = true,
                readerScrolling = false,
                autoScrolling = true,
            ),
        )
        assertFalse(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = false,
                atBottom = false,
                readerScrolling = false,
                autoScrolling = true,
            ),
        )
        // Once the jump finishes (autoScrolling=false) at the older user
        // message, the view stays unpinned.
        assertFalse(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = false,
                atBottom = false,
                readerScrolling = false,
                autoScrolling = false,
            ),
        )
        // A pinned app-driven scroll (initial open, Jump to latest, prompt,
        // pin-to-growth) keeps its pin through the in-flight frames.
        assertTrue(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = true,
                atBottom = true,
                readerScrolling = false,
                autoScrolling = true,
            ),
        )
        assertTrue(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = true,
                atBottom = false,
                readerScrolling = false,
                autoScrolling = true,
            ),
        )
        // Once the app scroll settles at the true bottom, the normal at-bottom
        // rule pins again.
        assertTrue(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = false,
                atBottom = true,
                readerScrolling = false,
                autoScrolling = false,
            ),
        )
    }

    @Test
    fun aReaderScrollUnpinsUntilTheBottomSettles() {
        assertFalse(ChatScrollPolicy.pinnedAfterChange(pinned = true, atBottom = false, readerScrolling = true))
        assertFalse(ChatScrollPolicy.pinnedAfterChange(pinned = false, atBottom = false, readerScrolling = true))
        // A scroll that starts at the bottom can be observed while the old
        // at-bottom layout is still current; the reader scroll wins and the
        // settled bottom pins again afterwards.
        assertFalse(ChatScrollPolicy.pinnedAfterChange(pinned = true, atBottom = true, readerScrolling = true))
        assertTrue(ChatScrollPolicy.pinnedAfterChange(pinned = false, atBottom = true, readerScrolling = false))
    }

    @Test
    fun aReaderScrollAwayFromTheBottomUnpins() {
        assertFalse(ChatScrollPolicy.pinnedAfterChange(pinned = true, atBottom = false, readerScrolling = true))
        assertFalse(ChatScrollPolicy.pinnedAfterChange(pinned = false, atBottom = false, readerScrolling = true))
    }

    @Test
    fun aReaderScrollThatSettledAboveTheBottomUnpins() {
        assertFalse(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = true,
                atBottom = false,
                readerScrolling = false,
                settledAwayFromBottom = true,
            ),
        )
        assertFalse(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = false,
                atBottom = false,
                readerScrolling = false,
                settledAwayFromBottom = true,
            ),
        )
    }

    @Test
    fun aReaderScrollThatSettledAtTheBottomPinsAgain() {
        // The active-scroll frame unpins while the old at-bottom layout may
        // still be current; the settled frame at the bottom pins again.
        assertFalse(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = true,
                atBottom = true,
                readerScrolling = true,
                settledAwayFromBottom = false,
            ),
        )
        assertTrue(
            ChatScrollPolicy.pinnedAfterChange(
                pinned = false,
                atBottom = true,
                readerScrolling = false,
                settledAwayFromBottom = false,
            ),
        )
    }

    @Test
    fun contentGrowthWhilePinnedKeepsFollowingTheNewBottom() {
        // Content growth is not a reader scroll: the pin survives and the
        // pinned view catches up with the new bottom.
        assertTrue(ChatScrollPolicy.pinnedAfterChange(pinned = true, atBottom = false, readerScrolling = false))
        assertTrue(
            ChatScrollPolicy.shouldPinToBottom(
                pinned = true,
                atBottom = false,
                scrolling = false,
            ),
        )
        // The same applies to viewport changes (IME, rotation) that move the
        // bottom while the reader is pinned.
        assertTrue(ChatScrollPolicy.pinnedAfterChange(pinned = true, atBottom = false, readerScrolling = false))
    }

    @Test
    fun contentGrowthWhileScrolledUpNeverMovesTheReader() {
        assertFalse(ChatScrollPolicy.pinnedAfterChange(pinned = false, atBottom = false, readerScrolling = false))
        assertFalse(
            ChatScrollPolicy.shouldPinToBottom(
                pinned = false,
                atBottom = false,
                scrolling = false,
            ),
        )
    }

    @Test
    fun noPinCatchUpWhileScrollingOrAlreadyAtTheBottom() {
        assertFalse(ChatScrollPolicy.shouldPinToBottom(pinned = true, atBottom = false, scrolling = true))
        assertFalse(ChatScrollPolicy.shouldPinToBottom(pinned = true, atBottom = true, scrolling = false))
        assertFalse(ChatScrollPolicy.shouldPinToBottom(pinned = false, atBottom = false, scrolling = true))
    }
}
