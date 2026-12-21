package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM checks for the expanded composer height cap: expansion may use 75%
 * of the remaining input-surface space, but the cap is floored at the measured
 * compact five-row height so tapping Expand can never shrink the input in a
 * short window (bounded window, small screen or IME open).
 */
class ComposerHeightCapTest {

    @Test
    fun expandedCapUsesSeventyFivePercentWhenThatExceedsTheCompactHeight() {
        assertEquals(225.dp, expandedComposerInputCap(availableHeight = 300.dp, compactHeight = 140.dp))
        assertEquals(150.dp, expandedComposerInputCap(availableHeight = 200.dp, compactHeight = 100.dp))
        assertTrue(
            expandedComposerInputCap(availableHeight = 300.dp, compactHeight = 140.dp) > 140.dp,
        )
    }

    @Test
    fun expandedCapIsFlooredAtCompactHeightInShortWindows() {
        // 75% of the available space falls below the compact height in each case.
        assertEquals(140.dp, expandedComposerInputCap(availableHeight = 100.dp, compactHeight = 140.dp))
        assertEquals(140.dp, expandedComposerInputCap(availableHeight = 160.dp, compactHeight = 140.dp))
        assertEquals(140.dp, expandedComposerInputCap(availableHeight = 186.dp, compactHeight = 140.dp))
        // Even when the window is shorter than the compact input itself, the cap
        // stays at compact height rather than shrinking below it.
        assertEquals(140.dp, expandedComposerInputCap(availableHeight = 80.dp, compactHeight = 140.dp))
        assertTrue(
            expandedComposerInputCap(availableHeight = 186.dp, compactHeight = 140.dp) >= 140.dp,
        )
    }
}
