package dev.agentlan.mobile.net

import java.io.ByteArrayOutputStream

/**
 * Pure filename helpers for host file downloads:
 * - parse the `Content-Disposition` filename / filename* values the host sends
 *   (spaces, unicode and quoted values safe);
 * - sanitize a display name before saving it in Android's Downloads collection;
 * - choose a non-clobbering duplicate name (`report (1).pdf`).
 */
object DownloadNames {
    private const val MAX_NAME_CODE_POINTS = 180

    /** Extracts the preferred download filename from a Content-Disposition header. */
    fun fromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val params = headerParameters(header)
        val extended = params.firstOrNull { it.first.equals("filename*", ignoreCase = true) }?.second
        val regular = params.firstOrNull { it.first.equals("filename", ignoreCase = true) }?.second
        val extendedDecoded = extended
            ?.let(::decodeExtendedFilename)
            ?.takeIf { it.isNotBlank() }
            ?.let(::sanitize)
            ?.takeIf { it.isNotBlank() }
        if (extendedDecoded != null) return extendedDecoded
        return regular?.let(::unquote)?.takeIf { it.isNotBlank() }?.let(::sanitize)?.takeIf { it.isNotBlank() }
    }

    /**
     * Makes a display name safe for MediaStore Downloads while preserving
     * unicode and spaces: strips directory components and control characters,
     * rejects dot/special-only names and limits the length.
     */
    fun sanitize(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString {
            var i = 0
            while (i < base.length) {
                val cp = base.codePointAt(i)
                val charCount = Character.charCount(cp)
                if (!Character.isISOControl(cp) && cp != 0) appendCodePoint(cp)
                i += charCount
            }
        }.trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return "download"
        val truncated = truncateCodePoints(cleaned, MAX_NAME_CODE_POINTS).trim()
        return truncated.ifEmpty { "download" }
    }

    /**
     * Returns [desired] when free, otherwise appends " (1)", " (2)", ... before
     * the extension. [existingNames] is compared case-insensitively.
     */
    fun uniqueName(desired: String, existingNames: Set<String>): String {
        val baseName = sanitize(desired)
        val taken = existingNames.mapTo(HashSet()) { it.lowercase() }
        if (baseName.lowercase() !in taken) return baseName
        val lastDot = baseName.lastIndexOf('.')
        val stem = if (lastDot > 0) baseName.substring(0, lastDot) else baseName
        val extension = if (lastDot > 0) baseName.substring(lastDot) else ""
        for (index in 1..9999) {
            val candidate = "$stem ($index)$extension"
            if (candidate.lowercase() !in taken) return candidate
        }
        return "$stem (copy)$extension"
    }

    /** Decodes valid %HH UTF-8 escapes; malformed or literal '%' stays literal. */
    internal fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val out = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val byte = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (byte != null) {
                    out.write(byte)
                    i += 3
                    continue
                }
            }
            val cp = value.codePointAt(i)
            val count = Character.charCount(cp)
            out.write(value.substring(i, i + count).toByteArray(Charsets.UTF_8))
            i += count
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun decodeExtendedFilename(raw: String): String? {
        var value = raw.trim()
        if (value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) {
            value = value.substring(1, value.length - 1)
        }
        val firstQuote = value.indexOf('\'')
        val secondQuote = if (firstQuote >= 0) value.indexOf('\'', firstQuote + 1) else -1
        if (firstQuote < 0 || secondQuote < 0) return null
        val charset = value.substring(0, firstQuote).trim()
        if (!charset.equals("UTF-8", ignoreCase = true) && !charset.equals("utf8", ignoreCase = true)) {
            return null
        }
        val encoded = value.substring(secondQuote + 1)
        return percentDecode(encoded)
    }

    private fun headerParameters(header: String): List<Pair<String, String>> {
        val params = mutableListOf<Pair<String, String>>()
        var i = 0
        val length = header.length
        // Skip the disposition type (e.g. "attachment") up to the first ';'.
        while (i < length && header[i] != ';') i++
        while (i < length) {
            if (header[i] == ';' || header[i].isWhitespace()) {
                i++
                continue
            }
            val nameStart = i
            while (i < length && header[i] != '=' && header[i] != ';') i++
            if (i >= length || header[i] == ';') {
                i++
                continue
            }
            val name = header.substring(nameStart, i).trim()
            i++ // '='
            while (i < length && header[i].isWhitespace()) i++
            val value: String
            if (i < length && header[i] == '"') {
                val start = i
                i++
                while (i < length) {
                    if (header[i] == '\\' && i + 1 < length) {
                        i += 2
                        continue
                    }
                    if (header[i] == '"') {
                        i++
                        break
                    }
                    i++
                }
                value = header.substring(start, i)
            } else {
                val start = i
                while (i < length && header[i] != ';') i++
                value = header.substring(start, i).trim()
            }
            if (name.isNotEmpty()) params.add(name to value)
            while (i < length && header[i] != ';') i++
        }
        return params
    }

    private fun unquote(raw: String): String {
        var value = raw.trim()
        if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length - 1)
        }
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                out.append(value[i + 1])
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun truncateCodePoints(value: String, maxCodePoints: Int): String {
        if (value.codePointCount(0, value.length) <= maxCodePoints) return value
        val end = value.offsetByCodePoints(0, maxCodePoints)
        return value.substring(0, end)
    }
}
