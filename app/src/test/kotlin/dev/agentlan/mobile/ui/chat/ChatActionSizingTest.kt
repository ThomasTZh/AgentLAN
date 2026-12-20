package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the v1.3 chat action symbol sizing: glyphs are text-sized (smaller
 * than the legacy 24dp icons) while every action keeps an accessible 48dp
 * touch target through the Material IconButton.
 */
class ChatActionSizingTest {

    @Test
    fun glyphsAreSmallerThanTheirTouchTargets() {
        assertTrue(ChatActionSizing.ContentGlyph < ChatActionSizing.TouchTarget)
        assertTrue(ChatActionSizing.ComposerGlyph < ChatActionSizing.TouchTarget)
    }

    @Test
    fun glyphsAreTextSizedNotTheLegacyTwentyFourDpIcons() {
        assertTrue("content glyph ${ChatActionSizing.ContentGlyph} exceeds 16dp", ChatActionSizing.ContentGlyph <= 16.dp)
        assertTrue("composer glyph ${ChatActionSizing.ComposerGlyph} exceeds 18dp", ChatActionSizing.ComposerGlyph <= 18.dp)
        assertTrue(ChatActionSizing.ContentGlyph > 0.dp)
        assertTrue(ChatActionSizing.ComposerGlyph > 0.dp)
    }

    @Test
    fun touchTargetIsAtLeastFortyEightDp() {
        assertTrue("touch target ${ChatActionSizing.TouchTarget} is below 48dp", ChatActionSizing.TouchTarget >= 48.dp)
    }
}
