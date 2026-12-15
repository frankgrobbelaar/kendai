package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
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
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.LibraryUiState
import io.github.frankgrobbelaar.kendai.ui.library.LibraryView
import io.github.frankgrobbelaar.kendai.ui.library.LibraryViewModel
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The library's search, over the view showing. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SearchViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase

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
        saved: SavedStateHandle = SavedStateHandle()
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
                settings = KendaiSettings(MemoryStore()),
                storageAccess = { true },
                jobs =
                    Jobs(
                        scope = backgroundScope,
                        folder = File(folder.root, ".jobs"),
                        converter = FakeConverter(),
                        shelf = { _, _, _ -> },
                        offline = offline,
                    ),
                servers = servers,
                groups = Groups(database.groups(), io = StandardTestDispatcher(testScheduler)),
                states = states(),
                saved = saved,
                offline = offline,
                deviceName = "Device",
                compute = StandardTestDispatcher(testScheduler),
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    private fun TestScope.states() =
        BookStates(database.states(), io = StandardTestDispatcher(testScheduler))

    /** The library's three books, once they're found. */
    private suspend fun LibraryViewModel.books(): Map<String, BookItem> =
        state.first { it.recent?.size == 3 }.recent.orEmpty().associateBy { it.title }

    /** Waits for the state that [ready] says is the one, and returns it. */
    private suspend fun LibraryViewModel.until(ready: (LibraryUiState) -> Boolean) =
        state.first(ready)

    private fun LibraryUiState.titles() = books.map { it.title }

    @Test
    fun `the search finds books by title, author and series, by title, once the typing pauses`() =
        runTest {
            val screen = libraryScreen()
            screen.books()

            screen.search.open()
            val open = screen.until { it.search?.words == "" }
            assertTrue(open.canGoUp)
            assertEquals(emptyList<String>(), open.titles())

            // Typed a letter at a time, nothing's searched for until the typing pauses.
            for (typed in listOf("s", "so", "SŌS", "SOSE")) {
                screen.search.type(typed)
                advanceTimeBy(100)
            }
            runCurrent()
            assertEquals("", screen.state.value.search?.words)
            assertEquals("SOSE", screen.state.value.search?.typed)
            advanceTimeBy(300)
            runCurrent()
            val byAuthor = screen.state.value
            assertEquals("SOSE", byAuthor.search?.words)
            assertEquals(listOf("Botchan", "Kokoro"), byAuthor.titles())

            screen.search.type("dick")
            assertEquals(listOf("Moby-Dick"), screen.until { it.search?.words == "dick" }.titles())
            screen.search.type("sea stories")
            val bySeries = screen.until { it.search?.words == "sea stories" }
            assertEquals(listOf("Botchan", "Kokoro", "Moby-Dick"), bySeries.titles())
            assertEquals(3, bySeries.search?.count?.books)

            // Words cleared are cleared at once.
            screen.search.type("")
            runCurrent()
            assertEquals(emptyList<String>(), screen.state.value.titles())
        }

    @Test
    fun `hidden books never show in the search`() = runTest {
        val screen = libraryScreen()
        val kokoro = screen.books().getValue("Kokoro").fingerprint
        screen.search.open()
        screen.search.type("natsume")
        screen.until { it.search?.books?.size == 2 }

        states().hide(listOf(kokoro))

        assertEquals(listOf("Botchan"), screen.until { it.search?.books?.size == 1 }.titles())
    }

    @Test
    fun `select all chooses what's found, over a page whose books it doesn't act on`() = runTest {
        val screen = libraryScreen()
        screen.books()
        screen.show(LibraryView.Authors)
        val authors = screen.until { it.categories?.rows?.size == 2 }
        screen.categories.open(LibraryView.Authors, authors.categories?.rows?.last()?.key)
        screen.until { it.category != null }

        screen.search.open()
        screen.search.type("moby")
        val found = screen.until { it.search?.words == "moby" }
        // The search is over the author's page, whose name doesn't count while it's open.
        assertNull(found.category)
        assertEquals(listOf("Moby-Dick"), found.listed.map { it.title })
        screen.selectAll()
        assertEquals(
            listOf("Moby-Dick"),
            screen.until { it.chosen.isNotEmpty() }.chosen.map { it.title },
        )

        // Back closes the search, and stops choosing, back on the page under it.
        screen.up()
        val page = screen.until { it.search == null && it.category != null }
        assertTrue(page.selected.isEmpty())
        assertEquals(listOf("Botchan", "Kokoro"), page.titles())

        // Showing another view closes the search too.
        screen.search.open()
        screen.until { it.search != null }
        screen.show(LibraryView.Home)
        assertNull(screen.until { it.view == LibraryView.Home }.search)
    }

    @Test
    fun `what's typed, what's found and what's chosen outlive kendai being closed behind its back`() =
        runTest {
            val saved = SavedStateHandle()
            val screen = libraryScreen(saved)
            screen.books()
            screen.search.open()
            screen.search.type("botchan")
            val found = screen.until { it.search?.words == "botchan" }
            screen.toggle(found.books.single())
            screen.until { it.selected.isNotEmpty() }

            val again = libraryScreen(SavedStateHandle(saved.keys().associateWith { saved[it] }))
            val back = again.until { it.search?.words == "botchan" && it.selected.isNotEmpty() }

            assertEquals("botchan", back.search?.typed)
            assertEquals(listOf("Botchan"), back.titles())
            assertEquals(listOf("Botchan"), back.chosen.map { it.title })
        }
}
