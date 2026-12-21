package dev.agentlan.mobile.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNamesTest {

    @Test
    fun contentDispositionPrefersTheUtf8ExtendedFilenameForSpacesAndUnicode() {
        assertEquals(
            "résumé final.pdf",
            DownloadNames.fromContentDisposition(
                "attachment; filename=\"resume final.pdf\"; filename*=UTF-8''r%C3%A9sum%C3%A9%20final.pdf",
            ),
        )
        assertEquals(
            "my report — Q4.txt",
            DownloadNames.fromContentDisposition(
                "attachment; filename=\"my report _ Q4.txt\"; filename*=utf-8''my%20report%20%E2%80%94%20Q4.txt",
            ),
        )
        assertEquals(
            "a+b#c.pdf",
            DownloadNames.fromContentDisposition("attachment; filename*=UTF-8''a+b%23c.pdf"),
        )
    }

    @Test
    fun contentDispositionFallsBackToQuotedFilenameAndHandlesEscapes() {
        assertEquals("report.txt", DownloadNames.fromContentDisposition("attachment; filename=\"report.txt\""))
        assertEquals("a\"b.txt", DownloadNames.fromContentDisposition("attachment; filename=\"a\\\"b.txt\""))
        assertEquals("plain.txt", DownloadNames.fromContentDisposition("attachment; filename=plain.txt"))
        assertNull(DownloadNames.fromContentDisposition(null))
        assertNull(DownloadNames.fromContentDisposition(""))
        assertNull(DownloadNames.fromContentDisposition("attachment"))
        // Unsupported extended charset falls back to the ASCII filename.
        assertEquals(
            "fallback.txt",
            DownloadNames.fromContentDisposition(
                "attachment; filename=\"fallback.txt\"; filename*=ISO-8859-1''caf%E9.txt",
            ),
        )
        // Empty values are ignored rather than becoming a bogus "download" preference.
        assertEquals(
            "real.txt",
            DownloadNames.fromContentDisposition("attachment; filename=\"real.txt\"; filename*=UTF-8''"),
        )
        assertNull(DownloadNames.fromContentDisposition("attachment; filename*=UTF-8''"))
    }

    @Test
    fun sanitizeKeepsUnicodeAndSpacesButDropsPathsAndControlCharacters() {
        assertEquals("report final.pdf", DownloadNames.sanitize("report final.pdf"))
        assertEquals("résumé 2026.pdf", DownloadNames.sanitize("résumé 2026.pdf"))
        assertEquals("note.txt", DownloadNames.sanitize("/home/user/notes/note.txt"))
        assertEquals("note.txt", DownloadNames.sanitize("C:\\Users\\tom\\note.txt"))
        assertEquals("ab.txt", DownloadNames.sanitize("a\u0000b\n.txt"))
        assertEquals("download", DownloadNames.sanitize(""))
        assertEquals("download", DownloadNames.sanitize("."))
        assertEquals("download", DownloadNames.sanitize(".."))
        assertEquals("download", DownloadNames.sanitize("/home/user/"))
    }

    @Test
    fun sanitizeBoundsVeryLongNamesByCodePointsWithoutSplittingEmoji() {
        val longName = "a".repeat(179) + "😀" + "tail.pdf"
        val sanitized = DownloadNames.sanitize(longName)
        assertEquals(180, sanitized.codePointCount(0, sanitized.length))
        assertTrue(sanitized.startsWith("a".repeat(179) + "😀"))
        assertFalse(sanitized.contains("tail"))
    }

    @Test
    fun uniqueNameAppendsIncreasingNumbersBeforeTheExtension() {
        assertEquals("report.pdf", DownloadNames.uniqueName("report.pdf", emptySet()))
        assertEquals("report (1).pdf", DownloadNames.uniqueName("report.pdf", setOf("report.pdf")))
        assertEquals(
            "report (2).pdf",
            DownloadNames.uniqueName("report.pdf", setOf("report.pdf", "report (1).pdf")),
        )
        assertEquals(
            "REPORT (3).PDF",
            DownloadNames.uniqueName("REPORT.PDF", setOf("report.pdf", "Report (1).pdf", "report (2).PDF")),
        )
        assertEquals("notes (1)", DownloadNames.uniqueName("notes", setOf("notes")))
        assertEquals("archive.tar (1).gz", DownloadNames.uniqueName("archive.tar.gz", setOf("archive.tar.gz")))
        assertEquals("résumé (1).pdf", DownloadNames.uniqueName("résumé.pdf", setOf("résumé.pdf")))
        assertEquals("my report (1).pdf", DownloadNames.uniqueName("my report.pdf", setOf("My Report.pdf")))
        assertEquals(".env (1)", DownloadNames.uniqueName(".env", setOf(".env")))
    }

    @Test
    fun uniqueNameSanitizesBeforeResolvingDuplicates() {
        assertEquals(
            "note (1).txt",
            DownloadNames.uniqueName("/home/tom/note.txt", setOf("note.txt")),
        )
        assertEquals("download (1)", DownloadNames.uniqueName("..", setOf("download")))
    }

    @Test
    fun percentDecodeHandlesUtf8EscapesAndKeepsLiteralPlusAndMalformedPercent() {
        assertEquals("My Report.pdf", DownloadNames.percentDecode("My%20Report.pdf"))
        assertEquals("résumé — final.pdf", DownloadNames.percentDecode("r%C3%A9sum%C3%A9%20%E2%80%94%20final.pdf"))
        assertEquals("a+b#c", DownloadNames.percentDecode("a+b%23c"))
        assertEquals("100%ZZ", DownloadNames.percentDecode("100%ZZ"))
        assertEquals("100%", DownloadNames.percentDecode("100%"))
    }
}
