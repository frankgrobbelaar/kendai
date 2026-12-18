package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.unit.IntSize
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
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
        val pictures = PagePictures(OnePage)
        assertFalse(pictures.drawnOne)

        pictures.page(0, IntSize(10, 10))

        assertTrue(pictures.drawnOne)
    }

    private object OnePage : PagedBook {
        override val title: String? = null
        override val pageCount = 1
        override val aspects: List<Float>? = null
        override val outline = emptyList<OutlineEntry>()
        override val rightToLeft: Boolean? = null

        override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap =
            Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)

        override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap =
            page(index, width, height)

        override suspend fun close() = Unit
    }
}
