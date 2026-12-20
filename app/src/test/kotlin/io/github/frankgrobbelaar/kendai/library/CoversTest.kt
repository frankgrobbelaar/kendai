package io.github.frankgrobbelaar.kendai.library

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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

    private fun png(width: Int, height: Int): ByteArray = picture(width, height, "png")

    /** A picture [width] by [height] in [format], in colours that don't pack away to nothing. */
    private fun picture(width: Int, height: Int, format: String): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, x * y * 7919)
        return ByteArrayOutputStream().also { ImageIO.write(image, format, it) }.toByteArray()
    }

    @Test
    fun `keeps a picture as a small cover, named by the book's fingerprint`() {
        val covers = Covers(File(folder.root, "covers"))

        assertTrue(covers.keep("moby", png(600, 900)))
        assertTrue(covers.fileOf("moby").isFile)
    }

    @Test
    fun `a picture picked that can't be written down leaves nothing of it`() {
        val kept = File(folder.root, "covers")
        val covers = Covers(kept)
        // As when it can't be written: here, a folder where it'd be written aside.
        File(kept, "moby-1.picked.part").mkdirs()

        assertThrows(IOException::class.java) { covers.keepPicked("moby-1", png(10, 10)) }

        assertEquals(emptyList<String>(), kept.list().orEmpty().toList())
    }

    @Test
    fun `a picture picked that's cut short isn't taken for one to write into a book`() {
        val covers = Covers(File(folder.root, "covers"))
        for (format in listOf("png", "jpg")) {
            // A name of its own for each, as each cover kept has.
            val name = "moby-$format"
            val whole = picture(600, 900, format)
            covers.keepPicked(name, whole)
            assertTrue(format, covers.hasWholePicked(name))

            // Cut short past its header, so what it is and its size are read, but not all of it.
            val cut = covers.pickedOf(name).apply { writeBytes(whole.copyOf(whole.size / 2)) }
            check(BitmapFactory.decodeFile(cut.path) != null) { "Android's older decoder fills in" }

            assertFalse(format, covers.hasWholePicked(name))
        }
        assertFalse(covers.hasWholePicked("emma-1"))
    }

    @Test
    fun `what was left written aside long ago goes as covers are forgotten`() {
        val kept = File(folder.root, "covers").apply { mkdirs() }
        val covers = Covers(kept)
        val old = File(kept, "moby-1.picked.part").apply { writeText("cut short") }
        check(old.setLastModified(System.currentTimeMillis() - 2 * 60 * 60_000L))
        val writing = File(kept, "kokoro.part").apply { writeText("being written") }

        covers.forget("emma-1")

        assertFalse(old.exists())
        assertTrue(writing.exists())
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

    /** The cover called [name], as it was kept. */
    private fun Covers.kept(name: String) =
        checkNotNull(BitmapFactory.decodeFile(fileOf(name).path))

    /** Whether the cover called [name] is red, rather than blue, [x] and [y] pixels in. */
    private fun Covers.redAt(name: String, x: Int, y: Int): Boolean {
        val pixel = kept(name).getPixel(x, y)
        return Color.red(pixel) > Color.blue(pixel)
    }

    @Test
    fun `keeps a picture its EXIF turns, or mirrors, upright`() {
        val covers = Covers(File(folder.root, "covers"))
        val orientations =
            mapOf(
                "right" to ExifInterface.ORIENTATION_ROTATE_90,
                "left" to ExifInterface.ORIENTATION_ROTATE_270,
                "mirrored" to ExifInterface.ORIENTATION_TRANSPOSE,
                "flipped" to ExifInterface.ORIENTATION_FLIP_VERTICAL,
            )

        for ((name, orientation) in orientations) assertTrue(covers.keep(name, turned(orientation)))

        for (name in listOf("right", "left", "mirrored")) {
            assertEquals(name, 60 to 90, covers.kept(name).let { it.width to it.height })
        }
        // A quarter turn clockwise takes the top left to the top right.
        assertTrue(covers.redAt("right", x = 45, y = 20))
        assertFalse(covers.redAt("right", x = 15, y = 20))
        // A quarter turn the other way takes it to the bottom left.
        assertTrue(covers.redAt("left", x = 15, y = 65))
        assertFalse(covers.redAt("left", x = 15, y = 20))
        // Mirrored across from the top left to the bottom right, it stays at the top left: mirrored
        // first, then turned, as EXIF has it, it would otherwise be at the bottom right.
        assertTrue(covers.redAt("mirrored", x = 15, y = 20))
        assertFalse(covers.redAt("mirrored", x = 45, y = 20))
        assertFalse(covers.redAt("mirrored", x = 45, y = 65))
        // Upside down, it's at the bottom left, as wide as it was.
        assertEquals(90 to 60, covers.kept("flipped").let { it.width to it.height })
        assertTrue(covers.redAt("flipped", x = 20, y = 45))
        assertFalse(covers.redAt("flipped", x = 20, y = 15))
        assertFalse(covers.redAt("flipped", x = 70, y = 45))
    }

    @Test
    fun `keeps a tall picture its EXIF turns at most 720 pixels tall, upright`() {
        val covers = Covers(File(folder.root, "covers"))
        val wide =
            ByteArrayOutputStream()
                .also {
                    ImageIO.write(BufferedImage(1000, 300, BufferedImage.TYPE_INT_RGB), "jpg", it)
                }
                .toByteArray()
        val file = folder.newFile().apply { writeBytes(wide) }
        ExifInterface(file).apply {
            setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_ROTATE_90.toString(),
            )
            saveAttributes()
        }

        assertTrue(covers.keep("tall", file.readBytes()))

        assertEquals(216 to 720, covers.kept("tall").let { it.width to it.height })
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
