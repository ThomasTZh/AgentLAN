package dev.agentlan.mobile.ui.scanner

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import dev.agentlan.mobile.scanner.QrDecoder

/**
 * Decodes a QR code from an image picked through the system picker (a screenshot,
 * gallery photo or saved pairing PNG).
 *
 * ImageDecoder hands back hardware-backed bitmaps by default, and those cannot be
 * scaled or read with `Bitmap.getPixels()`. Request a software allocator up front;
 * [QrDecoder.decodeBitmap] also copies any hardware bitmap it receives, so both the
 * direct bitmap path and this picker path stay readable on API 29+.
 */
internal object GalleryQrDecoder {
    fun decode(contentResolver: ContentResolver, uri: Uri): String? {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val max = 1600
            val scale = minOf(1f, max.toFloat() / maxOf(info.size.width, info.size.height).toFloat())
            if (scale < 1f) {
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1),
                )
            }
            decoder.isMutableRequired = false
        }
        return try {
            QrDecoder.decodeBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}
