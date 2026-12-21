package dev.agentlan.mobile.net

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.io.OutputStream

/**
 * Saves downloaded host files into Android's default Downloads collection
 * through MediaStore (API 29+; AgentLAN's minSdk is 29), so completed files
 * appear in the OS Downloads app and are visible to other apps.
 *
 * - The row is inserted with IS_PENDING=1 and only becomes visible on commit.
 * - Cancellation / errors call [DownloadSink.abort], deleting the pending row.
 * - Duplicate names are resolved against existing Downloads entries
 *   (`report (1).pdf`, `report (2).pdf`, ...); MediaStore's own rename (if it
 *   changes DISPLAY_NAME on insert) is read back and reported.
 * - Unicode and spaces are preserved by [DownloadNames.sanitize].
 */
class MediaStoreDownloadSinkFactory(private val context: Context) : DownloadSinkFactory {
    override fun open(info: DownloadFileInfo): DownloadSink {
        val resolver = context.applicationContext.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val displayName = uniqueDisplayName(resolver, info.filename)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(
                MediaStore.Downloads.MIME_TYPE,
                info.contentType?.takeIf { it.isNotBlank() } ?: "application/octet-stream",
            )
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Android Downloads did not accept the new file.")
        val output = try {
            resolver.openOutputStream(uri, "w")
                ?: throw IOException("Android Downloads did not open the new file.")
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        return MediaStoreSink(
            resolver = resolver,
            uri = uri,
            output = output,
            requestedName = displayName,
        )
    }

    private fun uniqueDisplayName(resolver: ContentResolver, desired: String): String {
        val base = DownloadNames.sanitize(desired)
        val taken = mutableSetOf<String>()
        var candidate = DownloadNames.uniqueName(base, taken)
        var attempts = 0
        while (attempts < 9999 && downloadNameExists(resolver, candidate)) {
            taken += candidate
            candidate = DownloadNames.uniqueName(base, taken)
            attempts++
        }
        return candidate
    }

    private fun downloadNameExists(resolver: ContentResolver, displayName: String): Boolean =
        runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                arrayOf(displayName),
                null,
            )?.use { cursor -> cursor.moveToFirst() } ?: false
        }.getOrDefault(false)

    private class MediaStoreSink(
        private val resolver: ContentResolver,
        private val uri: Uri,
        private val output: OutputStream,
        private val requestedName: String,
    ) : DownloadSink {
        private var finished = false

        override fun write(buffer: ByteArray, offset: Int, count: Int) {
            if (finished) throw IOException("The download was already finished.")
            output.write(buffer, offset, count)
        }

        override fun commit(sizeBytes: Long): DownloadedFile {
            if (finished) throw IOException("The download was already finished.")
            try {
                output.flush()
                output.close()
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, values, null, null)
                val actualName = queryDisplayName(resolver, uri) ?: requestedName
                finished = true
                return DownloadedFile(
                    displayName = actualName,
                    sizeBytes = sizeBytes,
                    location = "Downloads",
                )
            } catch (error: Exception) {
                finished = true
                runCatching { output.close() }
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
        }

        override fun abort() {
            if (finished) return
            finished = true
            runCatching { output.close() }
            runCatching { resolver.delete(uri, null, null) }
        }
    }

}

private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
    resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            cursor.getString(0)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
}.getOrNull()
