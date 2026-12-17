package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** The orders Sort and view puts a list's books in, and its finished books hidden. */
class SortOrderTest {
    private fun book(
        title: String,
        author: String = "",
        addedAt: Long = 0,
        lastRead: Long = 0,
        status: ReadingStatus = ReadingStatus.New,
        read: Float? = null,
        number: String = "",
        file: String = title,
        authorKey: String = author,
    ) =
        BookItem(
            fingerprint = title,
            path = "/storage/emulated/0/Books/$file.epub",
            title = title,
            author = author,
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = addedAt,
            progress = read?.let { Progress(it, (it * 100).toInt()) },
            seriesNumber = number,
            status = status,
            lastRead = lastRead,
            authorKey = authorKey,
        )

    private fun List<BookItem>.by(sort: SortBy) = arranged(SortAndView(sort)).map { it.title }

    @Test
    fun `a series' own order has the numbered books first, in their order, then by title`() {
        val books =
            listOf(
                book("Annual", number = "Annual"),
                book("Two", number = "2"),
                book("Loose"),
                book("One and a half", number = "1.5"),
                book("One", number = "1"),
                book("Also two", number = "2"),
            )

        assertEquals(
            listOf("One", "One and a half", "Also two", "Two", "Annual", "Loose"),
            books.by(SortBy.SeriesOrder),
        )
    }

    @Test
    fun `last read has the book read last first, then those never read, by title`() {
        val books =
            listOf(
                book("Never b"),
                book("Early", lastRead = 2),
                book("Never a"),
                book("Late", lastRead = 9),
            )

        assertEquals(listOf("Late", "Early", "Never a", "Never b"), books.by(SortBy.LastRead))
    }

    @Test
    fun `titles go as people look them up, accents and case aside, and numbers by their value`() {
        val books =
            listOf(book("Zola"), book("Éloge"), book("Book 10"), book("apple"), book("Book 2"))

        assertEquals(
            listOf("apple", "Book 2", "Book 10", "Éloge", "Zola"),
            books.by(SortBy.Title),
        )
    }

    @Test
    fun `author goes by the names authors are sorted by, accents aside, the books without last`() {
        val books =
            listOf(
                book("White Teeth", "Zadie Smith"),
                book("Nameless"),
                book("A Study in Scarlet", "Arthur Conan Doyle", authorKey = "Doyle, Arthur Conan"),
                book("Nana", "Émile Zola"),
                book("Emma", "Jane Austen", authorKey = "Austen, Jane"),
                book("Poirot", "Agatha Christie", authorKey = "Christie, Agatha"),
            )

        assertEquals(
            listOf("Emma", "Poirot", "A Study in Scarlet", "Nana", "White Teeth", "Nameless"),
            books.by(SortBy.Author),
        )
    }

    @Test
    fun `progress has the book furthest through first, a book finished counting whole`() {
        val books =
            listOf(
                book("New"),
                book("Half", status = ReadingStatus.Reading, read = 0.5f),
                // Marked finished by hand a little way in: it's done.
                book("Done", status = ReadingStatus.Finished, read = 0.2f),
                // Marked new again, however far it was read.
                book("Again", status = ReadingStatus.New, read = 0.9f),
                book("Started", status = ReadingStatus.Reading, read = 0.1f),
                // Marked being read before it's ever opened.
                book("Marked", status = ReadingStatus.Reading),
            )

        assertEquals(
            listOf("Done", "Half", "Started", "Again", "Marked", "New"),
            books.by(SortBy.Progress),
        )
    }

    @Test
    fun `title, author and date added each order books alike by title, then by file`() {
        val books =
            listOf(
                book("Kokoro", "Natsume Sōseki", addedAt = 1, file = "b"),
                book("Kokoro", "Natsume Sōseki", addedAt = 1, file = "a"),
                book("Book 10", "Austen", addedAt = 5),
                book("Book 2", addedAt = 9),
            )

        assertEquals(
            listOf("Book 2", "Book 10", "Kokoro", "Kokoro"),
            books.by(SortBy.Title),
        )
        assertEquals(
            listOf("a.epub", "b.epub"),
            books.arranged(SortAndView()).drop(2).map { it.path.substringAfterLast('/') },
        )
        // The books with no author last.
        assertEquals(
            listOf("Book 10", "Kokoro", "Kokoro", "Book 2"),
            books.by(SortBy.Author),
        )
        assertEquals(
            listOf("Book 2", "Book 10", "Kokoro", "Kokoro"),
            books.by(SortBy.Added),
        )
    }

    @Test
    fun `a list that hides its finished books leaves them out, whatever its order`() {
        val books =
            listOf(
                book("Done", status = ReadingStatus.Finished, lastRead = 9),
                book("Half", status = ReadingStatus.Reading, lastRead = 5),
                book("New"),
            )

        val hiding = SortAndView(SortBy.LastRead, Layout.Covers, finished = false)

        assertEquals(listOf("Half", "New"), books.arranged(hiding).map { it.title })
        assertEquals(
            listOf("Done", "Half", "New"),
            books.arranged(hiding.copy(finished = true)).map { it.title },
        )
    }
}
