package dev.agentlan.mobile.scanner

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QrDecoderTest {

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    private fun qrPixels(text: String, size: Int = 320): Pair<IntArray, Int> {
        val hints = mapOf(EncodeHintType.MARGIN to 4)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[y * width + x] = if (matrix.get(x, y)) black else white
            }
        }
        return pixels to width
    }

    private fun luminance(pixels: IntArray): ByteArray = ByteArray(pixels.size) { index ->
        val pixel = pixels[index]
        val r = (pixel shr 16) and 0xff
        val g = (pixel shr 8) and 0xff
        val b = pixel and 0xff
        ((r * 299 + g * 587 + b * 114) / 1000).toByte()
    }

    @Test
    fun decodesAPairingUriFromRgbPixels() {
        val payload = "agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=Desk%20DSH"
        val (pixels, width) = qrPixels(payload)
        assertEquals(payload, QrDecoder.decodeRgb(width, pixels.size / width, pixels))
    }

    @Test
    fun decodesEachSupportedRotationFromLuminance() {
        val payload = "agentlan://pair?v=1&host=fd00::5&port=7691&pin=000123&harness=pi&name=Desk+Pi"
        val (pixels, width) = qrPixels(payload)
        val height = pixels.size / width
        val data = luminance(pixels)
        assertEquals(payload, QrDecoder.decodeLuminance(data, width, height))

        for (degrees in listOf(90, 180, 270, 450)) {
            val rotated = QrDecoder.rotateLuminance(data, width, height, degrees)
            if (degrees % 180 != 0) {
                assertEquals(height, rotated.width)
                assertEquals(width, rotated.height)
            } else {
                assertEquals(width, rotated.width)
                assertEquals(height, rotated.height)
            }
            assertEquals(
                "rotation $degrees should stay decodable",
                payload,
                QrDecoder.decodeLuminance(rotated.data, rotated.width, rotated.height),
            )
        }
    }

    @Test
    fun rotationZeroKeepsDataAndDimensions() {
        val data = ByteArray(6) { it.toByte() }
        val rotated = QrDecoder.rotateLuminance(data, 3, 2, 0)
        assertEquals(3, rotated.width)
        assertEquals(2, rotated.height)
        assertEquals(data.toList(), rotated.data.toList())
        val full = QrDecoder.rotateLuminance(data, 3, 2, 360)
        assertEquals(3, full.width)
        assertEquals(2, full.height)
    }

    @Test
    fun rejectsInvalidDimensionsAndNonQrInput() {
        assertNull(QrDecoder.decodeRgb(0, 0, IntArray(0)))
        assertNull(QrDecoder.decodeRgb(10, 10, IntArray(5)))
        assertNull(QrDecoder.decodeLuminance(ByteArray(0), 0, 0))
        assertNull(QrDecoder.decodeLuminance(ByteArray(9), 10, 10))

        val noisePixels = IntArray(300 * 300) { index ->
            // Deterministic pseudo-noise: no finder patterns to find.
            val value = (index * 2654435761L ushr 13).toInt() and 0xff
            (0xFF shl 24) or (value shl 16) or ((value xor 0x55) shl 8) or (value xor 0xAA)
        }
        assertNull(QrDecoder.decodeRgb(300, 300, noisePixels))

        val blank = ByteArray(200 * 200) { 0xFF.toByte() }
        assertNull(QrDecoder.decodeLuminance(blank, 200, 200))
    }

    @Test
    fun decodesUriWithEncodedAmpersandAndUnicodeName() {
        val payload = "agentlan://pair?v=1&host=192.168.1.9&port=3083&pin=654321&harness=dsh&name=Lab%20%26%20B%C3%BCro"
        val (pixels, width) = qrPixels(payload, size = 420)
        assertNotNull(payload, QrDecoder.decodeRgb(width, pixels.size / width, pixels))
        assertEquals(payload, QrDecoder.decodeRgb(width, pixels.size / width, pixels))
    }
}
