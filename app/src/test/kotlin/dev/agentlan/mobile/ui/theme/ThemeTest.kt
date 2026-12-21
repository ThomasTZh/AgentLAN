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

/**
 * v1.1 palette tests from docs/v1.1-interaction-spec.md section 2: exact
 * dual-mode tokens (white light page, pure black dark page, neutral surfaces,
 * Body/Accent/Success/Error/Subtle/Muted and the code colours), contrast
 * targets, the Muted metadata-only exception and the removal of the v1.0 mint
 * and deep-green palette. v1.2 adds the assistant-prose role: prose uses Body
 * (#202124 light, #E8EAED dark) while Success stays for success markers.
 */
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

    private fun assertContrast(label: String, foreground: Color, background: Color, minimum: Double) {
        val ratio = contrast(foreground, background)
        assertTrue("$label contrast ${"%.2f".format(ratio)} should be at least $minimum", ratio >= minimum)
    }

    private fun assertRatio(label: String, expected: Double, foreground: Color, background: Color) {
        val ratio = contrast(foreground, background)
        assertEquals("$label ratio", expected, ratio, 0.02)
    }

    /** Content surfaces listed in spec 2.5, plus codeBackground for the code tokens. */
    private fun contentSurfaces(scheme: ColorScheme, extra: AgentLanExtraColors): List<Pair<String, Color>> = listOf(
        "background" to scheme.background,
        "surface" to scheme.surface,
        "surfaceVariant" to scheme.surfaceVariant,
        "surfaceContainerLow" to scheme.surfaceContainerLow,
        "surfaceContainerHigh" to scheme.surfaceContainerHigh,
        "surfaceContainerHighest" to scheme.surfaceContainerHighest,
        "codeBackground" to extra.codeBackground,
    )

    private fun mainSourceFiles(): List<File> {
        val candidates = listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
        val root = candidates.firstOrNull { it.isDirectory }
            ?: error("main sources not found from ${File(".").absolutePath}")
        return root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    private fun resFile(name: String): File {
        val candidates = listOf(File("src/main/res/$name"), File("app/src/main/res/$name"))
        return candidates.firstOrNull { it.isFile }
            ?: error("resource $name not found from ${File(".").absolutePath}")
    }

    @Test
    fun themeModeResolutionFollowsSystemOrOverridesIt() {
        assertTrue(isDarkTheme(ThemeMode.SYSTEM, systemDark = true))
        assertFalse(isDarkTheme(ThemeMode.SYSTEM, systemDark = false))
        assertTrue(isDarkTheme(ThemeMode.DARK, systemDark = false))
        assertFalse(isDarkTheme(ThemeMode.LIGHT, systemDark = true))
    }

    @Test
    fun lightPageIsWhiteAndDarkPageIsPureBlack() {
        assertEquals(Color(0xFFFFFFFF), AgentLanPalette.LightBackground)
        assertEquals(Color(0xFF000000), AgentLanPalette.DarkBackground)
        assertEquals(Color.White, AgentLanPalette.LightBackground)
        assertEquals(Color.Black, AgentLanPalette.DarkBackground)
        assertEquals(0f, AgentLanPalette.DarkBackground.red)
        assertEquals(0f, AgentLanPalette.DarkBackground.green)
        assertEquals(0f, AgentLanPalette.DarkBackground.blue)
        assertEquals(Color(0xFFFFFFFF), LightColors.background)
        assertEquals(Color(0xFF000000), DarkColors.background)
    }

    @Test
    fun roleMappingMatchesTheSpecification() {
        // Body is onBackground and onSurface; Subtle is onSurfaceVariant; Accent
        // is primary; Success is extra.success; Error is the M3 error role.
        for (scheme in listOf(LightColors to LightExtraColors, DarkColors to DarkExtraColors)) {
            val colors = scheme.first
            assertEquals(colors.onBackground, colors.onSurface)
            assertEquals(colors.onBackground, colors.onPrimaryContainer)
            assertEquals(colors.onBackground, colors.onSecondaryContainer)
            assertEquals(colors.onBackground, colors.onTertiaryContainer)
            assertEquals(colors.onBackground, colors.inverseSurface)
            assertEquals(colors.primary, colors.tertiary)
            assertEquals(colors.primary, colors.surfaceTint)
        }
        // Light
        assertEquals(Color(0xFF202124), LightColors.onBackground)
        assertEquals(Color(0xFF202124), LightColors.onSurface)
        assertEquals(Color(0xFF3C4043), LightColors.onSurfaceVariant)
        assertEquals(Color(0xFF1967D2), LightColors.primary)
        assertEquals(Color(0xFF188038), LightExtraColors.success)
        assertEquals(Color(0xFFC5221F), LightColors.error)
        assertEquals(Color(0xFFE8EAED), LightColors.primaryContainer)
        // Dark
        assertEquals(Color(0xFFE8EAED), DarkColors.onBackground)
        assertEquals(Color(0xFFE8EAED), DarkColors.onSurface)
        assertEquals(Color(0xFFBDC1C6), DarkColors.onSurfaceVariant)
        assertEquals(Color(0xFF8AB4F8), DarkColors.primary)
        assertEquals(Color(0xFF81C995), DarkExtraColors.success)
        assertEquals(Color(0xFFF28B82), DarkColors.error)
        assertEquals(Color(0xFF2A2B2E), DarkColors.primaryContainer)
    }

    @Test
    fun v12AssistantProseUsesBodyColoursWhileSuccessStaysForSuccessMarkers() {
        // v1.2: assistant message prose moves from Success to Body: #202124 in
        // light mode and #E8EAED in dark mode. Success remains the semantic
        // colour for actual success markers (Completed, Connected and diff
        // additions), so both extra.success tokens stay intact.
        assertEquals(Color(0xFF202124), LightColors.onBackground)
        assertEquals(Color(0xFFE8EAED), DarkColors.onBackground)
        assertEquals(Color(0xFF188038), LightExtraColors.success)
        assertEquals(Color(0xFF81C995), DarkExtraColors.success)

        val theme = mainSourceFiles().first { it.name == "Theme.kt" }.readText()
        assertTrue(
            "assistant prose must resolve to Body (onBackground)",
            theme.contains("assistantProse = MaterialTheme.colorScheme.onBackground"),
        )
        assertFalse(
            "assistant prose must not resolve to Success",
            theme.contains("assistantProse = LocalAgentLanExtraColors.current.success"),
        )

        val markdown = mainSourceFiles().first { it.name == "MarkdownView.kt" }.readText()
        assertTrue(
            "MarkdownView must colour prose through the shared chat role",
            markdown.contains("agentLanChatTextRoles().assistantProse"),
        )
        assertFalse(
            "MarkdownView prose must not hardcode Success",
            Regex("""prose\w*\s*=\s*.*\.success\b""").containsMatchIn(markdown),
        )
        assertTrue(
            "code diff markers must keep the Success role",
            markdown.contains("success = extra.success"),
        )

        val chat = mainSourceFiles().first { it.name == "ChatContent.kt" }.readText()
        assertTrue(
            "user bubble text must keep Body colour",
            chat.contains("color = chatRoles.userBubbleText"),
        )
        assertTrue(
            "Connected must keep the Success marker colour",
            Regex("""is ChatConnectionUi\.Online -> extra\.success""").containsMatchIn(chat),
        )
    }

    @Test
    fun everyMaterialRoleIsExplicitlySetInBothModes() {
        val light = mapOf(
            "primary" to 0xFF1967D2, "onPrimary" to 0xFFFFFFFF, "primaryContainer" to 0xFFE8EAED,
            "onPrimaryContainer" to 0xFF202124, "inversePrimary" to 0xFF8AB4F8, "secondary" to 0xFF3C4043,
            "onSecondary" to 0xFFFFFFFF, "secondaryContainer" to 0xFFE8EAED, "onSecondaryContainer" to 0xFF202124,
            "tertiary" to 0xFF1967D2, "onTertiary" to 0xFFFFFFFF, "tertiaryContainer" to 0xFFE8EAED,
            "onTertiaryContainer" to 0xFF202124, "background" to 0xFFFFFFFF, "onBackground" to 0xFF202124,
            "surface" to 0xFFF8F9FA, "onSurface" to 0xFF202124, "surfaceVariant" to 0xFFF1F3F4,
            "onSurfaceVariant" to 0xFF3C4043, "surfaceTint" to 0xFF1967D2, "inverseSurface" to 0xFF202124,
            "inverseOnSurface" to 0xFFE8EAED, "error" to 0xFFC5221F, "onError" to 0xFFFFFFFF,
            "errorContainer" to 0xFFFCE8E6, "onErrorContainer" to 0xFF5C1A17, "outline" to 0xFF80868B,
            "outlineVariant" to 0xFFDADCE0, "scrim" to 0xFF000000, "surfaceBright" to 0xFFFFFFFF,
            "surfaceContainer" to 0xFFF1F3F4, "surfaceContainerHigh" to 0xFFF1F3F4,
            "surfaceContainerHighest" to 0xFFF1F3F4, "surfaceContainerLow" to 0xFFF8F9FA,
            "surfaceContainerLowest" to 0xFFFFFFFF, "surfaceDim" to 0xFFE8EAED,
        )
        assertScheme("light", LightColors, light)

        val dark = mapOf(
            "primary" to 0xFF8AB4F8, "onPrimary" to 0xFF202124, "primaryContainer" to 0xFF2A2B2E,
            "onPrimaryContainer" to 0xFFE8EAED, "inversePrimary" to 0xFF174EA6, "secondary" to 0xFFBDC1C6,
            "onSecondary" to 0xFF202124, "secondaryContainer" to 0xFF2A2B2E, "onSecondaryContainer" to 0xFFE8EAED,
            "tertiary" to 0xFF8AB4F8, "onTertiary" to 0xFF202124, "tertiaryContainer" to 0xFF2A2B2E,
            "onTertiaryContainer" to 0xFFE8EAED, "background" to 0xFF000000, "onBackground" to 0xFFE8EAED,
            "surface" to 0xFF121214, "onSurface" to 0xFFE8EAED, "surfaceVariant" to 0xFF1E1F22,
            "onSurfaceVariant" to 0xFFBDC1C6, "surfaceTint" to 0xFF8AB4F8, "inverseSurface" to 0xFFE8EAED,
            "inverseOnSurface" to 0xFF202124, "error" to 0xFFF28B82, "onError" to 0xFF202124,
            "errorContainer" to 0xFF8C1D18, "onErrorContainer" to 0xFFF9DEDC, "outline" to 0xFF80868B,
            "outlineVariant" to 0xFF3C4043, "scrim" to 0xFF000000, "surfaceBright" to 0xFF2A2B2E,
            "surfaceContainer" to 0xFF121214, "surfaceContainerHigh" to 0xFF1A1A1D,
            "surfaceContainerHighest" to 0xFF1E1F22, "surfaceContainerLow" to 0xFF0E0E10,
            "surfaceContainerLowest" to 0xFF000000, "surfaceDim" to 0xFF000000,
        )
        assertScheme("dark", DarkColors, dark)
    }

    private fun assertScheme(label: String, scheme: ColorScheme, expected: Map<String, Long>) {
        fun check(role: String, actual: Color) {
            val hex = expected[role] ?: error("missing expected $label role $role")
            assertEquals("$label.$role", Color(hex), actual)
        }
        check("primary", scheme.primary)
        check("onPrimary", scheme.onPrimary)
        check("primaryContainer", scheme.primaryContainer)
        check("onPrimaryContainer", scheme.onPrimaryContainer)
        check("inversePrimary", scheme.inversePrimary)
        check("secondary", scheme.secondary)
        check("onSecondary", scheme.onSecondary)
        check("secondaryContainer", scheme.secondaryContainer)
        check("onSecondaryContainer", scheme.onSecondaryContainer)
        check("tertiary", scheme.tertiary)
        check("onTertiary", scheme.onTertiary)
        check("tertiaryContainer", scheme.tertiaryContainer)
        check("onTertiaryContainer", scheme.onTertiaryContainer)
        check("background", scheme.background)
        check("onBackground", scheme.onBackground)
        check("surface", scheme.surface)
        check("onSurface", scheme.onSurface)
        check("surfaceVariant", scheme.surfaceVariant)
        check("onSurfaceVariant", scheme.onSurfaceVariant)
        check("surfaceTint", scheme.surfaceTint)
        check("inverseSurface", scheme.inverseSurface)
        check("inverseOnSurface", scheme.inverseOnSurface)
        check("error", scheme.error)
        check("onError", scheme.onError)
        check("errorContainer", scheme.errorContainer)
        check("onErrorContainer", scheme.onErrorContainer)
        check("outline", scheme.outline)
        check("outlineVariant", scheme.outlineVariant)
        check("scrim", scheme.scrim)
        check("surfaceBright", scheme.surfaceBright)
        check("surfaceContainer", scheme.surfaceContainer)
        check("surfaceContainerHigh", scheme.surfaceContainerHigh)
        check("surfaceContainerHighest", scheme.surfaceContainerHighest)
        check("surfaceContainerLow", scheme.surfaceContainerLow)
        check("surfaceContainerLowest", scheme.surfaceContainerLowest)
        check("surfaceDim", scheme.surfaceDim)
        assertEquals("$label must cover every role in the map", expected.keys.size, 36)
    }

    @Test
    fun extraTokensAreExactInBothModes() {
        val light = LightExtraColors
        assertEquals(Color(0xFFDCF2E0), light.userBubble)
        assertEquals(Color(0xFF000000), light.userNavGlyph)
        assertEquals(Color(0xFF5F6368), light.disabledText)
        assertEquals(Color(0xFFF1F3F4), light.disabledContainer)
        assertEquals(Color(0xFFDADCE0), light.disabledOutline)
        assertEquals(Color(0xFF80868B), light.muted)
        assertEquals(Color(0xFF188038), light.success)
        assertEquals(Color(0xFFFFFFFF), light.onSuccess)
        assertEquals(Color(0xFFE6F4EA), light.successContainer)
        assertEquals(Color(0xFF0D652D), light.onSuccessContainer)
        assertEquals(Color(0xFF8F4E00), light.warning)
        assertEquals(Color(0xFFFFFFFF), light.onWarning)
        assertEquals(Color(0xFFFEF7E0), light.warningContainer)
        assertEquals(Color(0xFF5C3A00), light.onWarningContainer)
        assertEquals(Color(0xFFFFFFFF), light.codeBackground)
        assertEquals(Color(0xFF770088), light.codeKeyword)
        assertEquals(Color(0xFF008800), light.codeString)
        assertEquals(Color(0xFF0000FF), light.codeFunction)
        assertEquals(Color(0xFF0055AA), light.codeVariable)
        assertEquals(Color(0xFF202124), light.codePunctuation)

        val dark = DarkExtraColors
        assertEquals(Color(0xFF1E3A2B), dark.userBubble)
        assertEquals(Color(0xFFFFFFFF), dark.userNavGlyph)
        assertEquals(Color(0xFF9AA0A6), dark.disabledText)
        assertEquals(Color(0xFF1E1F22), dark.disabledContainer)
        assertEquals(Color(0xFF3C4043), dark.disabledOutline)
        assertEquals(Color(0xFF80868B), dark.muted)
        assertEquals(Color(0xFF81C995), dark.success)
        assertEquals(Color(0xFF202124), dark.onSuccess)
        assertEquals(Color(0xFF1E4D2B), dark.successContainer)
        assertEquals(Color(0xFFC4F5D4), dark.onSuccessContainer)
        assertEquals(Color(0xFFFDD663), dark.warning)
        assertEquals(Color(0xFF3D2700), dark.onWarning)
        assertEquals(Color(0xFF3F2E00), dark.warningContainer)
        assertEquals(Color(0xFFFDE293), dark.onWarningContainer)
        assertEquals(Color(0xFF1A1A1D), dark.codeBackground)
        assertEquals(Color(0xFFD8884B), dark.codeKeyword)
        assertEquals(Color(0xFF97C67B), dark.codeString)
        assertEquals(Color(0xFF75B3DB), dark.codeFunction)
        assertEquals(Color(0xFFB5BCC5), dark.codeVariable)
        assertEquals(Color(0xFFE8EAED), dark.codePunctuation)
    }

    @Test
    fun bodyTextReachesAAAOnEveryContentSurfaceAndTheUserBubble() {
        for ((label, scheme, extra) in listOf(
            Triple("light", LightColors, LightExtraColors),
            Triple("dark", DarkColors, DarkExtraColors),
        )) {
            val surfaces = contentSurfaces(scheme, extra)
            for ((name, color) in surfaces) {
                assertContrast("$label Body on $name", scheme.onBackground, color, 7.0)
            }
            assertContrast("$label user bubble Body on green", scheme.onPrimaryContainer, extra.userBubble, 7.0)
        }
    }

    @Test
    fun deliveryTicksUseAccentBlueWhenOnSubtleGrayWhenOffAndErrorWhenFailed() {
        // The always-visible Sent and Read indicators share the same colours:
        // gray Subtle while off, Accent blue while on (deeper in light mode,
        // brighter in dark mode), and Error red for the failed exclamation.
        assertEquals(Color(0xFF1967D2), AgentLanPalette.LightAccent)
        assertEquals(Color(0xFF8AB4F8), AgentLanPalette.DarkAccent)
        assertTrue(
            "dark accent blue must be brighter than light accent blue",
            luminance(AgentLanPalette.DarkAccent) > luminance(AgentLanPalette.LightAccent),
        )

        for ((label, scheme, extra) in listOf(
            Triple("light", LightColors, LightExtraColors),
            Triple("dark", DarkColors, DarkExtraColors),
        )) {
            // Drawn glyphs inside the green user bubble: the off gray, on blue
            // and failed red all stay at or above AA 4.5:1 on the new green.
            assertContrast("$label on tick Accent on green bubble", scheme.primary, extra.userBubble, 4.5)
            assertContrast("$label off tick Subtle on green bubble", scheme.onSurfaceVariant, extra.userBubble, 4.5)
            assertContrast("$label failed tick Error on green bubble", scheme.error, extra.userBubble, 4.5)
            // Accent blue is theme primary, not Success green.
            assertFalse("$label tick on colour must not be Success", scheme.primary == extra.success)
        }

        val theme = mainSourceFiles().first { it.name == "Theme.kt" }.readText()
        assertTrue(
            "tick on colour must resolve to Accent (primary)",
            theme.contains("on = MaterialTheme.colorScheme.primary"),
        )
        assertTrue(
            "tick off colour must resolve to Subtle gray",
            theme.contains("off = MaterialTheme.colorScheme.onSurfaceVariant"),
        )
        assertTrue(
            "failed tick colour must resolve to Error",
            theme.contains("failed = MaterialTheme.colorScheme.error"),
        )

        val chat = mainSourceFiles().first { it.name == "ChatContent.kt" }.readText()
        assertTrue("ChatContent must use the shared tick colour roles", chat.contains("agentLanDeliveryTickColors()"))
        assertTrue("both delivery indicators must always be rendered", chat.contains("DeliveryTicksView("))
    }

    @Test
    fun secondaryRolesReachAAOnEveryContentSurface() {
        for ((label, scheme, extra) in listOf(
            Triple("light", LightColors, LightExtraColors),
            Triple("dark", DarkColors, DarkExtraColors),
        )) {
            val surfaces = contentSurfaces(scheme, extra)
            for ((name, color) in surfaces) {
                assertContrast("$label Accent on $name", scheme.primary, color, 4.5)
                assertContrast("$label Success on $name", extra.success, color, 4.5)
                assertContrast("$label Error on $name", scheme.error, color, 4.5)
                assertContrast("$label Subtle on $name", scheme.onSurfaceVariant, color, 4.5)
                assertContrast("$label Warning on $name", extra.warning, color, 4.5)
                assertContrast("$label disabledText on $name", extra.disabledText, color, 4.5)
                assertContrast("$label outline on $name (non-text)", scheme.outline, color, 3.0)
            }
        }
    }

    @Test
    fun onColourPairsReachAA() {
        for ((label, scheme, extra) in listOf(
            Triple("light", LightColors, LightExtraColors),
            Triple("dark", DarkColors, DarkExtraColors),
        )) {
            fun pair(name: String, foreground: Color, background: Color) =
                assertContrast("$label $name", foreground, background, 4.5)

            pair("onPrimary on primary", scheme.onPrimary, scheme.primary)
            pair("user bubble Body on green", scheme.onPrimaryContainer, extra.userBubble)
            pair("onSecondary on secondary", scheme.onSecondary, scheme.secondary)
            pair("onSecondaryContainer on secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer)
            pair("onTertiary on tertiary", scheme.onTertiary, scheme.tertiary)
            pair("onTertiaryContainer on tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer)
            pair("onError on error", scheme.onError, scheme.error)
            pair("onErrorContainer on errorContainer", scheme.onErrorContainer, scheme.errorContainer)
            pair("onSuccess on success", extra.onSuccess, extra.success)
            pair("onSuccessContainer on successContainer", extra.onSuccessContainer, extra.successContainer)
            pair("onWarning on warning", extra.onWarning, extra.warning)
            pair("onWarningContainer on warningContainer", extra.onWarningContainer, extra.warningContainer)
            pair("inverseOnSurface on inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface)
            pair("inversePrimary on inverseSurface", scheme.inversePrimary, scheme.inverseSurface)
            pair("disabledText on disabledContainer", extra.disabledText, extra.disabledContainer)
            pair("chips Subtle on surfaceVariant", scheme.onSurfaceVariant, scheme.surfaceVariant)
        }
    }

    @Test
    fun codeTokensReachAAExceptTheDocumentedMutedMetadataRole() {
        // Light code tokens on #FFFFFF: keyword 9.81, string 4.64, function 8.59,
        // variable 7.29, punctuation/Body 16.10; comment/muted 3.68 is the
        // accepted metadata-only exception and is asserted below, not as AA.
        val light = LightExtraColors
        assertContrast("light code keyword", light.codeKeyword, light.codeBackground, 4.5)
        assertContrast("light code string", light.codeString, light.codeBackground, 4.5)
        assertContrast("light code function", light.codeFunction, light.codeBackground, 4.5)
        assertContrast("light code variable", light.codeVariable, light.codeBackground, 4.5)
        assertContrast("light code punctuation", light.codePunctuation, light.codeBackground, 4.5)
        assertRatio("light code string", 4.64, light.codeString, light.codeBackground)
        assertRatio("light code keyword", 9.81, light.codeKeyword, light.codeBackground)
        assertRatio("light code function", 8.59, light.codeFunction, light.codeBackground)
        assertRatio("light code variable", 7.29, light.codeVariable, light.codeBackground)
        assertEquals("inline code punctuation equals Body", LightColors.onBackground, light.codePunctuation)

        // Dark code tokens on #1A1A1D: keyword 6.24, string 8.83, function
        // 7.63, variable 9.07, punctuation/Body 14.41, comment/muted 4.71.
        val dark = DarkExtraColors
        assertContrast("dark code keyword", dark.codeKeyword, dark.codeBackground, 4.5)
        assertContrast("dark code string", dark.codeString, dark.codeBackground, 4.5)
        assertContrast("dark code function", dark.codeFunction, dark.codeBackground, 4.5)
        assertContrast("dark code variable", dark.codeVariable, dark.codeBackground, 4.5)
        assertContrast("dark code punctuation", dark.codePunctuation, dark.codeBackground, 4.5)
        assertRatio("dark code keyword", 6.24, dark.codeKeyword, dark.codeBackground)
        assertRatio("dark code string", 8.83, dark.codeString, dark.codeBackground)
        assertRatio("dark code function", 7.63, dark.codeFunction, dark.codeBackground)
        assertRatio("dark code variable", 9.07, dark.codeVariable, dark.codeBackground)
        assertContrast("dark code comment/muted", dark.muted, dark.codeBackground, 4.5)
        assertEquals("inline code punctuation equals Body", DarkColors.onBackground, dark.codePunctuation)
    }

    @Test
    fun mutedIsMetadataOnlyAndNotAnAaTextTokenInLightMode() {
        // Exact values in both modes: #80868B. On the light white code
        // background it measures 3.68:1 (below AA); this is a documented
        // exception for code line numbers and comments only, never a false AA
        // pass and never general text.
        assertEquals(Color(0xFF80868B), LightExtraColors.muted)
        assertEquals(Color(0xFF80868B), DarkExtraColors.muted)
        assertEquals(LightColors.outline, LightExtraColors.muted)
        assertEquals(DarkColors.outline, DarkExtraColors.muted)

        val lightRatio = contrast(LightExtraColors.muted, LightExtraColors.codeBackground)
        assertEquals(3.68, lightRatio, 0.02)
        assertTrue("Muted must remain below AA on white (documented exception)", lightRatio < 4.5)
        assertRatio("dark muted on codeBackground", 4.71, DarkExtraColors.muted, DarkExtraColors.codeBackground)

        // Muted must not be used as a general text colour anywhere in the app;
        // it is wired only in MarkdownView's code gutter/comment palette.
        val uses = mainSourceFiles()
            .filter { it.name != "Theme.kt" }
            .filter { Regex("""\b(extra|LightExtraColors|DarkExtraColors)\.muted\b""").containsMatchIn(it.readText()) }
            .map { it.name }
            .toSet()
        assertEquals(setOf("MarkdownView.kt"), uses)
    }

    @Test
    fun userBubbleUsesEyeFriendlyGreensAndKeepsBodyAndTickContrast() {
        // Exact chosen restful greens: pale #DCF2E0 in light mode and deep
        // #1E3A2B in dark mode. Both are green-dominant and distinct from every
        // neutral page/surface/bubble token, so only the user bubble changes.
        assertEquals(Color(0xFFDCF2E0), LightExtraColors.userBubble)
        assertEquals(Color(0xFF1E3A2B), DarkExtraColors.userBubble)
        for ((label, bubble) in listOf("light" to LightExtraColors.userBubble, "dark" to DarkExtraColors.userBubble)) {
            assertTrue("$label bubble must be green-dominant", bubble.green > bubble.red && bubble.green > bubble.blue)
            assertTrue("$label bubble must be a saturated-enough green tint", bubble.green - bubble.red >= 0.05f)
        }
        for ((label, bubble, neutral) in listOf(
            Triple("light vs background", LightExtraColors.userBubble, LightColors.background),
            Triple("light vs surface", LightExtraColors.userBubble, LightColors.surface),
            Triple("light vs surfaceVariant", LightExtraColors.userBubble, LightColors.surfaceVariant),
            Triple("light vs primaryContainer", LightExtraColors.userBubble, LightColors.primaryContainer),
            Triple("dark vs background", DarkExtraColors.userBubble, DarkColors.background),
            Triple("dark vs surface", DarkExtraColors.userBubble, DarkColors.surface),
            Triple("dark vs surfaceVariant", DarkExtraColors.userBubble, DarkColors.surfaceVariant),
            Triple("dark vs primaryContainer", DarkExtraColors.userBubble, DarkColors.primaryContainer),
        )) {
            assertTrue("$label must be distinct", bubble != neutral)
        }
        // Body text colours are unchanged (existing #202124 / #E8EAED).
        assertEquals(Color(0xFF202124), LightColors.onPrimaryContainer)
        assertEquals(Color(0xFFE8EAED), DarkColors.onPrimaryContainer)
        assertEquals(Color(0xFF202124), LightColors.onBackground)
        assertEquals(Color(0xFFE8EAED), DarkColors.onBackground)
        // Strong contrast inside the green bubble: Body AAA and all tick roles >=4.5:1.
        assertContrast("light Body on green", LightColors.onPrimaryContainer, LightExtraColors.userBubble, 7.0)
        assertContrast("dark Body on green", DarkColors.onPrimaryContainer, DarkExtraColors.userBubble, 7.0)
        assertContrast("light Sent/Read on blue on green", LightColors.primary, LightExtraColors.userBubble, 4.5)
        assertContrast("dark Sent/Read on blue on green", DarkColors.primary, DarkExtraColors.userBubble, 4.5)
        assertContrast("light Sent/Read off gray on green", LightColors.onSurfaceVariant, LightExtraColors.userBubble, 4.5)
        assertContrast("dark Sent/Read off gray on green", DarkColors.onSurfaceVariant, DarkExtraColors.userBubble, 4.5)
        assertContrast("light failed red on green", LightColors.error, LightExtraColors.userBubble, 4.5)
        assertContrast("dark failed red on green", DarkColors.error, DarkExtraColors.userBubble, 4.5)

        // Chat roles resolve the bubble through the explicit extra token while
        // keeping the existing Body text role and assistant prose untouched.
        val theme = mainSourceFiles().first { it.name == "Theme.kt" }.readText()
        assertTrue(theme.contains("userBubble = LocalAgentLanExtraColors.current.userBubble"))
        assertTrue(theme.contains("userBubbleText = MaterialTheme.colorScheme.onPrimaryContainer"))
        assertTrue(theme.contains("assistantProse = MaterialTheme.colorScheme.onBackground"))
    }

    @Test
    fun userMessageNavigationArrowsAreBlackWhiteGlyphsWithoutBackgroundOrGutter() {
        // Enabled glyphs are pure black in light mode and pure white in dark
        // mode; the disabled state dims to the explicit disabledText gray.
        assertEquals(Color(0xFF000000), LightExtraColors.userNavGlyph)
        assertEquals(Color(0xFFFFFFFF), DarkExtraColors.userNavGlyph)
        assertEquals(Color(0xFF5F6368), LightExtraColors.disabledText)
        assertEquals(Color(0xFF9AA0A6), DarkExtraColors.disabledText)
        for (glyph in listOf(LightExtraColors.userNavGlyph, DarkExtraColors.userNavGlyph)) {
            assertEquals("enabled glyph must be neutral", glyph.red, glyph.green)
            assertEquals("enabled glyph must be neutral", glyph.green, glyph.blue)
        }
        assertTrue(
            "light disabled gray must be dimmer than black",
            luminance(LightExtraColors.disabledText) > luminance(LightExtraColors.userNavGlyph),
        )
        assertTrue(
            "dark disabled gray must be dimmer than white",
            luminance(DarkExtraColors.disabledText) < luminance(DarkExtraColors.userNavGlyph),
        )

        val theme = mainSourceFiles().first { it.name == "Theme.kt" }.readText()
        assertTrue(theme.contains("enabled = extra.userNavGlyph"))
        assertTrue(theme.contains("disabled = extra.disabledText"))

        // The arrows are bare clickable 48dp boxes with only a wide custom
        // chevron Canvas painted: no Surface, background or elevation, and no
        // reserved gutter. The glyph is 3x the former width, same height band
        // and stroke, and must not clip inside the 48dp button.
        val chat = mainSourceFiles().first { it.name == "ChatContent.kt" }.readText()
        assertTrue("arrows must resolve the shared nav glyph roles", chat.contains("agentLanUserNavColors()"))
        val navigator = chat.substringAfter("private fun UserMessageNavigator(")
            .substringBefore("private fun UserMessageNavButton(")
        val button = chat.substringAfter("private fun UserMessageNavButton(")
            .substringBefore("/** Height of a top-level transcript entry")
        for ((label, segment) in listOf("navigator" to navigator, "button" to button)) {
            assertFalse("$label must have no Surface", segment.contains("Surface("))
            assertFalse("$label must not paint a background", segment.contains(".background("))
            assertFalse(
                "$label must have no elevation",
                segment.contains("tonalElevation") || segment.contains("shadowElevation"),
            )
        }
        assertTrue("nav button must remain clickable", button.contains("clickable("))
        assertTrue("nav button must draw only the custom arrow Canvas", button.contains("Canvas("))
        assertTrue("nav button must draw the wide arrow path", button.contains("drawPath("))
        assertTrue("nav button must suppress any ripple/indication", button.contains("indication = null"))
        assertTrue("arrow glyph width must widen three times", button.contains("UserMessageNavGlyphWidth = 36.dp"))
        assertTrue("arrow glyph height must stay unchanged", button.contains("UserMessageNavGlyphHeight = 7.5.dp"))
        assertTrue("arrow glyph stroke must stay 2dp", button.contains("UserMessageNavGlyphStroke = 2.dp"))
        assertFalse("nav button must not use the narrow Material arrow", button.contains("KeyboardArrowUp"))
        assertTrue(
            "wider glyph must keep its own test tag for clipping/centring checks",
            button.contains("testTag(\"\$tag-glyph\")"),
        )
        assertFalse("nav arrows must not reserve an end gutter", chat.contains("end = 64.dp"))
        assertTrue(
            "content must keep 12dp side padding with no extra end gutter",
            chat.contains("PaddingValues(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 8.dp)"),
        )
    }

    @Test
    fun measuredKeyRatiosMatchTheSpecificationTable() {
        assertRatio("light Body on background", 16.10, LightColors.onBackground, LightColors.background)
        assertRatio("light Body on surfaceVariant", 14.46, LightColors.onBackground, LightColors.surfaceVariant)
        assertRatio("light Accent on background", 5.37, LightColors.primary, LightColors.background)
        assertRatio("light Success on background", 5.02, LightExtraColors.success, LightColors.background)
        assertRatio("light Error on background", 5.80, LightColors.error, LightColors.background)
        assertRatio("light Subtle on surfaceVariant", 9.40, LightColors.onSurfaceVariant, LightColors.surfaceVariant)
        assertRatio("light user bubble on green", 13.66, LightColors.onPrimaryContainer, LightExtraColors.userBubble)

        assertRatio("dark Body on background", 17.42, DarkColors.onBackground, DarkColors.background)
        assertRatio("dark Body on surfaceVariant", 13.67, DarkColors.onBackground, DarkColors.surfaceVariant)
        assertRatio("dark Accent on background", 9.96, DarkColors.primary, DarkColors.background)
        assertRatio("dark Success on background", 10.72, DarkExtraColors.success, DarkColors.background)
        assertRatio("dark Error on background", 8.79, DarkColors.error, DarkColors.background)
        assertRatio("dark Subtle on surfaceVariant", 9.11, DarkColors.onSurfaceVariant, DarkColors.surfaceVariant)
        assertRatio("dark user bubble on green", 10.28, DarkColors.onPrimaryContainer, DarkExtraColors.userBubble)
    }

    @Test
    fun oldMintAndDeepGreenPaletteIsGoneAndPagesUseTheV11Resources() {
        val theme = mainSourceFiles().first { it.name == "Theme.kt" }.readText()
        for (oldName in listOf("Mint", "DeepGreen", "DeepGreenContainer", "DarkAccentContainer", "LightSecondary")) {
            assertFalse("Theme.kt must not keep the v1.0 name $oldName", Regex("""\b$oldName\b""").containsMatchIn(theme))
        }
        // No main source or value resource may keep the v1.0 green-tinted hex values.
        val forbiddenHex = listOf("c8e3ce", "0b5d3b", "0b100d", "141c17", "f2f9f3", "dcede0")
        val files = mainSourceFiles() + resFile("values/colors.xml") + resFile("values/themes.xml") + resFile("values-night/themes.xml")
        for (file in files) {
            val text = file.readText().lowercase()
            for (hex in forbiddenHex) {
                assertFalse("${file.name} must not contain the v1.0 colour #$hex", text.contains(hex))
            }
        }

        val colors = resFile("values/colors.xml").readText()
        assertTrue(colors.contains("\"#FFFFFF\"") || colors.contains(">#FFFFFF<"))
        val day = resFile("values/themes.xml").readText()
        assertTrue(day.contains("@color/agentlan_background"))
        assertTrue(day.contains("android:windowLightStatusBar\">true"))
        assertTrue(day.contains("android:windowLightNavigationBar\">true"))
        val night = resFile("values-night/themes.xml").readText()
        assertTrue(night.contains("#000000"))
        assertTrue(night.contains("android:windowLightStatusBar\">false"))
        assertTrue(night.contains("android:windowLightNavigationBar\">false"))
    }
}
