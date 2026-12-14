package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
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
            BookEntity(title, title, "", "", null, BookFormat.Epub, BookKind.Book, 1, 1, false, "")
        )
        for (path in paths) library.putCopy(CopyEntity(path, title, parentOf(path), 1, 1))
    }

    /** Leaves the book [title] at [page] of a hundred, as its reader saves it. */
    private suspend fun read(title: String, page: Int) =
        database.places().keep(PlaceEntity(title, locatorAt(page), page / 100.0, now))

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

            // Opening it saves its place where it was left.
            read("Kokoro", page = 40)
            assertEquals(ReadingStatus.Finished, books().getValue("Kokoro").status)

            read("Kokoro", page = 41)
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
    fun `a book saved from another takes its status and star, and the reading on`() = runTest {
        shelve("Moby", "/Books/Moby.mobi")
        shelve("Moby EPUB", "/Books/Moby.epub")
        read("Moby", page = 40)
        states.favour(listOf("Moby"), favourite = true)
        // As the place is carried over before.
        database.places().put(PlaceEntity("Moby EPUB", "{}", 0.4, now))

        now = 3_000L
        states.carryOver(from = "Moby", to = "Moby EPUB")

        val books = books()
        assertEquals(ReadingStatus.Reading, books.getValue("Moby EPUB").status)
        assertTrue(books.getValue("Moby EPUB").favourite)
        assertEquals(ReadingStatus.Finished, books.getValue("Moby").marked)
        assertEquals(3_000L, books.getValue("Moby").markedAt)
    }

    @Test
    fun `a status marked by hand is carried over, unless the new book has its own`() = runTest {
        for (title in listOf("Moby", "Moby EPUB", "Typee", "Typee EPUB")) {
            shelve(title, "/Books/$title")
        }
        states.mark(listOf("Moby", "Typee"), ReadingStatus.New)
        now = 2_000L
        states.mark(listOf("Typee EPUB"), ReadingStatus.Finished)

        states.carryOver(from = "Moby", to = "Moby EPUB")
        states.carryOver(from = "Typee", to = "Typee EPUB")

        val books = books()
        assertEquals(ReadingStatus.New, books.getValue("Moby EPUB").marked)
        assertEquals(1_000L, books.getValue("Moby EPUB").markedAt)
        assertEquals(ReadingStatus.Finished, books.getValue("Typee EPUB").marked)
        // Neither original was being read, so each keeps its own.
        assertEquals(ReadingStatus.New, books.getValue("Moby").marked)
        assertFalse(books.getValue("Moby EPUB").favourite)
    }
}
