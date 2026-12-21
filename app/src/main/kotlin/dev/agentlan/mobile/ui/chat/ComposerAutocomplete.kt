package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.text.TextRange
import dev.agentlan.mobile.proto.AutocompleteCandidate

/** The active `/` token before the caret: its raw query text and caret offset. */
data class ComposerAutocompleteQuery(
    val query: String,
    val caret: Int,
)

/** Result of replacing the active `/query` token with a candidate's insert text. */
data class ComposerAutocompleteEdit(
    val text: String,
    val selection: TextRange,
)

/**
 * Result of fetching `/` autocomplete candidates for the composer.
 * [error] is null on success; an empty [candidates] list is a valid no-match
 * or empty-catalog result, not an error.
 */
data class AutocompleteFetchResult(
    val candidates: List<AutocompleteCandidate> = emptyList(),
    val error: String? = null,
)

/**
 * Pure client-side `/` autocomplete rules (docs/host-protocol.md 8.10/9.13).
 *
 * The composer opens candidates only while the draft starts with `/` at
 * character 0 and the caret is inside that first token. The query is the raw
 * text between `/` and the caret, so moving the caret into the token narrows
 * it and whitespace/newline after the token ends the menu. Selecting a
 * candidate replaces the leading `/query` span (characters 0 until the caret)
 * with [AutocompleteCandidate.insertText], including its trailing space, and
 * puts the caret after it while preserving everything after the caret.
 */
object ComposerAutocomplete {
    const val TRIGGER: Char = '/'
    const val MAX_QUERY_CHARS: Int = 256

    /**
     * Returns the active query when [selection] is a collapsed caret in the
     * first `/` token of [text], otherwise null. Queries longer than the wire
     * limit are not sent, so the menu stays closed for them.
     */
    fun activeQuery(text: String, selection: TextRange): ComposerAutocompleteQuery? {
        if (text.isEmpty() || text[0] != TRIGGER) return null
        if (!selection.collapsed) return null
        val caret = selection.start
        if (caret < 1) return null
        var tokenEnd = 1
        while (tokenEnd < text.length && !text[tokenEnd].isWhitespace()) tokenEnd += 1
        if (caret > tokenEnd) return null
        val query = text.substring(1, caret)
        if (query.length > MAX_QUERY_CHARS) return null
        return ComposerAutocompleteQuery(query = query, caret = caret)
    }

    /**
     * Replaces the active `/query` span with [insertText]. Returns null when
     * there is no active token or [insertText] is blank (for example a broken
     * host candidate), so the draft is never silently damaged.
     */
    fun insert(text: String, selection: TextRange, insertText: String): ComposerAutocompleteEdit? {
        val active = activeQuery(text, selection) ?: return null
        if (insertText.isEmpty()) return null
        return ComposerAutocompleteEdit(
            text = insertText + text.substring(active.caret),
            selection = TextRange(insertText.length),
        )
    }
}
