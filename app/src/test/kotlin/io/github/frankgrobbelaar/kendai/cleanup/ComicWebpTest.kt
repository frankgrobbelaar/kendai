package io.github.frankgrobbelaar.kendai.cleanup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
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
        assertFalse(isLosslessWebp(lossy))
        assertTrue(isLosslessWebp(lossless))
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
            assertFalse(isLosslessWebp(first))
            assertTrue(isLosslessWebp(second))
            // Each is cropped, so drawn again.
            for (picture in listOf(first, second)) {
                val drawn = BitmapFactory.decodeByteArray(picture, 0, picture.size)
                assertTrue(drawn.width < 300 && drawn.height < 400)
            }
        }
    }

    private fun webp(page: Plane, format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Picture(listOf(page)).toBitmap()
        return ByteArrayOutputStream().also { bitmap.compress(format, 80, it) }.toByteArray()
    }
}
