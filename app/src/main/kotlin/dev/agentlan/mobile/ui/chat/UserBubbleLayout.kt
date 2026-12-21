package dev.agentlan.mobile.ui.chat

/**
 * Pure width/flow rules for user message bubbles.
 *
 * A long (width-filling or multi-line) bubble may grow to 17/20 of the
 * transcript's available width; a short single-line message wraps its content
 * instead of padding out to that maximum. The Sent/Read ticks are laid out
 * inline at the end of the text only when they fit without reserving a
 * right-hand column; otherwise they move to a bottom-right row inside the same
 * bubble. This removes the old blank strip that the tick column forced beside
 * every wrapped line.
 */
object UserBubbleLayout {
    const val WIDTH_FRACTION_NUMERATOR = 17
    const val WIDTH_FRACTION_DENOMINATOR = 20

    /** Result of resolving the bubble content width and ticks placement. */
    data class Content(
        /** Width of the bubble's content area (excluding its horizontal padding). */
        val widthPx: Float,
        /** True when the ticks sit inline at the bottom-right of the text; false for a bottom row. */
        val ticksInline: Boolean,
    )

    /** Maximum bubble width allowed from the transcript's available width: 17/20. */
    fun maxBubbleWidthPx(availableWidthPx: Float): Float =
        availableWidthPx.coerceAtLeast(0f) * WIDTH_FRACTION_NUMERATOR.toFloat() / WIDTH_FRACTION_DENOMINATOR

    /**
     * Resolves the content width and ticks placement for a measured text.
     *
     * [textWidthPx] is the measured width of the text constrained to
     * [maxTextWidthPx]; for a wrapped/long text it equals the maximum and the
     * bubble uses the full 17/20 width (no right tick column). A short
     * single-line text keeps its natural width plus only the inline ticks/gap.
     * [lastLineRightPx] is the right edge of the last text line relative to the
     * text start. Ticks sit inline when they fit on the last line without
     * growing the bubble beyond its resolved width; otherwise they go in a
     * bottom-right row below the text.
     */
    fun content(
        textWidthPx: Float,
        lineCount: Int,
        lastLineRightPx: Float,
        maxTextWidthPx: Float,
        ticksWidthPx: Float,
        tickGapPx: Float,
    ): Content {
        if (textWidthPx <= 0f) {
            return Content(widthPx = ticksWidthPx.coerceAtMost(maxTextWidthPx.coerceAtLeast(0f)), ticksInline = true)
        }
        val fillsMaxWidth = textWidthPx >= maxTextWidthPx - 0.5f
        val singleLine = lineCount <= 1
        val ticksInline = when {
            singleLine && !fillsMaxWidth -> textWidthPx + tickGapPx + ticksWidthPx <= maxTextWidthPx + 0.5f
            singleLine -> false
            else -> lastLineRightPx + tickGapPx + ticksWidthPx <= textWidthPx + 0.5f
        }
        val widthPx = when {
            // Short single-line message: only as wide as its text plus inline ticks.
            singleLine && ticksInline -> textWidthPx + tickGapPx + ticksWidthPx
            // Long/wrapped (or exactly max-width) bubble: use the full 17/20 maximum.
            fillsMaxWidth -> maxTextWidthPx
            // Explicit multi-line short content keeps its natural max line width.
            else -> textWidthPx
        }
        val clampedWidth = widthPx.coerceAtMost(maxTextWidthPx.coerceAtLeast(0f))
        return Content(widthPx = clampedWidth, ticksInline = ticksInline)
    }
}
