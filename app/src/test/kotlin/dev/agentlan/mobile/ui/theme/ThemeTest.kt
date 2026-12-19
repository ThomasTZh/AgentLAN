package dev.agentlan.mobile.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import dev.agentlan.mobile.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

class ThemeTest {

    private fun linear(channel: Float): Double {
        val c = channel.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(color: Color): Double =
        0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** Neutral surfaces text can sit on, in the order used by docs/theme.md section 4.5. */
    private fun neutralSurfaces(scheme: ColorScheme): List<Pair<String, Color>> = listOf(
        "background" to scheme.background,
        "surface" to scheme.surface,
        "surfaceVariant" to scheme.surfaceVariant,
        "surfaceContainerHigh" to scheme.surfaceContainerHigh,
        "surfaceContainerHighest" to scheme.surfaceContainerHighest,
        "surfaceContainerLow" to scheme.surfaceContainerLow,
        "surfaceBright" to scheme.surfaceBright,
    )

    private fun assertContrast(
        label: String,
        foreground: Color,
        background: Color,
        minimum: Double,
    ) {
        val ratio = contrast(foreground, background)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)} should be at least $minimum",
            ratio >= minimum,
        )
    }

    @Test
    fun themeModeResolutionFollowsSystemOrOverridesIt() {
        assertTrue(isDarkTheme(ThemeMode.SYSTEM, systemDark = true))
        assertFalse(isDarkTheme(ThemeMode.SYSTEM, systemDark = false))
        assertTrue(isDarkTheme(ThemeMode.DARK, systemDark = false))
        assertFalse(isDarkTheme(ThemeMode.LIGHT, systemDark = true))
    }

    @Test
    fun paletteMatchesTheSettledProductBrief() {
        // Light: page background #c8e3ce with a deep green accent.
        assertEquals(Color(0xFFC8E3CE), AgentLanPalette.LightBackground)
        assertEquals(Color(0xFF0B5D3B), AgentLanPalette.DeepGreen)
        // Dark: pure black background with a mint accent.
        assertEquals(Color(0xFF000000), AgentLanPalette.DarkBackground)
        assertEquals(Color.Black, AgentLanPalette.DarkBackground)
        assertEquals(0f, AgentLanPalette.DarkBackground.red)
        assertEquals(0f, AgentLanPalette.DarkBackground.green)
        assertEquals(0f, AgentLanPalette.DarkBackground.blue)
        // The dark accent is a green (green channel dominates).
        val accent = AgentLanPalette.DarkAccent
        assertTrue(accent.green > accent.red && accent.green > accent.blue)
        val lightAccent = AgentLanPalette.DeepGreen
        assertTrue(lightAccent.green > lightAccent.red && lightAccent.green > lightAccent.blue)
    }

    @Test
    fun darkPrimaryTextAndAccentUseTheRequestedMint() {
        // User feedback: use the light-mode background mint for dark text and accent.
        assertEquals(Color(0xFFC8E3CE), AgentLanPalette.Mint)
        assertEquals(Color(0xFFC8E3CE), AgentLanPalette.DarkAccent)
        assertEquals(Color(0xFFC8E3CE), AgentLanPalette.DarkOnBackground)
        assertEquals(Color(0xFFC8E3CE), DarkColors.primary)
        assertEquals(Color(0xFFC8E3CE), DarkColors.onBackground)
        assertEquals(Color(0xFFC8E3CE), DarkColors.onSurface)
        // Filled dark actions keep the near-black label, now at 12.52:1 on mint.
        assertEquals(Color(0xFF00210F), DarkColors.onPrimary)
        assertContrast("dark onPrimary on primary", DarkColors.onPrimary, DarkColors.primary, 4.5)
    }

    @Test
    fun paletteCarriesTheSpecifiedCorrectedTokens() {
        assertEquals(Color(0xFFB7D4C1), AgentLanPalette.DarkOnSurfaceVariant)
        assertEquals(Color(0xFF638574), AgentLanPalette.DarkOutline)
        assertEquals(Color(0xFF234F3B), AgentLanPalette.DarkAccentContainer)
        assertEquals(Color(0xFF9AD6B3), AgentLanPalette.DarkSecondary)
        assertEquals(Color(0xFF41614C), AgentLanPalette.LightSecondary)
        assertEquals(Color(0xFF54705C), AgentLanPalette.LightOutline)
    }

    @Test
    fun colorSchemesDefineEveryMaterial3Role() {
        assertScheme(LightColors, lightRoleExpectations)
        assertScheme(DarkColors, darkRoleExpectations)
    }

    @Test
    fun extraColorsMatchTheSpecifiedTokens() {
        assertExtraColors(LightExtraColors, lightExtraExpectations)
        assertExtraColors(DarkExtraColors, darkExtraExpectations)
    }

    @Test
    fun primaryTextAndControlsMeetAccessibleContrast() {
        val pairs = listOf(
            "light background/primary text" to contrast(AgentLanPalette.LightBackground, AgentLanPalette.LightOnBackground),
            "light background/deep green accent" to contrast(AgentLanPalette.LightBackground, AgentLanPalette.DeepGreen),
            "white on deep green" to contrast(Color.White, AgentLanPalette.DeepGreen),
            "light surface/on-surface-variant" to contrast(AgentLanPalette.LightSurface, AgentLanPalette.LightOnSurfaceVariant),
            "light surface/error" to contrast(AgentLanPalette.LightSurface, AgentLanPalette.LightError),
            "dark background/on-background" to contrast(AgentLanPalette.DarkBackground, AgentLanPalette.DarkOnBackground),
            "dark background/accent" to contrast(AgentLanPalette.DarkBackground, AgentLanPalette.DarkAccent),
            "dark accent/on-primary" to contrast(AgentLanPalette.DarkAccent, Color(0xFF00210F)),
            "dark surface/on-surface-variant" to contrast(AgentLanPalette.DarkSurface, AgentLanPalette.DarkOnSurfaceVariant),
            "dark surface/error" to contrast(AgentLanPalette.DarkSurface, AgentLanPalette.DarkError),
        )
        for ((label, ratio) in pairs) {
            assertTrue("$label contrast $ratio should be at least 4.5", ratio >= 4.5)
        }
    }

    @Test
    fun bodyTextHasHighContrastOnBothBackgrounds() {
        assertTrue(contrast(AgentLanPalette.LightBackground, AgentLanPalette.LightOnBackground) >= 7.0)
        assertTrue(contrast(AgentLanPalette.DarkBackground, AgentLanPalette.DarkOnBackground) >= 7.0)
    }

    @Test
    fun textTokensMeetAaAndPrimaryTextMeetsAaaOnEveryNeutralSurface() {
        for ((mode, scheme, extra) in listOf(
            Triple("light", LightColors, LightExtraColors),
            Triple("dark", DarkColors, DarkExtraColors),
        )) {
            for ((surfaceName, surface) in neutralSurfaces(scheme)) {
                // Primary text is AAA (7.0:1); every other text token is AA (4.5:1).
                assertContrast("$mode $surfaceName/primary text", scheme.onSurface, surface, 7.0)
                assertContrast("$mode $surfaceName/secondary text", scheme.onSurfaceVariant, surface, 4.5)
                assertContrast("$mode $surfaceName/disabled text", extra.disabledText, surface, 4.5)
                assertContrast("$mode $surfaceName/primary accent", scheme.primary, surface, 4.5)
                assertContrast("$mode $surfaceName/secondary accent", scheme.secondary, surface, 4.5)
                assertContrast("$mode $surfaceName/error", scheme.error, surface, 4.5)
                assertContrast("$mode $surfaceName/success", extra.success, surface, 4.5)
                assertContrast("$mode $surfaceName/warning", extra.warning, surface, 4.5)
            }
        }
    }

    @Test
    fun outlineMeetsNonTextContrastOnEveryNeutralSurface() {
        for ((mode, scheme) in listOf("light" to LightColors, "dark" to DarkColors)) {
            for ((surfaceName, surface) in neutralSurfaces(scheme)) {
                assertContrast("$mode $surfaceName/outline", scheme.outline, surface, 3.0)
            }
        }
    }

    @Test
    fun onColourPairsAndComponentSurfacesMeetAa() {
        val componentPairs = listOf(
            Triple("light", LightColors, LightExtraColors),
            Triple("dark", DarkColors, DarkExtraColors),
        ).flatMap { (mode, scheme, extra) ->
            listOf(
                "$mode onPrimary on primary" to contrast(scheme.onPrimary, scheme.primary),
                "$mode onPrimaryContainer on primaryContainer" to contrast(scheme.onPrimaryContainer, scheme.primaryContainer),
                "$mode onSecondary on secondary" to contrast(scheme.onSecondary, scheme.secondary),
                "$mode onSecondaryContainer on secondaryContainer" to contrast(scheme.onSecondaryContainer, scheme.secondaryContainer),
                "$mode onTertiary on tertiary" to contrast(scheme.onTertiary, scheme.tertiary),
                "$mode onTertiaryContainer on tertiaryContainer" to contrast(scheme.onTertiaryContainer, scheme.tertiaryContainer),
                "$mode onError on error" to contrast(scheme.onError, scheme.error),
                "$mode onErrorContainer on errorContainer" to contrast(scheme.onErrorContainer, scheme.errorContainer),
                "$mode onSuccess on success" to contrast(extra.onSuccess, extra.success),
                "$mode onSuccessContainer on successContainer" to contrast(extra.onSuccessContainer, extra.successContainer),
                "$mode onWarning on warning" to contrast(extra.onWarning, extra.warning),
                "$mode onWarningContainer on warningContainer" to contrast(extra.onWarningContainer, extra.warningContainer),
                "$mode inverseOnSurface on inverseSurface" to contrast(scheme.inverseOnSurface, scheme.inverseSurface),
                "$mode inversePrimary on inverseSurface" to contrast(scheme.inversePrimary, scheme.inverseSurface),
                "$mode disabledText on disabledContainer" to contrast(extra.disabledText, extra.disabledContainer),
                "$mode chip text on surfaceVariant" to contrast(scheme.onSurfaceVariant, scheme.surfaceVariant),
                "$mode disabled chip text on surfaceVariant" to contrast(extra.disabledText, scheme.surfaceVariant),
                "$mode code text on surfaceVariant" to contrast(scheme.onSurface, scheme.surfaceVariant),
                "$mode code label on surfaceVariant" to contrast(scheme.onSurfaceVariant, scheme.surfaceVariant),
                "$mode code copy action on surfaceVariant" to contrast(scheme.primary, scheme.surfaceVariant),
                "$mode user bubble text on primaryContainer" to contrast(scheme.onPrimaryContainer, scheme.primaryContainer),
            )
        }
        for ((label, ratio) in componentPairs) {
            assertTrue("$label contrast ${"%.2f".format(ratio)} should be at least 4.5", ratio >= 4.5)
        }
    }

    @Test
    fun cameraOverlayTextMeetsAaOnBlack() {
        // The scanner and in-app camera overlays sit on an always-black surface.
        assertContrast("camera overlay error on black", AgentLanPalette.DarkError, Color.Black, 4.5)
        assertContrast("camera overlay white on black", Color.White, Color.Black, 4.5)
    }

    @Test
    fun screensUseExplicitDisabledTextInsteadOfAlphaFadedText() {
        val forbidden = Regex("""colorScheme\.\w+\.copy\(\s*alpha\s*=""")
        val hits = mutableListOf<String>()
        for (file in mainSources()) {
            file.readLines().forEachIndexed { index, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed
                if (forbidden.containsMatchIn(line)) {
                    hits.add("${file.name}:${index + 1}: ${line.trim()}")
                }
            }
        }
        assertTrue(
            "Colour tokens must not be faded with alpha; use LocalAgentLanExtraColors.current.disabledText. Offending lines:\n" +
                hits.joinToString("\n"),
            hits.isEmpty(),
        )
    }

    @Test
    fun inheritedContentColourIsTheAaOnBackgroundTokenInBothModes() {
        // AgentLanTheme provides LocalContentColor from onBackground, so Text and
        // Icon without an explicit colour inherit that token. It must stay at AAA
        // on the page background and on the inline-code pill (surfaceVariant).
        assertEquals("dark inherited content colour", DarkColors.onBackground, DarkColors.onSurface)
        assertEquals("light inherited content colour", LightColors.onBackground, LightColors.onSurface)
        assertContrast("dark inherited text on page", DarkColors.onBackground, DarkColors.background, 7.0)
        assertContrast("light inherited text on page", LightColors.onBackground, LightColors.background, 7.0)
        assertContrast("dark inherited inline code on chip", DarkColors.onBackground, DarkColors.surfaceVariant, 7.0)
        assertContrast("light inherited inline code on chip", LightColors.onBackground, LightColors.surfaceVariant, 7.0)
        // Neither mode may fall back to Material's baseline light content colour.
        for ((mode, inherited) in listOf("dark" to DarkColors.onBackground, "light" to LightColors.onBackground)) {
            assertFalse("$mode inherited content colour must not be baseline #1D1B20", inherited == Color(0xFF1D1B20))
        }
    }

    @Test
    fun themeProvidesInheritedContentColourAndTheActivityRootStaysInsideTheTheme() {
        // Text and Icon without an explicit colour inherit LocalContentColor. A
        // Material 3 Surface composed outside AgentLanTheme resolves against the
        // baseline light scheme and provides #1D1B20, unreadable on the dark page.
        val root = mainSourceRoot()
        val theme = root.resolve("dev/agentlan/mobile/ui/theme/Theme.kt").readText()
        val localContentColor = Regex(
            """LocalContentColor\s+provides\s+if\s*\(dark\)\s*DarkColors\.onBackground\s+else\s+LightColors\.onBackground""",
        )
        assertTrue(
            "AgentLanTheme must provide LocalContentColor from the mode's onBackground",
            localContentColor.containsMatchIn(theme),
        )
        val main = root.resolve("dev/agentlan/mobile/MainActivity.kt").readText()
        assertFalse(
            "MainActivity must not wrap AppRoot in a Surface outside AgentLanTheme; " +
                "it would leak the baseline #1D1B20 content colour into the dark theme",
            main.contains("Surface("),
        )
    }

    private fun mainSourceRoot(): File {
        val candidates = listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("main sources not found from ${File(".").absolutePath}")
    }

    private fun mainSources(): List<File> =
        mainSourceRoot().walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private companion object {
        fun schemeRoles(scheme: ColorScheme): Map<String, Color> = linkedMapOf(
            "primary" to scheme.primary,
            "onPrimary" to scheme.onPrimary,
            "primaryContainer" to scheme.primaryContainer,
            "onPrimaryContainer" to scheme.onPrimaryContainer,
            "inversePrimary" to scheme.inversePrimary,
            "secondary" to scheme.secondary,
            "onSecondary" to scheme.onSecondary,
            "secondaryContainer" to scheme.secondaryContainer,
            "onSecondaryContainer" to scheme.onSecondaryContainer,
            "tertiary" to scheme.tertiary,
            "onTertiary" to scheme.onTertiary,
            "tertiaryContainer" to scheme.tertiaryContainer,
            "onTertiaryContainer" to scheme.onTertiaryContainer,
            "background" to scheme.background,
            "onBackground" to scheme.onBackground,
            "surface" to scheme.surface,
            "onSurface" to scheme.onSurface,
            "surfaceVariant" to scheme.surfaceVariant,
            "onSurfaceVariant" to scheme.onSurfaceVariant,
            "surfaceTint" to scheme.surfaceTint,
            "inverseSurface" to scheme.inverseSurface,
            "inverseOnSurface" to scheme.inverseOnSurface,
            "error" to scheme.error,
            "onError" to scheme.onError,
            "errorContainer" to scheme.errorContainer,
            "onErrorContainer" to scheme.onErrorContainer,
            "outline" to scheme.outline,
            "outlineVariant" to scheme.outlineVariant,
            "scrim" to scheme.scrim,
            "surfaceBright" to scheme.surfaceBright,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
            "surfaceContainerHighest" to scheme.surfaceContainerHighest,
            "surfaceContainerLow" to scheme.surfaceContainerLow,
            "surfaceContainerLowest" to scheme.surfaceContainerLowest,
            "surfaceDim" to scheme.surfaceDim,
        )

        fun assertScheme(scheme: ColorScheme, expected: Map<String, Color>) {
            val actual = schemeRoles(scheme)
            assertEquals("Material 3 roles must all be defined", expected.keys.toList(), actual.keys.toList())
            for ((role, color) in expected) {
                assertEquals("$role must match docs/theme.md", color, actual.getValue(role))
            }
        }

        fun assertExtraColors(actual: AgentLanExtraColors, expected: Map<String, Color>) {
            val values = linkedMapOf(
                "disabledText" to actual.disabledText,
                "disabledContainer" to actual.disabledContainer,
                "disabledOutline" to actual.disabledOutline,
                "success" to actual.success,
                "onSuccess" to actual.onSuccess,
                "successContainer" to actual.successContainer,
                "onSuccessContainer" to actual.onSuccessContainer,
                "warning" to actual.warning,
                "onWarning" to actual.onWarning,
                "warningContainer" to actual.warningContainer,
                "onWarningContainer" to actual.onWarningContainer,
            )
            assertEquals("extra tokens must all be defined", expected.keys.toList(), values.keys.toList())
            for ((token, color) in expected) {
                assertEquals("$token must match docs/theme.md", color, values.getValue(token))
            }
        }

        /** docs/theme.md section 4.2, light mode. */
        val lightRoleExpectations: Map<String, Color> = linkedMapOf(
            "primary" to Color(0xFF0B5D3B),
            "onPrimary" to Color(0xFFFFFFFF),
            "primaryContainer" to Color(0xFFB7E4C7),
            "onPrimaryContainer" to Color(0xFF00210F),
            "inversePrimary" to Color(0xFFB7E4C7),
            "secondary" to Color(0xFF41614C),
            "onSecondary" to Color(0xFFFFFFFF),
            "secondaryContainer" to Color(0xFFCBEAD6),
            "onSecondaryContainer" to Color(0xFF062015),
            "tertiary" to Color(0xFF41614C),
            "onTertiary" to Color(0xFFFFFFFF),
            "tertiaryContainer" to Color(0xFFCBEAD6),
            "onTertiaryContainer" to Color(0xFF062015),
            "background" to Color(0xFFC8E3CE),
            "onBackground" to Color(0xFF0E1F14),
            "surface" to Color(0xFFF2F9F3),
            "onSurface" to Color(0xFF0E1F14),
            "surfaceVariant" to Color(0xFFDCEDE0),
            "onSurfaceVariant" to Color(0xFF3F5246),
            "surfaceTint" to Color(0xFF0B5D3B),
            "inverseSurface" to Color(0xFF0E1F14),
            "inverseOnSurface" to Color(0xFFC8E3CE),
            "error" to Color(0xFFB3261E),
            "onError" to Color(0xFFFFFFFF),
            "errorContainer" to Color(0xFFF9DEDC),
            "onErrorContainer" to Color(0xFF410E0B),
            "outline" to Color(0xFF54705C),
            "outlineVariant" to Color(0xFFB6CDBB),
            "scrim" to Color(0xFF000000),
            "surfaceBright" to Color(0xFFFFFFFF),
            "surfaceContainer" to Color(0xFFF2F9F3),
            "surfaceContainerHigh" to Color(0xFFE9F4EB),
            "surfaceContainerHighest" to Color(0xFFDCEDE0),
            "surfaceContainerLow" to Color(0xFFF8FCF9),
            "surfaceContainerLowest" to Color(0xFFFFFFFF),
            "surfaceDim" to Color(0xFFD4E8DA),
        )

        /** docs/theme.md section 4.2, dark mode. */
        val darkRoleExpectations: Map<String, Color> = linkedMapOf(
            "primary" to Color(0xFFC8E3CE),
            "onPrimary" to Color(0xFF00210F),
            "primaryContainer" to Color(0xFF234F3B),
            "onPrimaryContainer" to Color(0xFFDCF2E2),
            "inversePrimary" to Color(0xFF0B5D3B),
            "secondary" to Color(0xFF9AD6B3),
            "onSecondary" to Color(0xFF062015),
            "secondaryContainer" to Color(0xFF1F4D35),
            "onSecondaryContainer" to Color(0xFFCBEAD6),
            "tertiary" to Color(0xFF9AD6B3),
            "onTertiary" to Color(0xFF062015),
            "tertiaryContainer" to Color(0xFF1F4D35),
            "onTertiaryContainer" to Color(0xFFCBEAD6),
            "background" to Color(0xFF000000),
            "onBackground" to Color(0xFFC8E3CE),
            "surface" to Color(0xFF0B100D),
            "onSurface" to Color(0xFFC8E3CE),
            "surfaceVariant" to Color(0xFF141C17),
            "onSurfaceVariant" to Color(0xFFB7D4C1),
            "surfaceTint" to Color(0xFFC8E3CE),
            "inverseSurface" to Color(0xFFC8E3CE),
            "inverseOnSurface" to Color(0xFF07150E),
            "error" to Color(0xFFFFB4AB),
            "onError" to Color(0xFF690005),
            "errorContainer" to Color(0xFF93000A),
            "onErrorContainer" to Color(0xFFFFDAD6),
            "outline" to Color(0xFF638574),
            "outlineVariant" to Color(0xFF2A382F),
            "scrim" to Color(0xFF000000),
            "surfaceBright" to Color(0xFF1C2A22),
            "surfaceContainer" to Color(0xFF0B100D),
            "surfaceContainerHigh" to Color(0xFF101813),
            "surfaceContainerHighest" to Color(0xFF141C17),
            "surfaceContainerLow" to Color(0xFF080D0A),
            "surfaceContainerLowest" to Color(0xFF000000),
            "surfaceDim" to Color(0xFF000000),
        )

        /** docs/theme.md section 4.3, light mode. */
        val lightExtraExpectations: Map<String, Color> = linkedMapOf(
            "disabledText" to Color(0xFF4F6356),
            "disabledContainer" to Color(0xFFD6E5DA),
            "disabledOutline" to Color(0xFF93AB9B),
            "success" to Color(0xFF176B3F),
            "onSuccess" to Color(0xFFFFFFFF),
            "successContainer" to Color(0xFFC7F0D2),
            "onSuccessContainer" to Color(0xFF00250F),
            "warning" to Color(0xFF7A4A00),
            "onWarning" to Color(0xFFFFFFFF),
            "warningContainer" to Color(0xFFFFE2B0),
            "onWarningContainer" to Color(0xFF3B2600),
        )

        /** docs/theme.md section 4.3, dark mode. */
        val darkExtraExpectations: Map<String, Color> = linkedMapOf(
            "disabledText" to Color(0xFF90AE9A),
            "disabledContainer" to Color(0xFF1B241E),
            "disabledOutline" to Color(0xFF3A473F),
            "success" to Color(0xFF86E3AC),
            "onSuccess" to Color(0xFF00250F),
            "successContainer" to Color(0xFF0E3D24),
            "onSuccessContainer" to Color(0xFFC4F5D4),
            "warning" to Color(0xFFFFD08A),
            "onWarning" to Color(0xFF3D2700),
            "warningContainer" to Color(0xFF4A3000),
            "onWarningContainer" to Color(0xFFFFE2B0),
        )
    }
}
