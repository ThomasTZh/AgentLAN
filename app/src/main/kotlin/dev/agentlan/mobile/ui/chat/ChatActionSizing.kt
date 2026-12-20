package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Sizes for the chat's symbol-only actions. Message, code-block, notice and
 * work-details Copy, Edit and Retry actions sit under bodyMedium (14sp)
 * content, so a 16dp glyph reads at the same visual size as the surrounding
 * text at the Small (default) preset. The composer's attachment, Send, Stop
 * and remove glyphs sit beside the bodyMedium composer text and their Material
 * paths leave more internal padding, so they use an 18dp box. From v1.4 the
 * drawn glyphs scale with the selected whole-app text-size preset so they stay
 * matched to the scaled text; every IconButton keeps its standard 48dp touch
 * target because layout density is unchanged.
 */
object ChatActionSizing {
    /** Copy, Edit, Retry, Copy code and work-details Copy glyphs at Small. */
    val ContentGlyph = 16.dp

    /** Add attachment, Send, Stop and Remove attachment glyphs at Small. */
    val ComposerGlyph = 18.dp

    /** Standard IconButton touch target retained around every chat action glyph. */
    val TouchTarget = 48.dp

    /**
     * Size of [glyph] at the active app text-size [textScale] (Small = 1.0,
     * Normal = 1.15, Large = 1.30 from [dev.agentlan.mobile.data.TextSizePreset]).
     */
    fun scaled(glyph: Dp, textScale: Float): Dp = glyph * textScale.coerceAtLeast(0.1f)
}
