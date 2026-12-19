package dev.agentlan.mobile.scanner

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * QR decoding kept independent of the camera so the decoding path can be unit
 * tested on the JVM. Only QR codes are accepted; the scanner is used solely
 * for AgentLAN pairing codes.
 */
object QrDecoder {
    private val hints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
    )

    data class Luminance(val data: ByteArray, val width: Int, val height: Int)

    /** Decodes a CameraX YUV_420_888 analysis frame (luminance plane only). */
    fun decodeYuvImage(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (rowStride <= 0 || pixelStride <= 0) return null
        val data = ByteArray(width * height)
        val row = ByteArray(rowStride)
        var offset = 0
        for (y in 0 until height) {
            val position = y * rowStride
            if (position >= buffer.limit()) break
            buffer.position(position)
            val length = minOf(rowStride, buffer.remaining())
            buffer.get(row, 0, length)
            for (x in 0 until width) {
                val index = x * pixelStride
                if (index < length) data[offset + x] = row[index]
            }
            offset += width
        }
        val rotated = rotateLuminance(data, width, height, image.imageInfo.rotationDegrees)
        return decodeLuminance(rotated.data, rotated.width, rotated.height)
    }

    /** Decodes a bitmap picked from the gallery or a screenshot. */
    fun decodeBitmap(bitmap: Bitmap): String? {
        // Hardware bitmaps (ImageDecoder's default) cannot be scaled or read pixel by
        // pixel; copy those to software memory so any caller can pass one safely.
        val software = if (bitmap.config == Bitmap.Config.HARDWARE) {
            runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null
        } else {
            bitmap
        }
        return try {
            val max = 1600
            val scale = minOf(1f, max.toFloat() / maxOf(software.width, software.height).toFloat())
            val target = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    software,
                    (software.width * scale).toInt().coerceAtLeast(1),
                    (software.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                software
            }
            try {
                val width = target.width
                val height = target.height
                val pixels = IntArray(width * height)
                target.getPixels(pixels, 0, width, 0, 0, width, height)
                decodeRgb(width, height, pixels)
            } finally {
                if (target !== software) target.recycle()
            }
        } finally {
            if (software !== bitmap) software.recycle()
        }
    }

    /** ARGB pixels to text, with no Android dependencies. */
    fun decodeRgb(width: Int, height: Int, pixels: IntArray): String? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        return runCatching {
            val source = RGBLuminanceSource(width, height, pixels)
            decodeBinary(BinaryBitmap(HybridBinarizer(source)))
        }.getOrNull()
    }

    /** Raw luminance plane to text, with no Android dependencies. */
    internal fun decodeLuminance(data: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || data.size < width * height) return null
        return runCatching {
            val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
            decodeBinary(BinaryBitmap(HybridBinarizer(source)))
        }.getOrNull()
    }

    private fun decodeBinary(bitmap: BinaryBitmap): String? {
        val reader = MultiFormatReader()
        return try {
            reader.setHints(hints)
            reader.decode(bitmap).text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    internal fun rotateLuminance(data: ByteArray, width: Int, height: Int, degrees: Int): Luminance {
        if (data.size < width * height) return Luminance(data, width, height)
        return when (((degrees % 360) + 360) % 360) {
            90 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        out[x * height + (height - 1 - y)] = data[y * width + x]
                    }
                }
                Luminance(out, height, width)
            }

            180 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        out[(height - 1 - y) * width + (width - 1 - x)] = data[y * width + x]
                    }
                }
                Luminance(out, width, height)
            }

            270 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        out[(width - 1 - x) * height + y] = data[y * width + x]
                    }
                }
                Luminance(out, height, width)
            }

            else -> Luminance(data, width, height)
        }
    }
}
