package dev.agentlan.mobile.ui.chat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure layout rules for user message bubbles:
 * - the maximum bubble width is 17/20 (85%) of the transcript's available width;
 * - long/wrapped text uses that full maximum;
 * - short single-line text wraps its content (no empty padding out to 85%);
 * - ticks sit inline only when they fit on the last line without reserving a
 *   right-hand column; otherwise they move to a bottom-right row, so no
 *   internal blank strip is forced beside wrapped lines.
 */
class UserBubbleLayoutTest {

    private val ticks = 19f
    private val failedTicks = 12f
    private val gap = 6f

    private fun content(
        textWidth: Float,
        lineCount: Int = 1,
        lastLineRight: Float = textWidth,
        maxTextWidth: Float = 250f,
        ticksWidth: Float = ticks,
        tickGap: Float = gap,
    ) = UserBubbleLayout.content(
        textWidthPx = textWidth,
        lineCount = lineCount,
        lastLineRightPx = lastLineRight,
        maxTextWidthPx = maxTextWidth,
        ticksWidthPx = ticksWidth,
        tickGapPx = tickGap,
    )

    @Test
    fun maxBubbleWidthIsExactlySeventeenTwentiethsOfAvailableWidth() {
        for (available in listOf(240f, 280f, 300f, 360f, 400f, 720f, 1080f)) {
            assertEquals(
                "17/20 of $available",
                available * 17f / 20f,
                UserBubbleLayout.maxBubbleWidthPx(available),
                0.001f,
            )
        }
        assertEquals(0f, UserBubbleLayout.maxBubbleWidthPx(-10f), 0.001f)
    }

    @Test
    fun shortSingleLineBubbleWrapsItsTextPlusOnlyTheInlineTicks() {
        val result = content(textWidth = 100f, lineCount = 1, lastLineRight = 100f, maxTextWidth = 250f)
        assertTrue("ticks fit inline on a short line", result.ticksInline)
        assertEquals("width is text + gap + ticks, not 85% of the width", 125f, result.widthPx, 0.01f)
        assertTrue("short bubble stays well below the 17/20 maximum", result.widthPx < 250f * 0.6f)
    }

    @Test
    fun longWrappedTextUsesTheFullMaximumWidthWithInlineTicksWhenTheLastLineLeavesRoom() {
        val result = content(
            textWidth = 250f,
            lineCount = 3,
            lastLineRight = 80f,
            maxTextWidth = 250f,
        )
        assertTrue("ticks fit after the short last line", result.ticksInline)
        assertEquals("wrapped bubble uses full 17/20 maximum", 250f, result.widthPx, 0.01f)
    }

    @Test
    fun crowdedLastLineMovesTicksToABottomRowWithoutShrinkingTheBubble() {
        val result = content(
            textWidth = 250f,
            lineCount = 3,
            lastLineRight = 240f,
            maxTextWidth = 250f,
        )
        assertFalse("240 + 6 + 19 exceeds the 250 max text width", result.ticksInline)
        assertEquals("text keeps the full 17/20 width", 250f, result.widthPx, 0.01f)
    }

    @Test
    fun singleLineAtTheMaximumWidthCannotGrowForTicksAndFallsBackToABottomRow() {
        val result = content(textWidth = 250f, lineCount = 1, lastLineRight = 250f, maxTextWidth = 250f)
        assertFalse("no room for the ticks within the max width", result.ticksInline)
        assertEquals("bubble stays at the 17/20 maximum", 250f, result.widthPx, 0.01f)

        val nearlyFull = content(textWidth = 240f, lineCount = 1, lastLineRight = 240f, maxTextWidth = 250f)
        assertFalse("240 + 25 exceeds the 250 max text width", nearlyFull.ticksInline)
        assertEquals("single-line content keeps its natural width, not padded to max", 240f, nearlyFull.widthPx, 0.01f)
    }

    @Test
    fun explicitMultiLineShortContentKeepsNaturalWidthAndOnlyOverlapsTicksWhenTheyFit() {
        val fits = content(textWidth = 200f, lineCount = 2, lastLineRight = 100f, maxTextWidth = 250f)
        assertTrue("short last line leaves room", fits.ticksInline)
        assertEquals("explicit multi-line short content is not padded to 85%", 200f, fits.widthPx, 0.01f)

        val crowded = content(textWidth = 200f, lineCount = 2, lastLineRight = 190f, maxTextWidth = 250f)
        assertFalse("190 + 6 + 19 exceeds the 200 natural width", crowded.ticksInline)
        assertEquals("text keeps its natural width", 200f, crowded.widthPx, 0.01f)
    }

    @Test
    fun chatContentUsesDynamic17Over20BubbleLayoutWithoutOldFixedCapOrTickWeightColumn() {
        val candidates = listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
        val root = candidates.firstOrNull { it.isDirectory }
            ?: error("main sources not found from ${File(".").absolutePath}")
        val chat = root.walkTopDown()
            .first { it.isFile && it.name == "ChatContent.kt" }
            .readText()

        assertFalse("old fixed 340dp bubble cap must be gone", chat.contains("widthIn(max = 340.dp)"))
        assertTrue(
            "bubble max width must use the 17/20 policy",
            chat.contains("UserBubbleLayout.maxBubbleWidthPx(maxWidth.toPx())"),
        )
        assertTrue("bubble width/ticks flow must use the shared policy", chat.contains("UserBubbleLayout.content("))
        assertTrue("bubble content area must be tagged for full-width checks", chat.contains("bubble-content-"))
        assertTrue("bubble text must be tagged for no-blank-strip checks", chat.contains("bubble-text-"))
        assertFalse(
            "old weighted tick column that narrowed every line must be gone",
            chat.contains("SelectionContainer(modifier = Modifier.weight(1f, fill = false))"),
        )
        assertFalse(
            "ticks must not be a Row sibling that reserves a right-hand column",
            chat.contains("Row(\n                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)"),
        )
    }

    @Test
    fun failedExclamationAndEmptyTextUseTheirOwnSmallWidths() {
        val failedShort = content(
            textWidth = 100f,
            lineCount = 1,
            lastLineRight = 100f,
            maxTextWidth = 250f,
            ticksWidth = failedTicks,
        )
        assertTrue("failed exclamation fits inline after short text", failedShort.ticksInline)
        assertEquals(100f + gap + failedTicks, failedShort.widthPx, 0.01f)

        val failedLong = content(
            textWidth = 250f,
            lineCount = 2,
            lastLineRight = 90f,
            maxTextWidth = 250f,
            ticksWidth = failedTicks,
        )
        assertTrue("failed exclamation fits after a short last line", failedLong.ticksInline)
        assertEquals(250f, failedLong.widthPx, 0.01f)

        val empty = content(textWidth = 0f, lineCount = 1, lastLineRight = 0f, maxTextWidth = 250f)
        assertTrue("empty text still shows the ticks inline", empty.ticksInline)
        assertEquals("empty text bubble is just the ticks width", ticks, empty.widthPx, 0.01f)
    }
}
