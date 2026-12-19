package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose rendering checks for the Markdown surface: the v1.1 fenced-code
 * presentation (Muted line-number gutter only for two or more lines, raw code
 * text, `Code` language fallback, Copy of the plain code excluding the gutter
 * and diff fences) plus the v1.2 blocks: GFM tables with horizontal overflow,
 * nested lists, task checkboxes, strikethrough and horizontal rules.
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

    @Test
    fun rendersTablesNestedListsTaskItemsStrikethroughAndRules() {
        val markdown = """
            | Name | Status |
            | --- | :---: |
            | **Build** | ~~old~~ new |

            - parent
              - child
            - [ ] todo
            - [x] done

            ---
        """.trimIndent()
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                MarkdownView(text = markdown, onCopyCode = {})
            }
        }
        rule.onNodeWithTag("markdown-table").assertExists()
        rule.onNodeWithText("Name").assertExists()
        rule.onNodeWithText("Status").assertExists()
        rule.onNodeWithText("Build").assertExists()
        rule.onNodeWithText("old new").assertExists()
        rule.onNodeWithText("parent").assertExists()
        rule.onNodeWithText("child").assertExists()
        rule.onNodeWithText("todo").assertExists()
        rule.onNodeWithText("done").assertExists()
        rule.onNodeWithContentDescription("Not completed task").assertExists()
        rule.onNodeWithContentDescription("Completed task").assertExists()
    }

    @Test
    fun wideTableKeepsEveryColumnInTheScrollableTable() {
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.DARK) {
                MarkdownView(
                    text = "| First | Second | Third | Fourth |\n| --- | --- | --- | --- |\n| 1 | 2 | 3 | 4 |",
                    onCopyCode = {},
                    modifier = Modifier.width(240.dp),
                )
            }
        }
        rule.onNodeWithTag("markdown-table").assertExists()
        rule.onNodeWithText("First").assertExists()
        rule.onNodeWithText("Second").assertExists()
        rule.onNodeWithText("Third").assertExists()
        rule.onNodeWithText("Fourth").assertExists()
        rule.onNodeWithText("4").assertExists()
    }
}
