package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.AuthorEntity
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.library.alphabetical
import io.github.frankgrobbelaar.kendai.servers.Server
import java.text.Normalizer
import java.util.Locale

/**
 * The library's search while it's open, as on the design's search board: what's [typed] and the
 * [filters] set, and the [books] found for the [words], which trail what's typed until the typing
 * pauses.
 */
@Immutable
data class SearchShelf(
    val typed: String = "",
    /** The words the [books] were found for, or null until the first are found. */
    val words: String? = null,
    val filters: SearchFilters = SearchFilters(),
    /** Whether the [books] were looked for, as words were typed or a filter was set. */
    val looked: Boolean = false,
    /**
     * The books with every one of the [words] in their title, an author or their series, that pass
     * the filters; with no words, every book that passes them.
     */
    val books: List<BookItem> = emptyList(),
    val count: BookCount = BookCount(0),
    /**
     * The order [books] are in, as their Sort and view arranged them, which comes with them, after
     * the choice, as they're arranged again; null before they are.
     */
    val sortedBy: SortBy? = null,
    /** The kinds of the library's books, which the kind filter offers. */
    val kinds: List<BookKind> = emptyList(),
    /** The formats of the library's books, which the format filter offers. */
    val formats: List<BookFormat> = emptyList(),
)

/**
 * The search's filters, as on the design's search board: the books of one [kind], so far through
 * ([status]), on one [place], in one [format], and the [favourites] only; each lets every book
 * through while it isn't set. They combine: a book is found only if it passes every one.
 */
@Immutable
data class SearchFilters(
    val kind: BookKind? = null,
    val status: StatusFilter? = null,
    val place: Place? = null,
    val format: BookFormat? = null,
    val favourites: Boolean = false,
) {
    /** Whether any is set, so the books that pass are found with no words typed. */
    val set: Boolean
        get() = this != SearchFilters()
}

/** How far through the books the search's status filter lets through are. */
enum class StatusFilter {
    NotFinished,
    New,
    Reading,
    Finished;

    /** Whether a book [status] passes. */
    fun passes(status: ReadingStatus): Boolean =
        when (this) {
            NotFinished -> status != ReadingStatus.Finished
            New -> status == ReadingStatus.New
            Reading -> status == ReadingStatus.Reading
            Finished -> status == ReadingStatus.Finished
        }
}

/**
 * What the library's search does: opens from the library's bar, takes what's typed and the filters
 * set, and closes.
 */
class LibrarySearchActions(
    val onOpen: () -> Unit = {},
    val onType: (String) -> Unit = {},
    val onFilter: (SearchFilters) -> Unit = {},
    val onClose: () -> Unit = {},
)

/** [filters] as the saved state keeps them: each set, as its name and its value. */
internal fun savedOf(filters: SearchFilters): ArrayList<String> =
    arrayListOf<String>().apply {
        filters.kind?.let { add("$KIND:${it.name}") }
        filters.status?.let { add("$STATUS:${it.name}") }
        // The device, as it has no server's id, by none.
        filters.place?.let { add("$PLACE:${it.serverId.orEmpty()}") }
        filters.format?.let { add("$FORMAT:${it.name}") }
        if (filters.favourites) add("$FAVOURITES:")
    }

/**
 * The filters [saved] keeps, as [savedOf] keeps them, a place on a server by its name among
 * [servers]: a server gone, any place.
 */
internal fun filtersOf(saved: List<String>?, servers: List<Server>): SearchFilters {
    val values = saved.orEmpty().associate { it.substringBefore(':') to it.substringAfter(':') }
    val place =
        values[PLACE]?.let { id ->
            if (id.isEmpty()) Place.Device
            else servers.find { it.id == id }?.let { Place.OnServer(it.id, it.name) }
        }
    return SearchFilters(
        kind = BookKind.entries.find { it.name == values[KIND] },
        status = StatusFilter.entries.find { it.name == values[STATUS] },
        place = place,
        format = BookFormat.entries.find { it.name == values[FORMAT] },
        favourites = FAVOURITES in values,
    )
}

private const val KIND = "kind"
private const val STATUS = "status"
private const val PLACE = "place"
private const val FORMAT = "format"
private const val FAVOURITES = "favourites"

/** The kinds of [books], in kendai's order. */
internal fun kindsOf(books: List<LibraryBook>): List<BookKind> =
    books.mapTo(sortedSetOf()) { it.book.kind }.toList()

/** The formats of [books], in kendai's order. */
internal fun formatsOf(books: List<LibraryBook>): List<BookFormat> =
    books.mapTo(sortedSetOf()) { it.book.format }.toList()

/**
 * The library's [books] as the search looks through them: each by its title, its series and every
 * one of its [authors], accents and capitals aside, in the library's order of titles, and where
 * each has its [files]. It's made once for every search while the books don't change; [itemOf]
 * makes each book a list's, once, as the index is made.
 */
internal class SearchIndex(
    books: List<LibraryBook>,
    authors: List<AuthorEntity>,
    files: List<ShelvedBook>,
    private val itemOf: (LibraryBook) -> BookItem,
) {
    /** The paths of each book's files, by its fingerprint, in order. */
    private val paths: Map<String, List<String>> =
        files.groupBy({ it.book.fingerprint }, { it.path }).mapValues { it.value.sorted() }

    private val keyed: List<Indexed> = run {
        val byBook = authors.groupBy({ it.fingerprint }, { it.name })
        books
            .sortedWith(
                compareBy<LibraryBook, String>(alphabetical()) { it.book.title }.thenBy { it.path }
            )
            .map { book ->
                // The author its line shows too, for a book whose authors aren't all known yet.
                val names = byBook[book.book.fingerprint].orEmpty() + book.book.author
                Indexed(
                    book,
                    (names + book.book.title + book.book.series).map(::searchKeyOf),
                    itemOf(book),
                )
            }
    }

    /** A [book] with the [keys] it's searched by, and its [item] as its own file shows it. */
    private class Indexed(val book: LibraryBook, val keys: List<String>, val item: BookItem)

    /**
     * The books with every one of [words] in their title, an author or their series, that pass
     * [filters]; with no words, every book that passes them, if any is set. A book on the place the
     * filters ask for is listed with its file there, or with its file on the device, if it has one,
     * while that place is one of the servers [outOfReach].
     */
    fun find(
        words: String,
        filters: SearchFilters = SearchFilters(),
        outOfReach: Set<String> = emptySet(),
    ): List<BookItem> {
        val wanted = searchKeyOf(words).split(' ').filter { it.isNotEmpty() }.distinct()
        if (wanted.isEmpty() && !filters.set) return emptyList()
        return keyed
            .filter { indexed -> wanted.all { word -> indexed.keys.any { word in it } } }
            .mapNotNull { indexed ->
                passing(indexed.book, filters, outOfReach)?.let {
                    // Its own file's item is made already; a file on another place makes another.
                    if (it.path == indexed.book.path) indexed.item else itemOf(it)
                }
            }
    }

    /**
     * [book] if it passes [filters], with its file on their place if one's set, or its file on the
     * device instead while that place is one of the servers [outOfReach], which can't open it; or
     * else null.
     */
    private fun passing(
        book: LibraryBook,
        filters: SearchFilters,
        outOfReach: Set<String>,
    ): LibraryBook? {
        val passes =
            (filters.kind == null || book.book.kind == filters.kind) &&
                filters.status?.passes(book.status) != false &&
                (filters.format == null || book.book.format == filters.format) &&
                (!filters.favourites || book.favourite)
        val place = filters.place
        val files = paths[book.book.fingerprint].orEmpty()
        val there =
            when {
                !passes -> null
                place == null || serverIdOf(book.path) == place.serverId -> book.path
                else -> files.firstOrNull { serverIdOf(it) == place.serverId }
            }
        val unreached = place?.serverId in outOfReach
        val device = files.firstOrNull { serverIdOf(it) == null }?.takeIf { unreached }
        return there?.let { book.copy(path = device ?: it) }
    }
}

/**
 * What [text] is searched as: its letters as plain as Unicode writes them, "№" as "No", in small
 * letters, those it writes whole spelled out ([SPELLED_OUT]), a final "ς" as "σ", without accents,
 * apostrophes or marks that show nothing ([INVISIBLE]), other punctuation as spaces, and its spaces
 * tidied. So "Sōseki" is found by "soseki", "ÉMILE" by "émile", "Łódź" by "lodz", "Straße" by
 * "strasse", "Ender’s" by "ender's", "Doyle, Arthur" by "doyle arthur" and a "hyphenation" with a
 * soft hyphen in it by "hyphenation". Kana keep their marks, which make other sounds rather than
 * accents.
 *
 * It's made in one pass over the text, as the search's index makes one of every title, series and
 * author in the library: a regular expression for each step took most of the index's time.
 */
internal fun searchKeyOf(text: String): String {
    // Most names are as plain as Unicode writes them already, and are taken as they are.
    val plain =
        if (Normalizer.isNormalized(text, Normalizer.Form.NFKD)) text
        else Normalizer.normalize(text, Normalizer.Form.NFKD)
    val small = plain.lowercase(Locale.ROOT)
    val key = StringBuilder(small.length)
    var at = 0
    while (at < small.length) {
        val c = small.codePointAt(at)
        at += Character.charCount(c)
        when {
            c in ACCENTS || c in APOSTROPHES || c in INVISIBLE -> Unit
            // One space between words, and none before the first.
            partsWords(c) -> if (key.isNotEmpty() && key.last() != ' ') key.append(' ')
            else -> spelledOut(c)?.let(key::append) ?: key.appendCodePoint(c)
        }
    }
    return key.toString().trimEnd()
}

/** How [c] is spelled out ([SPELLED_OUT]), if it is. */
private fun spelledOut(c: Int): String? =
    if (Character.isBmpCodePoint(c)) SPELLED_OUT[c.toChar()] else null

/** Whether [c] parts words: a space of any kind, or punctuation. */
private fun partsWords(c: Int): Boolean =
    Character.isWhitespace(c) ||
        Character.isSpaceChar(c) ||
        when (Character.getType(c).toByte()) {
            Character.CONNECTOR_PUNCTUATION,
            Character.DASH_PUNCTUATION,
            Character.START_PUNCTUATION,
            Character.END_PUNCTUATION,
            Character.INITIAL_QUOTE_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION -> true
            else -> false
        }

/**
 * Small letters Unicode writes whole, not as a letter and an accent, spelled as they're typed on a
 * keyboard without them, and a final "ς" as "σ": a letter with a stroke as the letter, "ß" as "ss",
 * and "æ", "œ" and "þ" as two letters.
 */
private val SPELLED_OUT =
    mapOf(
        'ø' to "o",
        'ł' to "l",
        'đ' to "d",
        'ð' to "d",
        'ħ' to "h",
        'ŧ' to "t",
        'ı' to "i",
        'ß' to "ss",
        'æ' to "ae",
        'œ' to "oe",
        'þ' to "th",
        'ς' to "σ",
    )

/** The marks Unicode writes accents with, once they're apart from their letters. */
private val ACCENTS = 0x300..0x36f

/** Apostrophes as keyboards type them and as books print them, which part no words. */
private val APOSTROPHES = intArrayOf('\''.code, '\u2018'.code, '\u2019'.code, '\u02bc'.code)

/**
 * Marks that show nothing, which books put inside words, and which nobody types: the soft hyphen,
 * where a word may break, the zero-width space, the word joiner and the zero-width no-break space.
 */
private val INVISIBLE = intArrayOf(0x00ad, 0x200b, 0x2060, 0xfeff)
