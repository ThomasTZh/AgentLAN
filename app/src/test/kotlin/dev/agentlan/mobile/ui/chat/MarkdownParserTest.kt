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
    fun stripsOptionalClosingHashesFromHeadings() {
        val heading = MarkdownParser.parse("## Summary ##").single() as MarkdownBlock.Heading
        assertEquals(2, heading.level)
        assertEquals(listOf(InlineSpan.Text("Summary")), heading.spans)
    }

    @Test
    fun parsesSetextHeadingsAndHorizontalRules() {
        val blocks = MarkdownParser.parse("Title\n=====\n\nSub\n---\n\n- - -\n\nAfter")
        assertEquals(4, blocks.size)
        val h1 = blocks[0] as MarkdownBlock.Heading
        assertEquals(1, h1.level)
        assertEquals(listOf(InlineSpan.Text("Title")), h1.spans)
        val h2 = blocks[1] as MarkdownBlock.Heading
        assertEquals(2, h2.level)
        assertEquals(listOf(InlineSpan.Text("Sub")), h2.spans)
        assertEquals(MarkdownBlock.HorizontalRule, blocks[2])
        assertTrue(blocks[3] is MarkdownBlock.Paragraph)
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
        assertEquals(
            listOf(
                InlineSpan.Italic(
                    listOf(
                        InlineSpan.Text("a "),
                        InlineSpan.Bold(listOf(InlineSpan.Text("b"))),
                        InlineSpan.Text(" c"),
                    ),
                ),
            ),
            MarkdownParser.parseInline("*a **b** c*"),
        )
    }

    @Test
    fun parsesStrikethroughTripleEmphasisAndEscapes() {
        assertEquals(
            listOf(InlineSpan.Strikethrough(listOf(InlineSpan.Text("gone")))),
            MarkdownParser.parseInline("~~gone~~"),
        )
        assertEquals(
            listOf(InlineSpan.Bold(listOf(InlineSpan.Italic(listOf(InlineSpan.Text("both")))))),
            MarkdownParser.parseInline("***both***"),
        )
        assertEquals(
            listOf(InlineSpan.Text("*literal*")),
            MarkdownParser.parseInline("\\*literal\\*"),
        )
        assertEquals(listOf(InlineSpan.Text("a ~~ b")), MarkdownParser.parseInline("a ~~ b"))
    }

    @Test
    fun parsesInlineCodeWithMatchingBacktickRuns() {
        assertEquals(
            listOf(InlineSpan.Code("code with ` backtick")),
            MarkdownParser.parseInline("``code with ` backtick``"),
        )
        assertEquals(listOf(InlineSpan.Code("code")), MarkdownParser.parseInline("` code `"))
    }

    @Test
    fun parsesAutolinksBareUrlsAndLinkTitles() {
        assertEquals(
            listOf(
                InlineSpan.Text("see "),
                InlineSpan.Link(listOf(InlineSpan.Text("https://example.com/a")), "https://example.com/a"),
                InlineSpan.Text("."),
            ),
            MarkdownParser.parseInline("see https://example.com/a."),
        )
        assertEquals(
            listOf(InlineSpan.Link(listOf(InlineSpan.Text("https://example.com")), "https://example.com")),
            MarkdownParser.parseInline("<https://example.com>"),
        )
        assertEquals(
            listOf(
                InlineSpan.Link(
                    label = listOf(InlineSpan.Text("docs")),
                    url = "https://example.com/path_(x)",
                ),
            ),
            MarkdownParser.parseInline("[docs](https://example.com/path_(x) \"Title\")"),
        )
        assertEquals(
            listOf(
                InlineSpan.Text("("),
                InlineSpan.Link(listOf(InlineSpan.Text("https://example.com")), "https://example.com"),
                InlineSpan.Text(")"),
            ),
            MarkdownParser.parseInline("(https://example.com)"),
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
        assertEquals(listOf(InlineSpan.Text("a ~~b")), MarkdownParser.parseInline("a ~~b"))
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
    fun parsesTildeFencesAndLongerClosingFences() {
        val blocks = MarkdownParser.parse("~~~python\nprint(1)\n~~~~\nAfter")
        assertEquals(2, blocks.size)
        val code = blocks[0] as MarkdownBlock.CodeBlock
        assertEquals("python", code.language)
        assertEquals("print(1)", code.code)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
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
        assertEquals(listOf(InlineSpan.Text("one")), list.items[0].spans)
        assertEquals(
            listOf(InlineSpan.Text("two "), InlineSpan.Bold(listOf(InlineSpan.Text("bold")))),
            list.items[1].spans,
        )
        assertEquals(3, list.items.size)
        assertEquals(listOf(InlineSpan.Text("three")), list.items[2].spans)

        val ordered = MarkdownParser.parse("1. first\n2. second\n3) third")
        val orderedList = ordered.single() as MarkdownBlock.ListBlock
        assertEquals(true, orderedList.ordered)
        assertEquals(1, orderedList.start)
        assertEquals(listOf("first", "second", "third"), orderedList.items.map { (it.spans.single() as InlineSpan.Text).text })
    }

    @Test
    fun orderedListKeepsItsStartNumber() {
        val list = MarkdownParser.parse("3. third\n4. fourth").single() as MarkdownBlock.ListBlock
        assertEquals(true, list.ordered)
        assertEquals(3, list.start)
        assertEquals(2, list.items.size)
    }

    @Test
    fun parsesNestedListsAndTaskItems() {
        val markdown = """
            - parent
              - child one
              - child two
                1. ordered grandchild
            - [ ] todo
            - [x] done
        """.trimIndent()
        val list = MarkdownParser.parse(markdown).single() as MarkdownBlock.ListBlock
        assertEquals(false, list.ordered)
        assertEquals(3, list.items.size)

        val parent = list.items[0]
        assertEquals(listOf(InlineSpan.Text("parent")), parent.spans)
        assertNull(parent.task)
        val children = parent.children.single()
        assertEquals(false, children.ordered)
        assertEquals(2, children.items.size)
        assertEquals(listOf(InlineSpan.Text("child one")), children.items[0].spans)
        val grandchild = children.items[1].children.single()
        assertEquals(true, grandchild.ordered)
        assertEquals(1, grandchild.start)
        assertEquals(listOf(InlineSpan.Text("ordered grandchild")), grandchild.items[0].spans)

        assertEquals(TaskState.UNCHECKED, list.items[1].task)
        assertEquals(listOf(InlineSpan.Text("todo")), list.items[1].spans)
        assertEquals(TaskState.CHECKED, list.items[2].task)
        assertEquals(listOf(InlineSpan.Text("done")), list.items[2].spans)
    }

    @Test
    fun listStopsAtNonListLine() {
        val blocks = MarkdownParser.parse("- one\n- two\nnormal paragraph")
        assertEquals(2, blocks.size)
        assertEquals(2, (blocks[0] as MarkdownBlock.ListBlock).items.size)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
    }

    @Test
    fun looseListKeepsItemsAcrossBlankLines() {
        val blocks = MarkdownParser.parse("- one\n\n- two\n\nparagraph")
        assertEquals(2, blocks.size)
        val list = blocks[0] as MarkdownBlock.ListBlock
        assertEquals(2, list.items.size)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
    }

    @Test
    fun parsesBlockQuotes() {
        val blocks = MarkdownParser.parse("> first line\n> second **line**\n\nnext")
        assertEquals(2, blocks.size)
        val quote = blocks[0] as MarkdownBlock.Quote
        val paragraph = quote.blocks.single() as MarkdownBlock.Paragraph
        assertEquals(
            listOf(
                InlineSpan.Text("first line\nsecond "),
                InlineSpan.Bold(listOf(InlineSpan.Text("line"))),
            ),
            paragraph.spans,
        )
    }

    @Test
    fun parsesBlockQuotesContainingListsAndNestedQuotes() {
        val markdown = """
            > Quoted **line**
            >
            > - one
            > - two
        """.trimIndent()
        val quote = MarkdownParser.parse(markdown).single() as MarkdownBlock.Quote
        assertEquals(2, quote.blocks.size)
        val paragraph = quote.blocks[0] as MarkdownBlock.Paragraph
        assertEquals(
            listOf(InlineSpan.Text("Quoted "), InlineSpan.Bold(listOf(InlineSpan.Text("line")))),
            paragraph.spans,
        )
        val list = quote.blocks[1] as MarkdownBlock.ListBlock
        assertEquals(2, list.items.size)

        val nested = MarkdownParser.parse("> outer\n> > inner").single() as MarkdownBlock.Quote
        assertEquals(2, nested.blocks.size)
        assertTrue(nested.blocks[0] is MarkdownBlock.Paragraph)
        val inner = nested.blocks[1] as MarkdownBlock.Quote
        assertEquals(listOf(InlineSpan.Text("inner")), (inner.blocks.single() as MarkdownBlock.Paragraph).spans)
    }

    @Test
    fun parsesGfmTablesWithAlignmentAndInlineCells() {
        val markdown = """
            | Name | Status | Notes |
            | :--- | :---: | ---: |
            | **Build** | `ok` | 3 tests |
            | Deploy | [link](https://example.com) | ~~done~~ |
        """.trimIndent()
        val table = MarkdownParser.parse(markdown).single() as MarkdownBlock.Table
        assertEquals(3, table.columnCount)
        assertEquals(listOf(TableAlignment.START, TableAlignment.CENTER, TableAlignment.END), table.alignments)
        assertEquals(listOf(InlineSpan.Text("Name")), table.header[0])
        assertEquals(listOf(InlineSpan.Text("Status")), table.header[1])
        assertEquals(listOf(InlineSpan.Text("Notes")), table.header[2])
        assertEquals(2, table.rows.size)
        assertEquals(listOf(InlineSpan.Bold(listOf(InlineSpan.Text("Build")))), table.rows[0][0])
        assertEquals(listOf(InlineSpan.Code("ok")), table.rows[0][1])
        assertEquals(listOf(InlineSpan.Text("3 tests")), table.rows[0][2])
        assertEquals(
            listOf(InlineSpan.Link(listOf(InlineSpan.Text("link")), "https://example.com")),
            table.rows[1][1],
        )
        assertEquals(listOf(InlineSpan.Strikethrough(listOf(InlineSpan.Text("done")))), table.rows[1][2])
    }

    @Test
    fun tableWithoutOuterPipesAndEscapedPipe() {
        val blocks = MarkdownParser.parse("a | b\n--- | ---\n1 | x \\| y")
        val table = blocks.single() as MarkdownBlock.Table
        assertEquals(2, table.columnCount)
        assertEquals(listOf(InlineSpan.Text("1")), table.rows[0][0])
        assertEquals(listOf(InlineSpan.Text("x | y")), table.rows[0][1])
    }

    @Test
    fun tableRowsArePaddedOrTruncatedToTheHeaderColumns() {
        val markdown = """
            | a | b | c |
            |---|---|---|
            | 1 |
            | 1 | 2 | 3 | 4 |
        """.trimIndent()
        val table = MarkdownParser.parse(markdown).single() as MarkdownBlock.Table
        assertEquals(3, table.columnCount)
        assertEquals(2, table.rows.size)
        assertEquals(3, table.rows[0].size)
        assertEquals(listOf(InlineSpan.Text("1")), table.rows[0][0])
        assertEquals(emptyList<InlineSpan>(), table.rows[0][1])
        assertEquals(emptyList<InlineSpan>(), table.rows[0][2])
        assertEquals(3, table.rows[1].size)
        assertEquals(listOf(InlineSpan.Text("3")), table.rows[1][2])
    }

    @Test
    fun tableEndsAtBlankOrNonTableLine() {
        val blocks = MarkdownParser.parse("| a |\n| --- |\n| 1 |\n\nAfter")
        assertEquals(2, blocks.size)
        assertEquals(1, (blocks[0] as MarkdownBlock.Table).rows.size)
        assertEquals(listOf(InlineSpan.Text("After")), (blocks[1] as MarkdownBlock.Paragraph).spans)
    }

    @Test
    fun brokenTableFallsBackToAParagraph() {
        val blocks = MarkdownParser.parse("| a | b |\n|---|\nnext")
        assertEquals(1, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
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
