package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.library.AuthorEntity
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.NaturalOrder
import io.github.frankgrobbelaar.kendai.library.tidy
import java.text.Normalizer
import java.util.Locale

/**
 * The library's search while it's open, as on the design's search board: what's [typed], and the
 * [books] found for the [words], which trail what's typed until the typing pauses.
 */
@Immutable
data class SearchShelf(
    val typed: String = "",
    /** The words the [books] were found for, or null until the first are found. */
    val words: String? = null,
    /** The books with every one of the [words] in their title, an author or their series. */
    val books: List<BookItem> = emptyList(),
    val count: BookCount = BookCount(0),
)

/** What the library's search does: opens from the library's bar, takes what's typed, and closes. */
class LibrarySearchActions(
    val onOpen: () -> Unit = {},
    val onType: (String) -> Unit = {},
    val onClose: () -> Unit = {},
)

/**
 * The library's [books] as the search looks through them: each by its title, its series and every
 * one of its [authors], accents and capitals aside, in the library's order of titles. It's made
 * once for every search while the books don't change; [itemOf] makes each book a list's.
 */
internal class SearchIndex(
    books: List<LibraryBook>,
    authors: List<AuthorEntity>,
    private val itemOf: (LibraryBook) -> BookItem,
) {
    private val keyed: List<Pair<LibraryBook, List<String>>> = run {
        val byBook = authors.groupBy({ it.fingerprint }, { it.name })
        books
            .sortedWith(
                compareBy<LibraryBook, String>(NaturalOrder) { it.book.title }.thenBy { it.path }
            )
            .map { book ->
                // The author its line shows too, for a book whose authors aren't all known yet.
                val names = byBook[book.book.fingerprint].orEmpty() + book.book.author
                book to (names + book.book.title + book.book.series).map(::searchKeyOf)
            }
    }

    /** The books with every one of [words] in their title, an author or their series, if any. */
    fun find(words: String): List<BookItem> {
        val wanted = searchKeyOf(words).split(' ').filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return emptyList()
        return keyed
            .filter { (_, keys) -> wanted.all { word -> keys.any { word in it } } }
            .map { itemOf(it.first) }
    }
}

/**
 * What [text] is searched as: in small letters, without the accents letters are written with, its
 * spaces tidied, so "Sōseki" is found by "soseki" and "ÉMILE" by "émile". Kana keep their marks,
 * which make other sounds rather than accents.
 */
internal fun searchKeyOf(text: String): String =
    tidy(
        ACCENTS.replace(Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD), "")
    )

/** The marks Unicode writes accents with, once they're apart from their letters. */
private val ACCENTS = Regex("[\\u0300-\\u036f]")
