package dev.agentlan.mobile.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatDownloadFormatTest {

    @Test
    fun formatsBytesForProgressAndSuccessText() {
        assertEquals("0 B", formatDownloadSize(0))
        assertEquals("0 B", formatDownloadSize(-5))
        assertEquals("512 B", formatDownloadSize(512))
        assertEquals("1023 B", formatDownloadSize(1023))
        assertEquals("1.0 KB", formatDownloadSize(1024))
        assertEquals("1.5 KB", formatDownloadSize(1536))
        assertEquals("1.0 MB", formatDownloadSize(1024L * 1024L))
        assertEquals("2.5 MB", formatDownloadSize(2_621_440L))
        assertEquals("1.00 GB", formatDownloadSize(1024L * 1024L * 1024L))
        assertEquals("2.50 GB", formatDownloadSize(2_684_354_560L))
    }
}
