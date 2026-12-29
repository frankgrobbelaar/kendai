package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.CopyEntity
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.FolderChanges
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.library.TakenOut
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.settings.HiddenFolderItem
import io.github.frankgrobbelaar.kendai.ui.settings.LeftOutItem
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersUiState
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersViewModel
import io.github.frankgrobbelaar.kendai.ui.settings.RemovedItem
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Settings › Library folders: the library's folders, by where they are. */
@RunWith(RobolectricTestRunner::class)
class LibraryFoldersViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var library: Library

    /** The books kept offline, by fingerprint, and those the library freed the room of. */
    private val kept = mutableSetOf<String>()
    private val freed = MutableStateFlow(emptyList<String>())

    private val servers =
        Servers(ServerStore(MemoryStore()), StoredSecrets(MemoryStore(), ReversingCipher()))
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val box =
        Server(id = "box", name = "Seedbox", kind = Server.Kind.Sftp, host = "box", port = 22)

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
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    /** The library, writing down the folders taken out in [takenOut], if it's given. */
    private fun TestScope.libraryOf(takenOut: File? = null) =
        Library(
            dao = database.library(),
            files = DeviceFileSystem(),
            covers = Covers(File(folder.root, ".covers")),
            scope = backgroundScope,
            storageRoot = root,
            keptOffline = { kept.toSet() },
            freeOffline = { book -> freed.update { it + book } },
            takenOut = takenOut,
        )

    private suspend fun TestScope.foldersScreen(
        vararg folders: String,
        takenOut: File? = null,
    ): LibraryFoldersViewModel {
        library = libraryOf(takenOut)
        library.addFolders(folders.toList())
        val screen =
            LibraryFoldersViewModel(
                library = library,
                servers = servers,
                states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler)),
                device = "Device",
                storageRoot = root,
                compute = StandardTestDispatcher(testScheduler),
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    @Test
    fun `each place has a section of its own, a server's named as it's renamed`() = runTest {
        servers.save(nas, Secret())
        servers.save(box, Secret())
        val screen = foldersScreen("$root/Books", "server:nas/Comics", "server:nas/Novels")

        val sections = screen.state.first { it.places?.size == 2 }.places.orEmpty()
        assertEquals(listOf(Place.Device, Place.OnServer("nas", "NAS")), sections.map { it.place })
        assertEquals(listOf("Books"), sections[0].folders.map { it.name })
        assertEquals(listOf("Comics", "Novels"), sections[1].folders.map { it.name })

        servers.save(nas.copy(name = "Attic"), Secret())
        screen.state.first { it.places?.lastOrNull()?.place == Place.OnServer("nas", "Attic") }
    }

    @Test
    fun `only places with folders have a section, and every server can have one added`() = runTest {
        servers.save(nas, Secret())
        servers.save(box, Secret())
        val screen = foldersScreen("server:nas/Comics")

        val state = screen.state.first { it.places != null }
        assertEquals(
            listOf(Place.OnServer("nas", "NAS")),
            state.places.orEmpty().map { it.place },
        )
        assertEquals(
            listOf(Place.OnServer("nas", "NAS"), Place.OnServer("box", "Seedbox")),
            state.servers,
        )
    }

    @Test
    fun `a server's folder is removed as the device's are, and a server's top is named after it`() =
        runTest {
            servers.save(nas, Secret())
            servers.save(box, Secret())
            val screen = foldersScreen("$root/Books", "server:nas/Comics", "server:box")

            val seedbox =
                screen.state.first { it.places?.size == 3 }.places.orEmpty().last().folders
            assertEquals(listOf("Seedbox"), seedbox.map { it.name })

            screen.remove("server:nas/Comics")

            val left = screen.state.first { it.places?.size == 2 }.places.orEmpty()
            assertEquals(
                listOf(Place.Device, Place.OnServer("box", "Seedbox")),
                left.map { it.place },
            )
            assertEquals(listOf("$root/Books", "server:box"), library.folders.first().sorted())
        }

    @Test
    fun `the folders left out show under the one they're left out of, each put back on its own`() =
        runTest {
            servers.save(nas, Secret())
            val screen = foldersScreen("server:nas", "$root/Books")
            val changes =
                FolderChanges(
                    leftOut =
                        setOf("server:nas/Films", "$root/Books/Comics", "$root/Books/Classics/Old")
                )
            database.library().arrange(changes, now = 1)

            val leftOut =
                screen.state
                    .first { it.places?.last()?.leftOut?.isNotEmpty() == true }
                    .places
                    .orEmpty()
                    .map { it.leftOut }
            assertEquals(
                listOf(
                    mapOf(
                        "$root/Books" to
                            listOf(
                                // Said to be in the folder it's in.
                                LeftOutItem("$root/Books/Classics/Old", "Old", "Classics"),
                                LeftOutItem("$root/Books/Comics", "Comics", "Books"),
                            )
                    ),
                    // A server's top by the server's name.
                    mapOf("server:nas" to listOf(LeftOutItem("server:nas/Films", "Films", "NAS"))),
                ),
                leftOut,
            )

            screen.putBack("$root/Books/Comics")

            screen.state.first { it.places?.first()?.leftOut?.get("$root/Books")?.size == 1 }
            assertEquals(
                listOf("$root/Books/Classics/Old", "server:nas/Films"),
                library.leftOut.first(),
            )
        }

    @Test
    fun `a folder removed says so, and Undo puts it back with its books until it's let go`() =
        runTest {
            val screen = foldersScreen("$root/Books", "$root/Comics")
            Samples.epub(File(folder.root, "Books").apply { mkdirs() }.resolve("Moby-Dick.epub"))
            library.lookSoon().await()
            val books = { state: LibraryFoldersUiState ->
                state.places?.singleOrNull()?.folders?.find { it.name == "Books" }
            }
            screen.state.first { books(it)?.count?.books == 1 }

            screen.remove("$root/Books")
            val removed = screen.state.first { it.removed != null && books(it) == null }
            assertEquals(RemovedItem("$root/Books", "Books", id = 1), removed.removed)
            screen.undo()
            screen.state.first { it.removed == null && books(it)?.count?.books == 1 }

            // Let go, it can't be undone.
            screen.remove("$root/Comics")
            screen.state.first {
                it.removed?.name == "Comics" && it.places?.single()?.folders?.size == 1
            }
            screen.forgetRemoved(id = 2)
            screen.undo()
            library.lookSoon().await()
            assertEquals(listOf("$root/Books"), library.folders.first())
            assertEquals(null, screen.state.value.removed)
        }

    @Test
    fun `a folder removed keeps its books offline until it's let go, so Undo puts them back kept`() =
        runTest {
            val screen = foldersScreen("server:nas/Comics", "server:nas/Films")
            shelve("Nemo", "server:nas/Comics/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
            shelve("Typee", "server:nas/Films/Typee.epub", "server:nas/Films")
            kept += listOf("Nemo", "Typee")

            screen.remove("server:nas/Comics")
            screen.state.first { it.removed?.path == "server:nas/Comics" }
            // Gone before it's put back: taken out again while still on its way out, it could be
            // put back after, and so never let go.
            library.folders.first { "server:nas/Comics" !in it }
            screen.undo()
            library.folders.first { "server:nas/Comics" in it }
            assertEquals(emptyList<String>(), freed.value)
            // Taken out again, it's let go once Undo isn't offered, as when another's taken out.
            screen.remove("server:nas/Comics")
            screen.remove("server:nas/Films")
            freed.first { it == listOf("Nemo") }
            // The last taken out is let go as the screen closes.
            close(screen)
            freed.first { it == listOf("Nemo", "Typee") }
        }

    @Test
    fun `Undo's time running out for one taken out before leaves the last one's Undo as it is`() =
        runTest {
            val screen = foldersScreen("server:nas/Comics", "server:nas/Films")
            shelve("Nemo", "server:nas/Comics/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
            shelve("Typee", "server:nas/Films/Typee.epub", "server:nas/Films")
            kept += listOf("Nemo", "Typee")
            screen.remove("server:nas/Comics")
            screen.remove("server:nas/Films")
            freed.first { it == listOf("Nemo") }

            // The first one's time runs out a moment after the second was taken out.
            screen.forgetRemoved(id = 1)
            assertEquals("server:nas/Films", screen.state.value.removed?.path)
            screen.undo()

            library.folders.first { it == listOf("server:nas/Films") }
            assertEquals(listOf("Nemo"), freed.value)
        }

    /** What [file] has written down: the folders taken out, each with its books kept offline. */
    private fun writtenIn(file: File): Map<String, Set<String>> =
        Json.decodeFromString<Map<String, TakenOut>>(file.readText()).values.associate {
            it.path to it.kept.keys
        }

    @Test
    fun `a folder taken out as kendai ends lets its books kept offline go as it next starts`() =
        runTest {
            val written = File(folder.root, "folders-taken-out.json")
            foldersScreen(
                "server:nas/Comics",
                "server:nas/Shows",
                "server:nas/Films",
                takenOut = written,
            )
            shelve("Nemo", "server:nas/Comics/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
            shelve("Omoo", "server:nas/Shows/Omoo.epub", "server:nas/Shows")
            shelve("Typee", "server:nas/Films/Typee.epub", "server:nas/Films")
            kept += listOf("Nemo", "Omoo", "Typee")
            // Films is put back with Undo, which forgets it was taken out, Shows let go, and
            // Comics is still offered for Undo as kendai ends.
            library.putBack(library.removeFolder("server:nas/Films"))
            assertEquals(emptyMap<String, Set<String>>(), writtenIn(written))
            library.letGo(CompletableDeferred(library.removeFolder("server:nas/Shows"))).join()
            library.removeFolder("server:nas/Comics")
            assertEquals(mapOf("server:nas/Comics" to setOf("Nemo")), writtenIn(written))

            // As kendai starts again.
            libraryOf(written).clearLeftovers()

            assertEquals(listOf("Omoo", "Nemo"), freed.value)
            // Let go of once.
            libraryOf(written).clearLeftovers()
            assertEquals(listOf("Omoo", "Nemo"), freed.value)
        }

    @Test
    fun `a folder taken out and added back before it's let go keeps its books kept offline`() =
        runTest {
            val written = File(folder.root, "folders-taken-out.json")
            foldersScreen("server:nas/Comics", "server:nas/Films", takenOut = written)
            shelve("Nemo", "server:nas/Comics/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
            shelve("Typee", "server:nas/Films/Typee.epub", "server:nas/Films")
            kept += listOf("Nemo", "Typee")

            // Comics is added back while Undo's offered, before a look finds its books again,
            // then let go as Undo isn't offered any more.
            val comics = library.removeFolder("server:nas/Comics")
            library.addFolders(listOf("server:nas/Comics"))
            library.letGo(CompletableDeferred(comics)).join()
            // Films is added back too, but kendai ends before letting it go.
            library.removeFolder("server:nas/Films")
            library.addFolders(listOf("server:nas/Films"))
            libraryOf(written).clearLeftovers()

            assertEquals(emptyList<String>(), freed.value)
            assertEquals(emptyMap<String, Set<String>>(), writtenIn(written))
        }

    @Test
    fun `a folder inside one taken out, added before it's let go, keeps its books kept offline`() =
        runTest {
            foldersScreen("server:nas/Comics")
            shelve("Nemo", "server:nas/Comics/Marvel/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
            shelve("Typee", "server:nas/Comics/Typee.cbz", "server:nas/Comics", BookFormat.Cbz)
            kept += listOf("Nemo", "Typee")

            // Marvel, in Comics, is added while Undo's offered, before a look finds Nemo there.
            val comics = library.removeFolder("server:nas/Comics")
            library.addFolders(listOf("server:nas/Comics/Marvel"))
            library.letGo(CompletableDeferred(comics)).join()

            assertEquals(listOf("Typee"), freed.value)
        }

    @Test
    fun `a folder added back with one in it left out lets go of that one's books kept offline`() =
        runTest {
            val written = File(folder.root, "folders-taken-out.json")
            foldersScreen("server:nas/Comics", takenOut = written)
            shelve("Nemo", "server:nas/Comics/Marvel/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
            shelve("Typee", "server:nas/Comics/Typee.cbz", "server:nas/Comics", BookFormat.Cbz)
            kept += listOf("Nemo", "Typee")

            // Added back with Marvel left out, but kendai ends before letting it go.
            library.removeFolder("server:nas/Comics")
            library.addFolders(
                listOf("server:nas/Comics"),
                leftOut = setOf("server:nas/Comics/Marvel"),
            )
            libraryOf(written).clearLeftovers()

            assertEquals(listOf("Nemo"), freed.value)
            assertEquals(emptyMap<String, Set<String>>(), writtenIn(written))
        }

    @Test
    fun `a folder taken out again before it was let go keeps its books for the second Undo`() =
        runTest {
            val written = File(folder.root, "folders-taken-out.json")
            foldersScreen("server:nas/Comics", takenOut = written)
            shelve("Nemo", "server:nas/Comics/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
            kept += "Nemo"

            // Taken out, added back and found by a look, then taken out again, before the first
            // is let go: the second's Undo may still put Nemo back.
            val first = library.removeFolder("server:nas/Comics")
            library.addFolders(listOf("server:nas/Comics"))
            database
                .library()
                .putCopy(
                    CopyEntity("server:nas/Comics/Nemo.cbz", "Nemo", "server:nas/Comics", 1, 1)
                )
            val second = library.removeFolder("server:nas/Comics")
            library.letGo(CompletableDeferred(first)).join()
            assertEquals(mapOf("server:nas/Comics" to setOf("Nemo")), writtenIn(written))
            library.putBack(second)

            assertEquals(emptyList<String>(), freed.value)
            assertEquals(emptyMap<String, Set<String>>(), writtenIn(written))
        }

    @Test
    fun `a folder removed as the screen closes is still taken out, and let go`() = runTest {
        val screen = foldersScreen("server:nas/Films")
        shelve("Typee", "server:nas/Films/Typee.epub", "server:nas/Films")
        kept += "Typee"

        screen.remove("server:nas/Films")
        // Before taking it out's under way.
        close(screen)

        library.folders.first { it.isEmpty() }
        freed.first { it == listOf("Typee") }
    }

    @Test
    fun `Undo as the screen closes still puts the folder back, kept`() = runTest {
        val screen = foldersScreen("server:nas/Films")
        shelve("Typee", "server:nas/Films/Typee.epub", "server:nas/Films")
        kept += "Typee"
        screen.remove("server:nas/Films")
        library.folders.first { it.isEmpty() }

        screen.undo()
        // Before putting it back's under way.
        close(screen)

        library.folders.first { it == listOf("server:nas/Films") }
        assertEquals(emptyList<String>(), freed.value)
    }

    /** Closes [screen], as leaving it does. */
    private fun close(screen: LibraryFoldersViewModel) {
        ViewModelStore().apply {
            ViewModelProvider.create(this, viewModelFactory { initializer { screen } })[
                    LibraryFoldersViewModel::class]
            clear()
        }
    }

    /** Puts a book called [title] in the library, with a file at [path] in its [folder]. */
    private suspend fun shelve(
        title: String,
        path: String,
        folder: String,
        format: BookFormat = BookFormat.Epub,
    ) {
        val book =
            BookEntity(title, title, "", "", null, format, format.kind, 1, 1, false, excerpt = "")
        database.library().putBook(book, authors = emptyList())
        database.library().putCopy(CopyEntity(path, title, folder, 1, 1))
    }

    @Test
    fun `the folders and books hidden wait below, each brought back by Unhide`() = runTest {
        servers.save(nas, Secret())
        servers.save(box, Secret())
        val screen = foldersScreen("$root/Books", "server:nas/Comics", "server:box")
        shelve("Moby-Dick", "$root/Books/Moby-Dick.epub", "$root/Books")
        shelve("Nemo", "server:nas/Comics/Old/Nemo.cbz", "server:nas/Comics", BookFormat.Cbz)
        val states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler))
        states.hide(listOf("Moby-Dick"))
        states.hideFolder("server:nas/Comics/Old")
        states.hideFolder("server:box")

        val hidden = screen.state.first { it.hiddenFolders.size == 2 && it.hiddenBooks.size == 1 }
        assertEquals(
            listOf(
                HiddenFolderItem("server:box", "Seedbox", where = null, BookCount(0)),
                HiddenFolderItem(
                    "server:nas/Comics/Old",
                    "Old",
                    "NAS",
                    BookCount(1, BookKind.Comic),
                ),
            ),
            hidden.hiddenFolders,
        )
        assertEquals("EPUB · Books", hidden.hiddenBooks.single().meta)
        // A library folder doesn't count the books hidden in it.
        val comics = hidden.places.orEmpty().single { it.place == Place.OnServer("nas", "NAS") }
        assertEquals(BookCount(0), comics.folders.single().count)

        screen.unhideFolder("server:nas/Comics/Old")
        screen.unhide("Moby-Dick")
        screen.state.first { it.hiddenFolders.size == 1 && it.hiddenBooks.isEmpty() }
    }

    @Test
    fun `a hidden folder says where it is, the device at its top, and goes with its folder`() =
        runTest {
            val screen = foldersScreen("$root/Comics", "server:gone/Books")
            val states = BookStates(database.states(), io = StandardTestDispatcher(testScheduler))
            states.hideFolder("$root/Comics")
            states.hideFolder("server:gone/Books/Old")

            val hidden = screen.state.first { it.hiddenFolders.size == 2 }
            // A server that's gone says nothing, rather than an empty name.
            assertEquals(listOf("Device", null), hidden.hiddenFolders.map { it.where })
            // The library's folder that's hidden says so, as it shows no books.
            val device = hidden.places.orEmpty().single { it.place == Place.Device }
            assertEquals(setOf("$root/Comics"), device.hidden)

            screen.remove("$root/Comics")
            screen.state.first { state ->
                state.hiddenFolders.map { it.path } == listOf("server:gone/Books/Old")
            }
        }
}
