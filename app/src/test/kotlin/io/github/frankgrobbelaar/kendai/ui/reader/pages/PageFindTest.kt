package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.ui.reader.FoundRow
import io.github.frankgrobbelaar.kendai.ui.reader.SearchProgress
import io.github.frankgrobbelaar.kendai.ui.reader.SearchUi
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.util.Locale
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Going from a PDF's search to the words it found. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PageFindTest : PagesScreenHarness() {
    /** A PDF of three pages, the last with a line of text on it. */
    private val text =
        FakePdf(listOf(emptyList(), emptyList(), listOf(line("Call me Ishmael.", row = 20))))

    @Test
    fun `a find picked in the search goes to its page, once PDFium says where its words are`() {
        val searched = runBlocking { PdfSearch(text, Locale.ENGLISH).find("ishmael").toList() }
        val found = searched.flatMap { it.found }.single()
        val row = FoundRow("2:8", found, page = 3, chapter = null, snippet = found.snippet)
        val state =
            pdf()
                .copy(
                    texts = PageTexts(text),
                    search =
                        SearchUi("ishmael", persistentListOf(row), progress = SearchProgress.Done),
                )
        compose.setContent {
            KendaiTheme {
                PagesScreen(state = state, actions = actions, leaving = false, onBack = {})
            }
        }
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        compose.onNodeWithContentDescription("Search").performClick()
        text.reads.clear()

        compose.onNodeWithText("Call me Ishmael.").performClick()
        compose.waitForIdle()

        assertEquals(listOf(2), text.reads)
        assertEquals(listOf(2), jumps)
        compose.onNodeWithContentDescription("Search the book").assertDoesNotExist()
    }
}
