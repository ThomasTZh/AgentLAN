package dev.agentlan.mobile.net

/** A file that has been saved successfully into Android's Downloads collection. */
data class DownloadedFile(
    /** Actual display name after duplicate resolution / MediaStore renaming. */
    val displayName: String,
    val sizeBytes: Long,
    /** User-visible location label; MediaStore downloads live in "Downloads". */
    val location: String = "Downloads",
)

/** Response metadata used by a download sink when opening the destination. */
data class DownloadFileInfo(
    /** Preferred filename from Content-Disposition or the link basename, already sanitized. */
    val filename: String,
    val contentType: String?,
    /** Exact Content-Length when the host sent one; null for an unknown-length stream. */
    val contentLength: Long?,
)

/**
 * Destination for streamed download bytes. Implementations (MediaStore on
 * Android, in-memory fakes in tests) must create no visible file until
 * [commit]; [abort] removes any pending destination after cancellation or an
 * error.
 */
interface DownloadSink {
    fun write(buffer: ByteArray, offset: Int, count: Int)
    fun commit(sizeBytes: Long): DownloadedFile
    fun abort()
}

/** Opens the destination after a 200 response has been validated. */
fun interface DownloadSinkFactory {
    fun open(info: DownloadFileInfo): DownloadSink
}

/** Outcome of one authenticated host-file download. */
data class DownloadResult(
    val saved: DownloadedFile? = null,
    val unauthorized: Boolean = false,
    val notSupported: Boolean = false,
    val errorCode: String? = null,
    val error: String? = null,
) {
    val ok: Boolean get() = saved != null
}
