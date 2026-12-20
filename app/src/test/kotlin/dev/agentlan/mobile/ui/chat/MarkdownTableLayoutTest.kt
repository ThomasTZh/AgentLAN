package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.TextSizePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.2 phone table width planning: columns never shrink below the readable
 * minimum, a table that fits fills the viewport, and a wide table keeps its
 * natural widths and scrolls instead of wrapping into unreadable columns.
 * v1.4 scales the minimum, maximum and average-character widths with the
 * whole-app text-size preset so cells stay readable at Normal and Large.
 */
class MarkdownTableLayoutTest {

    @Test
    fun noColumnsProducesNoWidths() {
        assertTrue(MarkdownTableLayout.columnWidths(0, emptyList(), 360f).isEmpty())
    }

    @Test
    fun aTableThatFitsExpandsToFillTheViewport() {
        val widths = MarkdownTableLayout.columnWidths(
            columnCount = 2,
            maxCellChars = listOf(4, 6),
            viewportWidthDp = 360f,
        )
        assertEquals(2, widths.size)
        assertEquals(360f, MarkdownTableLayout.totalWidth(widths), 0.01f)
        widths.forEach { width ->
            assertTrue("column $width must stay readable", width >= MarkdownTableLayout.MinColumnWidthDp)
            assertTrue("column $width must stay capped", width <= MarkdownTableLayout.MaxColumnWidthDp)
        }
    }

    @Test
    fun longerColumnsStayWiderWhenSpareWidthIsDistributed() {
        val widths = MarkdownTableLayout.columnWidths(
            columnCount = 3,
            maxCellChars = listOf(2, 20, 12),
            viewportWidthDp = 480f,
        )
        assertEquals(480f, MarkdownTableLayout.totalWidth(widths), 0.01f)
        assertTrue(widths[1] > widths[2])
        assertTrue(widths[2] > widths[0])
        assertTrue(widths[0] >= MarkdownTableLayout.MinColumnWidthDp)
        assertTrue(widths[1] <= MarkdownTableLayout.MaxColumnWidthDp)
    }

    @Test
    fun aWideTableKeepsReadableColumnsAndScrollsInsteadOfSqueezing() {
        val widths = MarkdownTableLayout.columnWidths(
            columnCount = 4,
            maxCellChars = listOf(12, 12, 12, 12),
            viewportWidthDp = 320f,
        )
        assertEquals(4, widths.size)
        widths.forEach { width ->
            assertTrue("column $width must stay readable", width >= MarkdownTableLayout.MinColumnWidthDp)
        }
        assertTrue(
            "wide table must exceed the viewport so it can scroll",
            MarkdownTableLayout.totalWidth(widths) > 320f,
        )
    }

    @Test
    fun veryLongCellsAreCappedSoOneColumnCannotFillTheWholeTable() {
        val widths = MarkdownTableLayout.columnWidths(
            columnCount = 2,
            maxCellChars = listOf(500, 3),
            viewportWidthDp = 360f,
        )
        assertEquals(2, widths.size)
        assertEquals(MarkdownTableLayout.MaxColumnWidthDp, widths[0], 0.01f)
        assertTrue(widths[1] >= MarkdownTableLayout.MinColumnWidthDp)
        assertTrue(MarkdownTableLayout.totalWidth(widths) > 360f)
    }

    @Test
    fun missingCharacterCountsFallBackToTheMinimumWidth() {
        val widths = MarkdownTableLayout.columnWidths(
            columnCount = 2,
            maxCellChars = listOf(3),
            viewportWidthDp = 240f,
        )
        assertEquals(2, widths.size)
        widths.forEach { width ->
            assertTrue("column $width must stay readable", width >= MarkdownTableLayout.MinColumnWidthDp)
        }
        assertEquals(240f, MarkdownTableLayout.totalWidth(widths), 0.01f)
    }

    @Test
    fun zeroViewportStillProducesPositiveColumnWidths() {
        val widths = MarkdownTableLayout.columnWidths(2, listOf(5, 5), 0f)
        assertEquals(2, widths.size)
        widths.forEach { width ->
            assertEquals(MarkdownTableLayout.MinColumnWidthDp, width, 0.01f)
        }
    }

    @Test
    fun largerTextScaleWidensTheMinimumAverageAndMaximumColumns() {
        val small = MarkdownTableLayout.columnWidths(
            columnCount = 3,
            maxCellChars = listOf(2, 20, 500),
            viewportWidthDp = 0f,
            textScale = TextSizePreset.SMALL.scale,
        )
        val large = MarkdownTableLayout.columnWidths(
            columnCount = 3,
            maxCellChars = listOf(2, 20, 500),
            viewportWidthDp = 0f,
            textScale = TextSizePreset.LARGE.scale,
        )
        val scale = TextSizePreset.LARGE.scale
        // Short cells keep the readable minimum, scaled with the text preset.
        assertEquals(MarkdownTableLayout.MinColumnWidthDp * scale, large[0], 0.01f)
        // Medium cells use characters * average character width * scale.
        assertEquals(24f + 20 * 7.4f, small[1], 0.01f)
        assertEquals(24f + 20 * 7.4f * scale, large[1], 0.01f)
        // Long cells are capped at the scaled maximum.
        assertEquals(MarkdownTableLayout.MaxColumnWidthDp, small[2], 0.01f)
        assertEquals(MarkdownTableLayout.MaxColumnWidthDp * scale, large[2], 0.01f)
        assertTrue(MarkdownTableLayout.totalWidth(large) > MarkdownTableLayout.totalWidth(small))
    }

    @Test
    fun aTableThatFitsAtSmallStillFillsTheViewportAtLarge() {
        val widths = MarkdownTableLayout.columnWidths(
            columnCount = 2,
            maxCellChars = listOf(4, 6),
            viewportWidthDp = 360f,
            textScale = TextSizePreset.LARGE.scale,
        )
        assertEquals(360f, MarkdownTableLayout.totalWidth(widths), 0.01f)
        widths.forEach { width ->
            assertTrue(
                "column $width must stay above the scaled minimum",
                width >= MarkdownTableLayout.MinColumnWidthDp * TextSizePreset.LARGE.scale,
            )
        }
    }

    @Test
    fun aWideTableAtLargeStillScrollsInsteadOfSqueezingItsColumns() {
        val widths = MarkdownTableLayout.columnWidths(
            columnCount = 4,
            maxCellChars = listOf(12, 12, 12, 12),
            viewportWidthDp = 320f,
            textScale = TextSizePreset.LARGE.scale,
        )
        widths.forEach { width ->
            assertTrue(
                "column $width must stay readable at Large",
                width >= MarkdownTableLayout.MinColumnWidthDp * TextSizePreset.LARGE.scale,
            )
        }
        assertTrue(
            "the wide table must exceed the viewport so it can scroll at Large",
            MarkdownTableLayout.totalWidth(widths) > 320f,
        )
    }
}
