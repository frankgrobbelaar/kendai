package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.Places
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BookStatesTest {
    private lateinit var database: LibraryDatabase
    private lateinit var states: BookStates
    private var now = 1_000L

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        states = BookStates(database.states(), clock = { now })
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    /** Puts a book called [title], with a file at each of [paths], in the library's [folders]. */
    private suspend fun shelve(
        title: String,
        vararg paths: String,
        folders: List<String> = paths.map(::parentOf),
    ) {
        val library = database.library()
        library.changeFolders(gone = emptyList(), added = folders.map { FolderEntity(it, 1) })
        library.putBook(
            BookEntity(title, title, "", "", null, BookFormat.Epub, BookKind.Book, 1, 1, false, ""),
            authors = emptyList(),
        )
        for (path in paths) library.putCopy(CopyEntity(path, title, parentOf(path), 1, 1))
    }

    /**
     * Leaves the book [title] at [page] of a hundred, as its reader saves it: [opening] for the
     * first place it keeps after the book opens.
     */
    private suspend fun read(title: String, page: Int, opening: Boolean = false) =
        database.places().keep(PlaceEntity(title, locatorAt(page), page / 100.0, now), opening)

    private fun locatorAt(page: Int) =
        """{"href":"ch.xhtml","type":"application/xhtml+xml","locations":{"position":$page}}"""

    private suspend fun books() = database.library().books().first().associateBy { it.book.title }

    private suspend fun shown() = books().keys

    @Test
    fun `a status marked by hand holds while the book only opens, and goes once it's read on`() =
        runTest {
            shelve("Kokoro", "/Books/Kokoro.epub")
            read("Kokoro", page = 40)
            assertEquals(ReadingStatus.Reading, books().getValue("Kokoro").status)

            now = 2_000L
            states.mark(listOf("Kokoro"), ReadingStatus.Finished)
            val marked = books().getValue("Kokoro")
            assertEquals(ReadingStatus.Finished, marked.status)
            assertEquals(2_000L, marked.markedAt)

            // Opening it saves its place where it was left, or, laid out anew, a page or two away.
            read("Kokoro", page = 40)
            read("Kokoro", page = 42, opening = true)
            assertEquals(ReadingStatus.Finished, books().getValue("Kokoro").status)

            read("Kokoro", page = 43)
            val readOn = books().getValue("Kokoro")
            assertNull(readOn.marked)
            assertEquals(ReadingStatus.Reading, readOn.status)
        }

    @Test
    fun `a book marked before it's ever opened keeps its status when it first opens`() = runTest {
        shelve("Kokoro", "/Books/Kokoro.epub")
        assertEquals(ReadingStatus.New, books().getValue("Kokoro").status)

        states.mark(listOf("Kokoro"), ReadingStatus.Finished)
        read("Kokoro", page = 1)
        assertEquals(ReadingStatus.Finished, books().getValue("Kokoro").status)

        // Started again: reading it makes it a book being read.
        read("Kokoro", page = 2)
        assertEquals(ReadingStatus.Reading, books().getValue("Kokoro").status)
    }

    @Test
    fun `a book read to its end is finished, until it's started again`() = runTest {
        shelve("Kokoro", "/Books/Kokoro.epub")
        read("Kokoro", page = 100)
        assertEquals(ReadingStatus.Finished, books().getValue("Kokoro").status)

        read("Kokoro", page = 0)
        assertEquals(ReadingStatus.Reading, books().getValue("Kokoro").status)
    }

    @Test
    fun `many books are starred at once, and their stars taken away`() = runTest {
        for (title in listOf("Kokoro", "Typee", "Dune")) shelve(title, "/Books/$title.epub")

        states.favour(listOf("Kokoro", "Typee"), favourite = true)
        states.favour(listOf("Kokoro", "Dune"), favourite = true)
        assertEquals(setOf("Kokoro", "Typee", "Dune"), books().filterValues { it.favourite }.keys)

        states.favour(listOf("Typee", "Dune"), favourite = false)
        assertEquals(setOf("Kokoro"), books().filterValues { it.favourite }.keys)
    }

    @Test
    fun `a hidden book leaves the library wherever its files are, and comes back unhidden`() =
        runTest {
            shelve("Kokoro", "/Books/Kokoro.epub", "server:nas/Books/Kokoro.epub")
            shelve("Typee", "/Books/Typee.epub")

            states.hide(listOf("Kokoro"))

            assertEquals(setOf("Typee"), shown())
            assertEquals(
                listOf("Typee"),
                database.library().recentlyAdded(limit = 10).first().map { it.book.title },
            )
            assertEquals(
                listOf("/Books/Typee.epub"),
                database.library().shelved().first().map { it.path },
            )
            assertEquals(
                listOf("/Books/Kokoro.epub"),
                states.hiddenBooks.first().map { it.path },
            )

            states.unhide("Kokoro")
            assertEquals(setOf("Kokoro", "Typee"), shown())
            assertEquals(emptyList<ShelvedBook>(), states.hiddenBooks.first())
        }

    @Test
    fun `a hidden folder hides every file in it, at any depth, and only those`() = runTest {
        shelve("Nemo", "server:nas/Comics/Nemo.cbz")
        shelve("Akira", "server:nas/Comics/Old/Akira.cbz")
        shelve("Dune", "server:nas/Comics 2/Dune.epub")
        shelve("Kokoro", "server:nas/Books/Kokoro.epub", "server:nas/Comics/Kokoro.epub")

        states.hideFolder("server:nas/Comics")

        assertEquals(setOf("Dune", "Kokoro"), shown())
        assertEquals("server:nas/Books/Kokoro.epub", books().getValue("Kokoro").path)
        assertFalse(database.library().shelved().first().any { "/Comics/" in it.path })
        assertEquals(
            listOf(HiddenFolder("server:nas/Comics", books = 3, kind = BookKind.Book)),
            states.hiddenFolders.first(),
        )

        states.unhideFolder("server:nas/Comics")
        assertEquals(setOf("Nemo", "Akira", "Dune", "Kokoro"), shown())
        assertEquals(emptyList<HiddenFolder>(), states.hiddenFolders.first())
    }

    @Test
    fun `a folder taken out of the library takes the folders hidden in it with it`() = runTest {
        shelve("Nemo", "server:nas/Comics/Nemo.cbz")
        shelve("Dune", "/Books/Dune.epub")
        states.hideFolder("server:nas/Comics")
        states.hideFolder("server:nas/Comics/Old")
        states.hideFolder("/Books/Old")

        database.library().removeFolder("server:nas/Comics")

        assertEquals(listOf("/Books/Old"), states.hiddenFolders.first().map { it.path })
    }

    @Test
    fun `marking many books leaves those that are that already as they were`() = runTest {
        for (title in listOf("Kokoro", "Typee", "Dune")) shelve(title, "/Books/$title.epub")
        read("Kokoro", page = 40)
        states.mark(listOf("Typee"), ReadingStatus.Reading)

        now = 2_000L
        states.mark(listOf("Kokoro", "Typee", "Dune"), ReadingStatus.Reading)

        val books = books()
        // Kokoro is being read already, so it isn't marked; Typee keeps when it was.
        assertNull(books.getValue("Kokoro").marked)
        assertEquals(1_000L, books.getValue("Typee").markedAt)
        assertEquals(2_000L, books.getValue("Dune").markedAt)
    }

    /**
     * Saves the book [to] from the book [from], [at] a path, and carries [from]'s place over, as
     * Save does.
     */
    private suspend fun save(from: String, to: String, at: String) {
        database.places().place(from)?.let { database.places().put(it.copy(fingerprint = to)) }
        states.carryOver(from = from, to = to, path = at)
    }

    @Test
    fun `a book saved from another takes its status and star, and the reading on`() = runTest {
        shelve("Moby", "/Books/Moby.mobi")
        read("Moby", page = 40)
        states.favour(listOf("Moby"), favourite = true)

        now = 3_000L
        save(from = "Moby", to = "Moby EPUB", at = "/Books/Moby.epub")
        shelve("Moby EPUB", "/Books/Moby.epub")

        val books = books()
        assertEquals(ReadingStatus.Reading, books.getValue("Moby EPUB").status)
        assertTrue(books.getValue("Moby EPUB").favourite)
        assertEquals(ReadingStatus.Finished, books.getValue("Moby").marked)
        assertEquals(3_000L, books.getValue("Moby").markedAt)

        // That mark is Save's, not the user's, so a book saved from the original later doesn't
        // take it; one the user makes again, it does.
        save(from = "Moby", to = "Moby AZW3", at = "/Books/Moby.azw3")
        shelve("Moby AZW3", "/Books/Moby.azw3")
        assertNull(books().getValue("Moby AZW3").marked)
        states.mark(listOf("Moby"), ReadingStatus.Finished)
        save(from = "Moby", to = "Moby FB2", at = "/Books/Moby.fb2")
        shelve("Moby FB2", "/Books/Moby.fb2")
        assertEquals(ReadingStatus.Finished, books().getValue("Moby FB2").marked)
    }

    @Test
    fun `a book's original that Save marked finished isn't marked by hand, to start again`() =
        runTest {
            val places = Places(database.places())
            shelve("Moby", "/Books/Moby.mobi")
            read("Moby", page = 40)
            save(from = "Moby", to = "Moby EPUB", at = "/Books/Moby.epub")
            shelve("Moby EPUB", "/Books/Moby.epub")
            assertEquals(ReadingStatus.Finished, books().getValue("Moby").marked)

            // Save marked it finished, not the user, so it doesn't offer to start again.
            assertFalse(places.markedFinished("Moby"))
            states.mark(listOf("Moby"), ReadingStatus.Finished)
            assertTrue(places.markedFinished("Moby"))
        }

    @Test
    fun `the original stays being read when the library won't show the book saved from it`() =
        runTest {
            shelve("Moby", "/Books/Moby.mobi")
            read("Moby", page = 40)
            states.hideFolder("/Books/Hidden")
            states.hide(listOf("Moby hidden"))

            // Out of the library's folders, in a hidden folder, as a hidden book, or the same file.
            save(from = "Moby", to = "Moby elsewhere", at = "/Download/Moby.epub")
            save(from = "Moby", to = "Moby in hidden", at = "/Books/Hidden/Moby.epub")
            save(from = "Moby", to = "Moby hidden", at = "/Books/Moby.epub")
            save(from = "Moby", to = "Moby", at = "/Books/Moby copy.mobi")

            val moby = books().getValue("Moby")
            assertNull(moby.marked)
            assertEquals(ReadingStatus.Reading, moby.status)
        }

    @Test
    fun `a status marked by hand is carried over, unless the new book has its own`() = runTest {
        for (title in listOf("Moby", "Moby EPUB", "Typee", "Typee EPUB")) {
            shelve(title, "/Books/$title")
        }
        read("Moby", page = 40)
        read("Typee", page = 40)
        states.mark(listOf("Moby", "Typee"), ReadingStatus.New)
        now = 2_000L
        states.mark(listOf("Typee EPUB"), ReadingStatus.Finished)

        states.carryOver(from = "Moby", to = "Moby EPUB", path = "/Books/Moby EPUB")
        states.carryOver(from = "Typee", to = "Typee EPUB", path = "/Books/Typee EPUB")

        val books = books()
        assertEquals(ReadingStatus.New, books.getValue("Moby EPUB").marked)
        assertEquals(1_000L, books.getValue("Moby EPUB").markedAt)
        assertEquals(ReadingStatus.Finished, books.getValue("Typee EPUB").marked)
        // Neither original was being read, so each keeps its own.
        assertEquals(ReadingStatus.New, books.getValue("Moby").marked)
        assertFalse(books.getValue("Moby EPUB").favourite)
    }
}
