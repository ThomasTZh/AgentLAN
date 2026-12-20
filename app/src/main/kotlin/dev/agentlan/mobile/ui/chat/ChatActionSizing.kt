package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.unit.dp

/**
 * Sizes for the chat's symbol-only actions. Message, code-block, notice and
 * work-details Copy, Edit and Retry actions sit under bodyMedium (14sp)
 * content, so a 16dp glyph reads at the same visual size as the surrounding
 * text. The composer's attachment, Send, Stop and remove glyphs sit beside the
 * bodyMedium composer text and their Material paths leave more internal
 * padding, so they use an 18dp box. Every IconButton keeps its standard 48dp
 * touch target; only the drawn glyph shrinks.
 */
object ChatActionSizing {
    /** Copy, Edit, Retry, Copy code and work-details Copy glyphs. */
    val ContentGlyph = 16.dp

    /** Add attachment, Send, Stop and Remove attachment glyphs. */
    val ComposerGlyph = 18.dp

    /** Standard IconButton touch target retained around every chat action glyph. */
    val TouchTarget = 48.dp
}
