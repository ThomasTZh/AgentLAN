package dev.agentlan.mobile.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import dev.agentlan.mobile.data.TextSizePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the v1.4 whole-app text-size presets: the current/default size is
 * labeled Small, Normal and Large are the two larger presets, their JSON wire
 * values and scale factors are fixed, and the theme typography multiplies the
 * font size, line height and letter spacing of every Material text style while
 * leaving system font scaling and dp geometry untouched.
 */
class TextSizeTest {

    private fun styles(): List<Pair<String, (Typography) -> TextStyle>> = listOf(
        "displayLarge" to { it.displayLarge },
        "displayMedium" to { it.displayMedium },
        "displaySmall" to { it.displaySmall },
        "headlineLarge" to { it.headlineLarge },
        "headlineMedium" to { it.headlineMedium },
        "headlineSmall" to { it.headlineSmall },
        "titleLarge" to { it.titleLarge },
        "titleMedium" to { it.titleMedium },
        "titleSmall" to { it.titleSmall },
        "bodyLarge" to { it.bodyLarge },
        "bodyMedium" to { it.bodyMedium },
        "bodySmall" to { it.bodySmall },
        "labelLarge" to { it.labelLarge },
        "labelMedium" to { it.labelMedium },
        "labelSmall" to { it.labelSmall },
    )

    @Test
    fun presetsAreLabeledSmallNormalAndLargeWithSmallAsTheCurrentDefault() {
        assertEquals(
            listOf("Small", "Normal", "Large"),
            TextSizePreset.entries.map { it.label },
        )
        assertEquals(TextSizePreset.SMALL, TextSizePreset.default)
        assertEquals("small", TextSizePreset.SMALL.wire)
        assertEquals("normal", TextSizePreset.NORMAL.wire)
        assertEquals("large", TextSizePreset.LARGE.wire)
    }

    @Test
    fun scaleValuesAreOneOnePointOneFiveAndOnePointThree() {
        assertEquals(1.0f, TextSizePreset.SMALL.scale, 0.0001f)
        assertEquals(1.15f, TextSizePreset.NORMAL.scale, 0.0001f)
        assertEquals(1.30f, TextSizePreset.LARGE.scale, 0.0001f)
        assertTrue("Normal must be larger than Small", TextSizePreset.NORMAL.scale > TextSizePreset.SMALL.scale)
        assertTrue("Large must be larger than Normal", TextSizePreset.LARGE.scale > TextSizePreset.NORMAL.scale)
    }

    @Test
    fun fromWireMapsKnownValuesAndFallsBackToSmall() {
        for (preset in TextSizePreset.entries) {
            assertEquals(preset, TextSizePreset.fromWire(preset.wire))
        }
        assertEquals(TextSizePreset.SMALL, TextSizePreset.fromWire(null))
        assertEquals(TextSizePreset.SMALL, TextSizePreset.fromWire(""))
        assertEquals(TextSizePreset.SMALL, TextSizePreset.fromWire("extra-large"))
    }

    @Test
    fun smallLeavesTheMaterialTypographyExactlyAsTheV13Styles() {
        val base = Typography()
        assertSame(base, agentLanTypography(base, TextSizePreset.SMALL))
    }

    @Test
    fun normalAndLargeScaleEveryMaterialTextStyle() {
        val base = Typography()
        for (preset in listOf(TextSizePreset.NORMAL, TextSizePreset.LARGE)) {
            val scaled = agentLanTypography(base, preset)
            for ((name, pick) in styles()) {
                val before = pick(base)
                val after = pick(scaled)
                assertScaled("$name fontSize at ${preset.label}", before.fontSize.value, after.fontSize.value, preset.scale)
                assertScaled("$name lineHeight at ${preset.label}", before.lineHeight.value, after.lineHeight.value, preset.scale)
                assertScaled(
                    "$name letterSpacing at ${preset.label}",
                    before.letterSpacing.value,
                    after.letterSpacing.value,
                    preset.scale,
                )
            }
        }
    }

    @Test
    fun largeIsOnePointThreeTimesTheSmallBodyAndLabelStyles() {
        val base = Typography()
        val large = agentLanTypography(base, TextSizePreset.LARGE)
        assertEquals(14f, base.bodyMedium.fontSize.value, 0.001f)
        assertEquals(14f * 1.3f, large.bodyMedium.fontSize.value, 0.001f)
        assertEquals(11f, base.labelSmall.fontSize.value, 0.001f)
        assertEquals(11f * 1.3f, large.labelSmall.fontSize.value, 0.001f)
        assertEquals(22f, base.titleLarge.fontSize.value, 0.001f)
        assertEquals(22f * 1.3f, large.titleLarge.fontSize.value, 0.001f)
    }

    private fun assertScaled(label: String, before: Float, after: Float, scale: Float) {
        if (before.isNaN()) {
            assertTrue("$label must stay unspecified", after.isNaN())
        } else {
            assertEquals(label, before * scale, after, 0.001f)
        }
    }
}
