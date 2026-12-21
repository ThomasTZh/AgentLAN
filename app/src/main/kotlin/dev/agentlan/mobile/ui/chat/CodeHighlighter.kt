package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString

/** Language families recognised for fenced-code highlighting (spec 2.7). */
enum class CodeLanguage {
    KOTLIN, JAVA, JAVASCRIPT, PYTHON, JSON, SHELL, YAML, SQL, CLIKE, MARKUP, CSS, DIFF, PLAIN
}

/** Token classes; whitespace is emitted as [PLAIN] without a colour span. */
enum class CodeTokenKind { PLAIN, KEYWORD, STRING, COMMENT, FUNCTION, VARIABLE, PUNCTUATION }

/** One lexical token of a single code line. */
data class CodeToken(val text: String, val kind: CodeTokenKind)

/** Unified-diff line classes (spec 2.7 diff rules). */
enum class DiffLineKind { HEADER, HUNK, ADDED, REMOVED, CONTEXT }

/**
 * Colours used by the highlighter. Built from the theme tokens so no hex value
 * lives in the highlighter: keyword/string/function/variable/punctuation,
 * comments are Muted, hunk headers Accent, added lines Success, removed lines
 * Error and file headers Subtle.
 */
data class CodePalette(
    val keyword: Color,
    val string: Color,
    val function: Color,
    val variable: Color,
    val punctuation: Color,
    val comment: Color,
    val accent: Color,
    val success: Color,
    val error: Color,
    val subtle: Color,
)

/**
 * Small deterministic code-block highlighter from docs/v1.1-interaction-spec.md
 * section 2.7. It is a pure JVM object (no Android types): one left-to-right
 * lexical pass per line for fenced code, plus line-based unified-diff rules
 * shared with the tool output path. Inline code is never highlighted here.
 */
object CodeHighlighter {

    private fun words(text: String): Set<String> = text.split(' ').filter { it.isNotEmpty() }.toSet()

    private val KOTLIN_KEYWORDS = words(
        "package import class interface object fun val var if else when for while do return break continue " +
            "try catch finally throw is in as null true false this super override private public internal " +
            "protected open data sealed enum companion suspend lateinit by constructor init typealias",
    )
    private val JAVA_KEYWORDS = words(
        "package import class interface enum record public private protected static final abstract void int " +
            "long double float boolean char byte short String if else for while do return break continue try " +
            "catch finally throw new this super null true false extends implements instanceof",
    )
    private val JAVASCRIPT_KEYWORDS = words(
        "import export from default const let var function return if else for while do break continue try catch " +
            "finally throw new class extends this super null undefined true false async await typeof instanceof " +
            "in of interface type enum implements public private protected readonly as",
    )
    private val PYTHON_KEYWORDS = words(
        "def class import from as return if elif else for while break continue try except finally raise with " +
            "lambda pass None True False and or not in is global nonlocal async await yield",
    )
    private val JSON_KEYWORDS = words("true false null")
    private val SHELL_KEYWORDS = words(
        "if then else elif fi for in do done case esac while until function export local return exit",
    )
    private val YAML_KEYWORDS = words("true false null yes no on off")
    private val SQL_KEYWORDS = words(
        "select from where insert update delete create table drop alter join left right inner outer on group by " +
            "order limit values set into as and or not null",
    )
    private val CLIKE_KEYWORDS = words(
        "int long short char float double void struct enum union typedef const static extern return if else for " +
            "while do break continue switch case default sizeof true false func package import var let fn pub " +
            "impl trait use mod match usize i32 i64 u32 u64 String self",
    )

    private fun keywordsFor(language: CodeLanguage): Set<String> = when (language) {
        CodeLanguage.KOTLIN -> KOTLIN_KEYWORDS
        CodeLanguage.JAVA -> JAVA_KEYWORDS
        CodeLanguage.JAVASCRIPT -> JAVASCRIPT_KEYWORDS
        CodeLanguage.PYTHON -> PYTHON_KEYWORDS
        CodeLanguage.JSON -> JSON_KEYWORDS
        CodeLanguage.SHELL -> SHELL_KEYWORDS
        CodeLanguage.YAML -> YAML_KEYWORDS
        CodeLanguage.SQL -> SQL_KEYWORDS
        CodeLanguage.CLIKE -> CLIKE_KEYWORDS
        CodeLanguage.MARKUP, CodeLanguage.CSS, CodeLanguage.DIFF, CodeLanguage.PLAIN -> emptySet()
    }

    private fun lineCommentMarker(language: CodeLanguage): String? = when (language) {
        CodeLanguage.KOTLIN, CodeLanguage.JAVA, CodeLanguage.JAVASCRIPT, CodeLanguage.CLIKE -> "//"
        CodeLanguage.PYTHON, CodeLanguage.SHELL, CodeLanguage.YAML -> "#"
        CodeLanguage.SQL -> "--"
        CodeLanguage.MARKUP -> "<!--"
        else -> null
    }

    private fun supportsBlockComments(language: CodeLanguage): Boolean = when (language) {
        CodeLanguage.KOTLIN, CodeLanguage.JAVA, CodeLanguage.JAVASCRIPT, CodeLanguage.CLIKE, CodeLanguage.CSS -> true
        else -> false
    }

    /** Maps a fenced-code info string to a language family; unknown/absent is [CodeLanguage.PLAIN]. */
    fun languageFor(info: String?): CodeLanguage = when (info?.trim()?.lowercase()) {
        "kotlin", "kt" -> CodeLanguage.KOTLIN
        "java" -> CodeLanguage.JAVA
        "javascript", "js", "jsx", "typescript", "ts", "tsx" -> CodeLanguage.JAVASCRIPT
        "python", "py" -> CodeLanguage.PYTHON
        "json" -> CodeLanguage.JSON
        "bash", "sh", "shell", "zsh" -> CodeLanguage.SHELL
        "yaml", "yml" -> CodeLanguage.YAML
        "sql" -> CodeLanguage.SQL
        "c", "cpp", "c++", "go", "rust", "rs" -> CodeLanguage.CLIKE
        "html", "xml" -> CodeLanguage.MARKUP
        "css" -> CodeLanguage.CSS
        "diff", "patch" -> CodeLanguage.DIFF
        else -> CodeLanguage.PLAIN
    }

    /** Language label for the code-block header: first word of the info string, or `Code`. */
    fun label(info: String?): String {
        val trimmed = info?.trim().orEmpty()
        if (trimmed.isEmpty()) return "Code"
        return trimmed.split(' ', '\t').firstOrNull { it.isNotEmpty() } ?: "Code"
    }

    /**
     * Tokenizes one line left to right: quoted strings (backslash escapes,
     * unclosed to end of line), comments, keywords, function names (an
     * identifier followed by `(` after optional spaces), variables/numbers and
     * punctuation. Whitespace is returned as [CodeTokenKind.PLAIN] tokens.
     */
    fun tokenizeLine(line: String, language: CodeLanguage): List<CodeToken> {
        if (language == CodeLanguage.PLAIN || language == CodeLanguage.DIFF) {
            return if (line.isEmpty()) emptyList() else listOf(CodeToken(line, CodeTokenKind.PUNCTUATION))
        }
        val keywords = keywordsFor(language)
        val lineComment = lineCommentMarker(language)
        val blockComments = supportsBlockComments(language)
        val tokens = ArrayList<CodeToken>()
        var i = 0
        val n = line.length
        while (i < n) {
            val c = line[i]
            // Whitespace is preserved but never painted.
            if (c == ' ' || c == '\t') {
                var j = i + 1
                while (j < n && (line[j] == ' ' || line[j] == '\t')) j++
                tokens.add(CodeToken(line.substring(i, j), CodeTokenKind.PLAIN))
                i = j
                continue
            }
            // 1. Strings, scanned before comments at the same position.
            if (c == '"' || c == '\'' || c == '`') {
                var j = i + 1
                while (j < n) {
                    if (line[j] == '\\' && j + 1 < n) {
                        j += 2
                        continue
                    }
                    if (line[j] == c) {
                        j++
                        break
                    }
                    j++
                }
                tokens.add(CodeToken(line.substring(i, j), CodeTokenKind.STRING))
                i = j
                continue
            }
            // 2. Comments.
            if (lineComment != null && line.startsWith(lineComment, i)) {
                tokens.add(CodeToken(line.substring(i), CodeTokenKind.COMMENT))
                break
            }
            if (blockComments && line.startsWith("/*", i)) {
                val close = line.indexOf("*/", i + 2)
                val end = if (close >= 0) close + 2 else n
                tokens.add(CodeToken(line.substring(i, end), CodeTokenKind.COMMENT))
                i = end
                continue
            }
            // 3-5. Numbers, keywords, functions, variables and identifiers.
            if (c.isDigit() || c.isLetter() || c == '_' || c == '$') {
                if (c.isDigit()) {
                    var j = i + 1
                    while (j < n && (line[j].isLetterOrDigit() || line[j] == '_' || line[j] == '.')) j++
                    tokens.add(CodeToken(line.substring(i, j), CodeTokenKind.VARIABLE))
                    i = j
                    continue
                }
                var j = i + 1
                while (j < n && (line[j].isLetterOrDigit() || line[j] == '_' || line[j] == '$')) j++
                val word = line.substring(i, j)
                val isKeyword = keywords.contains(word) ||
                    (language == CodeLanguage.SQL && keywords.contains(word.lowercase()))
                if (isKeyword) {
                    tokens.add(CodeToken(word, CodeTokenKind.KEYWORD))
                    i = j
                    continue
                }
                var k = j
                while (k < n && (line[k] == ' ' || line[k] == '\t')) k++
                val kind = if (k < n && line[k] == '(') CodeTokenKind.FUNCTION else CodeTokenKind.VARIABLE
                tokens.add(CodeToken(word, kind))
                i = j
                continue
            }
            // 6. Punctuation and every other non-whitespace character.
            tokens.add(CodeToken(c.toString(), CodeTokenKind.PUNCTUATION))
            i++
        }
        return tokens
    }

    private fun colorFor(kind: CodeTokenKind, palette: CodePalette): Color? = when (kind) {
        CodeTokenKind.KEYWORD -> palette.keyword
        CodeTokenKind.STRING -> palette.string
        CodeTokenKind.COMMENT -> palette.comment
        CodeTokenKind.FUNCTION -> palette.function
        CodeTokenKind.VARIABLE -> palette.variable
        CodeTokenKind.PUNCTUATION -> palette.punctuation
        CodeTokenKind.PLAIN -> null
    }

    /**
     * Highlights all lines of fenced code. A `diff`/`patch` info string uses the
     * line rules; unknown or absent languages render entirely in
     * [CodePalette.punctuation] (Body colour) with no token colours.
     */
    fun highlight(code: String, language: String?, palette: CodePalette): AnnotatedString {
        val family = languageFor(language)
        if (family == CodeLanguage.DIFF) return highlightDiff(code, palette)
        return buildAnnotatedString {
            if (family == CodeLanguage.PLAIN) {
                val start = length
                append(code)
                if (length > start) addStyle(SpanStyle(color = palette.punctuation), start, length)
                return@buildAnnotatedString
            }
            val lines = code.split('\n')
            lines.forEachIndexed { index, line ->
                if (index > 0) append('\n')
                for (token in tokenizeLine(line, family)) {
                    val start = length
                    append(token.text)
                    val color = colorFor(token.kind, palette)
                    if (color != null) addStyle(SpanStyle(color = color), start, length)
                }
            }
        }
    }

    /**
     * Highlights each logical source line separately, returning one entry per
     * `\n`-separated line in [code]. The Markdown code block renders one row
     * per entry so the line-number gutter follows logical source lines: a line
     * that soft-wraps onto continuation rows still owns exactly one number,
     * and blank or very long lines keep their positions in the sequence.
     * Highlighting is line-local (the same token rules as [highlight] and
     * [highlightDiff]), so splitting first never changes token colours.
     */
    fun highlightLines(code: String, language: String?, palette: CodePalette): List<AnnotatedString> =
        code.split('\n').map { line -> highlight(line, language, palette) }

    /**
     * True when [text] is a unified diff: the first non-blank line starts with
     * `diff --git`, or a `--- ` line is followed by a `+++ ` line and the text
     * has at least one `@@` hunk header. Shared with the tool-output path.
     */
    fun isUnifiedDiff(text: String): Boolean {
        val lines = text.replace("\r\n", "\n").split('\n')
        val firstNonBlank = lines.firstOrNull { it.isNotBlank() } ?: return false
        if (firstNonBlank.trimStart().startsWith("diff --git")) return true
        val minusIndex = lines.indexOfFirst { it.startsWith("--- ") }
        if (minusIndex < 0) return false
        val plusAfter = lines.drop(minusIndex + 1).any { it.startsWith("+++ ") }
        val hunk = lines.any { it.startsWith("@@") }
        return plusAfter && hunk
    }

    /** Classifies one unified-diff line; file headers win over the `+`/`-` rules. */
    fun diffKind(line: String): DiffLineKind = when {
        line.startsWith("diff --git") ||
            line.startsWith("index ") ||
            line.startsWith("--- ") ||
            line.startsWith("+++ ") -> DiffLineKind.HEADER

        line.startsWith("@@") -> DiffLineKind.HUNK
        line.startsWith("+") -> DiffLineKind.ADDED
        line.startsWith("-") -> DiffLineKind.REMOVED
        else -> DiffLineKind.CONTEXT
    }

    private fun diffColor(kind: DiffLineKind, palette: CodePalette): Color = when (kind) {
        DiffLineKind.HEADER -> palette.subtle
        DiffLineKind.HUNK -> palette.accent
        DiffLineKind.ADDED -> palette.success
        DiffLineKind.REMOVED -> palette.error
        DiffLineKind.CONTEXT -> palette.punctuation
    }

    /** Highlights a unified diff line by line: no background fills, whole line in its role colour. */
    fun highlightDiff(code: String, palette: CodePalette): AnnotatedString = buildAnnotatedString {
        code.split('\n').forEachIndexed { index, line ->
            if (index > 0) append('\n')
            val start = length
            append(line)
            if (line.isNotEmpty()) {
                addStyle(SpanStyle(color = diffColor(diffKind(line), palette)), start, length)
            }
        }
    }
}
