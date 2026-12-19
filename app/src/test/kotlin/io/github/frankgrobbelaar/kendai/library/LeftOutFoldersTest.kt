package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Folders left out of the library's folders, which its looks don't go into. */
@RunWith(RobolectricTestRunner::class)
class LeftOutFoldersTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** The books kept offline, by fingerprint, and those the library freed the room of. */
    private val kept = mutableSetOf<String>()
    private val freed = mutableListOf<String>()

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
                .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun TestScope.library() =
        Library(
            dao = database.library(),
            files =
                Locations(
                    device = DeviceFileSystem(),
                    serverOf = { id -> server.takeIf { it.id == id } },
                    connect = { nas },
                ),
            covers = Covers(File(folder.root, ".covers")),
            scope = backgroundScope,
            storageRoot = root,
            keptOffline = { kept.toSet() },
            freeOffline = {
                kept -= it
                freed += it
            },
        )

    /** A book called [title] on the server, at [path]. */
    private fun book(path: String, title: String) {
        val file = Samples.epub(File(folder.newFolder(), "book.epub"), title = title)
        nas.put(path, file.readBytes())
    }

    private suspend fun Library.titles() = shelved.first().map { it.book.title }.toSet()

    @Test
    fun `a look doesn't go into a folder left out on a server`() = runTest {
        book("/Books/Moby-Dick.epub", "Moby-Dick")
        book("/Books/Comics/Nemo.epub", "Little Nemo")
        val library = library()
        library.addFolders(listOf("server:nas/Books"))

        library.arrange(FolderChanges(leftOut = setOf("server:nas/Books/Comics")))
        library.lookSoon(setOf("nas")).await()

        assertEquals(setOf("Moby-Dick"), library.titles())
        assertFalse("/Books/Comics" in nas.listed)
        assertEquals(listOf("server:nas/Books/Comics"), library.leftOut.first())
    }

    @Test
    fun `nor into one left out on the device`() = runTest {
        Samples.epub(File(folder.root, "Books/Moby-Dick.epub").apply { parentFile?.mkdirs() })
        Samples.epub(
            File(folder.root, "Books/Comics/Nemo.epub").apply { parentFile?.mkdirs() },
            title = "Little Nemo",
        )
        val library = library()
        library.addFolders(listOf("$root/Books"))

        library.arrange(FolderChanges(leftOut = setOf("$root/Books/Comics")))
        library.lookSoon().await()

        assertEquals(setOf("Moby-Dick"), library.titles())
    }

    @Test
    fun `books in a folder left out leave at once, and come back with where they were left`() =
        runTest {
            book("/Books/Moby-Dick.epub", "Moby-Dick")
            book("/Books/Comics/Nemo.epub", "Little Nemo")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.lookSoon(setOf("nas")).await()
            val nemo = library.shelved.first().single { it.book.title == "Little Nemo" }
            database.places().put(PlaceEntity(nemo.book.fingerprint, "{}", 0.5, savedAt = 4))

            library.arrange(FolderChanges(leftOut = setOf("server:nas/Books/Comics")))
            assertEquals(setOf("Moby-Dick"), library.titles())
            // Nothing on the server goes with them.
            assertEquals(listOf("Nemo.epub"), nas.list("/Books/Comics").map { it.name })

            library.arrange(FolderChanges(putBack = setOf("server:nas/Books/Comics")))
            library.lookSoon(setOf("nas")).await()
            assertEquals(setOf("Moby-Dick", "Little Nemo"), library.titles())
            assertEquals(0.5, database.places().place(nemo.book.fingerprint)?.progression)
            assertEquals(emptyList<String>(), library.leftOut.first())
        }

    @Test
    fun `a book moved into a folder left out leaves at once, as one moved out of the library`() =
        runTest {
            book("/Books/Moby-Dick.epub", "Moby-Dick")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.arrange(
                FolderChanges(
                    leftOut = setOf("server:nas/Books/Comics"),
                    added = setOf("server:nas/Books/Comics/Older"),
                )
            )
            library.lookSoon(setOf("nas")).await()
            val moby = library.shelved.first().single().book.fingerprint
            val comics = "server:nas/Books/Comics/Moby-Dick.epub"
            val older = "server:nas/Books/Comics/Older/Moby-Dick.epub"

            library.filesChanged(moby, from = "server:nas/Books/Moby-Dick.epub", to = file(comics))

            assertEquals(emptyList<String>(), library.copiesOf(moby).first())
            // One moved on into a folder chosen inside it is found through that one.
            library.filesChanged(moby, from = comics, to = file(older))
            assertEquals("server:nas/Books/Comics/Older", library.fileAt(older)?.folder)
        }

    /** The file at [path] as a change to it finds it. */
    private fun file(path: String) =
        Entry(path.substringAfterLast('/'), path, isFolder = false, size = 1, modified = 1)

    @Test
    fun `a folder chosen inside one left out is looked through as one of the library's`() =
        runTest {
            book("/Books/Moby-Dick.epub", "Moby-Dick")
            book("/Books/Comics/Nemo.epub", "Little Nemo")
            book("/Books/Comics/Older/Krazy Kat.epub", "Krazy Kat")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.arrange(FolderChanges(leftOut = setOf("server:nas/Books/Comics")))

            library.arrange(FolderChanges(added = setOf("server:nas/Books/Comics/Older")))
            library.lookSoon(setOf("nas")).await()

            assertEquals(setOf("Moby-Dick", "Krazy Kat"), library.titles())
            assertEquals(
                listOf("server:nas/Books", "server:nas/Books/Comics/Older"),
                library.folders.first(),
            )

            // Put back, the folder it's in holds it, so it gives way.
            library.arrange(FolderChanges(putBack = setOf("server:nas/Books/Comics")))
            library.lookSoon(setOf("nas")).await()
            assertEquals(setOf("Moby-Dick", "Little Nemo", "Krazy Kat"), library.titles())
            assertEquals(listOf("server:nas/Books"), library.folders.first())
        }

    @Test
    fun `put back with the server out of reach, a folder chosen inside keeps its books`() =
        runTest {
            book("/Books/Moby-Dick.epub", "Moby-Dick")
            book("/Books/Comics/Older/Krazy Kat.epub", "Krazy Kat")
            val library = library()
            library.addFolders(listOf("server:nas/Books"))
            library.arrange(
                FolderChanges(
                    leftOut = setOf("server:nas/Books/Comics"),
                    added = setOf("server:nas/Books/Comics/Older"),
                )
            )
            library.lookSoon(setOf("nas")).await()
            nas.reachable = false

            library.arrange(FolderChanges(putBack = setOf("server:nas/Books/Comics")))

            assertEquals(setOf("Moby-Dick", "Krazy Kat"), library.titles())
            library.lookSoon(setOf("nas")).await()
            assertEquals(setOf("Moby-Dick", "Krazy Kat"), library.titles())
            assertEquals(listOf("server:nas/Books"), library.folders.first())
        }

    @Test
    fun `a folder added around one of the library's keeps that one's books, out of reach too`() =
        runTest {
            book("/Books/Comics/Nemo.epub", "Little Nemo")
            val library = library()
            library.addFolders(listOf("server:nas/Books/Comics"))
            library.lookSoon(setOf("nas")).await()
            nas.reachable = false

            library.addFolders(listOf("server:nas/Books"))

            assertEquals(setOf("Little Nemo"), library.titles())
            library.lookSoon(setOf("nas")).await()
            assertEquals(setOf("Little Nemo"), library.titles())
        }

    @Test
    fun `books kept offline free their room as their last file is left out, or taken out for good`() =
        runTest {
            book("/Books/Moby-Dick.epub", "Moby-Dick")
            book("/Books/Comics/Nemo.epub", "Little Nemo")
            val typee = Samples.epub(File(folder.newFolder(), "book.epub"), title = "Typee")
            nas.put("/Books/Comics/Typee.epub", typee.readBytes())
            nas.put("/Films/Typee.epub", typee.readBytes())
            val library = library()
            library.addFolders(listOf("server:nas/Books", "server:nas/Films"))
            library.lookSoon(setOf("nas")).await()
            val books = library.shelved.first().associate { it.book.title to it.book.fingerprint }
            kept += books.values

            library.arrange(FolderChanges(leftOut = setOf("server:nas/Books/Comics")))
            // Typee is in Films too, and Moby-Dick isn't in Comics.
            assertEquals(listOf(books.getValue("Little Nemo")), freed)

            // Taken out, they keep it while it can be put back, as Undo would.
            val films = library.removeFolder("server:nas/Films")
            assertEquals(listOf(books.getValue("Little Nemo")), freed)
            library.letGo(CompletableDeferred(films)).join()
            assertEquals(listOf("Little Nemo", "Typee").map(books::getValue), freed)
        }

    @Test
    fun `books kept offline from a folder taken out keep their room if it's added back first`() =
        runTest {
            book("/Films/Typee.epub", "Typee")
            val library = library()
            library.addFolders(listOf("server:nas/Films"))
            library.lookSoon(setOf("nas")).await()
            kept += library.shelved.first().map { it.book.fingerprint }

            val films = library.removeFolder("server:nas/Films")
            library.addFolders(listOf("server:nas/Films"))
            library.lookSoon(setOf("nas")).await()
            library.letGo(CompletableDeferred(films)).join()

            assertEquals(emptyList<String>(), freed)
        }

    @Test
    fun `a folder taken out of the library takes what's left out of it with it`() = runTest {
        val library = library()
        library.addFolders(listOf("server:nas/Books", "server:nas/Films"))
        library.arrange(
            FolderChanges(
                leftOut = setOf("server:nas/Books/Comics", "server:nas/Films/Old"),
                added = setOf("server:nas/Books/Comics/Older"),
            )
        )

        library.removeFolder("server:nas/Books")

        assertEquals(listOf("server:nas/Films/Old"), library.leftOut.first())
        assertEquals(
            listOf("server:nas/Books/Comics/Older", "server:nas/Films"),
            library.folders.first(),
        )
    }

    @Test
    fun `a folder hidden inside one of the library's is kept while another holds it`() = runTest {
        val library = library()
        val states = BookStates(database.states())
        library.addFolders(listOf("server:nas/Books"))
        library.arrange(
            FolderChanges(
                leftOut = setOf("server:nas/Books/Comics"),
                added = setOf("server:nas/Books/Comics/Older"),
            )
        )
        states.hideFolder("server:nas/Books/Comics/Older/Spoilers")
        states.hideFolder("server:nas/Books/Classics")

        library.removeFolder("server:nas/Books")

        assertEquals(
            listOf("server:nas/Books/Comics/Older/Spoilers"),
            states.hiddenFolders.first().map { it.path },
        )
    }

    @Test
    fun `a folder taken out in the chooser goes with its books and what's left out or hidden in it`() =
        runTest {
            book("/Books/Moby-Dick.epub", "Moby-Dick")
            book("/Films/Typee.epub", "Typee")
            val library = library()
            val states = BookStates(database.states())
            library.addFolders(listOf("server:nas/Books", "server:nas/Films"))
            library.arrange(FolderChanges(leftOut = setOf("server:nas/Books/Comics")))
            library.lookSoon(setOf("nas")).await()
            states.hideFolder("server:nas/Books/Classics")

            library.arrange(FolderChanges(takenOut = setOf("server:nas/Books")))

            assertEquals(setOf("Typee"), library.titles())
            assertEquals(listOf("server:nas/Films"), library.folders.first())
            assertEquals(emptyList<String>(), library.leftOut.first())
            assertEquals(emptyList<String>(), states.hiddenFolders.first().map { it.path })
        }
}
