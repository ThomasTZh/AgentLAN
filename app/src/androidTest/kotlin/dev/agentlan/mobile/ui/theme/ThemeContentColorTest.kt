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
 * Regression tests for inherited text and icon colour. Text and Icon that do
 * not pass an explicit colour inherit LocalContentColor; AgentLanTheme must
 * provide the mode's onBackground, otherwise the nearest Surface composed
 * before the theme supplies Material's baseline #1D1B20 (unreadable on the
 * dark #000000 page and wrong in light mode too).
 */
@RunWith(AndroidJUnit4::class)
class ThemeContentColorTest {

    @get:Rule
    val rule = createComposeRule()

    private var inheritedContentColor: Color? = null
    private var pageBackground: Color? = null

    private fun composeInTheme(mode: ThemeMode) {
        rule.setContent {
            AgentLanTheme(themeMode = mode) {
                inheritedContentColor = LocalContentColor.current
                pageBackground = MaterialTheme.colorScheme.background
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun darkThemeInheritedTextIsMintOnBlack() {
        composeInTheme(ThemeMode.DARK)
        rule.runOnIdle {
            assertEquals(Color(0xFF000000), pageBackground)
            assertEquals(Color(0xFFC8E3CE), inheritedContentColor)
        }
    }

    @Test
    fun lightThemeInheritedTextIsTheSpecOnBackground() {
        composeInTheme(ThemeMode.LIGHT)
        rule.runOnIdle {
            assertEquals(Color(0xFFC8E3CE), pageBackground)
            assertEquals(Color(0xFF0E1F14), inheritedContentColor)
        }
    }
}
