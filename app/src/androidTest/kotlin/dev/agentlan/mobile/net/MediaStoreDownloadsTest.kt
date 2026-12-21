package dev.agentlan.mobile.net

import android.content.ContentUris
import android.content.ContentResolver
import android.content.Context
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device test for the MediaStore Downloads sink: a completed download appears
 * as a visible Downloads row with the exact bytes, unicode/space names are
 * preserved, duplicate names do not clobber each other, and an aborted
 * (cancelled/failed) pending download leaves no visible row behind.
 */
@RunWith(AndroidJUnit4::class)
class MediaStoreDownloadsTest {

    private data class Row(val id: Long, val relativePath: String?, val pending: Int)

    private fun queryRow(resolver: ContentResolver, displayName: String): Row? =
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.RELATIVE_PATH,
                MediaStore.Downloads.IS_PENDING,
            ),
            "${MediaStore.Downloads.DISPLAY_NAME} = ?",
            arrayOf(displayName),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            Row(
                id = cursor.getLong(0),
                relativePath = cursor.getString(1),
                pending = cursor.getInt(2),
            )
        }

    @Test
    fun savesIntoDownloadsWithUnicodeNameDuplicateSuffixAndAbortCleanup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val prefix = "agentlan-test-${System.currentTimeMillis()}-"
        val unicodeName = prefix + "résumé final.txt"
        val factory = MediaStoreDownloadSinkFactory(context)
        try {
            val firstBytes = "hello download".toByteArray()
            val firstSink = factory.open(
                DownloadFileInfo(
                    filename = unicodeName,
                    contentType = "text/plain",
                    contentLength = firstBytes.size.toLong(),
                ),
            )
            firstSink.write(firstBytes, 0, firstBytes.size)
            val firstSaved = firstSink.commit(firstBytes.size.toLong())
            assertEquals(unicodeName, firstSaved.displayName)
            assertEquals(firstBytes.size.toLong(), firstSaved.sizeBytes)
            assertEquals("Downloads", firstSaved.location)

            val firstRow = queryRow(resolver, firstSaved.displayName)
            assertNotNull("downloaded file must appear in MediaStore Downloads", firstRow)
            assertEquals("visible after commit (IS_PENDING=0)", 0, firstRow!!.pending)
            assertTrue(
                "saved under Downloads: ${firstRow.relativePath}",
                firstRow.relativePath.orEmpty().trimEnd('/').endsWith("Download"),
            )
            val firstRead = resolver.openInputStream(
                ContentUris.withAppendedId(collection, firstRow.id),
            )!!.use { it.readBytes() }
            assertArrayEquals(firstBytes, firstRead)

            val secondBytes = "second download".toByteArray()
            val secondSink = factory.open(
                DownloadFileInfo(
                    filename = unicodeName,
                    contentType = "text/plain",
                    contentLength = secondBytes.size.toLong(),
                ),
            )
            secondSink.write(secondBytes, 0, secondBytes.size)
            val secondSaved = secondSink.commit(secondBytes.size.toLong())
            assertNotEquals("duplicate names must not overwrite or share a row", firstSaved.displayName, secondSaved.displayName)
            assertTrue(
                "duplicate should get a numbered suffix: ${secondSaved.displayName}",
                secondSaved.displayName.contains(" (1)"),
            )
            assertTrue(secondSaved.displayName.startsWith(prefix))
            val secondRow = queryRow(resolver, secondSaved.displayName)
            assertNotNull("renamed duplicate must exist in Downloads", secondRow)
            assertEquals(0, secondRow!!.pending)
            val secondRead = resolver.openInputStream(
                ContentUris.withAppendedId(collection, secondRow.id),
            )!!.use { it.readBytes() }
            assertArrayEquals(secondBytes, secondRead)

            // Cancellation/error path: abort removes the pending row.
            val abortedName = prefix + "aborted.txt"
            val abortedSink = factory.open(
                DownloadFileInfo(
                    filename = abortedName,
                    contentType = "text/plain",
                    contentLength = 100,
                ),
            )
            abortedSink.write("partial".toByteArray(), 0, 7)
            abortedSink.abort()
            assertNull("aborted pending download must not remain in Downloads", queryRow(resolver, abortedName))
        } finally {
            resolver.delete(
                collection,
                "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
                arrayOf("$prefix%"),
            )
        }
    }
}
