package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A picture picked to be an EPUB's or an FB2's cover, as it's written into the book. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverPictureTest {
    @get:Rule val folder = TemporaryFolder()

    /** A picture [width] by [height], clear but for a red square at its top left, saved as [as]. */
    private fun picture(width: Int, height: Int, `as`: Bitmap.CompressFormat): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until 100) for (x in 0 until 100) bitmap.setPixel(x, y, Color.RED)
        return folder.newFile().apply { outputStream().use { bitmap.compress(`as`, 100, it) } }
    }

    private fun picked(file: File) = checkNotNull(CoverPicture.of(NewCover.Picture(file.path)))

    @Test
    fun `a picture over 2,400 pixels long is drawn again 2,400 long, as a JPEG, on white`() {
        val cover = picked(picture(3000, 1500, Bitmap.CompressFormat.PNG))

        assertTrue(CoverPicture.isJpeg(cover.bytes))
        val drawn = BitmapFactory.decodeByteArray(cover.bytes, 0, cover.bytes.size)
        assertEquals(2400 to 1200, drawn.width to drawn.height)
        // What was clear is white, and the red square red still, 80 pixels across now.
        assertEquals(Color.WHITE, drawn.getPixel(1200, 600) or 0x070707)
        assertTrue(
            Color.red(drawn.getPixel(40, 40)) > 240 && Color.green(drawn.getPixel(40, 40)) < 15
        )
    }

    @Test
    fun `a big picture is decoded straight to 2,400 pixels long, never at its own size`() {
        val decoded = decodedLongest(picture(4000, 3000, Bitmap.CompressFormat.PNG).readBytes())

        assertEquals(2400 to 1800, decoded.width to decoded.height)
    }

    @Test
    fun `a picture there isn't the memory to draw again goes in as it is`() {
        val bytes = picture(3000, 1500, Bitmap.CompressFormat.PNG).readBytes()

        assertArrayEquals(bytes, fittedCover(bytes) { throw OutOfMemoryError() })
    }

    @Test
    fun `a picture no more than 2,400 pixels long goes in as it is`() {
        val file = picture(2400, 1000, Bitmap.CompressFormat.PNG)

        assertArrayEquals(file.readBytes(), picked(file).bytes)
    }
}
