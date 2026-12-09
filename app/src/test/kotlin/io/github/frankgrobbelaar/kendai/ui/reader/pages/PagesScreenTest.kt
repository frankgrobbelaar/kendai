package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PagesScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a comic keeps the screen on while Settings says comics do`() {
        var reading by mutableStateOf(comic(screenOn = true))
        lateinit var screen: View
        compose.setContent {
            screen = LocalView.current
            KendaiTheme {
                PagesScreen(state = reading, actions = actions, leaving = false, onBack = {})
            }
        }
        assertTrue(screen.keepScreenOn)

        reading = reading.copy(screenOn = false)
        compose.waitForIdle()

        assertFalse(screen.keepScreenOn)
    }

    @Test
    fun `a PDF scrolls as Settings says, but turns pages in e-ink, and a comic always turns them`() {
        val pdf = comic().copy(kind = PagesKind.Pdf)

        assertTrue(pdf.copy(scroll = true).scrolling)
        assertFalse(pdf.copy(scroll = false).scrolling)
        assertFalse(pdf.copy(scroll = true, eink = true).scrolling)
        assertFalse(comic().copy(scroll = true).scrolling)
        assertEquals(Fit.Page, pdf.copy(scroll = false).fit)
    }

    private fun comic(screenOn: Boolean = false) =
        PagesUiState.Reading(
            title = "Nemo",
            kind = PagesKind.Comic,
            pages = 3,
            aspects = null,
            outline = persistentListOf(),
            start = PagePlace(page = 0),
            shown = 0..0,
            layout = PageLayout(),
            bookRightToLeft = false,
            pictures = PagePictures(Blank),
            look = ReadingLook(),
            eink = false,
            screenOn = screenOn,
        )

    private val actions =
        PagesActions(
            onMove = { _, _ -> },
            setFit = {},
            setTwoPages = {},
            setRightToLeft = {},
            bookmark = {},
            bookmarks = BookmarkActions(rename = { _, _ -> }, remove = {}),
            jumped = {},
            back = { null },
            search = SearchActions(find = {}, stop = {}),
        )

    /** A comic of three plain pages. */
    private object Blank : PagedBook {
        override val title: String? = null
        override val pageCount = 3
        override val aspects: List<Float>? = null
        override val outline = emptyList<OutlineEntry>()
        override val rightToLeft: Boolean? = null

        override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap =
            Bitmap.createBitmap(PAGE_WIDTH, PAGE_HEIGHT, Bitmap.Config.ARGB_8888)

        override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap =
            page(index, width, height)

        override suspend fun close() = Unit
    }

    private companion object {
        const val PAGE_WIDTH = 70
        const val PAGE_HEIGHT = 100
    }
}
