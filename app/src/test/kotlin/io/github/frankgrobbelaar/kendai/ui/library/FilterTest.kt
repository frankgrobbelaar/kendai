package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.servers.Server
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search's filters: what each lets through, how they combine, and how they're kept. */
class FilterTest {
    private fun book(
        title: String,
        format: BookFormat = BookFormat.Epub,
        status: ReadingStatus = ReadingStatus.New,
        favourite: Boolean = false,
        path: String = "/Books/$title",
    ) =
        LibraryBook(
            BookEntity(
                fingerprint = title,
                title = title,
                author = "",
                series = "",
                seriesIndex = null,
                format = format,
                kind = format.kind,
                size = 1,
                addedAt = 0,
                hasCover = false,
                excerpt = "",
            ),
            path = path,
            locator = null,
            progression = null,
            readAt = null,
            marked = status.takeIf { it != ReadingStatus.New },
            favourite = favourite,
        )

    private val moby = book("Moby-Dick", status = ReadingStatus.Reading, favourite = true)
    private val kokoro = book("Kokoro", status = ReadingStatus.Finished)
    private val nemo = book("Little Nemo", BookFormat.Cbz, path = "server:nas/Comics/Nemo.cbz")
    private val manual = book("Router manual", BookFormat.Pdf, favourite = true)
    private val library = listOf(moby, kokoro, nemo, manual)

    /** Every file of the books: Kokoro's on the NAS too, and Moby-Dick's on the seedbox too. */
    private val files =
        library.map { it.shelved } +
            listOf(
                ShelvedBook(kokoro.book, "server:nas/Books/Kokoro.epub"),
                ShelvedBook(moby.book, "server:box/Moby-Dick.epub"),
            )

    private val index = SearchIndex(library, emptyList(), files) { item(it) }

    private fun item(book: LibraryBook) =
        BookItem(
            fingerprint = book.book.fingerprint,
            path = book.path,
            title = book.book.title,
            author = book.book.author,
            format = book.book.format,
            meta = "",
            cover = null,
            kind = book.book.kind,
            excerpt = "",
            addedAt = 0,
        )

    private fun find(filters: SearchFilters, words: String = "") =
        index.find(words, filters).map { it.title }

    @Test
    fun `filters find every book that passes them with no words typed, and unset, none`() {
        assertEquals(listOf("Kokoro", "Moby-Dick"), find(SearchFilters(kind = BookKind.Book)))
        assertEquals(emptyList<String>(), find(SearchFilters()))
    }

    @Test
    fun `each filter lets through only its own`() {
        assertEquals(listOf("Router manual"), find(SearchFilters(kind = BookKind.Document)))
        assertEquals(listOf("Moby-Dick"), find(SearchFilters(status = StatusFilter.Reading)))
        assertEquals(listOf("Kokoro"), find(SearchFilters(status = StatusFilter.Finished)))
        assertEquals(
            listOf("Little Nemo", "Router manual"),
            find(SearchFilters(status = StatusFilter.New)),
        )
        assertEquals(listOf("Little Nemo"), find(SearchFilters(format = BookFormat.Cbz)))
        assertEquals(listOf("Moby-Dick", "Router manual"), find(SearchFilters(favourites = true)))
    }

    @Test
    fun `not finished lets through the books not started and those being read`() {
        assertEquals(
            listOf("Little Nemo", "Moby-Dick", "Router manual"),
            find(SearchFilters(status = StatusFilter.NotFinished)),
        )
    }

    @Test
    fun `a book on the place asked for is listed with its file there`() {
        val nas = Place.OnServer("nas", "NAS")

        val onNas = index.find("", SearchFilters(place = nas))

        assertEquals(listOf("Kokoro", "Little Nemo"), onNas.map { it.title })
        assertEquals("server:nas/Books/Kokoro.epub", onNas.first().path)
        val onDevice = index.find("", SearchFilters(place = Place.Device))
        assertEquals(listOf("Kokoro", "Moby-Dick", "Router manual"), onDevice.map { it.title })
        assertEquals("/Books/Kokoro", onDevice.first().path)
        assertEquals(
            listOf("server:box/Moby-Dick.epub"),
            index.find("moby", SearchFilters(place = Place.OnServer("box", "Seedbox"))).map {
                it.path
            },
        )
    }

    @Test
    fun `a book on a server out of reach is listed with its file on the device, if it has one`() {
        val nas = Place.OnServer("nas", "NAS")

        val onNas = index.find("", SearchFilters(place = nas), outOfReach = setOf("nas"))

        // Little Nemo, on the NAS alone, is listed with its file there all the same.
        assertEquals(listOf("/Books/Kokoro", "server:nas/Comics/Nemo.cbz"), onNas.map { it.path })
    }

    @Test
    fun `the filters combine, and with words typed, each word has to be found too`() {
        val books = SearchFilters(kind = BookKind.Book, status = StatusFilter.NotFinished)

        assertEquals(listOf("Moby-Dick"), find(books))
        assertEquals(
            emptyList<String>(),
            find(books.copy(place = Place.OnServer("nas", "NAS"))),
        )
        assertEquals(listOf("Router manual"), find(SearchFilters(favourites = true), "router"))
        assertEquals(emptyList<String>(), find(SearchFilters(favourites = true), "kokoro"))
    }

    @Test
    fun `the filters offer the kinds and formats the books are, in kendai's order`() {
        assertEquals(listOf(BookKind.Book, BookKind.Comic, BookKind.Document), kindsOf(library))
        assertEquals(listOf(BookFormat.Epub, BookFormat.Pdf, BookFormat.Cbz), formatsOf(library))
    }

    @Test
    fun `the filters are kept as the saved state keeps them, a server gone being any place`() {
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        val set =
            SearchFilters(
                kind = BookKind.Comic,
                status = StatusFilter.NotFinished,
                place = Place.OnServer("nas", "NAS"),
                format = BookFormat.Cbz,
                favourites = true,
            )

        assertEquals(set, filtersOf(savedOf(set), listOf(nas)))
        assertEquals(set.copy(place = null), filtersOf(savedOf(set), emptyList()))
        // The device, named by no server.
        assertEquals(
            SearchFilters(place = Place.Device),
            filtersOf(savedOf(SearchFilters(place = Place.Device)), emptyList()),
        )
        // Named as the server is now.
        assertEquals(
            Place.OnServer("nas", "Attic"),
            filtersOf(savedOf(set), listOf(nas.copy(name = "Attic"))).place,
        )
        assertEquals(SearchFilters(), filtersOf(null, emptyList()))
        assertFalse(SearchFilters().set)
        assertTrue(SearchFilters(favourites = true).set)
    }
}
