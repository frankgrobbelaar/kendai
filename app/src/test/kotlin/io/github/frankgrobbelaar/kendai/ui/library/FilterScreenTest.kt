package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The search's filters, as on the design's search board. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class FilterScreenTest {
    @get:Rule val compose = createComposeRule()

    private val set = mutableListOf<SearchFilters>()
    private var selectedAll = false

    private val nas = Place.OnServer("nas", "NAS")

    private fun show(state: LibraryUiState) {
        compose.setContent {
            KendaiTheme {
                LibraryScreen(
                    state = state,
                    onView = {},
                    onOpenFolder = {},
                    onPlace = {},
                    onRefresh = {},
                    onAllowAccess = {},
                    onChooseFolders = {},
                    onOpenBook = {},
                    onToggle = {},
                    onSelectAll = { selectedAll = true },
                    onClearSelection = {},
                    onConvert = {},
                    organise =
                        OrganiseActions(search = LibrarySearchActions(onFilter = { set += it })),
                )
            }
        }
    }

    private fun book(title: String) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$title.epub",
            title = title,
            author = "Natsume Sōseki",
            format = BookFormat.Epub,
            meta = "Natsume Sōseki · EPUB · Device",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    private val books = listOf(book("Botchan"), book("Kokoro"))

    /** The search with no words typed, which found [books] with [filters]. */
    private fun filtering(
        filters: SearchFilters,
        books: List<BookItem> = this.books,
        places: List<Place> = listOf(Place.Device, nas),
    ) =
        LibraryUiState(
            recent = emptyList(),
            places = places,
            search =
                SearchShelf(
                    words = "",
                    filters = filters,
                    looked = filters.set,
                    books = books,
                    count = bookCountOf(books),
                    kinds = listOf(BookKind.Book, BookKind.Comic),
                    formats = listOf(BookFormat.Epub, BookFormat.Cbz),
                ),
        )

    private val polite =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun `the chips say what's set, ticked, and what isn't, as any`() {
        show(filtering(SearchFilters(kind = BookKind.Book, status = StatusFilter.NotFinished)))

        // As the board has them, under the field and over the count.
        val books =
            compose
                .onNodeWithContentDescription("Kind: Books")
                .assertTouchHeightIsEqualTo(48.dp)
                .getUnclippedBoundsInRoot()
        compose.onNodeWithContentDescription("Status: Not finished").assertIsDisplayed()
        compose.onNodeWithContentDescription("Place: Anywhere").assertIsDisplayed()
        compose.onNodeWithText("Favourites").assertIsOff()
        val field = compose.onNodeWithContentDescription("Search the library")
        assertTrue(books.top >= field.getUnclippedBoundsInRoot().bottom)
        val count =
            compose
                .onNodeWithContentDescription("2 books match")
                .assert(polite)
                .getUnclippedBoundsInRoot()
        assertTrue(count.top >= books.bottom)
    }

    @Test
    fun `a chip opens its choices, the one set marked, and a choice is set at once`() {
        show(filtering(SearchFilters(kind = BookKind.Book)))

        compose.onNodeWithContentDescription("Place: Anywhere").performClick()
        compose.onNode(hasText("Anywhere") and hasAnyAncestor(isDialog())).assertIsSelected()
        compose.onNode(hasText("Device") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNode(hasText("NAS") and hasAnyAncestor(isDialog())).performClick()

        // Set with the kind, which stays.
        assertEquals(listOf(SearchFilters(kind = BookKind.Book, place = nas)), set)
        compose.onNode(hasAnyAncestor(isDialog())).assertDoesNotExist()
    }

    @Test
    fun `the kinds and formats offered are the library's, and any takes a filter away`() {
        show(filtering(SearchFilters(format = BookFormat.Cbz, status = StatusFilter.Reading)))

        compose.onNodeWithContentDescription("Format: CBZ").performClick()
        compose.onNode(hasText("EPUB") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNode(hasText("PDF") and hasAnyAncestor(isDialog())).assertDoesNotExist()
        compose.onNode(hasText("Any format") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithContentDescription("Status: Reading").performClick()
        compose.onNode(hasText("Finished") and hasAnyAncestor(isDialog())).performClick()

        assertEquals(
            listOf(
                SearchFilters(status = StatusFilter.Reading),
                SearchFilters(format = BookFormat.Cbz, status = StatusFilter.Finished),
            ),
            set,
        )
    }

    @Test
    fun `a filter's sheet or the sort's takes the field's focus, so the keyboard stays down`() {
        show(filtering(SearchFilters(status = StatusFilter.NotFinished)))
        val field = compose.onNodeWithContentDescription("Search the library")
        // Opened with nothing typed, the search's field has the keyboard.
        field.assertIsFocused()

        compose.onNodeWithContentDescription("Kind: Any kind").performClick()
        field.assertIsNotFocused()
        compose.onNode(hasText("Comics") and hasAnyAncestor(isDialog())).performClick()
        // Nothing focused as the sheet closes, the keyboard doesn't come back with it.
        field.assertIsNotFocused()

        // Tapped, the field takes it back, until the sort's sheet opens.
        field.performClick()
        field.assertIsFocused()
        compose.onNodeWithText("Sorted by title").performClick()
        field.assertIsNotFocused()
    }

    @Test
    fun `favourites is set and taken away with a tap`() {
        show(filtering(SearchFilters(favourites = true)))

        compose.onNodeWithText("Favourites").assertIsOn().performClick()

        assertEquals(listOf(SearchFilters()), set)
    }

    @Test
    fun `a filter with one choice in the library has no chip, until it's set`() {
        show(filtering(SearchFilters(), places = listOf(Place.Device)))

        compose.onNodeWithContentDescription("Place: Anywhere").assertDoesNotExist()
        compose.onNodeWithContentDescription("Kind: Any kind").assertIsDisplayed()
    }

    @Test
    fun `with no words, the filters list their books, named and counted as the search's`() {
        val comics = books.map { it.copy(kind = BookKind.Comic) }
        val filtered = filtering(SearchFilters(kind = BookKind.Comic), books = comics)
        show(filtered.copy(selected = setOf(comics[0].path)))

        compose.onNodeWithText("Botchan", useUnmergedTree = true).assertIsDisplayed()
        // As the count says them, "2 comics match".
        compose.onNodeWithText("Search · 2 comics").assertExists()
        compose.onNodeWithText("Select all").performClick()

        assertTrue(selectedAll)
    }

    @Test
    fun `when nothing passes the filters, the search says to try fewer`() {
        show(filtering(SearchFilters(kind = BookKind.Comic), books = emptyList()))

        compose
            .onNodeWithContentDescription(
                "No books match. Try fewer filters, or other words. Hidden books aren't searched."
            )
            .assert(polite)
    }
}
