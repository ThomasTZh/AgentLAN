package dev.agentlan.mobile.net

/** A validated local-file link from a chat answer. */
data class LocalFileLink(
    /** Decoded absolute path on the host account's filesystem. */
    val hostPath: String,
    /** Suggested filename (decoded basename), used for the dialog and Downloads entry. */
    val displayName: String,
    /** Original link URL exactly as written in the Markdown answer. */
    val rawUrl: String,
)

/** Classification of a Markdown link target. */
sealed interface HostLinkTarget {
    /** Absolute host filesystem path or valid local file:// URI. */
    data class LocalFile(val link: LocalFileLink) : HostLinkTarget

    /** Looks like a local path/file URI but is invalid; handled without opening a browser. */
    data class InvalidLocal(val rawUrl: String, val message: String) : HostLinkTarget

    /** External URL, anchor or anything else: preserve the previous opening behavior. */
    data object External : HostLinkTarget
}

/**
 * Pure classification of chat-answer links for local host file downloads.
 *
 * Only absolute filesystem paths (`/home/.../report.pdf`) and `file://` URIs
 * are local downloads. http(s), mailto, relative links, anchors and plain text
 * stay external/untouched. Percent-encoded spaces and unicode are decoded to
 * the host filesystem path; the original link is never passed as credentials
 * or opened in a browser when it is local.
 */
object HostFileLinks {
    private const val MAX_PATH_LENGTH = 4096

    fun classify(rawUrl: String): HostLinkTarget {
        val url = rawUrl.trim()
        if (url.isEmpty()) return HostLinkTarget.External
        if (url.startsWith("file:", ignoreCase = true)) {
            if (url.length > MAX_PATH_LENGTH) {
                return HostLinkTarget.InvalidLocal(url, "That file link is too long.")
            }
            val rawPath = fileUriPath(url)
                ?: return HostLinkTarget.InvalidLocal(
                    url,
                    "That file link is not a valid local file:// path.",
                )
            return localTarget(url, rawPath)
        }
        if (!url.startsWith("/") || url.startsWith("//")) return HostLinkTarget.External
        if (url.length > MAX_PATH_LENGTH) {
            return HostLinkTarget.InvalidLocal(url, "That file path is too long.")
        }
        return localTarget(url, url)
    }

    private fun localTarget(rawUrl: String, encodedPath: String): HostLinkTarget {
        val path = DownloadNames.percentDecode(encodedPath)
        if (path.isEmpty() || !path.startsWith("/") || path.any { it == '\u0000' }) {
            return HostLinkTarget.InvalidLocal(rawUrl, "That file link is not an absolute host path.")
        }
        val base = path.trimEnd('/').substringAfterLast('/')
        val name = DownloadNames.sanitize(base)
        return HostLinkTarget.LocalFile(LocalFileLink(hostPath = path, displayName = name, rawUrl = rawUrl))
    }

    private fun fileUriPath(url: String): String? {
        if (!url.startsWith("file://", ignoreCase = true)) return null
        val rest = url.substring("file://".length)
        return when {
            rest.startsWith("/") -> rest
            rest.startsWith("localhost/", ignoreCase = true) -> rest.substring("localhost".length)
            else -> null
        }
    }
}
