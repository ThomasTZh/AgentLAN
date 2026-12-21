package dev.agentlan.mobile.ui.chat

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure JVM tests for the `/` composer autocomplete trigger and insertion rules
 * (docs/host-protocol.md 8.10/9.13): only a leading `/` token with the caret
 * inside it opens the menu, whitespace/newline ends it, and selecting a
 * candidate replaces exactly the `/query` span before the caret while keeping
 * the rest of the draft.
 */
class ComposerAutocompleteTest {

    @Test
    fun leadingSlashWithCaretInsideTheFirstTokenReturnsTheRawQuery() {
        assertEquals(ComposerAutocompleteQuery("", 1), ComposerAutocomplete.activeQuery("/", TextRange(1)))
        assertEquals(ComposerAutocompleteQuery("c", 2), ComposerAutocomplete.activeQuery("/co", TextRange(2)))
        assertEquals(
            ComposerAutocompleteQuery("co", 3),
            ComposerAutocomplete.activeQuery("/co", TextRange(3)),
        )
        // The query is the text between `/` and the caret, never past the caret.
        assertEquals(
            ComposerAutocompleteQuery("c", 2),
            ComposerAutocomplete.activeQuery("/cod", TextRange(2)),
        )
        assertEquals(
            ComposerAutocompleteQuery("co", 3),
            ComposerAutocomplete.activeQuery("/co rest", TextRange(3)),
        )
    }

    @Test
    fun triggerRequiresSlashAtPositionZeroAndACollapsedCaretInsideTheToken() {
        assertNull(ComposerAutocomplete.activeQuery("", TextRange(0)))
        assertNull(ComposerAutocomplete.activeQuery("plain", TextRange(5)))
        assertNull(ComposerAutocomplete.activeQuery("/co", TextRange(0)))
        assertNull(ComposerAutocomplete.activeQuery(" /co", TextRange(2)))
        assertNull(ComposerAutocomplete.activeQuery("hi /co", TextRange(5)))
        assertNull(ComposerAutocomplete.activeQuery("/co", TextRange(1, 3)))
        assertNull(ComposerAutocomplete.activeQuery("/co", TextRange(4)))
    }

    @Test
    fun whitespaceAndNewlinesEndTheMenuAndNeverBecomePartOfTheQuery() {
        assertNull(ComposerAutocomplete.activeQuery("/co rest", TextRange(4)))
        assertNull(ComposerAutocomplete.activeQuery("/co rest", TextRange(7)))
        assertNull(ComposerAutocomplete.activeQuery("/co\nargs", TextRange(4)))
        assertNull(ComposerAutocomplete.activeQuery("/co\targs", TextRange(4)))
        // A whitespace right after `/` ends the token, but the caret may still
        // sit inside the empty token before it.
        assertEquals(
            ComposerAutocompleteQuery("", 1),
            ComposerAutocomplete.activeQuery("/ rest", TextRange(1)),
        )
        assertNull(ComposerAutocomplete.activeQuery("/ rest", TextRange(2)))
    }

    @Test
    fun queriesLongerThanTheWireLimitDoNotOpenOrSend() {
        val maxQuery = "a".repeat(ComposerAutocomplete.MAX_QUERY_CHARS)
        assertEquals(
            ComposerAutocompleteQuery(maxQuery, maxQuery.length + 1),
            ComposerAutocomplete.activeQuery("/$maxQuery", TextRange(maxQuery.length + 1)),
        )
        val tooLong = "a".repeat(ComposerAutocomplete.MAX_QUERY_CHARS + 1)
        assertNull(ComposerAutocomplete.activeQuery("/$tooLong", TextRange(tooLong.length + 1)))
    }

    @Test
    fun insertReplacesOnlyTheQuerySpanAndPlacesTheCaretAfterInsertText() {
        assertEquals(
            ComposerAutocompleteEdit("/code-review ", TextRange(13)),
            ComposerAutocomplete.insert("/co", TextRange(3), "/code-review "),
        )
        assertEquals(
            ComposerAutocompleteEdit("/brainstorm ", TextRange(12)),
            ComposerAutocomplete.insert("/", TextRange(1), "/brainstorm "),
        )
        // Everything after the caret is preserved verbatim, including the
        // whitespace that ended the first token.
        assertEquals(
            ComposerAutocompleteEdit("/code-review  rest", TextRange(13)),
            ComposerAutocomplete.insert("/co rest", TextRange(3), "/code-review "),
        )
        // A caret in the middle of the token replaces only the text before it.
        assertEquals(
            ComposerAutocompleteEdit("/code-review d rest", TextRange(13)),
            ComposerAutocomplete.insert("/cod rest", TextRange(3), "/code-review "),
        )
        assertEquals(
            ComposerAutocompleteEdit("/x co", TextRange(3)),
            ComposerAutocomplete.insert("/co", TextRange(1), "/x "),
        )
    }

    @Test
    fun insertRefusesInactiveTokensAndBlankInsertText() {
        assertNull(ComposerAutocomplete.insert("plain", TextRange(5), "/code-review "))
        assertNull(ComposerAutocomplete.insert("/co rest", TextRange(4), "/code-review "))
        assertNull(ComposerAutocomplete.insert("/co", TextRange(3), ""))
    }
}
