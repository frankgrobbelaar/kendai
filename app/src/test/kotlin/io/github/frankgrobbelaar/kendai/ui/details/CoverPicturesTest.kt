package io.github.frankgrobbelaar.kendai.ui.details

import android.graphics.Bitmap
import android.graphics.Color
import io.github.frankgrobbelaar.kendai.cleanup.CoverPicture
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverPicturesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val folder by lazy { File(temporary.root, "cover") }

    private fun keep(picture: ByteArray): File? =
        CoverPictures.keep(read = { picture.inputStream() }, folder = folder)

    @Test
    fun `a JPEG or a PNG is kept as it is, in place of the one kept before`() {
        val jpeg =
            ByteArrayOutputStream()
                .also {
                    Bitmap.createBitmap(4, 6, Bitmap.Config.ARGB_8888)
                        .compress(Bitmap.CompressFormat.JPEG, 90, it)
                }
                .toByteArray()

        val png = checkNotNull(keep(Samples.PNG))
        assertEquals("cover.png", png.name)
        assertArrayEquals(Samples.PNG, png.readBytes())
        val kept = checkNotNull(keep(jpeg))

        assertEquals("cover.jpg", kept.name)
        assertArrayEquals(jpeg, kept.readBytes())
        assertEquals(listOf("cover.jpg"), folder.list()?.toList())
    }

    @Test
    fun `any other picture is drawn again as a JPEG`() {
        val kept = checkNotNull(keep(bmp(width = 3, height = 2)))

        assertEquals("cover.jpg", kept.name)
        assertTrue(CoverPicture.isJpeg(kept.readBytes()))
        val small = checkNotNull(CoverPictures.smallOf(kept.readBytes()))
        assertEquals(3 to 2, small.width to small.height)
    }

    @Test
    fun `what isn't a picture isn't kept`() {
        assertNull(keep("Not a picture".toByteArray()))
        assertNull(CoverPictures.keep(read = { null }, folder = folder))
        assertNull(CoverPictures.smallOf(byteArrayOf(1, 2, 3)))
    }

    /** A BMP, [width] by [height], every pixel red: a picture that's neither a JPEG nor a PNG. */
    private fun bmp(width: Int, height: Int): ByteArray {
        val row = (width * 3 + 3) / 4 * 4
        val pixels = row * height
        val bytes = ByteBuffer.allocate(BMP_HEADER + pixels).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put('B'.code.toByte()).put('M'.code.toByte())
        bytes.putInt(BMP_HEADER + pixels).putInt(0).putInt(BMP_HEADER)
        bytes.putInt(INFO_HEADER).putInt(width).putInt(height)
        bytes.putShort(1).putShort(24).putInt(0).putInt(pixels)
        bytes.putInt(0).putInt(0).putInt(0).putInt(0)
        repeat(height) {
            repeat(width) {
                bytes.put(Color.blue(Color.RED).toByte())
                bytes.put(Color.green(Color.RED).toByte())
                bytes.put(Color.red(Color.RED).toByte())
            }
            repeat(row - width * 3) { bytes.put(0) }
        }
        return bytes.array()
    }

    private companion object {
        const val BMP_HEADER = 54
        const val INFO_HEADER = 40
    }
}
