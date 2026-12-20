package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.Groups
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.ReadingData
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.HomeList
import io.github.frankgrobbelaar.kendai.ui.library.LibraryUiState
import io.github.frankgrobbelaar.kendai.ui.library.LibraryView
import io.github.frankgrobbelaar.kendai.ui.library.LibraryViewModel
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Each list of books sorted and laid out as its Sort and view sheet sets it. */
@RunWith(RobolectricTestRunner::class)
class SortViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private var made = 0

    private val root
        get() = folder.root.toPath().invariantSeparatorsPathString

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .setQueryCoroutineContext(StandardTestDispatcher(main.dispatcher.scheduler))
                .build()
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.epub(
            file("Books/Classics/Kokoro.epub"),
            title = "Kokoro",
            author = "Natsume Sōseki",
        )
        Samples.epub(
            file("Books/Classics/Botchan.epub"),
            title = "Botchan",
            author = "Natsume Sōseki",
        )
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun file(path: String) = File(folder.root, path).apply { parentFile?.mkdirs() }

    private suspend fun TestScope.libraryScreen(
        settings: KendaiSettings = KendaiSettings(MemoryStore())
    ): LibraryViewModel {
        val servers =
            Servers(ServerStore(MemoryStore()), StoredSecrets(MemoryStore(), ReversingCipher()))
        val locations =
            Locations(
                device = DeviceFileSystem(),
                serverOf = { servers.find(it) },
                connect = { error("No servers here") },
            )
        val offline = FetchedBooks(File(folder.root, ".offline"), locations, allocate = { _, _ -> })
        val library =
            Library(
                dao = database.library(),
                files = locations,
                covers = Covers(File(folder.root, ".covers")),
                scope = backgroundScope,
                storageRoot = root,
            )
        library.addFolders(listOf("$root/Books"))
        val screen =
            LibraryViewModel(
                library = library,
                settings = settings,
                storageAccess = { true },
                jobs =
                    Jobs(
                        scope = backgroundScope,
                        folder = File(folder.root, ".jobs"),
                        converter = FakeConverter(),
                        shelf = { _, _, _, _ -> },
                        offline = offline,
                    ),
                servers = servers,
                groups =
                    Groups(
                        database.groups(),
                        io = StandardTestDispatcher(testScheduler),
                        newId = { "group-${++made}" },
                    ),
                states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler)),
                saved = SavedStateHandle(),
                offline = offline,
                deviceName = "Device",
                readingData =
                    ReadingData(
                        database.readingData(),
                        OpenBooks(),
                        io = StandardTestDispatcher(testScheduler),
                    ),
                compute = StandardTestDispatcher(testScheduler),
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    /** The library's three books, once they're found. */
    private suspend fun LibraryViewModel.books(): Map<String, BookItem> =
        state.first { it.recent?.size == 3 }.recent.orEmpty().associateBy { it.title }

    /** Waits for the state that [ready] says is the one, and returns it. */
    private suspend fun LibraryViewModel.until(ready: (LibraryUiState) -> Boolean) =
        state.first(ready)

    /**
     * Keeps [book]'s place, [progression] of the way through, read [at]: in turn, as kendai keeps
     * them, as one kept after another was read after it, whatever the clock said.
     */
    private suspend fun read(book: BookItem, progression: Double, at: Long) {
        val locator = """{"href": "c.xhtml", "type": "text/html", "locations": {"position": 3}}"""
        database.places().keep(PlaceEntity(book.fingerprint, locator, progression, savedAt = at))
    }

    private fun LibraryUiState.titles() = books.map { it.title }

    /** Opens the page of the only author, series or kind in [view] whose row says [name]. */
    private suspend fun LibraryViewModel.openPage(view: LibraryView, name: String) {
        show(view)
        val rows = until { it.view == view && it.categories?.rows?.isNotEmpty() == true }
        val row = rows.categories?.rows.orEmpty().single { name in it.name.toString() }
        categories.open(view, row.key)
        until { it.view == view && it.category?.key == row.key }
    }

    @Test
    fun `each view's pages keep their own sort, which outlives kendai`() = runTest {
        val settings = KendaiSettings(MemoryStore())
        val screen = libraryScreen(settings)
        val books = screen.books()
        read(books.getValue("Botchan"), progression = 0.1, at = 2)
        read(books.getValue("Kokoro"), progression = 0.5, at = 5)
        read(books.getValue("Moby-Dick"), progression = 0.25, at = 9)

        screen.openPage(LibraryView.Authors, "Sōseki")
        val soseki = screen.until { it.titles() == listOf("Botchan", "Kokoro") }
        assertEquals(BookList.Authors, soseki.bookList)
        screen.sorting.sort(BookList.Authors, SortBy.Progress)
        // With the order they're in, so the list can show them from the top.
        val sorted = screen.until { it.titles() == listOf("Kokoro", "Botchan") }
        assertEquals(SortBy.Progress, sorted.categories?.sortedBy)

        // A series' page is in the series' own order, then by title, until it's set otherwise.
        screen.openPage(LibraryView.Series, "Sea stories")
        val sea = screen.until { it.titles() == listOf("Botchan", "Kokoro", "Moby-Dick") }
        assertEquals(SortBy.SeriesOrder, sea.sortAndView.sort)
        screen.sorting.sort(BookList.Series, SortBy.LastRead)
        screen.until { it.titles() == listOf("Moby-Dick", "Kokoro", "Botchan") }

        // Its top lists series, not books, so there's nothing there to sort.
        screen.categories.open(LibraryView.Series, null)
        assertNull(screen.until { it.view == LibraryView.Series && it.category == null }.bookList)

        // Opened again, kendai finds each as it was left.
        val again = libraryScreen(settings)
        again.books()
        again.openPage(LibraryView.Authors, "Sōseki")
        again.until { it.titles() == listOf("Kokoro", "Botchan") }
    }

    @Test
    fun `a group's books can hide those finished, and select all leaves them out`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()
        read(books.getValue("Botchan"), progression = 1.0, at = 3)
        screen.makeGroup("Shelf", parent = null)
        screen.until { it.groups.size == 1 }
        books.values.forEach(screen::toggle)
        screen.until { it.selected.size == 3 }
        screen.setChosenIn("group-1", inside = true)
        screen.until { it.groups.single().group.count.books == 3 }
        screen.clearSelection()
        screen.show(LibraryView.Groups)
        screen.openGroup("group-1")
        val shelf = screen.until { it.group != null && it.books.size == 3 }
        assertEquals(BookList.Groups, shelf.bookList)
        assertEquals(SortBy.Title, shelf.groupShelf?.sortedBy)

        screen.sorting.showFinished(BookList.Groups, false)
        screen.until { it.titles() == listOf("Kokoro", "Moby-Dick") }
        screen.selectAll()

        val chosen = screen.until { it.selected.isNotEmpty() }
        assertEquals(listOf("Kokoro", "Moby-Dick"), chosen.chosen.map { it.title })

        screen.clearSelection()
        screen.sorting.showFinished(BookList.Groups, true)
        screen.until { it.titles() == listOf("Botchan", "Kokoro", "Moby-Dick") }
    }

    @Test
    fun `home's pages each keep their own sort and view, as covers until set otherwise`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            read(books.getValue("Kokoro"), progression = 0.5, at = 5)
            read(books.getValue("Moby-Dick"), progression = 0.25, at = 9)

            screen.seeAll(HomeList.ContinueReading)
            val reading = screen.until { it.titles() == listOf("Moby-Dick", "Kokoro") }
            assertEquals(BookList.ContinueReading, reading.bookList)
            assertEquals(SortAndView(SortBy.LastRead, Layout.Covers), reading.sortAndView)
            assertEquals(SortBy.LastRead, reading.seeingSortedBy)
            screen.sorting.sort(BookList.ContinueReading, SortBy.Title)
            screen.sorting.layout(BookList.ContinueReading, Layout.List)
            screen.until {
                it.titles() == listOf("Kokoro", "Moby-Dick") && it.sortAndView.layout == Layout.List
            }

            screen.seeAll(HomeList.RecentlyAdded)
            val recent = screen.until { it.seeing == HomeList.RecentlyAdded && it.books.size == 3 }
            assertEquals(SortAndView(SortBy.Added, Layout.Covers), recent.sortAndView)
            screen.sorting.sort(BookList.RecentlyAdded, SortBy.Author)
            screen.until { it.titles() == listOf("Moby-Dick", "Botchan", "Kokoro") }

            // Home's own lists are as they always are, with nothing to sort.
            screen.seeAll(null)
            val home = screen.until { it.seeing == null }
            assertNull(home.bookList)
            assertEquals(listOf("Moby-Dick", "Kokoro"), home.reading.orEmpty().map { it.title })
        }

    @Test
    fun `a folder's books sort by how far through, and the search's as its own sheet says`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.books()
            read(books.getValue("Kokoro"), progression = 0.5, at = 2)
            read(books.getValue("Moby-Dick"), progression = 0.05, at = 5)
            read(books.getValue("Botchan"), progression = 0.1, at = 9)
            screen.show(LibraryView.Folders)
            screen.open("$root/Books/Classics")
            screen.until { it.shelf?.folder == "$root/Books/Classics" && it.books.size == 2 }

            screen.sorting.sort(BookList.Folders, SortBy.Progress)
            val classics = screen.until { it.titles() == listOf("Kokoro", "Botchan") }
            assertEquals(BookList.Folders, classics.bookList)
            assertEquals(SortBy.Progress, classics.shelf?.sortedBy)
            screen.sorting.sort(BookList.Folders, SortBy.LastRead)
            screen.until { it.titles() == listOf("Botchan", "Kokoro") }

            // The search keeps its own sort, by title until it's set otherwise.
            screen.search.open()
            screen.search.type("o")
            val found = screen.until { it.search?.words == "o" && it.books.size == 3 }
            assertEquals(BookList.Search, found.bookList)
            assertEquals(SortBy.Title, found.search?.sortedBy)
            assertEquals(listOf("Botchan", "Kokoro", "Moby-Dick"), found.titles())
            screen.sorting.sort(BookList.Search, SortBy.LastRead)
            screen.until { it.titles() == listOf("Botchan", "Moby-Dick", "Kokoro") }
            screen.sorting.sort(BookList.Search, SortBy.Progress)
            screen.until { it.titles() == listOf("Kokoro", "Botchan", "Moby-Dick") }
        }

    @Test
    fun `recently added's page says its books are finished only when it's hiding some`() = runTest {
        val screen = libraryScreen()
        val books = screen.books()
        screen.seeAll(HomeList.RecentlyAdded)
        screen.sorting.showFinished(BookList.RecentlyAdded, false)

        // With none finished, there's nothing to hide.
        val none = screen.until { it.seeing == HomeList.RecentlyAdded && !it.sortAndView.finished }
        assertEquals(3, none.books.size)
        assertFalse(none.finishedHidden)

        read(books.getValue("Botchan"), progression = 1.0, at = 3)
        val hiding = screen.until { it.finishedHidden }
        assertEquals(setOf("Kokoro", "Moby-Dick"), hiding.titles().toSet())
    }

    @Test
    fun `by author goes by the names authors are sorted by, as the view by author has them`() =
        runTest {
            Samples.epub(
                file("Books/Emma.epub"),
                title = "Emma",
                creators = """<dc:creator opf:file-as="Austen, Jane">Jane Austen</dc:creator>""",
            )
            Samples.epub(
                file("Books/Scarlet.epub"),
                title = "A Study in Scarlet",
                creators =
                    """<dc:creator opf:file-as="Doyle, Arthur Conan">Arthur Conan Doyle</dc:creator>""",
            )
            Samples.epub(file("Books/Nana.epub"), title = "Nana", author = "Émile Zola")
            Samples.epub(file("Books/Teeth.epub"), title = "White Teeth", author = "Zadie Smith")
            val screen = libraryScreen()
            screen.show(LibraryView.Folders)
            screen.open("$root/Books")
            screen.until { it.shelf?.folder == "$root/Books" && it.books.size == 5 }

            screen.sorting.sort(BookList.Folders, SortBy.Author)

            // Austen and Doyle by their surnames, then Émile with the E's, by their names.
            screen.until {
                it.titles() ==
                    listOf("Emma", "A Study in Scarlet", "Nana", "Moby-Dick", "White Teeth")
            }
        }
}
