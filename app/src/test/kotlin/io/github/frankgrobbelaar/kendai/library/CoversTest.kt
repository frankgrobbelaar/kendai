package io.github.frankgrobbelaar.kendai.library

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

// Android's real picture decoding, which tells a picture from anything else.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class CoversTest {
    @get:Rule val folder = TemporaryFolder()

    private fun png(width: Int, height: Int): ByteArray =
        ByteArrayOutputStream()
            .also {
                ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", it)
            }
            .toByteArray()

    @Test
    fun `keeps a picture as a small cover, named by the book's fingerprint`() {
        val covers = Covers(File(folder.root, "covers"))

        assertTrue(covers.keep("moby", png(600, 900)))
        assertTrue(covers.fileOf("moby").isFile)
    }

    @Test
    fun `keeps a picture far taller than it is wide`() {
        val covers = Covers(File(folder.root, "covers"))

        assertTrue(covers.keep("strip", png(1, 800)))
    }

    /**
     * A JPEG 90 by 60 pixels, red in its top left quarter and blue elsewhere, which its EXIF says
     * is upright once it's turned as [orientation] says.
     */
    private fun turned(orientation: Int): ByteArray {
        val picture = BufferedImage(90, 60, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until 90) {
            for (y in 0 until 60) picture.setRGB(x, y, if (x < 45 && y < 30) RED else BLUE)
        }
        val file = folder.newFile()
        ImageIO.write(picture, "jpg", file)
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        return file.readBytes()
    }

    /** Whether the cover called [name] is red, rather than blue, [x] and [y] pixels in. */
    private fun Covers.redAt(name: String, x: Int, y: Int): Boolean {
        val kept = checkNotNull(BitmapFactory.decodeFile(fileOf(name).path))
        assertEquals(60 to 90, kept.width to kept.height)
        val pixel = kept.getPixel(x, y)
        return Color.red(pixel) > Color.blue(pixel)
    }

    @Test
    fun `keeps a picture its EXIF turns, or mirrors, upright`() {
        val covers = Covers(File(folder.root, "covers"))

        assertTrue(covers.keep("turned", turned(ExifInterface.ORIENTATION_ROTATE_90)))
        assertTrue(covers.keep("mirrored", turned(ExifInterface.ORIENTATION_TRANSPOSE)))

        // A quarter turn clockwise takes the top left to the top right.
        assertTrue(covers.redAt("turned", x = 45, y = 20))
        assertFalse(covers.redAt("turned", x = 15, y = 20))
        // Mirrored across from the top left to the bottom right, it stays at the top left.
        assertTrue(covers.redAt("mirrored", x = 15, y = 20))
        assertFalse(covers.redAt("mirrored", x = 45, y = 20))
    }

    @Test
    fun `turns down what isn't a picture`() {
        val covers = Covers(File(folder.root, "covers"))

        assertFalse(covers.keep("text", "not a picture".toByteArray()))
        assertFalse(covers.fileOf("text").exists())
    }
}

private const val RED = 0xFF0000
private const val BLUE = 0x0000FF
