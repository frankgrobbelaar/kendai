package io.github.frankgrobbelaar.kendai.ui.details

import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import io.github.frankgrobbelaar.kendai.cleanup.CoverPicture
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        (CoverPictures.keep(read = { picture.inputStream() }, folder = folder) as? PickedCover.Kept)
            ?.file

    private fun jpeg(width: Int, height: Int): ByteArray =
        ByteArrayOutputStream()
            .also {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    .compress(Bitmap.CompressFormat.JPEG, 90, it)
            }
            .toByteArray()

    /** [picture], a JPEG, with EXIF saying it's turned as [orientation] says. */
    private fun turned(picture: ByteArray, orientation: Int): ByteArray {
        val file = temporary.newFile().apply { writeBytes(picture) }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return file.readBytes()
    }

    @Test
    fun `a JPEG or a PNG is kept as it is, in place of the one kept before`() {
        val jpeg = turned(jpeg(width = 4, height = 6), ExifInterface.ORIENTATION_NORMAL)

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
    fun `a JPEG its EXIF turns is drawn again upright, and shown upright`() {
        val sideways = turned(jpeg(width = 4, height = 6), ExifInterface.ORIENTATION_ROTATE_90)

        val kept = checkNotNull(keep(sideways))

        assertEquals("cover.jpg", kept.name)
        val upright = ExifInterface(kept).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)
        assertTrue(upright == 0 || upright == ExifInterface.ORIENTATION_NORMAL)
        val drawn = checkNotNull(CoverPictures.smallOf(kept.readBytes()))
        assertEquals(6 to 4, drawn.width to drawn.height)
        val shown = checkNotNull(CoverPictures.smallOf(sideways))
        assertEquals(6 to 4, shown.width to shown.height)
    }

    @Test
    fun `what isn't a picture isn't kept, nor one bigger than a cover needs`() {
        val refused = { picture: ByteArray? ->
            (CoverPictures.keep(read = { picture?.inputStream() }, folder = folder)
                    as? PickedCover.Refused)
                ?.why
        }

        assertEquals(PictureProblem.Unreadable, refused("Not a picture".toByteArray()))
        assertEquals(PictureProblem.Unreadable, refused(null))
        assertEquals(PictureProblem.TooBig, refused(ByteArray(20 * 1024 * 1024 + 1)))
        assertNull(CoverPictures.smallOf(byteArrayOf(1, 2, 3)))
        assertFalse(folder.exists())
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
