package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.AuthorEntity
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The views by author, series and kind: what's in each row, and in what order. */
class CategoriesTest {
    private fun book(
        title: String,
        author: String = "",
        series: String = "",
        number: String = "",
        format: BookFormat = BookFormat.Epub,
        progression: Double? = null,
        readAt: Long? = null,
        marked: ReadingStatus? = null,
    ) =
        LibraryBook(
            BookEntity(
                fingerprint = title,
                title = title,
                author = author,
                series = series,
                seriesIndex = number.toDoubleOrNull(),
                format = format,
                kind = format.kind,
                size = 1,
                addedAt = 0,
                hasCover = false,
                excerpt = "",
                seriesNumber = number,
            ),
            path = "/Books/$title",
            locator = null,
            progression = progression,
            readAt = readAt,
            marked = marked,
        )

    /** The authors each book names, by its title, with the names to sort them by after a bar. */
    private fun authors(vararg named: Pair<String, List<String>>): List<AuthorEntity> =
        named.flatMap { (title, names) ->
            names.mapIndexed { i, name ->
                AuthorEntity(title, i, name.substringBefore('|'), name.substringAfter('|', ""))
            }
        }

    private fun shelf(
        view: LibraryView,
        books: List<LibraryBook>,
        authors: List<AuthorEntity> = emptyList(),
        open: String? = null,
    ) =
        checkNotNull(
            categoryShelfOf(view, books, authors, open) { book ->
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
                    seriesNumber = book.book.seriesNumber,
                )
            }
        )

    private val CategoryItem.named: String
        get() =
            when (val name = name) {
                is CategoryName.Named -> name.text
                CategoryName.NoAuthor -> "-"
                is CategoryName.OfKind -> name.kind.name
            }

    @Test
    fun `authors and series are in order with their accents and case aside, numbers by value`() {
        val books =
            listOf(
                book("Germinal", series = "Les Rougon-Macquart"),
                book("White Teeth", series = "apple"),
                book("The Plague", series = "Part 10"),
                book("The Fall", series = "Part 2"),
                book("Nana", series = "Éclair"),
            )
        val authors =
            authors(
                "Germinal" to listOf("Émile Zola"),
                "Nana" to listOf("Émile Zola"),
                "White Teeth" to listOf("Zadie Smith"),
                "The Plague" to listOf("albert camus"),
                "The Fall" to listOf("albert camus"),
            )

        assertEquals(
            listOf("albert camus", "Émile Zola", "Zadie Smith"),
            shelf(LibraryView.Authors, books, authors).rows.map { it.named },
        )
        assertEquals(
            listOf("apple", "Éclair", "Les Rougon-Macquart", "Part 2", "Part 10"),
            shelf(LibraryView.Series, books).rows.map { it.named },
        )
    }

    @Test
    fun `a book sorts by author as its first author's row is ordered, with their other books`() {
        val books = listOf(book("Emma"), book("Persuasion"), book("Good Omens"), book("Untitled"))
        val authors =
            authors(
                "Emma" to listOf("Jane Austen|Austen, Jane"),
                // Without a name to sort her by, it's the one her other books give.
                "Persuasion" to listOf("jane austen"),
                // A book that's hidden, so not listed, has no say.
                "Hidden" to listOf("Jane Austen|Austen J."),
                "Good Omens" to listOf("Terry Pratchett", "Neil Gaiman|Gaiman, Neil"),
            )

        assertEquals(
            mapOf(
                "Emma" to "Austen, Jane",
                "Persuasion" to "Austen, Jane",
                "Good Omens" to "Terry Pratchett",
            ),
            authorKeysOf(books, authors),
        )
    }

    @Test
    fun `a series is by the author its books name first, a comic's writer without its artist`() {
        val saga =
            (1..2).map {
                book(
                    "Saga $it",
                    author = "Brian K. Vaughan, Fiona Staples",
                    series = "Saga",
                    number = "$it",
                    format = BookFormat.Cbz,
                )
            }

        assertEquals("Brian K. Vaughan", shelf(LibraryView.Series, saga).rows.single().by)
    }

    @Test
    fun `a number in another script's digits is put by its value, and never fails`() {
        // Android's \d is any script's digit, which a Double can't be read from.
        val books =
            listOf("1٣", "٣", "2", "１", "𝟐A").map {
                book("Volume $it", series = "Series", number = it)
            }

        val page = shelf(LibraryView.Series, books, open = "series").books

        assertEquals(
            listOf("Volume １", "Volume 2", "Volume 𝟐A", "Volume ٣", "Volume 1٣"),
            page.map { it.title },
        )
    }

    @Test
    fun `a book is under each of its authors, matched however they're cased, then those with none`() {
        val books =
            listOf(
                book("Roadside Picnic"),
                book("Hard to Be a God"),
                book("A Study in Scarlet"),
                book("Emma"),
                book("Notes"),
            )
        val authors =
            authors(
                "Roadside Picnic" to
                    listOf(
                        "Arkady Strugatsky|Strugatsky, Arkady",
                        "Boris Strugatsky|Strugatsky, Boris",
                    ),
                "Hard to Be a God" to listOf("ARKADY STRUGATSKY", "Boris Strugatsky"),
                "A Study in Scarlet" to listOf("Arthur Conan Doyle|Doyle, Arthur Conan"),
                "Emma" to listOf("Jane Austen"),
            )

        val rows = shelf(LibraryView.Authors, books, authors).rows

        // By the names any of their books give to sort them by, or else by their names: Doyle,
        // Jane, then the Strugatskys; a name in mixed case is shown before one in capitals.
        assertEquals(
            listOf(
                "Arthur Conan Doyle" to 1,
                "Jane Austen" to 1,
                "Arkady Strugatsky" to 2,
                "Boris Strugatsky" to 2,
                "-" to 1,
            ),
            rows.map { it.named to it.count.books },
        )
        val arkady = shelf(LibraryView.Authors, books, authors, open = "arkady strugatsky")
        assertEquals("Arkady Strugatsky", arkady.open?.named)
        assertEquals(listOf("Hard to Be a God", "Roadside Picnic"), arkady.books.map { it.title })
        val nameless = shelf(LibraryView.Authors, books, authors, open = rows.last().key)
        assertEquals(listOf("Notes"), nameless.books.map { it.title })
    }

    @Test
    fun `a series is in reading order, by numbers with decimals and letters, then words, then none`() {
        val numbers = listOf("10", "2", "1A", "1", "1,5", "½", "Annual", "", "")
        val titles = listOf("J", "I", "H", "G", "F", "E", "D", "Zed", "Alpha")
        val books =
            numbers.zip(titles) { number, title ->
                book(title, "Arthur Conan Doyle", series = "Sherlock Holmes", number = number)
            }

        val shelf = shelf(LibraryView.Series, books, open = "sherlock holmes")

        assertEquals(
            listOf("½", "1", "1A", "1,5", "2", "10", "Annual", "", ""),
            shelf.books.map { it.seriesNumber },
        )
        assertEquals(listOf("Alpha", "Zed"), shelf.books.takeLast(2).map { it.title })
    }

    @Test
    fun `series are matched however they're spaced or cased, each by the author most of it names`() {
        val books =
            listOf(
                book("Kokoro"),
                book("Saga 1", "Brian K. Vaughan", series = "Saga", number = "1"),
                book("Saga 2", "brian k. vaughan", series = "saga ", number = "2"),
                book("Saga 3", "Fiona Staples", series = "Saga", number = "3"),
                book("Nemo", "Winsor McCay", "Little  Nemo", "1", format = BookFormat.Cbz),
            )

        val rows = shelf(LibraryView.Series, books).rows

        // In order of their names; a book in no series is in none of them.
        assertEquals(
            listOf("Little Nemo" to "Winsor McCay", "Saga" to "Brian K. Vaughan"),
            rows.map { it.named to it.by },
        )
        assertEquals(BookCount(1, BookKind.Comic), rows.first().count)
        assertEquals(3, rows.last().count.books)
    }

    @Test
    fun `each kind there's a book of is a row, in the kinds' order, its books by title`() {
        val books =
            listOf(
                book("Starfall walkthrough", format = BookFormat.Txt),
                book("Moby-Dick"),
                book("Little Nemo", format = BookFormat.Cbz),
                book("Emma"),
            )

        val shelf = shelf(LibraryView.Kinds, books)

        assertEquals(listOf("Book", "Comic", "Guide"), shelf.rows.map { it.named })
        assertEquals(BookCount(2, BookKind.Book), shelf.rows.first().count)
        val opened = shelf(LibraryView.Kinds, books, open = BookKind.Book.name)
        assertEquals(listOf("Emma", "Moby-Dick"), opened.books.map { it.title })
    }

    @Test
    fun `a row counts its books finished and not started, and says which is being read`() {
        val books =
            listOf(
                book("1", series = "S", number = "1", progression = 1.0),
                book("2", series = "S", number = "2", progression = 0.5, readAt = 10),
                book("3", series = "S", number = "3", progression = 0.2, readAt = 5),
                book("4", series = "S", number = "4"),
                // Marked finished by hand, unread: read whole, as a row counts it.
                book("5", series = "S", number = "5", marked = ReadingStatus.Finished),
            )

        val row = shelf(LibraryView.Series, books).rows.single()

        assertEquals(2 to 1, row.finished to row.fresh)
        assertEquals("2", row.reading?.title)
        assertEquals((1 + 0.5 + 0.2 + 0 + 1) / 5, row.progress.toDouble(), 0.0001)
        assertEquals(listOf("1", "2", "3"), row.covers.map { it.title })
    }

    @Test
    fun `a page that's gone, as its books have been hidden, shows the view's top`() {
        val shelf = shelf(LibraryView.Series, listOf(book("Kokoro")), open = "saga")

        assertNull(shelf.open)
        assertEquals(emptyList<BookItem>(), shelf.books)
    }

    @Test
    fun `the other views have nothing by author, series or kind`() {
        assertNull(
            categoryShelfOf(LibraryView.Groups, emptyList(), emptyList(), null) { error("") }
        )
    }
}
