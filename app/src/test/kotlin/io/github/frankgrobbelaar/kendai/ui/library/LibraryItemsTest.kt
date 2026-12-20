package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryItemsTest {
    private val books = "/storage/emulated/0/Books"
    private val download = "/storage/emulated/0/Download"

    private fun shelved(
        path: String,
        title: String,
        author: String = "",
        format: BookFormat = BookFormat.Epub,
        size: Long = 520_000,
        addedAt: Long = 0,
        fingerprint: String = path,
    ) =
        ShelvedBook(
            BookEntity(
                fingerprint = fingerprint,
                title = title,
                author = author,
                series = "",
                seriesIndex = null,
                format = format,
                kind = format.kind,
                size = size,
                addedAt = addedAt,
                hasCover = false,
                excerpt = "",
            ),
            path,
        )

    private val library =
        listOf(
            shelved("$books/Book 10.epub", "Book 10", "Zola"),
            shelved("$books/Book 2.epub", "Book 2", addedAt = 5),
            shelved("$books/Book 1.epub", "Book 1", "Austen", addedAt = 9),
            shelved("$books/Classics/Kokoro.epub", "Kokoro", "Natsume Sōseki"),
            shelved("$books/Classics/Russian/War and Peace.epub", "War and Peace", "Tolstoy"),
            shelved("$books/Comics/Nemo.cbz", "Little Nemo", format = BookFormat.Cbz),
            shelved("$download/Router manual.pdf", "Router manual", format = BookFormat.Pdf),
        )

    private fun shelf(folder: String?, sort: SortBy = SortBy.Title) =
        shelfOf(library, listOf(books, download), Place.Device, folder, SortAndView(sort), item)

    /** A book's file as the folder view lists it, with its cover's file named after it. */
    private val item = { shelved: ShelvedBook -> itemOf(shelved, ::File, where = null) }

    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
    private val box =
        Server(id = "box", name = "Seedbox", kind = Server.Kind.Sftp, host = "box", port = 22)
    private val onNas = Place.OnServer("nas", "NAS")

    @Test
    fun `the top shows the library's folders and everything in them`() {
        val top = shelf(folder = null)

        assertEquals(
            listOf(
                FolderItem(books, "Books", BookCount(6)),
                FolderItem(download, "Download", BookCount(1, BookKind.Document)),
            ),
            top.folders,
        )
        assertEquals(BookCount(7), top.count)
        assertEquals(emptyList<Crumb>(), top.crumbs)
    }

    @Test
    fun `a folder shows the folders inside it with books, then its own books in order`() {
        val inside = shelf(books)

        assertEquals(
            listOf(
                FolderItem("$books/Classics", "Classics", BookCount(2, BookKind.Book)),
                FolderItem("$books/Comics", "Comics", BookCount(1, BookKind.Comic)),
            ),
            inside.folders,
        )
        assertEquals(listOf("Book 1", "Book 2", "Book 10"), inside.books.map { it.title })
        assertEquals(listOf(Crumb("Books", books)), inside.crumbs)
        assertEquals(BookCount(6), inside.count)
    }

    @Test
    fun `a library folder inside one left out holds its own books, shown under it alone`() {
        val kept = "$books/Skipped/Kept"
        val shelved = library + shelved("$kept/Typee.epub", "Typee")
        val roots = listOf(books, download, kept)
        fun shelf(folder: String?) =
            shelfOf(shelved, roots, Place.Device, folder, SortAndView(SortBy.Title), item)

        assertEquals(
            listOf(BookCount(6), BookCount(1, BookKind.Document), BookCount(1, BookKind.Book)),
            shelf(null).folders.map { it.count },
        )
        assertEquals(BookCount(8), shelf(null).count)
        // Books shows no way into the folder it leaves out, as it holds none of its books.
        assertEquals(listOf("Classics", "Comics"), shelf(books).folders.map { it.name })
        assertEquals(BookCount(6), shelf(books).count)
        assertEquals(listOf(Crumb("Kept", kept)), shelf(kept).crumbs)
        assertEquals(listOf("Typee"), shelf(kept).books.map { it.title })
    }

    @Test
    fun `the way down to a folder starts at its library folder`() {
        val deep = shelf("$books/Classics/Russian")

        assertEquals(
            listOf(
                Crumb("Books", books),
                Crumb("Classics", "$books/Classics"),
                Crumb("Russian", "$books/Classics/Russian"),
            ),
            deep.crumbs,
        )
        assertEquals(listOf("War and Peace"), deep.books.map { it.title })
    }

    @Test
    fun `the device and each server with folders in the library are places, as they were added`() {
        val attic =
            Server(id = "attic", name = "Attic", kind = Server.Kind.Smb, host = "attic", port = 445)
        val roots = listOf(books, "server:box/Manga", "server:nas/Comics", "server:nas/Novels")

        assertEquals(
            listOf(Place.Device, onNas, Place.OnServer("box", "Seedbox")),
            placesOf(roots, listOf(nas, attic, box)),
        )
        // The device is a place only while it has folders in the library.
        assertEquals(listOf(onNas), placesOf(listOf("server:nas/Comics"), listOf(nas, box)))
    }

    @Test
    fun `a place's top holds only its own folders, and counts only their books`() {
        val everywhere =
            library +
                listOf(
                    shelved("server:nas/Comics/Nemo.cbz", "Little Nemo", format = BookFormat.Cbz),
                    shelved("server:nas/Novels/Kokoro.epub", "Kokoro"),
                )
        val roots = listOf(books, download, "server:nas/Comics", "server:nas/Novels")

        val device = shelfOf(everywhere, roots, Place.Device, null, SortAndView(), item)
        assertEquals(listOf("Books", "Download"), device.folders.map { it.name })
        assertEquals(BookCount(7), device.count)

        val server = shelfOf(everywhere, roots, onNas, null, SortAndView(), item)
        assertEquals(
            listOf(
                FolderItem("server:nas/Comics", "Comics", BookCount(1, BookKind.Comic)),
                FolderItem("server:nas/Novels", "Novels", BookCount(1, BookKind.Book)),
            ),
            server.folders,
        )
        assertEquals(BookCount(2), server.count)
        assertEquals(
            listOf(Crumb("Comics", "server:nas/Comics")),
            shelfOf(everywhere, roots, onNas, "server:nas/Comics", SortAndView(), item).crumbs,
        )
    }

    @Test
    fun `a book in two places is counted once, wherever a count says books`() {
        val comics =
            listOf(
                shelved("server:nas/Comics/Nemo.cbz", "Little Nemo", format = BookFormat.Cbz),
                shelved(
                    "server:nas/Linked Comics/Nemo.cbz",
                    "Little Nemo",
                    format = BookFormat.Cbz,
                    fingerprint = "server:nas/Comics/Nemo.cbz",
                ),
                shelved("server:nas/Comics/Krazy Kat.cbz", "Krazy Kat", format = BookFormat.Cbz),
            )
        val roots = listOf("server:nas")
        val twoComics = BookCount(2, BookKind.Comic)

        assertEquals(twoComics, libraryFoldersOn(comics, roots, onNas).single().count)
        assertEquals(
            twoComics,
            shelfOf(comics, roots, onNas, null, SortAndView(), item).count,
        )
    }

    @Test
    fun `a server's top folder in the library is its place's top, named after the server`() {
        val onServer =
            listOf(
                shelved("server:nas/Holmes.epub", "A Study in Scarlet"),
                shelved("server:nas/Comics/Nemo.cbz", "Little Nemo", format = BookFormat.Cbz),
            )
        val roots = listOf(books, "server:nas")

        val top = shelfOf(onServer, roots, onNas, null, SortAndView(), item)
        assertEquals("server:nas", top.folder)
        assertEquals(listOf("Comics"), top.folders.map { it.name })
        assertEquals(listOf("A Study in Scarlet"), top.books.map { it.title })
        // The way down starts at the server, which is the folder.
        assertEquals(emptyList<Crumb>(), top.crumbs)
        assertEquals(
            listOf(Crumb("Comics", "server:nas/Comics")),
            shelfOf(onServer, roots, onNas, "server:nas/Comics", SortAndView(), item).crumbs,
        )

        assertEquals(
            listOf(FolderItem("server:nas", "NAS", BookCount(2))),
            libraryFoldersOn(onServer, roots, onNas),
        )
        assertEquals(
            listOf("Books"),
            libraryFoldersOn(onServer, roots, Place.Device).map { it.name },
        )
    }

    @Test
    fun `a folder that's left the library shows the top`() {
        val gone = shelf("/storage/emulated/0/Old")

        assertNull(gone.folder)
        assertEquals(2, gone.folders.size)
    }

    @Test
    fun `books sort by author with the unknown last, or by when they were added`() {
        assertEquals(
            listOf("Book 1", "Book 10", "Book 2"),
            shelf(books, SortBy.Author).books.map { it.title },
        )
        assertEquals(
            listOf("Book 1", "Book 2", "Book 10"),
            shelf(books, SortBy.Added).books.map { it.title },
        )
    }

    @Test
    fun `a book was last read when its place was saved, whenever it was marked`() {
        val moby = shelved("$books/Moby-Dick.epub", "Moby-Dick", "Herman Melville")
        val read =
            LibraryBook(
                moby.book,
                moby.path,
                locator = null,
                progression = 0.5,
                readAt = 5,
                marked = ReadingStatus.Finished,
                markedAt = 9,
            )

        assertEquals(5L, itemOf(read, ::File, where = null).lastRead)
        // Marked being read by hand, it's never been read.
        val marked = read.copy(progression = null, readAt = null, marked = ReadingStatus.Reading)
        assertEquals(0L, itemOf(marked, ::File, where = null).lastRead)
    }

    @Test
    fun `a book's line says who wrote it, its format, and where it is or its size`() {
        val moby = shelved("$books/Moby-Dick.epub", "Moby-Dick", "Herman Melville")
        val guide =
            shelved("$download/Starfall.txt", "Starfall", format = BookFormat.Txt, size = 1_200_000)
        val before = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            assertEquals("Herman Melville · EPUB · Books", itemOf(moby, ::File, "Books").meta)
            assertEquals("Herman Melville · EPUB · 520 KB", itemOf(moby, ::File, null).meta)
            assertEquals("TXT · 1.2 MB · Download", itemOf(guide, ::File, "Download").meta)
            assertEquals("TXT · 1.2 MB", itemOf(guide, ::File, null).meta)
        } finally {
            Locale.setDefault(before)
        }
        assertEquals("Download", folderNameOf(guide.path))
    }

    @Test
    fun `sizes are in Android's units, with a decimal below ten`() {
        val uk = Locale.UK
        assertEquals("999 B", sizeLabel(999, uk))
        assertEquals("520 KB", sizeLabel(520_000, uk))
        assertEquals("4.2 MB", sizeLabel(4_200_000, uk))
        assertEquals("12 MB", sizeLabel(12_000_000, uk))
        assertEquals("1.5 GB", sizeLabel(1_500_000_000, uk))
    }
}
