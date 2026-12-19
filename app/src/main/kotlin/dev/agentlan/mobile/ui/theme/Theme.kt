package dev.agentlan.mobile.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.agentlan.mobile.data.ThemeMode

/**
 * AgentLAN colours from docs/theme.md: the dark theme is a pure black page
 * with mint #c8e3ce primary text and accent; the light theme is the #c8e3ce
 * page with deep green actions. Every Material 3 ColorScheme role is set
 * explicitly in both modes so no Material baseline colour leaks through
 * cards, sheets, dialogs, menus, fields, inverse surfaces or scrim. Text
 * tokens stay at accessible contrast and disabled labels use the explicit
 * [AgentLanExtraColors] tokens instead of alpha-faded text. [AgentLanTheme]
 * also provides [LocalContentColor] from the mode's onBackground, so text and
 * icons that inherit their colour never fall back to Material's baseline
 * light content colour.
 */
object AgentLanPalette {
    // Shared anchors
    val LightBackground = Color(0xFFC8E3CE)
    val Mint = Color(0xFFC8E3CE)

    // Light scheme
    val LightSurface = Color(0xFFF2F9F3)
    val LightSurfaceVariant = Color(0xFFDCEDE0)
    val LightOnBackground = Color(0xFF0E1F14)
    val LightOnSurfaceVariant = Color(0xFF3F5246)
    val LightOutline = Color(0xFF54705C)
    val DeepGreen = Color(0xFF0B5D3B)
    val DeepGreenContainer = Color(0xFFB7E4C7)
    val LightSecondary = Color(0xFF41614C)
    val LightError = Color(0xFFB3261E)

    // Light extras
    val LightDisabledContainer = Color(0xFFD6E5DA)
    val LightDisabledText = Color(0xFF4F6356)
    val LightDisabledOutline = Color(0xFF93AB9B)
    val LightSuccess = Color(0xFF176B3F)
    val LightSuccessContainer = Color(0xFFC7F0D2)
    val LightOnSuccessContainer = Color(0xFF00250F)
    val LightWarning = Color(0xFF7A4A00)
    val LightWarningContainer = Color(0xFFFFE2B0)
    val LightOnWarningContainer = Color(0xFF3B2600)

    // Dark scheme
    val DarkBackground = Color(0xFF000000)
    val DarkSurface = Color(0xFF0B100D)
    val DarkSurfaceVariant = Color(0xFF141C17)
    val DarkOnBackground = Color(0xFFC8E3CE)
    val DarkOnSurfaceVariant = Color(0xFFB7D4C1)
    val DarkOutline = Color(0xFF638574)
    val DarkAccent = Color(0xFFC8E3CE)
    val DarkAccentContainer = Color(0xFF234F3B)
    val DarkSecondary = Color(0xFF9AD6B3)
    val DarkError = Color(0xFFFFB4AB)

    // Dark extras
    val DarkDisabledContainer = Color(0xFF1B241E)
    val DarkDisabledText = Color(0xFF90AE9A)
    val DarkDisabledOutline = Color(0xFF3A473F)
    val DarkSuccess = Color(0xFF86E3AC)
    val DarkSuccessContainer = Color(0xFF0E3D24)
    val DarkOnSuccessContainer = Color(0xFFC4F5D4)
    val DarkWarning = Color(0xFFFFD08A)
    val DarkWarningContainer = Color(0xFF4A3000)
    val DarkOnWarningContainer = Color(0xFFFFE2B0)
}

/** Resolves the theme override against the current system setting. */
fun isDarkTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

// Internal so ThemeTest can assert every role explicitly set in docs/theme.md.
internal val LightColors = lightColorScheme(
    primary = AgentLanPalette.DeepGreen,
    onPrimary = Color.White,
    primaryContainer = AgentLanPalette.DeepGreenContainer,
    onPrimaryContainer = Color(0xFF00210F),
    inversePrimary = Color(0xFFB7E4C7),
    secondary = AgentLanPalette.LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCBEAD6),
    onSecondaryContainer = Color(0xFF062015),
    tertiary = AgentLanPalette.LightSecondary,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCBEAD6),
    onTertiaryContainer = Color(0xFF062015),
    background = AgentLanPalette.LightBackground,
    onBackground = AgentLanPalette.LightOnBackground,
    surface = AgentLanPalette.LightSurface,
    onSurface = AgentLanPalette.LightOnBackground,
    surfaceVariant = AgentLanPalette.LightSurfaceVariant,
    onSurfaceVariant = AgentLanPalette.LightOnSurfaceVariant,
    surfaceTint = AgentLanPalette.DeepGreen,
    inverseSurface = Color(0xFF0E1F14),
    inverseOnSurface = Color(0xFFC8E3CE),
    error = AgentLanPalette.LightError,
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = AgentLanPalette.LightOutline,
    outlineVariant = Color(0xFFB6CDBB),
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF2F9F3),
    surfaceContainerHigh = Color(0xFFE9F4EB),
    surfaceContainerHighest = Color(0xFFDCEDE0),
    surfaceContainerLow = Color(0xFFF8FCF9),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD4E8DA),
)

internal val DarkColors = darkColorScheme(
    primary = AgentLanPalette.DarkAccent,
    onPrimary = Color(0xFF00210F),
    primaryContainer = AgentLanPalette.DarkAccentContainer,
    onPrimaryContainer = Color(0xFFDCF2E2),
    inversePrimary = Color(0xFF0B5D3B),
    secondary = AgentLanPalette.DarkSecondary,
    onSecondary = Color(0xFF062015),
    secondaryContainer = Color(0xFF1F4D35),
    onSecondaryContainer = Color(0xFFCBEAD6),
    tertiary = AgentLanPalette.DarkSecondary,
    onTertiary = Color(0xFF062015),
    tertiaryContainer = Color(0xFF1F4D35),
    onTertiaryContainer = Color(0xFFCBEAD6),
    background = AgentLanPalette.DarkBackground,
    onBackground = AgentLanPalette.DarkOnBackground,
    surface = AgentLanPalette.DarkSurface,
    onSurface = AgentLanPalette.DarkOnBackground,
    surfaceVariant = AgentLanPalette.DarkSurfaceVariant,
    onSurfaceVariant = AgentLanPalette.DarkOnSurfaceVariant,
    surfaceTint = AgentLanPalette.DarkAccent,
    inverseSurface = Color(0xFFC8E3CE),
    inverseOnSurface = Color(0xFF07150E),
    error = AgentLanPalette.DarkError,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = AgentLanPalette.DarkOutline,
    outlineVariant = Color(0xFF2A382F),
    scrim = Color.Black,
    surfaceBright = Color(0xFF1C2A22),
    surfaceContainer = Color(0xFF0B100D),
    surfaceContainerHigh = Color(0xFF101813),
    surfaceContainerHighest = Color(0xFF141C17),
    surfaceContainerLow = Color(0xFF080D0A),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceDim = Color(0xFF000000),
)

/**
 * AgentLAN tokens that have no Material 3 ColorScheme slot: success, warning
 * and explicit disabled colours. Screens read these through
 * [LocalAgentLanExtraColors] instead of fading text with alpha.
 */
data class AgentLanExtraColors(
    val disabledText: Color,
    val disabledContainer: Color,
    val disabledOutline: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

internal val LightExtraColors = AgentLanExtraColors(
    disabledText = AgentLanPalette.LightDisabledText,
    disabledContainer = AgentLanPalette.LightDisabledContainer,
    disabledOutline = AgentLanPalette.LightDisabledOutline,
    success = AgentLanPalette.LightSuccess,
    onSuccess = Color.White,
    successContainer = AgentLanPalette.LightSuccessContainer,
    onSuccessContainer = AgentLanPalette.LightOnSuccessContainer,
    warning = AgentLanPalette.LightWarning,
    onWarning = Color.White,
    warningContainer = AgentLanPalette.LightWarningContainer,
    onWarningContainer = AgentLanPalette.LightOnWarningContainer,
)

internal val DarkExtraColors = AgentLanExtraColors(
    disabledText = AgentLanPalette.DarkDisabledText,
    disabledContainer = AgentLanPalette.DarkDisabledContainer,
    disabledOutline = AgentLanPalette.DarkDisabledOutline,
    success = AgentLanPalette.DarkSuccess,
    onSuccess = Color(0xFF00250F),
    successContainer = AgentLanPalette.DarkSuccessContainer,
    onSuccessContainer = AgentLanPalette.DarkOnSuccessContainer,
    warning = AgentLanPalette.DarkWarning,
    onWarning = Color(0xFF3D2700),
    warningContainer = AgentLanPalette.DarkWarningContainer,
    onWarningContainer = AgentLanPalette.DarkOnWarningContainer,
)

val LocalAgentLanExtraColors = staticCompositionLocalOf { LightExtraColors }

@Composable
fun AgentLanTheme(themeMode: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDarkTheme(themeMode, isSystemInDarkTheme())
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity() ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors) {
        CompositionLocalProvider(
            // Text and Icon without an explicit colour inherit LocalContentColor.
            // It must be the mode's onBackground: anything composed outside this
            // theme (or under an ancestor Surface composed before the theme)
            // falls back to Material's baseline light scheme and would leak
            // #1D1B20 into the dark UI. Provided inside MaterialTheme so it
            // wins even if a future Material 3 version provides its own.
            LocalContentColor provides if (dark) DarkColors.onBackground else LightColors.onBackground,
            LocalAgentLanExtraColors provides if (dark) DarkExtraColors else LightExtraColors,
        ) {
            content()
        }
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
