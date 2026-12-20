package dev.agentlan.mobile.ui.chat

/**
 * Pure width planning for [MarkdownBlock.Table] rendering on a phone.
 *
 * A table never squeezes columns below [MinColumnWidthDp], so wide tables stay
 * readable and scroll horizontally instead of wrapping into unreadable
 * one-character columns. Columns start from a width estimate based on their
 * longest cell, capped at [MaxColumnWidthDp]; when the whole table fits inside
 * the viewport the spare width is spread over the columns so the table fills
 * the transcript width. The result is never narrower than the viewport.
 *
 * From v1.4 the minimum, maximum and average-character widths scale with the
 * whole-app text-size preset [textScale] (Small = 1.0), so cells keep about
 * the same number of characters per line at Normal and Large while wide tables
 * continue to scroll horizontally.
 */
object MarkdownTableLayout {
    const val MinColumnWidthDp = 96f
    const val MaxColumnWidthDp = 320f
    private const val CellHorizontalPaddingDp = 24f
    private const val AverageCharWidthDp = 7.4f

    /**
     * @param columnCount number of table columns (header cells)
     * @param maxCellChars longest line length in each column, in characters
     * @param viewportWidthDp available width in dp
     * @param textScale whole-app text-size multiplier (default 1.0 = Small)
     * @return one width in dp per column; [totalWidth] of the result is at least
     *   the viewport width so the caller can fill or horizontally scroll it.
     */
    fun columnWidths(
        columnCount: Int,
        maxCellChars: List<Int>,
        viewportWidthDp: Float,
        textScale: Float = 1f,
    ): List<Float> {
        if (columnCount <= 0) return emptyList()
        val viewport = viewportWidthDp.coerceAtLeast(0f)
        val scale = textScale.coerceAtLeast(0.1f)
        val minWidth = MinColumnWidthDp * scale
        val maxWidth = MaxColumnWidthDp * scale
        val charWidth = AverageCharWidthDp * scale
        val natural = List(columnCount) { index ->
            val chars = maxCellChars.getOrElse(index) { 0 }.coerceAtLeast(0)
            (CellHorizontalPaddingDp + chars * charWidth).coerceIn(minWidth, maxWidth)
        }
        val total = natural.sum()
        if (total >= viewport) return natural
        val extra = viewport - total
        return natural.map { width -> width + extra * (width / total) }
    }

    /** Total table width in dp for widths produced by [columnWidths]. */
    fun totalWidth(widths: List<Float>): Float = widths.sum()
}
