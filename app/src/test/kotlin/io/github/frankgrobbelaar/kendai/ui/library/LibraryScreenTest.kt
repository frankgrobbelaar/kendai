package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.Finding
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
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
class LibraryScreenTest {
    @get:Rule val compose = createComposeRule()

    private val nas = Place.OnServer("nas", "NAS")
    private val picked = mutableListOf<Place>()

    private fun show(
        state: () -> LibraryUiState,
        servers: ServerActions = ServerActions({}, {}, {}, {}, {}, {}),
    ) {
        compose.setContent {
            KendaiTheme {
                LibraryScreen(
                    state = state(),
                    onView = {},
                    onOpenFolder = {},
                    onPlace = { picked += it },
                    onRefresh = {},
                    onAllowAccess = {},
                    onChooseFolders = {},
                    onOpenBook = {},
                    onSort = {},
                    onLayout = {},
                    onToggle = {},
                    onSelectAll = {},
                    onClearSelection = {},
                    onConvert = {},
                    servers = servers,
                )
            }
        }
    }

    /** The tab for the place called [name]. */
    private fun tab(name: String) = compose.onNode(hasText(name) and isSelectable())

    /** Book [n] on the device, among many. */
    private fun book(n: Int) =
        BookItem(
            fingerprint = "$n",
            path = "/storage/emulated/0/Books/Book $n.epub",
            title = "Book $n",
            author = "Herman Melville",
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    @Test
    fun `the folder view has a tab for each place, the one shown chosen`() {
        val state =
            LibraryUiState(
                view = LibraryView.Folders,
                places = listOf(Place.Device, nas),
                shelf =
                    Shelf(
                        place = nas,
                        folders =
                            listOf(
                                FolderItem(
                                    "server:nas/Comics",
                                    "Comics",
                                    BookCount(1, BookKind.Comic),
                                )
                            ),
                        count = BookCount(1, BookKind.Comic),
                    ),
            )
        show({ state })

        tab("NAS").assertIsSelected()
        tab("Device").assertIsNotSelected().performClick()

        assertEquals(listOf<Place>(Place.Device), picked)
    }

    @Test
    fun `the offer to add a server comes into sight when it's made while Home is at its top`() {
        var state by mutableStateOf(LibraryUiState(recent = List(BOOKS, ::book)))
        show({ state })
        compose.onNodeWithText("Book 0").assertIsDisplayed()

        state = state.copy(offerServer = true)

        compose.onNodeWithText(OFFER).assertIsDisplayed()
    }

    @Test
    fun `the offer to add a server leaves Home where it is when it's been scrolled down`() {
        var state by mutableStateOf(LibraryUiState(recent = List(BOOKS, ::book)))
        show({ state })
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(BOOKS / 2)
        compose.onNodeWithText("Book ${BOOKS / 2 - 1}").assertIsDisplayed()

        state = state.copy(offerServer = true)

        compose.onNodeWithText("Book ${BOOKS / 2 - 1}").assertIsDisplayed()
        compose.onNodeWithText(OFFER).assertDoesNotExist()
    }

    @Test
    fun `the offer's words sit beside its icon, as on the board`() {
        show({ LibraryUiState(recent = emptyList(), offerServer = true) })

        val title =
            compose.onNode(hasText("Add a server") and hasClickAction().not()).getBoundsInRoot()
        val body = compose.onNodeWithText(OFFER).getBoundsInRoot()

        assertEquals(title.left, body.left)
        assertTrue(body.top < title.top + 40.dp)
    }

    @Test
    fun `a server just added is said while its books are found, at the start and the end only`() {
        var dismissed = false
        var state by
            mutableStateOf(LibraryUiState(finding = Finding(3, 3), added = ServerAdded("NAS", 3)))
        show({ state }, servers = ServerActions({}, {}, { dismissed = true }, {}, {}, {}))
        compose.mainClock.autoAdvance = false

        compose.onNodeWithContentDescription("Finding books on NAS").assertExists()
        // Coming into sight is said too, as a live region says only how it changes.
        compose
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Finding books on NAS")
            )
            .assertExists()
        state = state.copy(added = ServerAdded("NAS", 7))
        compose.mainClock.advanceTimeBy(30_000)
        compose.onNodeWithContentDescription("Finding books on NAS").assertExists()
        assertFalse(dismissed)

        state = state.copy(finding = null)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("NAS added: 7 books").assertExists()
        compose.mainClock.advanceTimeBy(11_000)
        assertTrue(dismissed)
    }

    @Test
    fun `a look that can't finish says so, over the server just added, with Try again`() {
        var retried = false
        var state by
            mutableStateOf(
                LibraryUiState(
                    added = ServerAdded("NAS", 7),
                    lookFailed = LookFailed.Unfinished("NAS"),
                )
            )
        show({ state }, servers = ServerActions({}, {}, {}, {}, { retried = true }, {}))

        compose.onNodeWithContentDescription("Couldn't finish looking through NAS").assertExists()
        compose.onNodeWithContentDescription("NAS added: 7 books").assertDoesNotExist()
        compose.onNodeWithText("Try again").performClick()
        assertTrue(retried)

        // While the next look runs, the snackbar says how it's going instead.
        state = state.copy(finding = Finding(7, 7))
        compose.onNodeWithContentDescription("Finding books on NAS").assertExists()
        compose
            .onNodeWithContentDescription("Couldn't finish looking through NAS")
            .assertDoesNotExist()
    }

    @Test
    fun `a server out of reach is said, with Try again, and goes after a while`() {
        var retried = false
        var dismissed = false
        show(
            { LibraryUiState(lookFailed = LookFailed.OutOfReach("NAS")) },
            servers = ServerActions({}, {}, {}, {}, { retried = true }, { dismissed = true }),
        )
        compose.mainClock.autoAdvance = false

        compose.onNodeWithContentDescription("Can't reach NAS").assertExists()
        compose.onNodeWithText("Try again").performClick()
        assertTrue(retried)
        compose.mainClock.advanceTimeBy(9_000)
        assertFalse(dismissed)
        compose.mainClock.advanceTimeBy(2_000)
        assertTrue(dismissed)
    }

    @Test
    fun `servers out of reach are counted`() {
        show({ LibraryUiState(lookFailed = LookFailed.OutOfReach(server = null, count = 2)) })

        compose.onNodeWithContentDescription("Can't reach 2 servers").assertExists()
    }

    private companion object {
        const val BOOKS = 30
        const val OFFER = "Read books from your NAS or another computer, at home or over Tailscale."
    }
}
