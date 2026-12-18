package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.FetchFailure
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
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.ReadingData
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.library.LibraryView
import io.github.frankgrobbelaar.kendai.ui.library.LibraryViewModel
import io.github.frankgrobbelaar.kendai.ui.library.OfflineChoice
import io.github.frankgrobbelaar.kendai.ui.library.Place
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A server out of reach in the library's folder view: its tab's card, and what it offers. */
@RunWith(RobolectricTestRunner::class)
class ServerCardTest {
    // Queued, as the main thread is on a device, so what the screen sees in between shows.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var jobs: Jobs
    private lateinit var library: Library
    private lateinit var offline: FetchedBooks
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
                // The screen watches the library's folders from the moment it opens, so its
                // queries run on the test's scheduler, and none is still running as the database
                // closes after the test.
                .setQueryCoroutineContext(StandardTestDispatcher(main.dispatcher.scheduler))
                .build()
        Samples.epub(file("Books/Moby-Dick.epub"))
        Samples.epub(
            file("Books/Classics/Kokoro.epub"),
            title = "Kokoro",
            author = "Natsume Sōseki",
        )
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun file(path: String) = File(folder.root, path).apply { parentFile?.mkdirs() }

    /** A book on the NAS at [path], called [title]. */
    private fun onNas(path: String, title: String) {
        val book = Samples.epub(file("staging/${path.substringAfterLast('/')}"), title = title)
        nasFiles.put(path, book.readBytes())
    }

    private suspend fun TestScope.libraryScreen(): LibraryViewModel {
        val locations =
            Locations(
                device = DeviceFileSystem(),
                serverOf = { servers.find(it) },
                connect = { nasFiles },
            )
        offline = FetchedBooks(File(folder.root, ".offline"), locations, allocate = { _, _ -> })
        library =
            Library(
                dao = database.library(),
                files = locations,
                covers = Covers(File(folder.root, ".covers")),
                scope = backgroundScope,
                storageRoot = root,
            )
        library.addFolders(listOf("$root/Books"))
        jobs =
            Jobs(
                scope = backgroundScope,
                folder = File(folder.root, ".jobs"),
                converter = FakeConverter(),
                shelf = { _, _, _, _ -> },
                offline = offline,
            )
        val screen =
            LibraryViewModel(
                library = library,
                settings = KendaiSettings(MemoryStore()),
                storageAccess = { true },
                jobs = jobs,
                servers = servers,
                groups = Groups(database.groups(), io = StandardTestDispatcher(testScheduler)),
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
                syncSoon = {},
                // On the test's scheduler, so none of its queries outlives the test's database.
                compute = StandardTestDispatcher(testScheduler),
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    /**
     * A screen on NAS's tab with Little Nemo kept offline, Kokoro beside it in Comics not, and NAS
     * just found out of reach.
     */
    private suspend fun TestScope.nasOutOfReachWithNemoKept(): LibraryViewModel {
        servers.save(nas, Secret())
        onNas("/Comics/Nemo.epub", "Little Nemo")
        onNas("/Comics/Kokoro.epub", "Kokoro")
        val screen = libraryScreen()
        library.addFolders(listOf("server:nas/Comics"))
        library.lookSoon(setOf("nas")).await()
        offline.fetch("server:nas/Comics/Nemo.epub").close()
        screen.show(LibraryView.Folders)
        screen.showPlace(Place.OnServer("nas", "NAS"))
        nasFiles.reachable = false
        screen.refresh()
        screen.state.first { it.unreached != null && !it.refreshing }
        return screen
    }

    @Test
    fun `a server out of reach says why on its tab, with the books kept offline from it`() =
        runTest {
            val screen = nasOutOfReachWithNemoKept()

            val state = screen.state.first { it.unreached != null }
            assertEquals(mapOf("nas" to FetchFailure.OutOfReach), state.outOfReach)
            assertEquals(nas, state.unreached?.server)
            assertEquals(FetchFailure.OutOfReach, state.unreached?.why)
            assertEquals(listOf("Little Nemo"), state.unreached?.kept?.map { it.title })

            nasFiles.reachable = true
            screen.retryLook()
            screen.state.first { it.unreached == null && it.outOfReach.isEmpty() }
        }

    @Test
    fun `a server out of reach's card lists every book kept offline, finished books hidden or not`() =
        runTest {
            val screen = nasOutOfReachWithNemoKept()
            screen.toggle(checkNotNull(screen.state.value.unreached).kept.single())
            screen.state.first { it.selected.isNotEmpty() }
            screen.marking.status(ReadingStatus.Finished)
            screen.state.first {
                it.unreached?.kept?.singleOrNull()?.status == ReadingStatus.Finished
            }

            screen.sorting.showFinished(BookList.Folders, false)

            // Kept offline, it still opens, as the card says, so it's listed.
            val hiding = screen.state.first { !it.sortAndView.finished && it.unreached != null }
            assertEquals(listOf("Little Nemo"), hiding.unreached?.kept?.map { it.title })
        }

    @Test
    fun `the books on a server out of reach's card can be chosen, and their offline copies freed`() =
        runTest {
            val screen = nasOutOfReachWithNemoKept()
            val nemo = checkNotNull(screen.state.value.unreached).kept.single()

            screen.toggle(nemo)

            val choosing = screen.state.first { it.selected.isNotEmpty() }
            assertEquals(setOf(nemo.path), choosing.selected)
            assertEquals(OfflineChoice(free = listOf(nemo)), choosing.offline)
            screen.files.freeOffline()
            offline.fingerprints.first { it.isEmpty() }
        }

    @Test
    fun `Select all on a server out of reach's card chooses only the books on it`() = runTest {
        val screen = nasOutOfReachWithNemoKept()
        screen.open("server:nas/Comics")
        val card = screen.state.first { it.unreached != null && it.folder == "server:nas/Comics" }

        screen.selectAll()

        val choosing = screen.state.first { it.selected.isNotEmpty() }
        assertEquals(checkNotNull(card.unreached).kept.map { it.path }.toSet(), choosing.selected)
    }

    @Test
    fun `Back on a server out of reach's card goes to its tab's top, past the folders it hides`() =
        runTest {
            val screen = nasOutOfReachWithNemoKept()
            screen.open("server:nas/Comics/Old")
            screen.state.first { it.unreached != null && it.folder == "server:nas/Comics/Old" }

            screen.up()

            val up = screen.state.first { it.folder != "server:nas/Comics/Old" }
            assertNull(up.folder)
            assertNotNull(up.unreached)
        }

    @Test
    fun `Try again shows its look under way, as a pull does`() = runTest {
        val screen = nasOutOfReachWithNemoKept()
        val refreshing = mutableListOf<Boolean>()
        backgroundScope.launch { screen.state.collect { refreshing += it.refreshing } }
        nasFiles.reachable = true

        screen.retryLook()

        screen.state.first { it.unreached == null && !it.refreshing }
        assertTrue(true in refreshing)
    }
}
