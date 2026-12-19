package dev.agentlan.mobile.ui.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BarcodeFormat
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Regression coverage for the "Pick an image" pairing path: the image is decoded
 * through ImageDecoder exactly like the scanner screen does, so a hardware-bitmap
 * regression fails here instead of only on a device with the gallery picker.
 */
@RunWith(AndroidJUnit4::class)
class GalleryQrDecoderTest {
    @Test
    fun decodesAPairingQrCodeFromAnImageFile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val payload = "agentlan://pair?v=1&host=192.168.0.20&port=3083&pin=123456&harness=dsh"
        val file = File(context.cacheDir, "gallery-pairing-qr.png")
        try {
            writeQrPng(QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 640, 640), file)
            assertEquals(payload, GalleryQrDecoder.decode(context.contentResolver, Uri.fromFile(file)))
        } finally {
            file.delete()
        }
    }

    private fun writeQrPng(matrix: BitMatrix, file: File) {
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[y * width + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            FileOutputStream(file).use { out ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally {
            bitmap.recycle()
        }
    }
}
