package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS
import android.graphics.BitmapFactory
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicWebpTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a comic's WebP page drawn again stays a WebP, keeping every pixel if it did`() = runTest {
        val lossy = webp(Pages.text(300, 400), Bitmap.CompressFormat.WEBP_LOSSY)
        val lossless = webp(Pages.text(300, 400, seed = 2), Bitmap.CompressFormat.WEBP_LOSSLESS)
        assertFalse(Webp.isLossless(lossy))
        assertTrue(Webp.isLossless(lossless))
        val source = File(folder.root, "Nemo.cbz")
        ZipOutputStream(source.outputStream()).use { zip ->
            for ((name, bytes) in listOf("01.webp" to lossy, "02.webp" to lossless)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val to = File(folder.root, "clean.cbz")
        val cleanup = Cleanup(Fixes.forComics, List(2) { PlannedPage(it) })

        val pages = PageSource.open(source, BookFormat.Cbz, folder.newFolder())
        try {
            cleanPages(source, pages, cleanup, to, folder.newFolder()) {}
        } finally {
            pages.close()
        }

        ZipFile(to).use { zip ->
            val pictures =
                zip.entries().toList().associate {
                    it.name to zip.getInputStream(it).readBytes()
                }
            assertEquals(listOf("0001.webp", "0002.webp"), pictures.keys.toList())
            val first = pictures.getValue("0001.webp")
            val second = pictures.getValue("0002.webp")
            assertFalse(Webp.isLossless(first))
            assertTrue(Webp.isLossless(second))
            // Each is cropped, so drawn again.
            for (picture in listOf(first, second)) {
                val drawn = BitmapFactory.decodeByteArray(picture, 0, picture.size)
                assertTrue(drawn.width < 300 && drawn.height < 400)
            }
        }
    }

    @Test
    fun `a comic's animated WebP page is kept as it is, as only its first frame could be drawn`() =
        runTest {
            val frames = listOf(1, 2).map { webp(Pages.text(300, 400, seed = it), WEBP_LOSSLESS) }
            val animated = animated(frames, 300, 400)
            val still = webp(Pages.text(300, 400, seed = 3), WEBP_LOSSLESS)
            assertTrue(Webp.isAnimated(animated))
            // Its extended header's flag says so alone, as does its animation chunk alone.
            assertTrue(Webp.isAnimated(animated(frames, 300, 400, flagged = false)))
            assertTrue(Webp.isAnimated(animated(frames, 300, 400, chunk = false)))
            assertFalse(Webp.isAnimated(still))
            val source = File(folder.root, "Nemo.cbz")
            ZipOutputStream(source.outputStream()).use { zip ->
                for ((name, bytes) in listOf("01.webp" to animated, "02.webp" to still)) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            val to = File(folder.root, "clean.cbz")
            val cleanup = Cleanup(Fixes.forComics, List(2) { PlannedPage(it) })

            val pages = PageSource.open(source, BookFormat.Cbz, folder.newFolder())
            try {
                cleanPages(source, pages, cleanup, to, folder.newFolder()) {}
            } finally {
                pages.close()
            }

            ZipFile(to).use { zip ->
                val pictures =
                    zip.entries().toList().associate {
                        it.name to zip.getInputStream(it).readBytes()
                    }
                assertArrayEquals(animated, pictures.getValue("0001.webp"))
                // The still one's cropped, as each was before.
                val drawn = pictures.getValue("0002.webp")
                assertTrue(BitmapFactory.decodeByteArray(drawn, 0, drawn.size).width < 300)
            }
        }

    /**
     * An animated WebP of [width] by [height], of [frames], each a WebP whose picture is one chunk,
     * as its extended header's flag says if it's [flagged], and with an animation chunk if it has
     * the [chunk], laid out as RFC 9649 lays one out.
     */
    private fun animated(
        frames: List<ByteArray>,
        width: Int,
        height: Int,
        flagged: Boolean = true,
        chunk: Boolean = true,
    ): ByteArray {
        val chunks = ByteArrayOutputStream()
        fun put(name: String, holds: ByteArray) {
            chunks.write(name.toByteArray(Charsets.US_ASCII))
            chunks.write(little(holds.size, 4))
            chunks.write(holds)
            if (holds.size % 2 == 1) chunks.write(0)
        }
        val size = little(width - 1, 3) + little(height - 1, 3)
        put("VP8X", byteArrayOf(if (flagged) 0x02 else 0, 0, 0, 0) + size)
        // No background, and played over and over.
        if (chunk) put("ANIM", ByteArray(6))
        for (frame in frames) {
            val at = little(0, 3) + little(0, 3)
            put("ANMF", at + size + little(100, 3) + byteArrayOf(0) + pictureOf(frame))
        }
        val body = "WEBP".toByteArray(Charsets.US_ASCII) + chunks.toByteArray()
        return "RIFF".toByteArray(Charsets.US_ASCII) + little(body.size, 4) + body
    }

    /** The chunks of the WebP [frame] that hold its picture, as an animation's frame holds them. */
    private fun pictureOf(frame: ByteArray): ByteArray {
        val picture = ByteArrayOutputStream()
        // After "RIFF", its size and "WEBP".
        var at = 12
        while (at + 8 <= frame.size) {
            val name = String(frame, at, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(frame, at + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val end = minOf(at + 8 + size + size % 2, frame.size)
            if (name in setOf("ALPH", "VP8 ", "VP8L")) picture.write(frame, at, end - at)
            at = end
        }
        check(picture.size() > 0) { "No picture in the frame" }
        return picture.toByteArray()
    }

    /** [value] in its [count] lowest bytes, the lowest first. */
    private fun little(value: Int, count: Int) = ByteArray(count) { (value shr (8 * it)).toByte() }

    private fun webp(page: Plane, format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Picture(listOf(page)).toBitmap()
        return ByteArrayOutputStream().also { bitmap.compress(format, 80, it) }.toByteArray()
    }
}
