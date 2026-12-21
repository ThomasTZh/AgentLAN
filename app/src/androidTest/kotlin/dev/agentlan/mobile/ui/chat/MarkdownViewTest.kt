package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose rendering checks for the Markdown surface: the v1.1 fenced-code
 * presentation (Muted line-number gutter only for two or more lines, one row
 * per logical source line so wrapped continuation rows never consume or shift
 * a number, raw code text, `Code` language fallback, Copy of the plain code
 * excluding the gutter and diff fences) plus the v1.2 blocks: GFM tables with
 * horizontal overflow, nested lists, task checkboxes, strikethrough and
 * horizontal rules.
 */
@RunWith(AndroidJUnit4::class)
class MarkdownViewTest {

    @get:Rule
    val rule = createComposeRule()

    private fun nodeBounds(tag: String, index: Int): Rect =
        rule.onAllNodesWithTag(tag)[index].fetchSemanticsNode().boundsInRoot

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
        val gutter = rule.onAllNodesWithTag("code-gutter")
        gutter.assertCountEquals(2)
        gutter[0].assertTextEquals("1")
        gutter[1].assertTextEquals("2")
        val codeLines = rule.onAllNodesWithTag("code-text")
        codeLines.assertCountEquals(2)
        codeLines[0].assertTextEquals("val x = 1")
        codeLines[1].assertTextEquals("foo()")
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
        val gutter = rule.onAllNodesWithTag("code-gutter")
        gutter.assertCountEquals(3)
        gutter[0].assertTextEquals("1")
        gutter[1].assertTextEquals("2")
        gutter[2].assertTextEquals("3")
        val codeLines = rule.onAllNodesWithTag("code-text")
        codeLines.assertCountEquals(3)
        diff.split('\n').forEachIndexed { index, line ->
            codeLines[index].assertTextEquals(line)
        }
        rule.onNodeWithText("diff").assertExists()
    }

    @Test
    fun wrappedShellLinesKeepOneAlignedNumberPerLogicalLineAndCopyRawCode() {
        val code = listOf(
            "cd /home/user/Documents/recorder/songsterr-extract",
            "python3 songsterr_extractor.py extract saved-page.html \\",
            "    --tracks-dir tracks --video-json video-points.json -o song.json",
            "python3 songsterr_extractor.py search saved-search.json -o results.json",
        ).joinToString("\n")
        var copied: String? = null
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                MarkdownView(
                    text = "```sh\n$code\n```",
                    onCopyCode = { copied = it },
                    modifier = Modifier.width(200.dp),
                )
            }
        }
        rule.waitForIdle()
        val lines = code.split('\n')
        val gutter = rule.onAllNodesWithTag("code-gutter")
        val codeNodes = rule.onAllNodesWithTag("code-text")
        gutter.assertCountEquals(lines.size)
        codeNodes.assertCountEquals(lines.size)
        for (index in lines.indices) {
            gutter[index].assertTextEquals((index + 1).toString())
            codeNodes[index].assertTextEquals(lines[index])
        }

        val singleRowHeight = nodeBounds("code-gutter", 0).height
        assertTrue(
            "the 200dp test width must wrap the long shell lines",
            nodeBounds("code-text", 1).height > singleRowHeight * 1.5f &&
                nodeBounds("code-text", 2).height > singleRowHeight * 1.5f,
        )
        // Every number sits on the first visual row of its own logical line.
        for (index in lines.indices) {
            val gutterTop = nodeBounds("code-gutter", index).top
            val lineTop = nodeBounds("code-text", index).top
            assertTrue(
                "number ${index + 1} at $gutterTop must align with line ${index + 1} at $lineTop",
                abs(gutterTop - lineTop) <= 1f,
            )
        }
        // The next number only starts after the previous logical line,
        // including every soft-wrapped continuation row, has finished.
        for (index in 1 until lines.size) {
            val previousBottom = nodeBounds("code-text", index - 1).bottom
            val gutterTop = nodeBounds("code-gutter", index).top
            assertTrue(
                "number ${index + 1} at $gutterTop must follow line $index ending at $previousBottom",
                gutterTop >= previousBottom - 1f,
            )
        }
        rule.onNodeWithTag("code-copy").performClick()
        assertEquals(code, copied)
    }

    @Test
    fun blankLogicalLineKeepsItsNumberAndFullLineHeight() {
        val code = "echo one\n\necho three"
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                MarkdownView(text = "```sh\n$code\n```", onCopyCode = {})
            }
        }
        rule.waitForIdle()
        val gutter = rule.onAllNodesWithTag("code-gutter")
        gutter.assertCountEquals(3)
        for (index in 0 until 3) gutter[index].assertTextEquals((index + 1).toString())
        val rowHeight = nodeBounds("code-gutter", 0).height
        val blankRowTop = nodeBounds("code-gutter", 1).top
        assertTrue(
            "the blank logical line must still occupy a full row",
            blankRowTop - nodeBounds("code-gutter", 0).top >= rowHeight - 1f,
        )
        val thirdRowTop = nodeBounds("code-gutter", 2).top
        assertTrue(
            "numbers after a blank line must stay on sequential full-height rows",
            thirdRowTop - blankRowTop >= rowHeight - 1f,
        )
    }

    @Test
    fun doubleDigitLineCountsStaySequentialForEveryLogicalLine() {
        val code = (1..12).joinToString("\n") { "echo line $it" }
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.DARK) {
                MarkdownView(text = "```bash\n$code\n```", onCopyCode = {})
            }
        }
        rule.waitForIdle()
        val gutter = rule.onAllNodesWithTag("code-gutter")
        gutter.assertCountEquals(12)
        for (index in 0 until 12) gutter[index].assertTextEquals((index + 1).toString())
        val codeLines = rule.onAllNodesWithTag("code-text")
        codeLines.assertCountEquals(12)
        for (index in 0 until 12) codeLines[index].assertTextEquals("echo line ${index + 1}")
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
