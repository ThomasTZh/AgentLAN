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
 * Regression tests for the v1.1 theme values that production chat code reads
 * from the active theme: inherited text/icons (LocalContentColor), the white
 * light page and pure black dark page, the neutral user bubble with Body text,
 * assistant Markdown prose in Success, Accent/Error and the fenced-code
 * background and punctuation roles.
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
    private var accent: Color? = null
    private var error: Color? = null
    private var codeBackground: Color? = null
    private var codePunctuation: Color? = null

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
                codeBackground = extra.codeBackground
                codePunctuation = extra.codePunctuation
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun darkThemeUsesBodyOnBlackNeutralBubbleAndSuccessAssistant() {
        composeInTheme(ThemeMode.DARK)
        rule.runOnIdle {
            assertEquals(Color(0xFF000000), pageBackground)
            assertEquals(Color(0xFFE8EAED), inheritedContentColor)
            // User bubble: neutral primaryContainer with Body text.
            assertEquals(Color(0xFF2A2B2E), userBubble)
            assertEquals(Color(0xFFE8EAED), userBubbleText)
            assertEquals(inheritedContentColor, userBubbleText)
            // Assistant Markdown prose is explicitly Success.
            assertEquals(Color(0xFF81C995), assistantProse)
            assertEquals(Color(0xFF8AB4F8), accent)
            assertEquals(Color(0xFFF28B82), error)
            assertEquals(Color(0xFF1A1A1D), codeBackground)
            assertEquals(Color(0xFFE8EAED), codePunctuation)
        }
    }

    @Test
    fun lightThemeUsesBodyOnWhiteNeutralBubbleAndSuccessAssistant() {
        composeInTheme(ThemeMode.LIGHT)
        rule.runOnIdle {
            assertEquals(Color(0xFFFFFFFF), pageBackground)
            assertEquals(Color(0xFF202124), inheritedContentColor)
            // User bubble: neutral primaryContainer with Body text.
            assertEquals(Color(0xFFE8EAED), userBubble)
            assertEquals(Color(0xFF202124), userBubbleText)
            assertEquals(inheritedContentColor, userBubbleText)
            // Assistant Markdown prose is explicitly Success.
            assertEquals(Color(0xFF188038), assistantProse)
            assertEquals(Color(0xFF1967D2), accent)
            assertEquals(Color(0xFFC5221F), error)
            assertEquals(Color(0xFFFFFFFF), codeBackground)
            assertEquals(Color(0xFF202124), codePunctuation)
        }
    }
}
