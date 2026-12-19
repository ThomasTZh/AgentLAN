package dev.agentlan.mobile.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun emptyInputHasNoBlocks() {
        assertTrue(MarkdownParser.parse("").isEmpty())
        assertTrue(MarkdownParser.parse("   \n\n  ").isEmpty())
    }

    @Test
    fun parsesPlainParagraphsSeparatedByBlankLines() {
        val blocks = MarkdownParser.parse("First line.\nStill first paragraph.\n\nSecond paragraph.")
        assertEquals(2, blocks.size)
        val first = blocks[0] as MarkdownBlock.Paragraph
        assertEquals(listOf(InlineSpan.Text("First line.\nStill first paragraph.")), first.spans)
        val second = blocks[1] as MarkdownBlock.Paragraph
        assertEquals(listOf(InlineSpan.Text("Second paragraph.")), second.spans)
    }

    @Test
    fun normalizesCrlfAndCrLineEndings() {
        val blocks = MarkdownParser.parse("one\r\ntwo\rthree")
        assertEquals(1, blocks.size)
        assertEquals(listOf(InlineSpan.Text("one\ntwo\nthree")), (blocks[0] as MarkdownBlock.Paragraph).spans)
    }

    @Test
    fun parsesHeadingsOfLevelsOneToSix() {
        val blocks = MarkdownParser.parse("# One\n## Two\n### Three\n#### Four\n##### Five\n###### Six")
        assertEquals(6, blocks.size)
        blocks.forEachIndexed { index, block ->
            val heading = block as MarkdownBlock.Heading
            assertEquals(index + 1, heading.level)
        }
        assertEquals(listOf(InlineSpan.Text("One")), (blocks[0] as MarkdownBlock.Heading).spans)
        assertEquals(listOf(InlineSpan.Text("Six")), (blocks[5] as MarkdownBlock.Heading).spans)
    }

    @Test
    fun hashWithoutSpaceIsAParagraph() {
        val blocks = MarkdownParser.parse("#not-a-heading")
        assertEquals(1, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
    }

    @Test
    fun parsesInlineCodeBoldItalicAndLinks() {
        val spans = MarkdownParser.parseInline(
            "Hello **bold** and *italic* and `code` and [link](https://example.com/a?b=1)",
        )
        assertEquals(
            listOf(
                InlineSpan.Text("Hello "),
                InlineSpan.Bold(listOf(InlineSpan.Text("bold"))),
                InlineSpan.Text(" and "),
                InlineSpan.Italic(listOf(InlineSpan.Text("italic"))),
                InlineSpan.Text(" and "),
                InlineSpan.Code("code"),
                InlineSpan.Text(" and "),
                InlineSpan.Link(listOf(InlineSpan.Text("link")), "https://example.com/a?b=1"),
            ),
            spans,
        )
    }

    @Test
    fun parsesUnderscoreEmphasisAndNestedFormatting() {
        assertEquals(
            listOf(InlineSpan.Bold(listOf(InlineSpan.Text("strong")))),
            MarkdownParser.parseInline("__strong__"),
        )
        assertEquals(
            listOf(InlineSpan.Italic(listOf(InlineSpan.Text("slanted")))),
            MarkdownParser.parseInline("_slanted_"),
        )
        assertEquals(
            listOf(
                InlineSpan.Link(
                    label = listOf(InlineSpan.Bold(listOf(InlineSpan.Text("bold"))), InlineSpan.Text(" link")),
                    url = "https://example.com",
                ),
            ),
            MarkdownParser.parseInline("[**bold** link](https://example.com)"),
        )
        assertEquals(
            listOf(InlineSpan.Bold(listOf(InlineSpan.Code("x")))),
            MarkdownParser.parseInline("**`x`**"),
        )
    }

    @Test
    fun snakeCaseWordsAreNotItalicized() {
        val spans = MarkdownParser.parseInline("use snake_case_name here")
        assertEquals(listOf(InlineSpan.Text("use snake_case_name here")), spans)
    }

    @Test
    fun unclosedMarkersStayLiteralText() {
        assertEquals(listOf(InlineSpan.Text("**oops")), MarkdownParser.parseInline("**oops"))
        assertEquals(listOf(InlineSpan.Text("a * b")), MarkdownParser.parseInline("a * b"))
        assertEquals(listOf(InlineSpan.Text("a `b")), MarkdownParser.parseInline("a `b"))
        assertEquals(listOf(InlineSpan.Text("a [b](no url)")), MarkdownParser.parseInline("a [b](no url)"))
        assertEquals(listOf(InlineSpan.Text("[label](bad url)")), MarkdownParser.parseInline("[label](bad url)"))
    }

    @Test
    fun parsesFencedCodeBlocksWithLanguage() {
        val blocks = MarkdownParser.parse("Before\n```kotlin\nval x = 1\nprintln(x)\n```\nAfter")
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        val code = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1\nprintln(x)", code.code)
        assertTrue(blocks[2] is MarkdownBlock.Paragraph)
    }

    @Test
    fun fencedCodeWithoutLanguageOrClosingFence() {
        val blocks = MarkdownParser.parse("```\nplain code\nmore code")
        assertEquals(1, blocks.size)
        val code = blocks[0] as MarkdownBlock.CodeBlock
        assertNull(code.language)
        assertEquals("plain code\nmore code", code.code)
    }

    @Test
    fun codeBlocksDoNotParseInlineMarkdown() {
        val blocks = MarkdownParser.parse("```\n**not bold** `not code`\n```")
        val code = blocks.single() as MarkdownBlock.CodeBlock
        assertEquals("**not bold** `not code`", code.code)
    }

    @Test
    fun parsesUnorderedAndOrderedLists() {
        val unordered = MarkdownParser.parse("- one\n* two **bold**\n+ three")
        val list = unordered.single() as MarkdownBlock.ListBlock
        assertEquals(false, list.ordered)
        assertEquals(3, list.items.size)
        assertEquals(listOf(InlineSpan.Text("one")), list.items[0])
        assertEquals(
            listOf(InlineSpan.Text("two "), InlineSpan.Bold(listOf(InlineSpan.Text("bold")))),
            list.items[1],
        )

        val ordered = MarkdownParser.parse("1. first\n2. second\n3) third")
        val orderedList = ordered.single() as MarkdownBlock.ListBlock
        assertEquals(true, orderedList.ordered)
        assertEquals(listOf("first", "second", "third"), orderedList.items.map { (it.single() as InlineSpan.Text).text })
    }

    @Test
    fun listStopsAtNonListLine() {
        val blocks = MarkdownParser.parse("- one\n- two\nnormal paragraph")
        assertEquals(2, blocks.size)
        assertEquals(2, (blocks[0] as MarkdownBlock.ListBlock).items.size)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
    }

    @Test
    fun parsesBlockQuotes() {
        val blocks = MarkdownParser.parse("> first line\n> second **line**\n\nnext")
        assertEquals(2, blocks.size)
        val quote = blocks[0] as MarkdownBlock.Quote
        assertEquals(
            listOf(
                InlineSpan.Text("first line\nsecond "),
                InlineSpan.Bold(listOf(InlineSpan.Text("line"))),
            ),
            quote.spans,
        )
    }

    @Test
    fun parsesARealisticAssistantReply() {
        val reply = """
            ## Summary

            I fixed the login bug:

            - Updated **token parsing**
            - Added `refresh` handling

            ```kotlin
            fun refresh() = Unit
            ```

            > Restart the app to pick it up.
        """.trimIndent()
        val blocks = MarkdownParser.parse(reply)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(2, (blocks[0] as MarkdownBlock.Heading).level)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
        assertTrue(blocks[2] is MarkdownBlock.ListBlock)
        assertEquals(2, (blocks[2] as MarkdownBlock.ListBlock).items.size)
        val code = blocks[3] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("fun refresh() = Unit", code.code)
        assertTrue(blocks[4] is MarkdownBlock.Quote)
    }
}
