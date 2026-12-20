package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.data.TextSizePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the v1.3 chat action symbol sizing and its v1.4 text-size scaling:
 * glyphs are text-sized (smaller than the legacy 24dp icons) and follow the
 * selected whole-app text-size preset while every action keeps an accessible
 * 48dp touch target through the Material IconButton.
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

    @Test
    fun glyphsScaleExactlyWithEachWholeAppTextSizePreset() {
        for (preset in TextSizePreset.entries) {
            assertEquals(
                "content glyph at ${preset.label}",
                ChatActionSizing.ContentGlyph.value * preset.scale,
                ChatActionSizing.scaled(ChatActionSizing.ContentGlyph, preset.scale).value,
                0.0001f,
            )
            assertEquals(
                "composer glyph at ${preset.label}",
                ChatActionSizing.ComposerGlyph.value * preset.scale,
                ChatActionSizing.scaled(ChatActionSizing.ComposerGlyph, preset.scale).value,
                0.0001f,
            )
        }
        // The default preset keeps the v1.3 base sizes unchanged.
        assertEquals(16f, ChatActionSizing.scaled(ChatActionSizing.ContentGlyph, TextSizePreset.SMALL.scale).value, 0.0001f)
        assertEquals(18f, ChatActionSizing.scaled(ChatActionSizing.ComposerGlyph, TextSizePreset.SMALL.scale).value, 0.0001f)
    }

    @Test
    fun scaledGlyphsGrowWithThePresetButStayBelowTheTouchTarget() {
        var previousContent = 0f
        var previousComposer = 0f
        for (preset in TextSizePreset.entries) {
            val content = ChatActionSizing.scaled(ChatActionSizing.ContentGlyph, preset.scale)
            val composer = ChatActionSizing.scaled(ChatActionSizing.ComposerGlyph, preset.scale)
            assertTrue("content glyph must grow at ${preset.label}", content.value > previousContent)
            assertTrue("composer glyph must grow at ${preset.label}", composer.value > previousComposer)
            assertTrue("content glyph at ${preset.label} must fit the 48dp target", content < ChatActionSizing.TouchTarget)
            assertTrue("composer glyph at ${preset.label} must fit the 48dp target", composer < ChatActionSizing.TouchTarget)
            previousContent = content.value
            previousComposer = composer.value
        }
    }
}
