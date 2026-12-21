package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.net.DownloadedFile
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.net.LocalFileLink
import java.util.Locale

/** Downloads one validated local-file link into Android's Downloads collection. */
fun interface ChatDownloader {
    suspend fun download(
        link: LocalFileLink,
        onProgress: (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
    ): HostResult<DownloadedFile>
}

/** User-visible phase of the one active file-download dialog in a chat. */
enum class DownloadStatus {
    /** Confirmation dialog: filename/path shown; nothing has been requested yet. */
    CONFIRM,

    /** Offline / unsupported host or invalid local path: informational dialog, no request. */
    UNAVAILABLE,

    /** Stream is in progress; Cancel aborts it and deletes any pending file. */
    DOWNLOADING,

    /** File is committed to Downloads; Done dismisses. */
    SUCCESS,

    /** Host or local save error; Close dismisses. */
    FAILED,
}

/**
 * State of the chat's file-download dialog. `link` is null for an invalid
 * local link; `path` is the decoded host path (or raw invalid link) shown in
 * the dialog and `displayName` the suggested filename.
 */
data class ChatDownloadUiState(
    val link: LocalFileLink? = null,
    val displayName: String,
    val path: String,
    val status: DownloadStatus = DownloadStatus.CONFIRM,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long? = null,
    val savedName: String? = null,
    val savedSizeBytes: Long? = null,
    val message: String? = null,
)

/** Human-readable byte size for download progress/result text. */
fun formatDownloadSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
    }
}
