package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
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
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.library.ForChosen
import io.github.frankgrobbelaar.kendai.ui.library.LibraryUiState
import io.github.frankgrobbelaar.kendai.ui.library.LibraryView
import io.github.frankgrobbelaar.kendai.ui.library.LibraryViewModel
import io.github.frankgrobbelaar.kendai.ui.library.LookFailed
import io.github.frankgrobbelaar.kendai.ui.library.MissingBook
import io.github.frankgrobbelaar.kendai.ui.library.Seeking
import io.github.frankgrobbelaar.kendai.ui.library.Sought
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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

/** The books missing from their groups: Find it, and Remove from library. */
@RunWith(RobolectricTestRunner::class)
class MissingBooksViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var library: Library
    private var made = 0

    private val servers =
        Servers(ServerStore(MemoryStore()), StoredSecrets(MemoryStore(), ReversingCipher()))
    private val nasFiles = FakeServer()
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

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

    private suspend fun TestScope.libraryScreen(): LibraryViewModel {
        val locations =
            Locations(
                device = DeviceFileSystem(),
                serverOf = { servers.find(it) },
                connect = { nasFiles },
            )
        val offline = FetchedBooks(File(folder.root, ".offline"), locations, allocate = { _, _ -> })
        library =
            Library(
                dao = database.library(),
                files = locations,
                covers = Covers(File(folder.root, ".covers")),
                scope = backgroundScope,
                storageRoot = root,
            )
        library.addFolders(listOf("$root/Books"))
        val io = StandardTestDispatcher(testScheduler)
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
                        shelf = { _, _, _, _ -> },
                        offline = offline,
                    ),
                servers = servers,
                groups = Groups(database.groups(), io = io, newId = { "group-${++made}" }),
                states = BookStates(database.states(), io = io),
                saved = SavedStateHandle(),
                offline = offline,
                deviceName = "Device",
                readingData = ReadingData(database.readingData(), OpenBooks(), io = io),
                compute = io,
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    /** Waits for the state that [ready] says is the one, and returns it. */
    private suspend fun LibraryViewModel.until(ready: (LibraryUiState) -> Boolean) =
        state.first(ready)

    @Test
    fun `a book whose files have gone stays in its groups, missing, until it's found or removed`() =
        runTest {
            val screen = libraryScreen()
            val books = screen.until { it.recent?.size == 3 }.recent.orEmpty()
            val kokoro = books.single { it.title == "Kokoro" }
            val locator =
                """{"href": "c.xhtml", "type": "text/html", "locations": {"position": 3}}"""
            database.places().keep(PlaceEntity(kokoro.fingerprint, locator, 0.5, savedAt = 1))
            screen.toggle(kokoro)
            screen.toggle(books.single { it.title == "Botchan" })
            screen.until { it.selected.size == 2 }
            screen.makeGroup("Japan", parent = null, forChosen = ForChosen.Add)
            screen.until { it.ticked.isNotEmpty() }
            screen.clearSelection()
            screen.show(LibraryView.Groups)
            screen.openGroup("group-1")
            screen.until { it.group?.id == "group-1" && it.books.size == 2 }
            val file = File(folder.root, "Books/Classics/Kokoro.epub")
            val bytes = file.readBytes()

            file.delete()
            screen.refresh()

            val japan = screen.until { it.groupShelf?.missing.orEmpty().isNotEmpty() }
            assertEquals(listOf("Botchan"), japan.books.map { it.title })
            val missing = japan.groupShelf?.missing.orEmpty().single()
            assertEquals("Kokoro", missing.book.title)
            assertEquals("Natsume Sōseki · EPUB", missing.book.meta)
            assertEquals("Device › Books › Classics", missing.lastSeen)
            // It isn't counted, as it can't be read.
            assertEquals(1, japan.group?.count?.books)

            // Find it looks through the library's folders, then says it isn't in any of them.
            screen.missing.find(kokoro.fingerprint)
            assertEquals(
                Seeking(kokoro.fingerprint, Sought.NotFound()),
                screen.until { it.seeking?.outcome != null }.seeking,
            )
            screen.missing.forget()
            assertNull(screen.until { it.seeking == null }.seeking)

            // Back anywhere the library looks, it's found.
            file("Books/Found/Kokoro.epub").writeBytes(bytes)
            screen.missing.find(kokoro.fingerprint)
            val found = screen.until { it.books.size == 2 && it.seeking?.outcome != null }
            assertEquals(Sought.Found, found.seeking?.outcome)
            assertEquals(emptyList<MissingBook>(), found.groupShelf?.missing)

            // Gone again, Remove from library stops showing it on this device, and nothing more:
            // its groups, which every device shares, keep it, and it's back in them as it was if
            // it turns up.
            File(folder.root, "Books/Found/Kokoro.epub").delete()
            screen.refresh()
            screen.until { it.groupShelf?.missing.orEmpty().isNotEmpty() }
            screen.missing.remove(kokoro.fingerprint)
            val removed = screen.until {
                it.groupShelf?.missing.orEmpty().isEmpty() && it.books.size == 1
            }
            assertEquals(1, removed.group?.count?.books)
            assertEquals(emptyList<Any>(), database.library().missing().first())
            assertTrue(
                database.groups().members().first().any { it.fingerprint == kokoro.fingerprint }
            )
            file.writeBytes(bytes)
            screen.refresh()
            screen.until { it.books.size == 2 }
            assertEquals(0.5, database.places().place(kokoro.fingerprint)?.progression)
        }

    @Test
    fun `find it names the server it couldn't reach, where the book may be`() = runTest {
        servers.save(nas, Secret())
        val nemo = Samples.epub(file("staging/Nemo.epub"), title = "Little Nemo")
        nasFiles.put("/Comics/Nemo.epub", nemo.readBytes())
        val screen = libraryScreen()
        library.addFolders(listOf("server:nas/Comics"))
        library.lookSoon(setOf("nas")).await()
        val kokoro = library.shelved.first().single { it.book.title == "Kokoro" }.book.fingerprint
        File(folder.root, "Books/Classics/Kokoro.epub").delete()
        library.lookSoon(setOf("nas")).await()
        nasFiles.reachable = false

        screen.missing.find(kokoro)

        val seeking = screen.until { it.seeking?.outcome != null }.seeking
        assertEquals(Sought.NotFound(LookFailed.OutOfReach("NAS")), seeking?.outcome)
    }
}
