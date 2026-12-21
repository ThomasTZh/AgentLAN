package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the deterministic code-block highlighter (spec 2.7):
 * language families, token priority (strings, comments, keywords, functions,
 * variables, punctuation), unknown-language plain rendering and unified-diff
 * line rules.
 */
class CodeHighlighterTest {

    private val palette = CodePalette(
        keyword = Color(0xFF770088),
        string = Color(0xFF008800),
        function = Color(0xFF0000FF),
        variable = Color(0xFF0055AA),
        punctuation = Color(0xFF202124),
        comment = Color(0xFF80868B),
        accent = Color(0xFF1967D2),
        success = Color(0xFF188038),
        error = Color(0xFFC5221F),
        subtle = Color(0xFF3C4043),
    )

    private fun tokens(line: String, language: CodeLanguage): List<Pair<String, CodeTokenKind>> =
        CodeHighlighter.tokenizeLine(line, language)
            .filter { it.kind != CodeTokenKind.PLAIN }
            .map { it.text to it.kind }

    private fun styled(result: AnnotatedString): List<Pair<String, Color?>> =
        result.spanStyles.map { result.text.substring(it.start, it.end) to it.item.color }

    @Test
    fun languageAliasesMapToTheExpectedFamilies() {
        assertEquals(CodeLanguage.KOTLIN, CodeHighlighter.languageFor("kotlin"))
        assertEquals(CodeLanguage.KOTLIN, CodeHighlighter.languageFor("KT"))
        assertEquals(CodeLanguage.JAVA, CodeHighlighter.languageFor("java"))
        for (alias in listOf("javascript", "js", "jsx", "typescript", "ts", "tsx")) {
            assertEquals(alias, CodeLanguage.JAVASCRIPT, CodeHighlighter.languageFor(alias))
        }
        assertEquals(CodeLanguage.PYTHON, CodeHighlighter.languageFor("python"))
        assertEquals(CodeLanguage.PYTHON, CodeHighlighter.languageFor("py"))
        assertEquals(CodeLanguage.JSON, CodeHighlighter.languageFor("json"))
        for (alias in listOf("bash", "sh", "shell", "zsh")) {
            assertEquals(alias, CodeLanguage.SHELL, CodeHighlighter.languageFor(alias))
        }
        assertEquals(CodeLanguage.YAML, CodeHighlighter.languageFor("yml"))
        assertEquals(CodeLanguage.SQL, CodeHighlighter.languageFor("sql"))
        for (alias in listOf("c", "cpp", "c++", "go", "rust", "rs")) {
            assertEquals(alias, CodeLanguage.CLIKE, CodeHighlighter.languageFor(alias))
        }
        assertEquals(CodeLanguage.MARKUP, CodeHighlighter.languageFor("html"))
        assertEquals(CodeLanguage.MARKUP, CodeHighlighter.languageFor("xml"))
        assertEquals(CodeLanguage.CSS, CodeHighlighter.languageFor("css"))
        assertEquals(CodeLanguage.DIFF, CodeHighlighter.languageFor("diff"))
        assertEquals(CodeLanguage.DIFF, CodeHighlighter.languageFor("patch"))
        assertEquals(CodeLanguage.PLAIN, CodeHighlighter.languageFor(null))
        assertEquals(CodeLanguage.PLAIN, CodeHighlighter.languageFor(""))
        assertEquals(CodeLanguage.PLAIN, CodeHighlighter.languageFor("text"))
        assertEquals(CodeLanguage.PLAIN, CodeHighlighter.languageFor("brainfuck"))
    }

    @Test
    fun languageLabelIsTheFirstInfoWordOrCode() {
        assertEquals("Code", CodeHighlighter.label(null))
        assertEquals("Code", CodeHighlighter.label("   "))
        assertEquals("kotlin", CodeHighlighter.label("kotlin"))
        assertEquals("kotlin", CodeHighlighter.label("kotlin title=example"))
        assertEquals("TypeScript", CodeHighlighter.label("  TypeScript  extra"))
    }

    @Test
    fun kotlinTokensKeywordsVariablesFunctionsAndComments() {
        val line = "val token = refresh() // fix"
        assertEquals(
            listOf(
                "val" to CodeTokenKind.KEYWORD,
                "token" to CodeTokenKind.VARIABLE,
                "=" to CodeTokenKind.PUNCTUATION,
                "refresh" to CodeTokenKind.FUNCTION,
                "(" to CodeTokenKind.PUNCTUATION,
                ")" to CodeTokenKind.PUNCTUATION,
                "// fix" to CodeTokenKind.COMMENT,
            ),
            tokens(line, CodeLanguage.KOTLIN),
        )
        // Whitespace is preserved in the token stream even though it is not painted.
        assertEquals(line, CodeHighlighter.tokenizeLine(line, CodeLanguage.KOTLIN).joinToString("") { it.text })
    }

    @Test
    fun keywordsWinOverFunctionNamesAndSpacesBeforeParenthesesStillMeanFunction() {
        assertEquals(
            listOf(
                "if" to CodeTokenKind.KEYWORD,
                "(" to CodeTokenKind.PUNCTUATION,
                "ready" to CodeTokenKind.VARIABLE,
                ")" to CodeTokenKind.PUNCTUATION,
                "return" to CodeTokenKind.KEYWORD,
            ),
            tokens("if (ready) return", CodeLanguage.KOTLIN),
        )
        assertEquals(
            listOf("foo" to CodeTokenKind.FUNCTION, "(" to CodeTokenKind.PUNCTUATION),
            tokens("foo (1)", CodeLanguage.PYTHON).take(2),
        )
        val memberCall = tokens("foo.bar()", CodeLanguage.KOTLIN)
        assertEquals("foo" to CodeTokenKind.VARIABLE, memberCall[0])
        assertEquals("." to CodeTokenKind.PUNCTUATION, memberCall[1])
        assertEquals("bar" to CodeTokenKind.FUNCTION, memberCall[2])
    }

    @Test
    fun stringsWinWhenTheyStartBeforeACommentMarker() {
        assertEquals(
            listOf(
                "val" to CodeTokenKind.KEYWORD,
                "url" to CodeTokenKind.VARIABLE,
                "=" to CodeTokenKind.PUNCTUATION,
                "\"http://x\"" to CodeTokenKind.STRING,
                "// y" to CodeTokenKind.COMMENT,
            ),
            tokens("val url = \"http://x\" // y", CodeLanguage.KOTLIN),
        )
        // A backslash escape skips the next quote.
        assertEquals(
            listOf("\"a\\\"//b\"" to CodeTokenKind.STRING),
            tokens("val s = \"a\\\"//b\"", CodeLanguage.KOTLIN).filter { it.second == CodeTokenKind.STRING },
        )
        // An unclosed string is coloured to the end of the line.
        assertEquals(
            listOf("\"unclosed // not comment" to CodeTokenKind.STRING),
            tokens("val s = \"unclosed // not comment", CodeLanguage.KOTLIN).filter { it.second == CodeTokenKind.STRING },
        )
    }

    @Test
    fun commentsWinWhenTheyStartBeforeAStringAndConsumeQuotes() {
        assertEquals(
            listOf("// \"quoted\" not a string" to CodeTokenKind.COMMENT),
            tokens("// \"quoted\" not a string", CodeLanguage.KOTLIN),
        )
        assertEquals(
            listOf("# \"quoted\"" to CodeTokenKind.COMMENT),
            tokens("x = 1  # \"quoted\"", CodeLanguage.PYTHON).filter { it.second == CodeTokenKind.COMMENT },
        )
        assertEquals(
            listOf("-- \"quoted\"" to CodeTokenKind.COMMENT),
            tokens("SELECT 1 -- \"quoted\"", CodeLanguage.SQL).filter { it.second == CodeTokenKind.COMMENT },
        )
    }

    @Test
    fun commentMarkersFollowEachLanguageFamily() {
        // Python: # to end of line; no // comment.
        val python = tokens("def f(x):  # note", CodeLanguage.PYTHON)
        assertEquals("def" to CodeTokenKind.KEYWORD, python[0])
        assertEquals("f" to CodeTokenKind.FUNCTION, python[1])
        assertEquals("# note" to CodeTokenKind.COMMENT, python.last())
        // SQL is case-insensitive for its keyword set.
        assertEquals(
            listOf(
                "SELECT" to CodeTokenKind.KEYWORD,
                "*" to CodeTokenKind.PUNCTUATION,
                "FROM" to CodeTokenKind.KEYWORD,
                "t" to CodeTokenKind.VARIABLE,
                "-- note" to CodeTokenKind.COMMENT,
            ),
            tokens("SELECT * FROM t -- note", CodeLanguage.SQL),
        )
        // HTML/XML: <!-- to end of line; tag names/attributes are variables, quoted values strings.
        assertEquals(
            listOf("<!-- hi -->" to CodeTokenKind.COMMENT),
            tokens("<!-- hi -->", CodeLanguage.MARKUP),
        )
        assertEquals(
            listOf(
                "<" to CodeTokenKind.PUNCTUATION,
                "div" to CodeTokenKind.VARIABLE,
                "class" to CodeTokenKind.VARIABLE,
                "=" to CodeTokenKind.PUNCTUATION,
                "\"x\"" to CodeTokenKind.STRING,
                ">" to CodeTokenKind.PUNCTUATION,
            ),
            tokens("<div class=\"x\">", CodeLanguage.MARKUP),
        )
        // CSS: only /* ... */ comments; properties and values are variables.
        assertEquals(
            listOf(
                "color" to CodeTokenKind.VARIABLE,
                ":" to CodeTokenKind.PUNCTUATION,
                "red" to CodeTokenKind.VARIABLE,
                ";" to CodeTokenKind.PUNCTUATION,
                "/* c */" to CodeTokenKind.COMMENT,
            ),
            tokens("color: red; /* c */", CodeLanguage.CSS),
        )
        // Unclosed block comment runs to the end of the line.
        assertEquals(
            listOf("/* open" to CodeTokenKind.COMMENT),
            tokens("/* open", CodeLanguage.CSS),
        )
        // Shell uses # and treats words as variables unless keyword.
        assertEquals(
            listOf("echo" to CodeTokenKind.VARIABLE, "hi" to CodeTokenKind.VARIABLE, "# note" to CodeTokenKind.COMMENT),
            tokens("echo hi # note", CodeLanguage.SHELL),
        )
    }

    @Test
    fun jsonStringsNumbersAndConstants() {
        assertEquals(
            listOf(
                "{" to CodeTokenKind.PUNCTUATION,
                "\"a\"" to CodeTokenKind.STRING,
                ":" to CodeTokenKind.PUNCTUATION,
                "true" to CodeTokenKind.KEYWORD,
                "," to CodeTokenKind.PUNCTUATION,
                "\"n\"" to CodeTokenKind.STRING,
                ":" to CodeTokenKind.PUNCTUATION,
                "42" to CodeTokenKind.VARIABLE,
                "}" to CodeTokenKind.PUNCTUATION,
            ),
            tokens("{\"a\": true, \"n\": 42}", CodeLanguage.JSON),
        )
    }

    @Test
    fun highlightPreservesTextAndAppliesTokenColours() {
        val code = "val x = foo(\"s\") // c"
        val result = CodeHighlighter.highlight(code, "kotlin", palette)
        assertEquals(code, result.text)
        val styles = styled(result)
        assertTrue(styles.contains("val" to palette.keyword))
        assertTrue(styles.contains("x" to palette.variable))
        assertTrue(styles.contains("=" to palette.punctuation))
        assertTrue(styles.contains("foo" to palette.function))
        assertTrue(styles.contains("\"s\"" to palette.string))
        assertTrue(styles.contains("// c" to palette.comment))
    }

    @Test
    fun unknownLanguageRendersEverythingInCodePunctuationWithNoTokenColours() {
        val code = "val x = 1 // not highlighted\n+still plain"
        for (info in listOf(null, "text", "made-up")) {
            val result = CodeHighlighter.highlight(code, info, palette)
            assertEquals(code, result.text)
            val styles = result.spanStyles
            assertTrue(styles.isNotEmpty())
            for (style in styles) {
                assertEquals("$info must render in codePunctuation", palette.punctuation, style.item.color)
            }
            assertFalse(styles.any { it.item.color == palette.keyword })
            assertFalse(styles.any { it.item.color == palette.string })
            assertFalse(styles.any { it.item.color == palette.comment })
        }
    }

    @Test
    fun highlightLinesKeepsOneEntryPerLogicalSourceLine() {
        val longLine = "val veryLongLine = foo(" + (1..40).joinToString(", ") + ")"
        val code = "val a = 1\n\n$longLine\n"
        val lines = CodeHighlighter.highlightLines(code, "kotlin", palette)
        // One entry per \n-separated logical line, including the blank line and
        // the empty line after the trailing newline: a long line is never split
        // here (wrapping is a layout concern, not a source-line concern).
        assertEquals(
            listOf("val a = 1", "", longLine, ""),
            lines.map { it.text },
        )
        val longStyles = styled(lines[2])
        assertTrue(longStyles.contains("val" to palette.keyword))
        assertTrue(longStyles.contains("veryLongLine" to palette.variable))
        assertTrue(longStyles.contains("foo" to palette.function))
        assertEquals("blank line stays an empty entry", "", lines[1].text)
        assertTrue("blank line has no token colours", lines[1].spanStyles.isEmpty())
        assertEquals("trailing newline keeps its empty row", "", lines[3].text)
    }

    @Test
    fun highlightLinesPreservesPlainAndDiffLineColours() {
        val plain = CodeHighlighter.highlightLines("plain line\nsecond", null, palette)
        assertEquals(listOf("plain line", "second"), plain.map { it.text })
        for (line in plain) {
            assertTrue(line.spanStyles.isNotEmpty())
            assertTrue(line.spanStyles.all { it.item.color == palette.punctuation })
        }

        val diff = CodeHighlighter.highlightLines("@@ -1 +1 @@\n-old\n+new", "diff", palette)
        assertEquals(listOf("@@ -1 +1 @@", "-old", "+new"), diff.map { it.text })
        assertEquals(palette.accent, styled(diff[0]).single().second)
        assertEquals(palette.error, styled(diff[1]).single().second)
        assertEquals(palette.success, styled(diff[2]).single().second)
    }

    @Test
    fun unifiedDiffDetectionRequiresGitHeaderOrFileHeadersWithAHunk() {
        assertTrue(
            CodeHighlighter.isUnifiedDiff(
                "diff --git a/f b/f\nindex 1..2 100644\n--- a/f\n+++ b/f\n@@ -1 +1 @@\n-a\n+b\n",
            ),
        )
        assertTrue(CodeHighlighter.isUnifiedDiff("--- a/f\n+++ b/f\n@@ -1 +1 @@\n-a\n+b\n"))
        assertFalse("no +++ line after ---", CodeHighlighter.isUnifiedDiff("--- a/f\n@@ -1 +1 @@\n-a\n+b\n"))
        assertFalse("no @@ hunk", CodeHighlighter.isUnifiedDiff("--- a/f\n+++ b/f\n-a\n+b\n"))
        assertFalse(CodeHighlighter.isUnifiedDiff("+ just a plus line\n- just a minus line"))
        assertFalse(CodeHighlighter.isUnifiedDiff("   \n\n"))
        assertFalse(CodeHighlighter.isUnifiedDiff("hello"))
    }

    @Test
    fun diffLineClassificationFollowsTheSpecification() {
        assertEquals(DiffLineKind.HEADER, CodeHighlighter.diffKind("diff --git a/f b/f"))
        assertEquals(DiffLineKind.HEADER, CodeHighlighter.diffKind("index 1234567..89abcde 100644"))
        assertEquals(DiffLineKind.HEADER, CodeHighlighter.diffKind("--- a/file.kt"))
        assertEquals(DiffLineKind.HEADER, CodeHighlighter.diffKind("+++ b/file.kt"))
        assertEquals(DiffLineKind.HUNK, CodeHighlighter.diffKind("@@ -1,2 +1,2 @@"))
        assertEquals(DiffLineKind.ADDED, CodeHighlighter.diffKind("+val x = 1"))
        assertEquals(DiffLineKind.REMOVED, CodeHighlighter.diffKind("-val x = 1"))
        assertEquals(DiffLineKind.CONTEXT, CodeHighlighter.diffKind(" val x = 1"))
        assertEquals(DiffLineKind.CONTEXT, CodeHighlighter.diffKind("\\ No newline at end of file"))
    }

    @Test
    fun diffHighlightUsesRoleColoursWithoutBackgroundFills() {
        val code = "diff --git a/f b/f\nindex 1..2 100644\n--- a/f\n+++ b/f\n@@ -1 +1 @@\n-old\n+new\n same\n"
        val result = CodeHighlighter.highlight(code, "diff", palette)
        assertEquals(code, result.text)
        val styles = styled(result)
        assertTrue(styles.contains("diff --git a/f b/f" to palette.subtle))
        assertTrue(styles.contains("index 1..2 100644" to palette.subtle))
        assertTrue(styles.contains("--- a/f" to palette.subtle))
        assertTrue(styles.contains("+++ b/f" to palette.subtle))
        assertTrue(styles.contains("@@ -1 +1 @@" to palette.accent))
        assertTrue(styles.contains("-old" to palette.error))
        assertTrue(styles.contains("+new" to palette.success))
        assertTrue(styles.contains(" same" to palette.punctuation))
        for (style in result.spanStyles) {
            assertEquals("diff lines have no background fill", Color.Unspecified, style.item.background)
        }
        // The patch alias uses the same rules, and +new is Success not Error.
        val patch = CodeHighlighter.highlight("@@ -1 +1 @@\n-x\n+y\n", "patch", palette)
        assertEquals(palette.accent, styled(patch).first { it.first == "@@ -1 +1 @@" }.second)
        assertEquals(palette.success, styled(patch).first { it.first == "+y" }.second)
        assertEquals(palette.error, styled(patch).first { it.first == "-x" }.second)
    }
}
