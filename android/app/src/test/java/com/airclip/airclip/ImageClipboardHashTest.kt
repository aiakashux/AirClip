package com.airclip.airclip

import android.graphics.Bitmap
import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ImageClipboardHashTest {
    @Test
    fun `same image with different PNG metadata has one content hash`() {
        val bitmap = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
        for (y in 0 until 120) for (x in 0 until 80) {
            bitmap.setPixel(x, y, android.graphics.Color.rgb(x * 3, y * 2, (x + y) % 256))
        }
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        val original = output.toByteArray()
        val withMetadata = addTextChunk(original)

        assertNotEquals(original.toList(), withMetadata.toList())
        assertEquals(
            ImageClipboard.contentHash(Base64.encodeToString(original, Base64.NO_WRAP)),
            ImageClipboard.contentHash(Base64.encodeToString(withMetadata, Base64.NO_WRAP)),
        )
    }

    private fun addTextChunk(png: ByteArray): ByteArray {
        val ihdrLength = java.nio.ByteBuffer.wrap(png, 8, 4).int
        val insertion = 8 + 12 + ihdrLength
        val type = "tEXt".toByteArray(Charsets.US_ASCII)
        val data = "Comment\u0000Airclip echo".toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(type); update(data) }
        val chunk = ByteArrayOutputStream().also { stream ->
            DataOutputStream(stream).use { out ->
                out.writeInt(data.size)
                out.write(type)
                out.write(data)
                out.writeInt(crc.value.toInt())
            }
        }.toByteArray()
        return png.copyOfRange(0, insertion) + chunk + png.copyOfRange(insertion, png.size)
    }
}
