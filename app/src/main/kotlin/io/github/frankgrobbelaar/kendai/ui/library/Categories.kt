package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.library.AuthorEntity
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.NaturalOrder
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.alphabetical
import io.github.frankgrobbelaar.kendai.library.authorSeparatorOf
import io.github.frankgrobbelaar.kendai.library.authorsIn
import io.github.frankgrobbelaar.kendai.library.matchKeyOf
import io.github.frankgrobbelaar.kendai.library.tidy

/** What a row of a view by author, series or kind is called. */
@Immutable
sealed interface CategoryName {
    /** An author or a series, by the name most of its books give it. */
    data class Named(val text: String) : CategoryName

    /** The books that name no author. */
    data object NoAuthor : CategoryName

    /** The books of a [kind]. */
    data class OfKind(val kind: BookKind) : CategoryName
}

/**
 * An author, a series or a kind of book, as its row says it, as on the design's series board: what
 * it's called, who wrote a series, how many books there are, and how far through them the reader
 * is.
 */
@Immutable
data class CategoryItem(
    /** What it's known by, which opens its page: its name as names are matched, or its kind. */
    val key: String,
    val name: CategoryName,
    val count: BookCount,
    /** Who wrote a series: the author most of its books name first, or empty if none does. */
    val by: String = "",
    /** Its first books, in its page's order, for their covers: the first in front. */
    val covers: List<BookItem> = emptyList(),
    val finished: Int = 0,
    /** How many of its books aren't started. */
    val fresh: Int = 0,
    /** The book of it being read, the one read or marked last, or null. */
    val reading: BookItem? = null,
    /** How far through its books the reader is, from 0 to 1, a book finished counting whole. */
    val progress: Float = 0f,
)

/**
 * What a view by author, series or kind shows: at its top, a row for each; or the one [open], with
 * its [books], a series' in reading order and the others' by title, until the view's Sort and view
 * arranges them.
 */
@Immutable
data class CategoryShelf(
    val rows: List<CategoryItem> = emptyList(),
    val open: CategoryItem? = null,
    val books: List<BookItem> = emptyList(),
    /**
     * The order [books] are in, as their Sort and view arranged them, which comes with them, after
     * the choice, as they're arranged again; null before they are.
     */
    val sortedBy: SortBy? = null,
)

/** An author, a series or a kind of book, with its [books] in its page's order. */
private class Category(
    val key: String,
    val name: CategoryName,
    val books: List<LibraryBook>,
    /** Who wrote a series. */
    val by: String = "",
)

/**
 * What [view] shows of the library's [books], each by the [authors] it names: a row for each
 * author, series or kind, or the page of the one known by [open]. A page that's gone, as its books
 * have been hidden, shows the view's top. Null for the views that aren't by author, series or kind.
 */
internal fun categoryShelfOf(
    view: LibraryView,
    books: List<LibraryBook>,
    authors: List<AuthorEntity>,
    open: String?,
    itemOf: (LibraryBook) -> BookItem,
): CategoryShelf? {
    val categories =
        when (view) {
            LibraryView.Authors -> byAuthor(books, authors)
            LibraryView.Series -> bySeries(books)
            LibraryView.Kinds -> byKind(books)
            LibraryView.Home,
            LibraryView.Groups,
            LibraryView.Folders -> return null
        }
    val opened = categories.find { it.key == open }
    return if (opened == null) {
        CategoryShelf(rows = categories.map { rowOf(it, itemOf) })
    } else {
        CategoryShelf(open = rowOf(opened, itemOf), books = opened.books.map(itemOf))
    }
}

/**
 * The [books] by author, a book with several under each of them, the authors in order of the names
 * their books give to sort them by, or else of their names, then the books that name none. A name
 * is matched however it's spaced or cased.
 */
private fun byAuthor(books: List<LibraryBook>, authors: List<AuthorEntity>): List<Category> {
    val byBook = authors.filter { it.name.isNotBlank() }.groupBy { it.fingerprint }
    val named = LinkedHashMap<String, MutableList<Pair<LibraryBook, AuthorEntity>>>()
    val nameless = mutableListOf<LibraryBook>()
    for (book in books) {
        val its = byBook[book.book.fingerprint]
        if (its == null) {
            nameless += book
        } else {
            its.forEach { named.getOrPut(matchKeyOf(it.name), ::mutableListOf) += book to it }
        }
    }
    val sorted = named.map { (key, entries) ->
        val name = mostCommon(entries.map { it.second.name })
        val its = entries.map { it.first }.distinctBy { it.book.fingerprint }
        sortKeyOf(entries.map { it.second }) to
            Category(key, CategoryName.Named(name), byTitle(its))
    }
    val noAuthor = Category(NO_AUTHOR, CategoryName.NoAuthor, byTitle(nameless))
    return inOrder(sorted) + listOf(noAuthor).filter { it.books.isNotEmpty() }
}

/**
 * What each of [books] that names an author is sorted by by author, by its fingerprint: what its
 * first author is sorted by in the view by author ([sortKeyOf]), so their books keep together.
 */
internal fun authorKeysOf(
    books: List<LibraryBook>,
    authors: List<AuthorEntity>,
): Map<String, String> {
    val shelved = books.mapTo(mutableSetOf()) { it.book.fingerprint }
    val named = authors.filter { it.name.isNotBlank() && it.fingerprint in shelved }
    val keys = named.groupBy { matchKeyOf(it.name) }.mapValues { (_, its) -> sortKeyOf(its) }
    return named
        .groupBy { it.fingerprint }
        .mapValues { (_, its) -> keys.getValue(matchKeyOf(its.minBy { it.position }.name)) }
}

/**
 * What the author named by these [entries] is sorted by: the name most of their books give to sort
 * them by, "Doyle, Arthur Conan", or else the name most give.
 */
private fun sortKeyOf(entries: List<AuthorEntity>): String =
    mostCommon(entries.map { it.sortName }.filter { it.isNotEmpty() }).ifEmpty {
        mostCommon(entries.map { it.name })
    }

/** The [books] in a series, each series in reading order, by its name. */
private fun bySeries(books: List<LibraryBook>): List<Category> =
    books
        .filter { it.book.series.isNotBlank() }
        .groupBy { matchKeyOf(it.book.series) }
        .map { (key, its) ->
            val name = mostCommon(its.map { tidy(it.book.series) })
            val ordered = inReadingOrder(its)
            name to Category(key, CategoryName.Named(name), ordered, by = authorOf(ordered))
        }
        .let(::inOrder)

/** The [books] of each kind there's one of, in the kinds' order. */
private fun byKind(books: List<LibraryBook>): List<Category> {
    val byKind = books.groupBy { it.book.kind }
    return BookKind.entries.mapNotNull { kind ->
        byKind[kind]?.let { Category(kind.name, CategoryName.OfKind(kind), byTitle(it)) }
    }
}

/**
 * [categories] in the order of what they're sorted by, as people look a name up: in their
 * language's order of letters, accents and case aside, so "Émile" is with the E's, and numbers by
 * their value; then as they're written, then by their keys.
 */
private fun inOrder(categories: List<Pair<String, Category>>): List<Category> =
    categories
        .sortedWith(
            compareBy<Pair<String, Category>, String>(alphabetical()) { it.first }
                .thenBy { it.first }
                .thenBy { it.second.key }
        )
        .map { it.second }

private fun byTitle(books: List<LibraryBook>): List<LibraryBook> =
    books.sortedWith(
        compareBy<LibraryBook, String>(alphabetical()) { it.book.title }.thenBy { it.path }
    )

/** A series' [books] in reading order ([SeriesPlace]), those with the same place by title. */
private fun inReadingOrder(books: List<LibraryBook>): List<LibraryBook> =
    books
        .map { SeriesPlace.of(it.book.seriesNumber) to it }
        .sortedWith(
            compareBy<Pair<SeriesPlace, LibraryBook>> { it.first }
                .thenBy(alphabetical()) { it.second.book.title }
                .thenBy { it.second.path }
        )
        .map { it.second }

/**
 * Who wrote a series: the author most of its [books] name first, however it's spaced or cased, the
 * first in reading order of those named as often. A comic's or a PDF's line of authors is parted as
 * for the view by author, so a comic's writer comes without its artists.
 */
private fun authorOf(books: List<LibraryBook>): String {
    val named = books.mapNotNull { firstAuthorOf(it) }
    return mostCommon(named.groupBy(::matchKeyOf).values.maxByOrNull { it.size }.orEmpty())
}

private fun firstAuthorOf(book: LibraryBook): String? =
    authorsIn(book.book.author, authorSeparatorOf(book.book.format)).firstOrNull()?.name

/**
 * The spelling most of [names] have; of those as common, one in mixed case before one in capitals
 * or small letters only, then the first in natural order. Empty if there are none.
 */
private fun mostCommon(names: List<String>): String =
    names
        .groupingBy { it }
        .eachCount()
        .entries
        .minWithOrNull(
            compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenBy { oneCase(it.key) }
                .thenBy(NaturalOrder) { it.key }
                .thenBy { it.key }
        )
        ?.key
        .orEmpty()

/** Whether [name] is written in capitals only, or small letters only. */
private fun oneCase(name: String): Boolean = name == name.uppercase() || name == name.lowercase()

/** [category]'s row, with how far through its books the reader is. */
private fun rowOf(category: Category, itemOf: (LibraryBook) -> BookItem): CategoryItem {
    val books = category.books
    val statuses = books.groupingBy { it.status }.eachCount()
    val reading =
        books
            .filter { it.status == ReadingStatus.Reading }
            .maxByOrNull { maxOf(it.readAt ?: 0, it.markedAt ?: 0) }
    return CategoryItem(
        key = category.key,
        name = category.name,
        count = BookCount(books.size, books.map { it.book.kind }.distinct().singleOrNull()),
        by = category.by,
        covers = books.take(COVERS).map(itemOf),
        finished = statuses[ReadingStatus.Finished] ?: 0,
        fresh = statuses[ReadingStatus.New] ?: 0,
        reading = reading?.let(itemOf),
        progress = if (books.isEmpty()) 0f else (books.sumOf(::readOf) / books.size).toFloat(),
    )
}

/** How much of [book] is read, as a row counts it: a book finished is read whole. */
private fun readOf(book: LibraryBook): Double =
    when (book.status) {
        ReadingStatus.Finished -> 1.0
        ReadingStatus.Reading -> book.progression?.coerceIn(0.0, 1.0) ?: 0.0
        ReadingStatus.New -> 0.0
    }

/** What the books that name no author are known by, as no name is matched by nothing. */
private const val NO_AUTHOR = ""

/** How many covers a row shows. */
private const val COVERS = 3

/**
 * Where a book comes in its series, from its number as the book writes it: first the books with a
 * number, in its order, "1" before "1A" and "1A" before "1.5", whether its decimals follow a point
 * or a comma, whichever script its digits are in, as fullwidth "３" or Arabic-Indic "٣", and "½" a
 * half; then those numbered in words, such as "Annual"; then those with no number.
 */
internal class SeriesPlace
private constructor(private val rank: Int, private val value: Double, private val rest: String) :
    Comparable<SeriesPlace> {
    override fun compareTo(other: SeriesPlace): Int {
        val order = compareValuesBy(this, other, { it.rank }, { it.value })
        return if (order != 0) order else NaturalOrder.compare(rest, other.rest)
    }

    companion object {
        fun of(number: String): SeriesPlace {
            val written = inAsciiDigits(number.trim())
            if (written.isEmpty()) return SeriesPlace(NONE, 0.0, "")
            if (written == HALF) return SeriesPlace(NUMBERED, HALF_VALUE, "")
            val numbered = NUMBER.matchEntire(written)
            val value = numbered?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
            return if (numbered == null || value == null) {
                SeriesPlace(WORDS, 0.0, written)
            } else {
                SeriesPlace(NUMBERED, value, numbered.groupValues[2])
            }
        }

        private const val NUMBERED = 0
        private const val WORDS = 1
        private const val NONE = 2
        private const val HALF = "½"
        private const val HALF_VALUE = 0.5

        /**
         * A number, whole or with decimals, and whatever follows it, such as the "A" of "1A". Its
         * digits are 0 to 9 only, as a Double is read from those, so any other script's are made
         * those first ([inAsciiDigits]): Android's \d is any script's.
         */
        private val NUMBER = Regex("""(-?[0-9]+(?:[.,][0-9]+)?)\s*(.*)""")

        /** [text] with each digit, whichever script it's in, as the 0 to 9 it is: "٣" is "3". */
        private fun inAsciiDigits(text: String): String = buildString {
            text.codePoints().forEach { c ->
                if (Character.isDigit(c)) append('0' + Character.digit(c, RADIX))
                else appendCodePoint(c)
            }
        }

        private const val RADIX = 10
    }
}
