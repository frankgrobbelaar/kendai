package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.Finding
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val picked = mutableListOf<Place>()

    /** How many times the screen asked for Library folders. */
    private var choosing = 0

    private fun show(
        state: () -> LibraryUiState,
        servers: ServerActions = ServerActions({}, {}, {}, {}, {}, {}),
        onToggle: (BookItem) -> Unit = {},
        onClearSelection: () -> Unit = {},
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
                    onChooseFolders = { choosing++ },
                    onOpenBook = {},
                    onToggle = onToggle,
                    onSelectAll = {},
                    onClearSelection = onClearSelection,
                    onConvert = {},
                    servers = servers,
                )
            }
        }
    }

    @Test
    fun `with every folder hidden, the library says so, with a way to unhide them`() {
        show({ LibraryUiState(foldersHidden = true) })

        compose.onNodeWithText("Every folder is hidden").assertIsDisplayed()
        compose.onNodeWithContentDescription("Search").assertDoesNotExist()
        compose.onNodeWithText("Unhide folders").performClick()
        assertEquals(1, choosing)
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

    /**
     * Book 1, just added, chosen and no longer as the screen asks; the paths chosen, as they are.
     */
    private fun showChoosing(): () -> Set<String> {
        val moby = book(1)
        var selected by mutableStateOf(emptySet<String>())
        show(
            state = {
                val chosen = listOf(moby).filter { it.path in selected }
                LibraryUiState(
                    recent = listOf(moby),
                    selected = selected,
                    chosen = chosen,
                    chosenFiles = chosen.map(::listOf),
                )
            },
            onToggle = { selected = selected + it.path },
            onClearSelection = { selected = emptySet() },
        )
        return { selected }
    }

    @Test
    fun `a row's More chooses its book alone for the sheet, and closing what it opened ends that`() {
        val chosen = showChoosing()

        compose.onNodeWithContentDescription("More for Book 1").performClick()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        assertEquals(setOf(book(1).path), chosen())
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(emptySet<String>(), chosen())

        compose.onNodeWithContentDescription("More for Book 1").performClick()
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
        assertEquals(emptySet<String>(), chosen())
        compose.onNodeWithText("Delete").assertDoesNotExist()
    }

    @Test
    fun `a book chosen by a long press stays chosen as the sheet closes, with no More meanwhile`() {
        val chosen = showChoosing()

        compose.onNodeWithText("Book 1").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("More for Book 1").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(setOf(book(1).path), chosen())
    }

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
    fun `show in folder scrolls the folder to the book it points at, then it's pointed out`() {
        val books = List(BOOKS, ::book)
        var pointedOut = 0
        compose.setContent {
            KendaiTheme {
                LibraryScreen(
                    state =
                        LibraryUiState(
                            view = LibraryView.Folders,
                            shelf =
                                Shelf(
                                    folder = "/storage/emulated/0/Books",
                                    books = books,
                                    count = BookCount(BOOKS),
                                ),
                            pointed = books[BOOKS - 2].path,
                        ),
                    onView = {},
                    onOpenFolder = {},
                    onPlace = {},
                    onRefresh = {},
                    onAllowAccess = {},
                    onChooseFolders = {},
                    onOpenBook = {},
                    onToggle = {},
                    onSelectAll = {},
                    onClearSelection = {},
                    onConvert = {},
                    servers = ServerActions({}, {}, {}, {}, {}, {}),
                    onPointedOut = { pointedOut++ },
                )
            }
        }

        compose.onNodeWithText("Book ${BOOKS - 2}").assertIsDisplayed()
        assertEquals(1, pointedOut)
    }

    @Test
    fun `the book show in folder points at is found after the folders, and the covers' gap`() {
        val shelf =
            Shelf(
                folder = "/storage/emulated/0/Books",
                folders =
                    listOf(
                        FolderItem("/storage/emulated/0/Books/Classics", "Classics", BookCount(1))
                    ),
                books = listOf(book(1), book(2)),
            )

        assertEquals(2, indexIn(shelf, Layout.List, book(2).path))
        assertEquals(3, indexIn(shelf, Layout.Covers, book(2).path))
        assertNull(indexIn(shelf, Layout.List, book(3).path))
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
    fun `a server out of reach is said, with Try again, for as long as the phone's settings ask`() {
        var retried = false
        var saidFor: Long? = null
        show(
            { LibraryUiState(lookFailed = LookFailed.OutOfReach("NAS")) },
            servers = ServerActions({}, {}, {}, {}, { retried = true }, { saidFor = it }),
        )

        compose.onNodeWithContentDescription("Can't reach NAS").assertExists()
        assertEquals(10_000L, saidFor)
        compose.onNodeWithText("Try again").performClick()
        assertTrue(retried)
    }

    @Test
    fun `servers out of reach are counted`() {
        show({ LibraryUiState(lookFailed = LookFailed.OutOfReach(server = null, count = 2)) })

        compose.onNodeWithContentDescription("Can't reach 2 servers").assertExists()
    }

    /** The folder view on NAS, out of reach [why], with these books [kept] offline from it. */
    private fun outOfReach(
        why: FetchFailure = FetchFailure.OutOfReach,
        kept: List<BookItem> = listOf(book(1).copy(path = "server:nas/Books/Book 1.epub")),
    ) =
        LibraryUiState(
            view = LibraryView.Folders,
            places = listOf(Place.Device, nas),
            shelf = Shelf(place = nas),
            outOfReach = mapOf("nas" to why),
            unreached = Unreached(server, why, kept),
        )

    @Test
    fun `a server out of reach says why on its tab, over the books kept offline from it`() {
        var retried = false
        var edited: Server? = null
        show(
            { outOfReach() },
            servers = ServerActions({}, {}, {}, {}, { retried = true }, {}, { edited = it }),
        )

        compose.onNodeWithContentDescription("Out of reach").assertExists()
        compose.onNode(hasText("Can't reach NAS") and isHeading()).assertExists()
        compose.onNodeWithText("$NO_ANSWER Books kept offline still open.").assertExists()
        compose.onNodeWithText("Kept offline").assertExists()
        compose.onNodeWithText("Book 1").assertExists()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Edit server").performClick()
        assertTrue(retried)
        assertEquals(server, edited)
    }

    @Test
    fun `a server that turns kendai away says so, with no books kept offline to show`() {
        show({ outOfReach(FetchFailure.LoginRefused, kept = emptyList()) })

        compose.onNodeWithText("NAS turned kendai away").assertExists()
        compose.onNodeWithText("Kept offline").assertDoesNotExist()
        compose.onNodeWithText("Edit server").assertExists()
    }

    @Test
    fun `a server's card isn't said again in a snackbar, and its Try again waits for its look`() {
        var state by mutableStateOf(outOfReach().copy(lookFailed = LookFailed.OutOfReach("NAS")))
        show({ state })

        compose.onNodeWithContentDescription("Can't reach NAS").assertDoesNotExist()
        compose.onAllNodesWithText("Try again").assertCountEquals(1)
        compose.onNodeWithText("Try again").assertIsEnabled()
        state = state.copy(refreshing = true)
        compose.onNodeWithText("Try again").assertIsNotEnabled()
    }

    private companion object {
        const val NO_ANSWER =
            "It didn't answer. If you're away from home, check that Tailscale is on."
        const val BOOKS = 30
        const val OFFER = "Read books from your NAS or another computer, at home or over Tailscale."
    }
}
