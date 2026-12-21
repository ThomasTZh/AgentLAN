package dev.agentlan.mobile.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.core.view.WindowCompat
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode

/**
 * AgentLAN v1.1 palette from docs/v1.1-interaction-spec.md section 2, with the
 * v1.2 assistant-prose role: a
 * neutral dual-mode palette on a white light page (`#FFFFFF`) and a pure black
 * dark page (`#000000`). Body text is `onBackground`/`onSurface`; Accent is
 * `primary`; Success (completed/connected states and diff additions, no
 * longer assistant prose) is
 * [AgentLanExtraColors.success]; Error is the Material `error` role; Subtle is
 * `onSurfaceVariant`; Muted (`#80868B` in both modes) is metadata-only for code
 * line numbers and code comments; code keyword/string/function/variable/
 * punctuation roles live in [AgentLanExtraColors]. The user message bubble uses
 * a distinct eye-friendly green background ([AgentLanExtraColors.userBubble],
 * light `#DCF2E0` / dark `#1E3A2B`) with the existing Body `onPrimaryContainer`
 * text; assistant messages and all other primaryContainer surfaces keep the
 * neutral palette.
 *
 * Every Material 3 ColorScheme role is set explicitly in both modes so no
 * Material baseline colour leaks through cards, sheets, dialogs, menus, fields,
 * inverse surfaces or scrim. Disabled labels use the explicit
 * [AgentLanExtraColors] tokens instead of alpha-faded text. [AgentLanTheme]
 * also provides [LocalContentColor] from the mode's onBackground, so text and
 * icons that inherit their colour never fall back to Material's baseline light
 * content colour.
 */
object AgentLanPalette {
    // Light scheme
    val LightBackground = Color(0xFFFFFFFF)
    val LightSurface = Color(0xFFF8F9FA)
    val LightSurfaceVariant = Color(0xFFF1F3F4)
    val LightOnBackground = Color(0xFF202124)
    val LightOnSurfaceVariant = Color(0xFF3C4043)
    val LightOutline = Color(0xFF80868B)
    val LightAccent = Color(0xFF1967D2)
    val LightError = Color(0xFFC5221F)
    /** Restful pale green for the user message bubble; Body #202124 and ticks stay strongly legible. */
    val LightUserBubble = Color(0xFFDCF2E0)
    /** Enabled glyph for the background-less floating user-message navigation arrows in light mode. */
    val LightUserNavGlyph = Color(0xFF000000)

    // Light extras
    val LightDisabledText = Color(0xFF5F6368)
    val LightDisabledContainer = Color(0xFFF1F3F4)
    val LightDisabledOutline = Color(0xFFDADCE0)
    val LightMuted = Color(0xFF80868B)
    val LightSuccess = Color(0xFF188038)
    val LightSuccessContainer = Color(0xFFE6F4EA)
    val LightOnSuccessContainer = Color(0xFF0D652D)
    val LightWarning = Color(0xFF8F4E00)
    val LightWarningContainer = Color(0xFFFEF7E0)
    val LightOnWarningContainer = Color(0xFF5C3A00)
    val LightCodeBackground = Color(0xFFFFFFFF)
    val LightCodeKeyword = Color(0xFF770088)
    val LightCodeString = Color(0xFF008800)
    val LightCodeFunction = Color(0xFF0000FF)
    val LightCodeVariable = Color(0xFF0055AA)
    val LightCodePunctuation = Color(0xFF202124)

    // Dark scheme
    val DarkBackground = Color(0xFF000000)
    val DarkSurface = Color(0xFF121214)
    val DarkSurfaceVariant = Color(0xFF1E1F22)
    val DarkOnBackground = Color(0xFFE8EAED)
    val DarkOnSurfaceVariant = Color(0xFFBDC1C6)
    val DarkOutline = Color(0xFF80868B)
    val DarkAccent = Color(0xFF8AB4F8)
    val DarkError = Color(0xFFF28B82)
    /** Restful deep green for the user message bubble; Body #E8EAED and ticks stay strongly legible. */
    val DarkUserBubble = Color(0xFF1E3A2B)
    /** Enabled glyph for the background-less floating user-message navigation arrows in dark mode. */
    val DarkUserNavGlyph = Color(0xFFFFFFFF)

    // Dark extras
    val DarkDisabledText = Color(0xFF9AA0A6)
    val DarkDisabledContainer = Color(0xFF1E1F22)
    val DarkDisabledOutline = Color(0xFF3C4043)
    val DarkMuted = Color(0xFF80868B)
    val DarkSuccess = Color(0xFF81C995)
    val DarkSuccessContainer = Color(0xFF1E4D2B)
    val DarkOnSuccessContainer = Color(0xFFC4F5D4)
    val DarkWarning = Color(0xFFFDD663)
    val DarkWarningContainer = Color(0xFF3F2E00)
    val DarkOnWarningContainer = Color(0xFFFDE293)
    val DarkCodeBackground = Color(0xFF1A1A1D)
    val DarkCodeKeyword = Color(0xFFD8884B)
    val DarkCodeString = Color(0xFF97C67B)
    val DarkCodeFunction = Color(0xFF75B3DB)
    val DarkCodeVariable = Color(0xFFB5BCC5)
    val DarkCodePunctuation = Color(0xFFE8EAED)
}

/** Resolves the theme override against the current system setting. */
fun isDarkTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

// Internal so ThemeTest can assert every role explicitly set in docs/theme.
internal val LightColors = lightColorScheme(
    primary = AgentLanPalette.LightAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8EAED),
    onPrimaryContainer = AgentLanPalette.LightOnBackground,
    inversePrimary = Color(0xFF8AB4F8),
    secondary = AgentLanPalette.LightOnSurfaceVariant,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EAED),
    onSecondaryContainer = AgentLanPalette.LightOnBackground,
    tertiary = AgentLanPalette.LightAccent,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE8EAED),
    onTertiaryContainer = AgentLanPalette.LightOnBackground,
    background = AgentLanPalette.LightBackground,
    onBackground = AgentLanPalette.LightOnBackground,
    surface = AgentLanPalette.LightSurface,
    onSurface = AgentLanPalette.LightOnBackground,
    surfaceVariant = AgentLanPalette.LightSurfaceVariant,
    onSurfaceVariant = AgentLanPalette.LightOnSurfaceVariant,
    surfaceTint = AgentLanPalette.LightAccent,
    inverseSurface = AgentLanPalette.LightOnBackground,
    inverseOnSurface = Color(0xFFE8EAED),
    error = AgentLanPalette.LightError,
    onError = Color.White,
    errorContainer = Color(0xFFFCE8E6),
    onErrorContainer = Color(0xFF5C1A17),
    outline = AgentLanPalette.LightOutline,
    outlineVariant = Color(0xFFDADCE0),
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF1F3F4),
    surfaceContainerHigh = Color(0xFFF1F3F4),
    surfaceContainerHighest = Color(0xFFF1F3F4),
    surfaceContainerLow = Color(0xFFF8F9FA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE8EAED),
)

internal val DarkColors = darkColorScheme(
    primary = AgentLanPalette.DarkAccent,
    onPrimary = Color(0xFF202124),
    primaryContainer = Color(0xFF2A2B2E),
    onPrimaryContainer = AgentLanPalette.DarkOnBackground,
    inversePrimary = Color(0xFF174EA6),
    secondary = AgentLanPalette.DarkOnSurfaceVariant,
    onSecondary = Color(0xFF202124),
    secondaryContainer = Color(0xFF2A2B2E),
    onSecondaryContainer = AgentLanPalette.DarkOnBackground,
    tertiary = AgentLanPalette.DarkAccent,
    onTertiary = Color(0xFF202124),
    tertiaryContainer = Color(0xFF2A2B2E),
    onTertiaryContainer = AgentLanPalette.DarkOnBackground,
    background = AgentLanPalette.DarkBackground,
    onBackground = AgentLanPalette.DarkOnBackground,
    surface = AgentLanPalette.DarkSurface,
    onSurface = AgentLanPalette.DarkOnBackground,
    surfaceVariant = AgentLanPalette.DarkSurfaceVariant,
    onSurfaceVariant = AgentLanPalette.DarkOnSurfaceVariant,
    surfaceTint = AgentLanPalette.DarkAccent,
    inverseSurface = AgentLanPalette.DarkOnBackground,
    inverseOnSurface = Color(0xFF202124),
    error = AgentLanPalette.DarkError,
    onError = Color(0xFF202124),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = AgentLanPalette.DarkOutline,
    outlineVariant = Color(0xFF3C4043),
    scrim = Color.Black,
    surfaceBright = Color(0xFF2A2B2E),
    surfaceContainer = Color(0xFF121214),
    surfaceContainerHigh = Color(0xFF1A1A1D),
    surfaceContainerHighest = Color(0xFF1E1F22),
    surfaceContainerLow = Color(0xFF0E0E10),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceDim = Color(0xFF000000),
)

/**
 * AgentLAN tokens that have no Material 3 ColorScheme slot: success, warning,
 * explicit disabled colours, Muted metadata, the green user message bubble,
 * the background-less black/white user-navigation glyphs and the code-block
 * colours. Screens read these through [LocalAgentLanExtraColors] instead of
 * fading text with alpha or hardcoding hex values.
 */
data class AgentLanExtraColors(
    /**
     * Eye-friendly green user message bubble background (restful pale green
     * #DCF2E0 in light mode, restful deep green #1E3A2B in dark mode). Other
     * primaryContainer surfaces stay neutral.
     */
    val userBubble: Color,
    /**
     * Enabled glyph colour for the floating previous/next user-message arrows:
     * pure black in light mode and pure white in dark mode. The arrows have no
     * surface/background; the disabled state dims to [disabledText].
     */
    val userNavGlyph: Color,
    val disabledText: Color,
    val disabledContainer: Color,
    val disabledOutline: Color,
    /** Metadata-only: code line numbers and code comments; 3.68:1 on white, so never general text. */
    val muted: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val codeBackground: Color,
    val codeKeyword: Color,
    val codeString: Color,
    val codeFunction: Color,
    val codeVariable: Color,
    val codePunctuation: Color,
)

internal val LightExtraColors = AgentLanExtraColors(
    userBubble = AgentLanPalette.LightUserBubble,
    userNavGlyph = AgentLanPalette.LightUserNavGlyph,
    disabledText = AgentLanPalette.LightDisabledText,
    disabledContainer = AgentLanPalette.LightDisabledContainer,
    disabledOutline = AgentLanPalette.LightDisabledOutline,
    muted = AgentLanPalette.LightMuted,
    success = AgentLanPalette.LightSuccess,
    onSuccess = Color.White,
    successContainer = AgentLanPalette.LightSuccessContainer,
    onSuccessContainer = AgentLanPalette.LightOnSuccessContainer,
    warning = AgentLanPalette.LightWarning,
    onWarning = Color.White,
    warningContainer = AgentLanPalette.LightWarningContainer,
    onWarningContainer = AgentLanPalette.LightOnWarningContainer,
    codeBackground = AgentLanPalette.LightCodeBackground,
    codeKeyword = AgentLanPalette.LightCodeKeyword,
    codeString = AgentLanPalette.LightCodeString,
    codeFunction = AgentLanPalette.LightCodeFunction,
    codeVariable = AgentLanPalette.LightCodeVariable,
    codePunctuation = AgentLanPalette.LightCodePunctuation,
)

internal val DarkExtraColors = AgentLanExtraColors(
    userBubble = AgentLanPalette.DarkUserBubble,
    userNavGlyph = AgentLanPalette.DarkUserNavGlyph,
    disabledText = AgentLanPalette.DarkDisabledText,
    disabledContainer = AgentLanPalette.DarkDisabledContainer,
    disabledOutline = AgentLanPalette.DarkDisabledOutline,
    muted = AgentLanPalette.DarkMuted,
    success = AgentLanPalette.DarkSuccess,
    onSuccess = Color(0xFF202124),
    successContainer = AgentLanPalette.DarkSuccessContainer,
    onSuccessContainer = AgentLanPalette.DarkOnSuccessContainer,
    warning = AgentLanPalette.DarkWarning,
    onWarning = Color(0xFF3D2700),
    warningContainer = AgentLanPalette.DarkWarningContainer,
    onWarningContainer = AgentLanPalette.DarkOnWarningContainer,
    codeBackground = AgentLanPalette.DarkCodeBackground,
    codeKeyword = AgentLanPalette.DarkCodeKeyword,
    codeString = AgentLanPalette.DarkCodeString,
    codeFunction = AgentLanPalette.DarkCodeFunction,
    codeVariable = AgentLanPalette.DarkCodeVariable,
    codePunctuation = AgentLanPalette.DarkCodePunctuation,
)

val LocalAgentLanExtraColors = staticCompositionLocalOf { LightExtraColors }

/**
 * Active whole-app text-size multiplier (Small = 1.0). Material text scales
 * through the [Typography] provided by [AgentLanTheme]; text-adjacent symbols
 * (chat action glyphs) and Markdown layout widths read this value through
 * [LocalAgentLanTextScale] so they stay matched to the scaled text.
 */
val LocalAgentLanTextScale = staticCompositionLocalOf { TextSizePreset.SMALL.scale }

/**
 * Typography applied by [AgentLanTheme] for the selected whole-app text-size
 * preset: every Material text style's font size, line height and letter
 * spacing are multiplied by [TextSizePreset.scale]; Small returns [base]
 * unchanged. Using MaterialTheme typography rather than only a scaled
 * LocalDensity makes separate dialog and popup windows inherit the preset too:
 * those windows use their own view density, but they share the parent
 * MaterialTheme. The platform font scale still applies on top when sp sizes
 * convert to pixels, so OS accessibility text scaling is preserved.
 */
fun agentLanTypography(base: Typography, textSize: TextSizePreset): Typography {
    if (textSize == TextSizePreset.SMALL) return base
    val scale = textSize.scale
    return base.copy(
        displayLarge = base.displayLarge.scaledText(scale),
        displayMedium = base.displayMedium.scaledText(scale),
        displaySmall = base.displaySmall.scaledText(scale),
        headlineLarge = base.headlineLarge.scaledText(scale),
        headlineMedium = base.headlineMedium.scaledText(scale),
        headlineSmall = base.headlineSmall.scaledText(scale),
        titleLarge = base.titleLarge.scaledText(scale),
        titleMedium = base.titleMedium.scaledText(scale),
        titleSmall = base.titleSmall.scaledText(scale),
        bodyLarge = base.bodyLarge.scaledText(scale),
        bodyMedium = base.bodyMedium.scaledText(scale),
        bodySmall = base.bodySmall.scaledText(scale),
        labelLarge = base.labelLarge.scaledText(scale),
        labelMedium = base.labelMedium.scaledText(scale),
        labelSmall = base.labelSmall.scaledText(scale),
    )
}

private fun TextStyle.scaledText(scale: Float): TextStyle = copy(
    fontSize = fontSize.scaled(scale),
    lineHeight = lineHeight.scaled(scale),
    letterSpacing = letterSpacing.scaled(scale),
)

/** Scales a specified sp/em TextUnit; an unspecified (NaN) unit stays unspecified. */
private fun TextUnit.scaled(scale: Float): TextUnit =
    if (value.isNaN()) this else this * scale

/**
 * Chat text roles resolved from the active theme: the green user bubble
 * ([LocalAgentLanExtraColors.userBubble]) with the existing Body text
 * (`onPrimaryContainer`) and Body-coloured assistant Markdown prose (v1.2).
 * Success stays reserved for actual success markers (Completed, Connected, diff
 * additions) and is never used for assistant prose. Both
 * [dev.agentlan.mobile.ui.chat.ChatContent] and the theme regression tests use
 * this single resolution point.
 */
data class AgentLanChatTextRoles(
    val userBubble: Color,
    val userBubbleText: Color,
    val assistantProse: Color,
)

@Composable
fun agentLanChatTextRoles(): AgentLanChatTextRoles = AgentLanChatTextRoles(
    userBubble = LocalAgentLanExtraColors.current.userBubble,
    userBubbleText = MaterialTheme.colorScheme.onPrimaryContainer,
    assistantProse = MaterialTheme.colorScheme.onBackground,
)

/**
 * Always-visible delivery indicator colours inside the user bubble. Both the
 * Sent and Read check marks are Subtle gray while off and Accent blue while on
 * (primary: deeper #1967D2 in light mode, brighter #8AB4F8 in dark mode); a
 * failed send uses the red Error role for its exclamation.
 */
data class AgentLanDeliveryTickColors(
    val on: Color,
    val off: Color,
    val failed: Color,
)

@Composable
fun agentLanDeliveryTickColors(): AgentLanDeliveryTickColors = AgentLanDeliveryTickColors(
    on = MaterialTheme.colorScheme.primary,
    off = MaterialTheme.colorScheme.onSurfaceVariant,
    failed = MaterialTheme.colorScheme.error,
)

/**
 * Glyph colours for the background-less floating previous/next user-message
 * arrows overlaid on the chat: pure black in light mode and pure white in dark
 * mode while enabled, dimmed to the explicit disabledText token when there is
 * no target. There is no surface/background role because only the glyph is
 * visible over the message, answer or work-details content.
 */
data class AgentLanUserNavColors(
    val enabled: Color,
    val disabled: Color,
)

@Composable
fun agentLanUserNavColors(): AgentLanUserNavColors {
    val extra = LocalAgentLanExtraColors.current
    return AgentLanUserNavColors(
        enabled = extra.userNavGlyph,
        disabled = extra.disabledText,
    )
}

/**
 * Applies AgentLAN's light/dark palette, inherited content colour and
 * whole-app text-size preset. The scaled [Typography] is passed to
 * MaterialTheme so every text style (chat, Markdown and code, lists, settings
 * labels, dialogs and controls) and the text inside dialog/popup windows
 * inherits the selected preset; device density and dp geometry are unchanged.
 */
@Composable
fun AgentLanTheme(
    themeMode: ThemeMode,
    textSize: TextSizePreset = TextSizePreset.SMALL,
    content: @Composable () -> Unit,
) {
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
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = agentLanTypography(Typography(), textSize),
    ) {
        CompositionLocalProvider(
            // Text-adjacent symbols and Markdown layout widths follow the same
            // preset as the Material typography; dp layout and touch targets
            // stay at the device density.
            LocalAgentLanTextScale provides textSize.scale,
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
