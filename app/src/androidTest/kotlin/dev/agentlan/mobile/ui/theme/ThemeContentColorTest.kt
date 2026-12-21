package dev.agentlan.mobile.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression tests for the theme values that production chat code reads from
 * the active theme: inherited text/icons (LocalContentColor), the white light
 * page and pure black dark page, the green user bubble with Body text,
 * Body-coloured assistant Markdown prose (v1.2) while Success stays reserved
 * for success markers, Accent/Error, the always-visible delivery tick roles
 * (Accent blue on, Subtle gray off, Error failed), the background-less
 * user-message navigation glyph roles (black light / white dark, dimmed
 * disabledText when off) and the fenced-code background and punctuation roles.
 */
@RunWith(AndroidJUnit4::class)
class ThemeContentColorTest {

    @get:Rule
    val rule = createComposeRule()

    private var inheritedContentColor: Color? = null
    private var pageBackground: Color? = null
    private var userBubble: Color? = null
    private var userBubbleText: Color? = null
    private var assistantProse: Color? = null
    private var success: Color? = null
    private var accent: Color? = null
    private var error: Color? = null
    private var codeBackground: Color? = null
    private var codePunctuation: Color? = null
    private var tickOn: Color? = null
    private var tickOff: Color? = null
    private var tickFailed: Color? = null
    private var navEnabled: Color? = null
    private var navDisabled: Color? = null

    private fun composeInTheme(mode: ThemeMode) {
        rule.setContent {
            AgentLanTheme(themeMode = mode) {
                inheritedContentColor = LocalContentColor.current
                pageBackground = MaterialTheme.colorScheme.background
                val roles = agentLanChatTextRoles()
                userBubble = roles.userBubble
                userBubbleText = roles.userBubbleText
                assistantProse = roles.assistantProse
                accent = MaterialTheme.colorScheme.primary
                error = MaterialTheme.colorScheme.error
                val extra = LocalAgentLanExtraColors.current
                success = extra.success
                codeBackground = extra.codeBackground
                codePunctuation = extra.codePunctuation
                val tickColors = agentLanDeliveryTickColors()
                tickOn = tickColors.on
                tickOff = tickColors.off
                tickFailed = tickColors.failed
                val navColors = agentLanUserNavColors()
                navEnabled = navColors.enabled
                navDisabled = navColors.disabled
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun darkThemeUsesBodyOnBlackNeutralBubbleAndBodyAssistant() {
        composeInTheme(ThemeMode.DARK)
        rule.runOnIdle {
            assertEquals(Color(0xFF000000), pageBackground)
            assertEquals(Color(0xFFE8EAED), inheritedContentColor)
            // User bubble: restful deep green with the existing Body text.
            assertEquals(Color(0xFF1E3A2B), userBubble)
            assertEquals(Color(0xFFE8EAED), userBubbleText)
            assertEquals(inheritedContentColor, userBubbleText)
            // v1.2 assistant Markdown prose is Body (#E8EAED), not Success.
            assertEquals(Color(0xFFE8EAED), assistantProse)
            assertEquals(inheritedContentColor, assistantProse)
            // Success stays green for actual success markers.
            assertEquals(Color(0xFF81C995), success)
            assertEquals(Color(0xFF8AB4F8), accent)
            assertEquals(Color(0xFFF28B82), error)
            assertEquals(Color(0xFF1A1A1D), codeBackground)
            assertEquals(Color(0xFFE8EAED), codePunctuation)
            // Delivery indicators: brighter accent blue on, Subtle gray off, Error failed.
            assertEquals(Color(0xFF8AB4F8), tickOn)
            assertEquals(accent, tickOn)
            assertEquals(Color(0xFFBDC1C6), tickOff)
            assertEquals(Color(0xFFF28B82), tickFailed)
            assertEquals(error, tickFailed)
            // Nav arrows: pure white glyph when enabled, dimmed disabledText when off.
            assertEquals(Color(0xFFFFFFFF), navEnabled)
            assertEquals(Color(0xFF9AA0A6), navDisabled)
        }
    }

    @Test
    fun lightThemeUsesBodyOnWhiteNeutralBubbleAndBodyAssistant() {
        composeInTheme(ThemeMode.LIGHT)
        rule.runOnIdle {
            assertEquals(Color(0xFFFFFFFF), pageBackground)
            assertEquals(Color(0xFF202124), inheritedContentColor)
            // User bubble: restful pale green with the existing Body text.
            assertEquals(Color(0xFFDCF2E0), userBubble)
            assertEquals(Color(0xFF202124), userBubbleText)
            assertEquals(inheritedContentColor, userBubbleText)
            // v1.2 assistant Markdown prose is Body (#202124), not Success.
            assertEquals(Color(0xFF202124), assistantProse)
            assertEquals(inheritedContentColor, assistantProse)
            // Success stays green for actual success markers.
            assertEquals(Color(0xFF188038), success)
            assertEquals(Color(0xFF1967D2), accent)
            assertEquals(Color(0xFFC5221F), error)
            assertEquals(Color(0xFFFFFFFF), codeBackground)
            assertEquals(Color(0xFF202124), codePunctuation)
            // Delivery indicators: deeper accent blue on, Subtle gray off, Error failed.
            assertEquals(Color(0xFF1967D2), tickOn)
            assertEquals(accent, tickOn)
            assertEquals(Color(0xFF3C4043), tickOff)
            assertEquals(Color(0xFFC5221F), tickFailed)
            assertEquals(error, tickFailed)
            // Nav arrows: pure black glyph when enabled, dimmed disabledText when off.
            assertEquals(Color(0xFF000000), navEnabled)
            assertEquals(Color(0xFF5F6368), navDisabled)
        }
    }
}
