package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookFormat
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
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.LibraryUiState
import io.github.frankgrobbelaar.kendai.ui.library.LibraryView
import io.github.frankgrobbelaar.kendai.ui.library.LibraryViewModel
import io.github.frankgrobbelaar.kendai.ui.library.LookFailed
import io.github.frankgrobbelaar.kendai.ui.library.OfflineChoice
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.library.SearchFilters
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
class LibraryViewModelTest {
    // Queued, as the main thread is on a device, so what the screen sees in between shows.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var jobs: Jobs
    private lateinit var library: Library
    private lateinit var offline: FetchedBooks
    private var granted = true

    /** How many times the screen asked for a sync. */
    private var syncs = 0

    private val servers =
        Servers(ServerStore(MemoryStore()), StoredSecrets(MemoryStore(), ReversingCipher()))
    private val nasFiles = FakeServer()
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val box =
        Server(id = "box", name = "Box", kind = Server.Kind.Sftp, host = "box", port = 22)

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
                storageAccess = { granted },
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
                syncSoon = { syncs++ },
                // On the test's scheduler, so none of its queries outlives the test's database.
                compute = StandardTestDispatcher(testScheduler),
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    @Test
    fun `home shows what was added recently, found as the library opens`() = runTest {
        val screen = libraryScreen()

        val recent = screen.state.first { it.recent?.size == 2 }.recent.orEmpty()

        val moby = recent.single { it.title == "Moby-Dick" }
        assertEquals("Herman Melville · EPUB · Books", moby.meta)
        assertEquals(LibraryView.Home, screen.state.value.view)
    }

    @Test
    fun `the folder view goes down into folders and back up`() = runTest {
        val screen = libraryScreen()
        screen.state.first { it.recent?.size == 2 }

        screen.show(LibraryView.Folders)
        val top = screen.state.first { it.shelf != null }.shelf
        assertEquals(listOf("Books"), top?.folders?.map { it.name })

        screen.open("$root/Books")
        val books = screen.state.first { it.shelf?.folder == "$root/Books" }.shelf
        assertEquals(listOf("Classics"), books?.folders?.map { it.name })
        assertEquals(listOf("Moby-Dick"), books?.books?.map { it.title })

        screen.open("$root/Books/Classics")
        screen.state.first { it.shelf?.folder == "$root/Books/Classics" }
        screen.up()
        screen.state.first { it.shelf?.folder == "$root/Books" }
        screen.up()
        assertNull(
            screen.state.first { it.shelf?.folder == null && it.shelf != null }.shelf?.folder
        )
    }

    @Test
    fun `each server with folders in the library has a tab, holding only its own, named as it's renamed`() =
        runTest {
            servers.save(nas, Secret())
            onNas("/Comics/Nemo.epub", "Little Nemo")
            onNas("/Novels/Kokoro.epub", "Kokoro")
            val screen = libraryScreen()
            library.addFolders(listOf("server:nas/Comics", "server:nas/Novels"))
            library.lookSoon(setOf("nas")).await()

            screen.show(LibraryView.Folders)
            val device = screen.state.first { it.places.size == 2 && it.shelf?.count?.books == 2 }
            assertEquals(listOf(Place.Device, Place.OnServer("nas", "NAS")), device.places)
            assertEquals(Place.Device, device.place)
            assertEquals(listOf("Books"), device.shelf?.folders?.map { it.name })

            screen.showPlace(Place.OnServer("nas", "NAS"))
            val onNas =
                screen.state.first { it.place.serverId == "nas" && it.shelf?.count?.books == 2 }
            assertEquals(listOf("Comics", "Novels"), onNas.shelf?.folders?.map { it.name })

            servers.save(nas.copy(name = "Attic"), Secret())
            val attic = Place.OnServer("nas", "Attic")
            val renamed = screen.state.first { it.place == attic && attic in it.places }
            assertEquals(listOf(Place.Device, attic), renamed.places)
        }

    @Test
    fun `show in folder opens the folder a book's file is in, on its server too, with it chosen`() =
        runTest {
            servers.save(nas, Secret())
            onNas("/Novels/Kokoro.epub", "Kokoro")
            val screen = libraryScreen()
            library.addFolders(listOf("server:nas/Novels"))
            library.lookSoon(setOf("nas")).await()
            val kokoro = "$root/Books/Classics/Kokoro.epub"

            screen.inFolder.show(kokoro)

            val classics =
                screen.state.first {
                    it.shelf?.folder == "$root/Books/Classics" && it.selected.isNotEmpty()
                }
            assertEquals(LibraryView.Folders, classics.view)
            assertEquals(Place.Device, classics.place)
            assertEquals(setOf(kokoro), classics.selected)
            assertEquals(kokoro, classics.pointed)
            screen.inFolder.pointedOut()
            screen.state.first { it.pointed == null }

            val onNas = "server:nas/Novels/Kokoro.epub"
            screen.inFolder.show(onNas)
            val novels =
                screen.state.first {
                    it.shelf?.folder == "server:nas/Novels" && it.selected.isNotEmpty()
                }
            assertEquals("nas", novels.place.serverId)
            assertEquals(setOf(onNas), novels.selected)
            assertEquals(onNas, novels.pointed)
        }

    @Test
    fun `a server's top folder in the library is its tab's top, which going up comes back to`() =
        runTest {
            servers.save(nas, Secret())
            onNas("/Holmes.epub", "A Study in Scarlet")
            onNas("/Comics/Nemo.epub", "Little Nemo")
            val screen = libraryScreen()
            library.addFolders(listOf("server:nas"))
            library.lookSoon(setOf("nas")).await()
            screen.show(LibraryView.Folders)

            screen.showPlace(Place.OnServer("nas", "NAS"))
            val top =
                screen.state.first { it.shelf?.folder == "server:nas" && it.shelf.books.size == 1 }
            assertNull(top.folder)
            assertEquals(listOf("Comics"), top.shelf?.folders?.map { it.name })

            screen.open("server:nas/Comics")
            screen.state.first { it.shelf?.folder == "server:nas/Comics" }
            screen.up()
            // Back to the tab's top, where Back leaves the folder view.
            assertNull(screen.state.first { it.shelf?.folder == "server:nas" }.folder)
        }

    @Test
    fun `a pull syncs too`() = runTest {
        val screen = libraryScreen()

        screen.refresh()

        assertEquals(1, syncs)
    }

    @Test
    fun `a pull that can't finish says so, naming the server, until Try again finishes`() =
        runTest {
            servers.save(nas, Secret())
            onNas("/Comics/Nemo.epub", "Little Nemo")
            val screen = libraryScreen()
            library.addFolders(listOf("server:nas/Comics"))
            // The pull looks through the servers the screen knows of.
            screen.state.first { it.places.size == 2 }
            nasFiles.bug = IllegalStateException("A bug")

            screen.refresh()

            val failed = screen.state.first { it.lookFailed != null && !it.refreshing }
            assertEquals(LookFailed.Unfinished("NAS"), failed.lookFailed)
            nasFiles.bug = null
            screen.retryLook()
            // Not said while Try again's look is on its way, nor once it's finished.
            screen.state.first { it.lookFailed == null }
            library.lookSoon().await()
            delay(1)
            assertNull(screen.state.value.lookFailed)
            assertTrue(library.shelved.first().any { it.book.title == "Little Nemo" })
        }

    @Test
    fun `a pull with a server out of reach says so, keeping its books, until it's reached`() =
        runTest {
            servers.save(nas, Secret())
            onNas("/Comics/Nemo.epub", "Little Nemo")
            val screen = libraryScreen()
            library.addFolders(listOf("server:nas/Comics"))
            screen.state.first { it.places.size == 2 }
            library.lookSoon(setOf("nas")).await()
            nasFiles.reachable = false

            screen.refresh()

            val failed = screen.state.first { it.lookFailed != null && !it.refreshing }
            assertEquals(LookFailed.OutOfReach("NAS"), failed.lookFailed)
            assertTrue(library.shelved.first().any { it.book.title == "Little Nemo" })
            // Once it's been said a while, it's said again only when asked, as by a pull.
            screen.showLookFailed(10_000)
            delay(10_001)
            screen.state.first { it.lookFailed == null }
            screen.refresh()
            screen.state.first { it.lookFailed != null && !it.refreshing }

            nasFiles.reachable = true
            screen.retryLook()
            screen.state.first { it.lookFailed == null }
            assertTrue(library.shelved.first().any { it.book.title == "Little Nemo" })
        }

    /** A screen with NAS's folder in the library, which a pull has found out of reach. */
    private suspend fun TestScope.nasOutOfReach(): LibraryViewModel {
        servers.save(nas, Secret())
        onNas("/Comics/Nemo.epub", "Little Nemo")
        val screen = libraryScreen()
        library.addFolders(listOf("server:nas/Comics"))
        screen.state.first { it.places.size == 2 }
        nasFiles.reachable = false
        screen.refresh()
        screen.state.first { it.lookFailed != null && !it.refreshing }
        return screen
    }

    @Test
    fun `what went wrong isn't shown once a look that puts it right is done`() = runTest {
        val screen = nasOutOfReach()
        val seen = mutableListOf<LibraryUiState>()
        backgroundScope.launch { screen.state.collect { seen += it } }
        yield()

        nasFiles.reachable = true
        // NAS answers once the screen shows the look under way, so that's among the states seen,
        // however quick the look; each yield lets the collector take the state just shown.
        val answer = CompletableDeferred<Unit>()
        nasFiles.holding = answer
        val look = library.lookSoon(setOf("nas"))
        screen.state.first { it.finding != null }
        yield()
        answer.complete(Unit)
        look.await()
        screen.state.first { it.finding == null && it.lookFailed == null }
        yield()

        val done = seen.dropWhile { it.finding == null }.filter { it.finding == null }
        assertTrue(done.isNotEmpty())
        assertEquals(listOf<LookFailed?>(null), done.map { it.lookFailed }.distinct())
    }

    @Test
    fun `what went wrong and was said isn't shown again as a pull starts`() = runTest {
        val screen = nasOutOfReach()
        screen.showLookFailed(10_000)
        delay(10_001)
        screen.state.first { it.lookFailed == null }
        val shown = mutableListOf<LookFailed>()
        backgroundScope.launch {
            screen.state.collect { state ->
                if (state.finding == null) state.lookFailed?.let { shown += it }
            }
        }
        yield()
        nasFiles.reachable = true

        screen.refresh()
        library.lookSoon().await()
        screen.state.first { !it.refreshing }
        yield()

        assertEquals(emptyList<LookFailed>(), shown)
    }

    @Test
    fun `once said, what went wrong isn't said again by a look or a new name, but is once it changes`() =
        runTest {
            val screen = nasOutOfReach()
            screen.showLookFailed(10_000)
            delay(10_001)
            screen.state.first { it.lookFailed == null }

            library.lookSoon(setOf("nas")).await()
            servers.save(nas.copy(name = "Attic"), Secret())
            screen.state.first { Place.OnServer("nas", "Attic") in it.places }
            delay(1)
            assertNull(screen.state.value.lookFailed)

            // A second server out of reach is something new wrong.
            servers.save(box, Secret())
            library.addFolders(listOf("server:box/Novels"))
            library.lookSoon(setOf("nas", "box")).await()
            val both = screen.state.first { it.lookFailed != null }.lookFailed
            assertEquals(LookFailed.OutOfReach(server = null, count = 2), both)
        }

    @Test
    fun `what went wrong is said for its time from when it shows, however the screen turns`() =
        runTest {
            val screen = nasOutOfReach()

            screen.showLookFailed(10_000)
            delay(6_000)
            // Shown again, as the screen turns.
            screen.showLookFailed(10_000)
            delay(3_000)
            assertNotNull(screen.state.value.lookFailed)
            delay(1_001)
            assertNull(screen.state.value.lookFailed)
        }

    @Test
    fun `a look starting cuts short what went wrong being said`() = runTest {
        val screen = nasOutOfReach()
        screen.showLookFailed(10_000)
        delay(1_000)

        library.lookSoon(setOf("nas")).await()
        delay(1)

        assertNull(screen.state.value.lookFailed)
    }

    @Test
    fun `View on a server just added shows its tab`() = runTest {
        servers.save(nas, Secret())
        val screen = libraryScreen()
        library.addFolders(listOf("server:nas/Comics"))
        screen.announce("nas")
        screen.state.first { it.added != null }

        screen.viewAdded()

        val shown =
            screen.state.first {
                it.view == LibraryView.Folders && it.added == null && it.places.size == 2
            }
        assertEquals(Place.OnServer("nas", "NAS"), screen.state.first { it.shelf != null }.place)
        assertNull(shown.folder)
    }

    @Test
    fun `the folder view keeps its own sort and view`() = runTest {
        val screen = libraryScreen()

        screen.sorting.sort(BookList.Folders, SortBy.Author)
        screen.sorting.layout(BookList.Folders, Layout.Covers)

        val state = screen.state.first { it.lists[BookList.Folders]?.layout == Layout.Covers }
        assertEquals(SortBy.Author, state.lists[BookList.Folders]?.sort)
    }

    @Test
    fun `a long press starts choosing books, and the FB2 books chosen convert as a job`() =
        runTest {
            Samples.fb2(file("Books/Valley.fb2"))
            val screen = libraryScreen()
            val recent = screen.state.first { it.recent?.size == 3 }.recent.orEmpty()
            val valley = recent.single { it.format == BookFormat.Fb2 }
            val moby = recent.single { it.title == "Moby-Dick" }

            screen.toggle(moby)
            screen.toggle(valley)

            val choosing = screen.state.first { it.selected.size == 2 }
            assertEquals(listOf(moby, valley).map { it.path }.toSet(), choosing.selected)
            // By its file, as the book may have been listed again since, its authors read.
            val conversion = choosing.conversions.single()
            assertEquals(BookFormat.Epub to BookFormat.Fb2, conversion.into to conversion.from)
            assertEquals(listOf(valley.path), conversion.books.map { it.path })

            screen.convert(BookFormat.Epub)

            assertTrue(screen.state.first { it.selected.isEmpty() }.conversions.isEmpty())
            val job = jobs.all.first { it.isNotEmpty() }.single()
            assertEquals(listOf(valley.path), job.books.map { it.path })
            assertEquals(BookFormat.Epub, job.into)
        }

    @Test
    fun `a book chosen in a view of books is all its files, and in Folders the file chosen`() =
        runTest {
            // Moby-Dick in two folders, as one book.
            file("Books/Moby-Dick.epub").copyTo(file("Books/Classics/Moby-Dick.epub"))
            val classics = "$root/Books/Classics/Moby-Dick.epub"
            val screen = libraryScreen()
            // Home lists a book by its first file by path: Classics', once the look has found it.
            // Linux lists a folder's files in no set order, so the look may find the other first,
            // and a book chosen by a file it's then no longer listed by is let go.
            val recent =
                screen.state
                    .first { state -> state.recent.orEmpty().any { it.path == classics } }
                    .recent
                    .orEmpty()
            val moby = recent.single { it.title == "Moby-Dick" }

            screen.toggle(moby)

            val both = screen.state.first { it.chosenFiles.singleOrNull()?.size == 2 }.chosenFiles
            assertEquals(moby.path, both.single().first().path)
            val paths = setOf("$root/Books/Moby-Dick.epub", classics)
            assertEquals(paths, both.single().map { it.path }.toSet())

            screen.clearSelection()
            screen.show(LibraryView.Folders)
            screen.open("$root/Books/Classics")
            val shelf = screen.state.first { it.shelf?.folder == "$root/Books/Classics" }.shelf
            screen.toggle(checkNotNull(shelf).books.single { it.title == "Moby-Dick" })

            val one = screen.state.first { it.chosenFiles.isNotEmpty() }.chosenFiles
            assertEquals(listOf(listOf(classics)), one.pathsOf())
            screen.files.delete()

            jobs.all.first { all -> all.any { it.status == Job.Status.Saved } }
            assertTrue(File("$root/Books/Moby-Dick.epub").exists())
            assertFalse(File(classics).exists())
        }

    private fun List<List<BookItem>>.pathsOf() = map { files -> files.map { it.path } }

    @Test
    fun `the server books chosen are kept offline as a job, and their room freed again`() =
        runTest {
            servers.save(nas, Secret())
            onNas("/Comics/Nemo.epub", "Little Nemo")
            val screen = libraryScreen()
            library.addFolders(listOf("server:nas/Comics"))
            library.lookSoon(setOf("nas")).await()
            val recent =
                screen.state
                    .first { state -> state.recent.orEmpty().any { it.title == "Little Nemo" } }
                    .recent
                    .orEmpty()
            val nemo = recent.single { it.title == "Little Nemo" }
            val moby = recent.single { it.title == "Moby-Dick" }

            screen.toggle(nemo)
            screen.toggle(moby)
            val choosing = screen.state.first { it.selected.size == 2 && it.places.size == 2 }
            assertEquals(
                OfflineChoice(keep = listOf(nemo), servers = listOf("NAS")),
                choosing.offline,
            )
            screen.files.keepOffline()

            assertEquals(OfflineChoice(), screen.state.first { it.selected.isEmpty() }.offline)
            val job = jobs.all.first { all -> all.any { it.status == Job.Status.Saved } }.single()
            // As the library last found its file, for a copy in the cache to be checked against.
            assertEquals(
                listOf(JobBook(nemo.path, nemo.title, nemo.fingerprint, nemo.size, modified = 1)),
                job.books,
            )
            assertEquals("NAS", job.from)
            assertEquals(setOf(nemo.fingerprint), offline.fingerprints.value)

            screen.toggle(nemo)
            val kept = screen.state.first { it.selected.size == 1 }.offline
            assertEquals(OfflineChoice(free = listOf(nemo)), kept)
            screen.files.freeOffline()
            offline.fingerprints.first { it.isEmpty() }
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
    fun `with every folder hidden, the library says so, rather than that it has none`() = runTest {
        val screen = libraryScreen()
        val states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler))

        states.hideFolder("$root/Books")

        val hidden = screen.state.first { it.foldersHidden }
        assertTrue(hidden.hasFolders)
        assertFalse(hidden.showsBooks)
        states.unhideFolder("$root/Books")
        screen.state.first { !it.foldersHidden && it.showsBooks }
    }

    // Every state is seen as it comes, rather than only the latest.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a library's first folder never shows as hidden on its way in`() = runTest {
        val screen = libraryScreen()
        library.removeFolder("$root/Books")
        screen.state.first { !it.hasFolders }
        val hidden = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            screen.state.collect { hidden += it.foldersHidden }
        }

        library.addFolders(listOf("$root/Books"))
        screen.state.first { it.hasFolders }

        assertFalse(true in hidden)
    }

    @Test
    fun `a book found on a server out of reach is listed by its copy on the device, which opens`() =
        runTest {
            servers.save(nas, Secret())
            // Moby-Dick on the NAS too, byte for byte.
            nasFiles.put("/Books/Moby-Dick.epub", file("Books/Moby-Dick.epub").readBytes())
            val screen = libraryScreen()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            nasFiles.reachable = false
            screen.refresh()
            screen.state.first { it.outOfReach.isNotEmpty() && !it.refreshing }

            screen.search.open()
            screen.search.filter(SearchFilters(place = Place.OnServer("nas", "NAS")))

            val found = screen.state.first { it.search?.books.orEmpty().isNotEmpty() }.search
            assertEquals(listOf("$root/Books/Moby-Dick.epub"), found?.books?.map { it.path })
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
    fun `Try again shows its look under way, as a pull does`() = runTest {
        val screen = nasOutOfReachWithNemoKept()
        val refreshing = mutableListOf<Boolean>()
        backgroundScope.launch { screen.state.collect { refreshing += it.refreshing } }
        nasFiles.reachable = true

        screen.retryLook()

        screen.state.first { it.unreached == null && !it.refreshing }
        assertTrue(true in refreshing)
    }

    @Test
    fun `select all chooses the view's books, and changing the view stops choosing`() = runTest {
        val screen = libraryScreen()
        val recent = screen.state.first { it.recent?.size == 2 }.recent.orEmpty()

        screen.toggle(recent.first())
        screen.selectAll()
        val all = screen.state.first { it.selected.size == 2 }
        assertEquals(recent.map { it.path }.toSet(), all.selected)
        assertTrue(all.conversions.isEmpty())

        screen.toggle(recent.first())
        screen.toggle(recent.last())
        assertTrue(screen.state.first { it.selected.isEmpty() }.chosen.isEmpty())

        screen.selectAll()
        screen.state.first { it.selected.size == 2 }
        screen.show(LibraryView.Folders)
        val folders = screen.state.first { it.view == LibraryView.Folders && it.shelf != null }
        assertTrue(folders.selected.isEmpty())
    }

    @Test
    fun `says so when kendai can no longer read the device`() = runTest {
        val screen = libraryScreen()
        screen.state.first { it.recent != null }

        granted = false
        screen.recheckAccess()

        assertFalse(screen.state.first { !it.access }.access)
    }
}
