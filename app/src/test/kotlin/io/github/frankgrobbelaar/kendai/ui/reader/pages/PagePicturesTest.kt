package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.unit.IntSize
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PagePicturesTest {
    @Test
    fun `a book has drawn nothing until its first page is`() = runTest {
        val pictures = PagePictures(OnePage())
        assertFalse(pictures.drawnOne)

        pictures.page(0, IntSize(10, 10))

        assertTrue(pictures.drawnOne)
    }

    @Test
    fun `a page that can't be drawn counts too, so the screen isn't left waiting`() = runTest {
        val pictures = PagePictures(OnePage(draws = false))

        val picture = pictures.page(0, IntSize(10, 10))

        assertTrue(picture is Picture.Broken)
        assertTrue(pictures.drawnOne)
    }

    @Test
    fun `a page that fails to read counts too`() = runTest {
        val pictures = PagePictures(OnePage(draws = false, fails = true))

        pictures.page(0, IntSize(10, 10))

        assertTrue(pictures.drawnOne)
    }

    private class OnePage(private val draws: Boolean = true, private val fails: Boolean = false) :
        PagedBook {
        override val title: String? = null
        override val pageCount = 1
        override val aspects: List<Float>? = null
        override val outline = emptyList<OutlineEntry>()
        override val rightToLeft: Boolean? = null

        override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap? {
            if (fails) throw IOException("damaged")
            return if (draws) Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888) else null
        }

        override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap? =
            page(index, width, height)

        override suspend fun close() = Unit
    }
}
