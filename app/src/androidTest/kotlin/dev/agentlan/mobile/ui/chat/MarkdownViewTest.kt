package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose rendering checks for the v1.1 fenced-code presentation: the Muted
 * line-number gutter appears only for blocks with two or more lines, the code
 * text stays raw, the language label falls back to `Code`, the Copy action
 * copies the plain code (excluding the gutter) and diff fences render.
 */
@RunWith(AndroidJUnit4::class)
class MarkdownViewTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun multiLineCodeBlockShowsLineNumbersAndCopiesPlainCode() {
        var copied: String? = null
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                MarkdownView(
                    text = "Intro\n\n```kotlin\nval x = 1\nfoo()\n```",
                    onCopyCode = { copied = it },
                )
            }
        }
        rule.onNodeWithText("Intro").assertExists()
        rule.onNodeWithTag("code-gutter").assertExists().assertTextEquals("1\n2")
        rule.onNodeWithTag("code-text").assertTextEquals("val x = 1\nfoo()")
        rule.onNodeWithText("kotlin").assertExists()
        rule.onNodeWithText("Copy code").assertDoesNotExist()
        rule.onNodeWithTag("code-copy").assertContentDescriptionEquals("Copy code")
        rule.onNodeWithTag("code-copy").performClick()
        assertEquals("val x = 1\nfoo()", copied)
    }

    @Test
    fun singleLineCodeBlockHasNoLineNumberGutterAndUnknownLanguageIsLabelledCode() {
        var copied: String? = null
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.DARK) {
                MarkdownView(
                    text = "```\necho hello\n```",
                    onCopyCode = { copied = it },
                )
            }
        }
        rule.onNodeWithTag("code-gutter").assertDoesNotExist()
        rule.onNodeWithText("Code").assertExists()
        rule.onNodeWithTag("code-text").assertTextEquals("echo hello")
        rule.onNodeWithTag("code-copy").performClick()
        assertEquals("echo hello", copied)
    }

    @Test
    fun streamingMessageHidesCodeCopy() {
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                MarkdownView(
                    text = "```kotlin\nval x = 1\n```",
                    onCopyCode = {},
                    showCodeCopy = false,
                )
            }
        }
        rule.onNodeWithTag("code-text").assertTextEquals("val x = 1")
        rule.onNodeWithTag("code-copy").assertDoesNotExist()
        rule.onNodeWithText("kotlin").assertExists()
    }

    @Test
    fun diffFenceRendersWithLineNumbersAndRawText() {
        val diff = "@@ -1 +1 @@\n-old\n+new"
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                MarkdownView(
                    text = "```diff\n$diff\n```",
                    onCopyCode = {},
                )
            }
        }
        rule.onNodeWithTag("code-gutter").assertExists().assertTextEquals("1\n2\n3")
        rule.onNodeWithTag("code-text").assertTextEquals(diff)
        rule.onNodeWithText("diff").assertExists()
    }
}
