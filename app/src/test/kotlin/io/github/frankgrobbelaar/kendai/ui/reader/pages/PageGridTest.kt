package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class PageGridTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `in e-ink, a page's thumbnail is edged in black, with no shadow`() {
        val edge = edgeOfSecondPage(eink = true)

        assertEquals(BLACK, edge)
    }

    @Test
    fun `out of e-ink, a page's thumbnail has a soft shadow`() {
        val edge = edgeOfSecondPage(eink = false)

        assertNotEquals(BLACK, edge)
    }

    /** The first colour that isn't the page's white, across the middle of page 2's thumbnail. */
    private fun edgeOfSecondPage(eink: Boolean): Int {
        compose.setContent {
            KendaiTheme(darkTheme = false, eink = eink) {
                PageGrid(
                    aspects = persistentListOf(ASPECT, ASPECT, ASPECT),
                    current = 0,
                    pictures = PagePictures(Blank),
                    onGo = {},
                    modifier = Modifier.fillMaxSize().background(Color.White),
                )
            }
        }
        val thumbnail = compose.onNodeWithContentDescription("Page 2").captureToImage()
        val drawn: Bitmap = thumbnail.asAndroidBitmap()
        val middle = drawn.height / 3
        return (0 until drawn.width).map { drawn.getPixel(it, middle) }.first { it != WHITE }
    }

    /** A PDF of three blank pages. */
    private object Blank : PagedBook {
        override val title: String? = null
        override val pageCount = 3
        override val aspects: List<Float>? = null
        override val outline = emptyList<OutlineEntry>()
        override val rightToLeft: Boolean? = null

        override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap =
            Bitmap.createBitmap(maxWidth, maxHeight, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.WHITE)
            }

        override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap =
            page(index, width, height)

        override suspend fun close() = Unit
    }

    private companion object {
        const val ASPECT = 0.7f
        val BLACK = Color.Black.toArgb()
        val WHITE = Color.White.toArgb()
    }
}
