package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.files.isServerTop
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.NaturalOrder
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** A book as the library shows it. */
@Immutable
data class BookItem(
    val fingerprint: String,
    /** Its file; a book with two files appears once for each. */
    val path: String,
    val title: String,
    val author: String,
    val format: BookFormat,
    /** The line under its title: "Jane Austen · EPUB · 520 KB". */
    val meta: String,
    /** Its cover picture, or null to draw one. */
    val cover: File?,
    val kind: BookKind,
    /** A plain-text guide's first lines, for its drawn cover. */
    val excerpt: String,
    val addedAt: Long,
    /** Its file's size, in bytes. */
    val size: Long = 0,
    /**
     * Where it is, as its line says: its folder's name or its server's; null where its line says
     * its size instead.
     */
    val where: String? = null,
    /** How far through it its reader has got, or null if it's never been opened. */
    val progress: Progress? = null,
    /** Its series, or empty. */
    val series: String = "",
    /** Its number in its series, as it writes it, or empty. */
    val seriesNumber: String = "",
    /** Its status: as it's marked by hand, while that holds, or else as far as it's been read. */
    val status: ReadingStatus = ReadingStatus.New,
    /** When it was last read, in milliseconds since the epoch; 0 if it never was. */
    val lastRead: Long = 0,
    val favourite: Boolean = false,
    /**
     * What it's sorted by, by author: the name its first author is sorted by, "Doyle, Arthur
     * Conan", or else their name; or, while its authors aren't known, its [author].
     */
    val authorKey: String = author,
)

/** How far through a book its reader has got. */
@Immutable
data class Progress(
    /** How far through, from 0 to 1. */
    val fraction: Float,
    /** How far through, in whole percent, as its reader says it. */
    val percent: Int,
    /**
     * The page it's on, as its reader counts pages, where Continue reading says it; null for a
     * guide, which has no pages, or when it isn't said.
     */
    val page: Int? = null,
)

/** Where the library's folders are: the device, or a server, each a tab in the folder view. */
@Immutable
sealed interface Place {
    /** The server's id; null for the device. */
    val serverId: String?

    data object Device : Place {
        override val serverId: String? = null
    }

    /** The server with [serverId], called [name] as it is now. */
    data class OnServer(override val serverId: String, val name: String) : Place
}

/**
 * Where the library's folders at [roots] are: the device, if any are on it, then each of the
 * [servers] with any, in the order they were added.
 */
internal fun placesOf(roots: List<String>, servers: List<Server>): List<Place> {
    val onServers = roots.mapNotNullTo(mutableSetOf(), ::serverIdOf)
    val device = if (roots.any { serverIdOf(it) == null }) listOf(Place.Device) else emptyList()
    return device + servers.filter { it.id in onServers }.map { Place.OnServer(it.id, it.name) }
}

/**
 * The library's folders on [place], each with the books it holds, by [shelved]. A server's top
 * folder is named after the server.
 */
internal fun libraryFoldersOn(
    shelved: List<ShelvedBook>,
    roots: List<String>,
    place: Place,
): List<FolderItem> {
    val here = roots.on(place)
    return here.map { root ->
        val name = if (place is Place.OnServer && isServerTop(root)) place.name else nameOf(root)
        FolderItem(root, name, countOf(shelved.filter { holderOf(it, here) == root }))
    }
}

/**
 * The library's folder among [roots] that holds [book]: the deepest it's in, as one can be inside
 * another only within a folder left out of that one, which leaves its books to it.
 */
private fun holderOf(book: ShelvedBook, roots: List<String>): String? =
    rootOf(parentOf(book.path), roots)

/** Those of these folders that are on [place]. */
private fun List<String>.on(place: Place) = filter { serverIdOf(it) == place.serverId }

/** A folder in the folder view, and the books in it and in the folders inside it. */
@Immutable data class FolderItem(val path: String, val name: String, val count: BookCount)

/** One step of the way down to the folder view's folder. */
@Immutable data class Crumb(val name: String, val folder: String)

/**
 * What the folder view shows on [place]: at the top ([folder] null) the library's folders there,
 * otherwise the folders inside [folder] that hold books, then its own books.
 */
@Immutable
data class Shelf(
    /** The place whose tab it is. */
    val place: Place = Place.Device,
    val folder: String? = null,
    /** The way down from the library's folder, "Books" then "Classics", to [folder]. */
    val crumbs: List<Crumb> = emptyList(),
    val folders: List<FolderItem> = emptyList(),
    val books: List<BookItem> = emptyList(),
    /** Every book here, in [folder] and the folders inside it. */
    val count: BookCount = BookCount(0),
    /**
     * The order [books] are in, as their Sort and view arranged them, which comes with them, after
     * the choice, as they're arranged again; null before they are.
     */
    val sortedBy: SortBy? = null,
)

/**
 * [folder] on [place] as the folder view shows it, from the library's [shelved] books in its
 * folders [roots], with its books, each a list's as [itemOf] makes it, as [choice] arranges them. A
 * folder that's no longer in the library, or is on another place, shows the place's top. A server's
 * top folder in the library is its place's top.
 */
internal fun shelfOf(
    shelved: List<ShelvedBook>,
    roots: List<String>,
    place: Place,
    folder: String?,
    choice: SortAndView,
    itemOf: (ShelvedBook) -> BookItem,
): Shelf {
    val here = roots.on(place)
    val shown = folder?.takeIf { rootOf(it, here) != null } ?: here.find(::isServerTop)
    val root = shown?.let { rootOf(it, here) }
    if (shown == null || root == null) return topOf(shelved, roots, place)
    val prefix = "$shown/"
    // Not those of a library folder inside it, which hold their own.
    val inside = shelved.filter { it.path.startsWith(prefix) && holderOf(it, here) == root }
    val (own, deeper) = inside.partition { parentOf(it.path) == shown }
    val folders =
        deeper
            .groupBy { it.path.removePrefix(prefix).substringBefore('/') }
            .map { (name, books) -> FolderItem("$shown/$name", name, countOf(books)) }
            .sortedWith(compareBy(NaturalOrder) { it.name })
    val books = own.map(itemOf).arranged(choice)
    val names = shown.removePrefix(root).split('/').filter { it.isNotEmpty() }
    val crumbs =
        names.runningFold(Crumb(nameOf(root), root)) { above, name ->
            Crumb(name, "${above.folder}/$name")
        }
    // The way down from a server's top folder starts at the server, which its tab names.
    return Shelf(
        place = place,
        folder = shown,
        crumbs = if (isServerTop(root)) crumbs.drop(1) else crumbs,
        folders = folders,
        books = books,
        count = countOf(inside),
        sortedBy = choice.sort,
    )
}

/** The library's folder among [roots] that [folder] is in, or null if it's in none. */
private fun rootOf(folder: String, roots: List<String>): String? =
    roots.filter { folder == it || folder.startsWith("$it/") }.maxByOrNull { it.length }

/** The folder view's top on [place]: the library's folders there, each with the books in it. */
private fun topOf(shelved: List<ShelvedBook>, roots: List<String>, place: Place): Shelf {
    val here = roots.on(place)
    return Shelf(
        place = place,
        folders = libraryFoldersOn(shelved, roots, place),
        count = countOf(shelved.filter { book -> here.any { book.path.startsWith("$it/") } }),
    )
}

/**
 * [shelved] as a book in a list, its cover the one kept for it in kendai, if it was given one, or
 * else its own, each the file [coverOf] its name. Its line ends with [where] it is, or its size
 * when that's null; a book with no author has its size in the author's place.
 */
internal fun itemOf(shelved: ShelvedBook, coverOf: (String) -> File, where: String?): BookItem {
    val book = shelved.book
    // Its size only where it's said, as saying one is slow next to the rest, for thousands of
    // books, and most of the search's rows say where a book is instead.
    val meta =
        when {
            book.author.isBlank() -> listOfNotNull(book.format.label, sizeLabel(book.size), where)
            else -> listOf(book.author, book.format.label, where ?: sizeLabel(book.size))
        }
    return BookItem(
        fingerprint = book.fingerprint,
        path = shelved.path,
        title = book.title,
        author = book.author,
        format = book.format,
        meta = meta.joinToString(" · "),
        cover = shelved.coverName?.let(coverOf),
        kind = book.kind,
        excerpt = book.excerpt,
        addedAt = book.addedAt,
        size = book.size,
        where = where,
        series = book.series,
        seriesNumber = book.seriesNumber,
    )
}

/**
 * [book] as a book in a list, as [itemOf] makes one, with how far through it its place is, its
 * status, when it was last read, whether it's a favourite and what it's sorted by by author
 * ([authorKey]); with [page], the page it's on too, as Continue reading says it.
 */
internal fun itemOf(
    book: LibraryBook,
    coverOf: (String) -> File,
    where: String?,
    page: Boolean = false,
    authorKey: String = book.book.author,
): BookItem =
    itemOf(book.shelved, coverOf, where)
        .copy(
            progress = progressOf(book, page),
            status = book.status,
            // Continue reading goes by when a book was read or marked, so its page puts a book
            // marked by hand where its Home row does, rather than last.
            lastRead = if (page) lastReadOf(book) else book.readAt ?: 0,
            favourite = book.favourite,
            authorKey = authorKey,
        )

/** When [book] was last read or marked, as Continue reading orders it; 0 if it never was. */
internal fun lastReadOf(book: LibraryBook): Long = maxOf(book.readAt ?: 0, book.markedAt ?: 0)

/**
 * How far through [book] its place is, as its reader says it, or null if it's never been opened:
 * the guide reader counts what's read down to the percent, and the others to the nearest. With
 * [page], it reads the page the place is on from its locator, which a guide's lines aren't.
 */
internal fun progressOf(book: LibraryBook, page: Boolean): Progress? {
    val progression = book.progression?.coerceIn(0.0, 1.0) ?: return null
    val guide = book.book.format == BookFormat.Txt
    val percent = progression * PERCENT
    val whole = if (guide) floor(percent).toInt() else percent.roundToInt()
    return Progress(
        fraction = progression.toFloat(),
        // Only the end is 100%, so a book a few lines short of it isn't rounded up to read.
        percent = if (book.finished) whole else whole.coerceAtMost(PERCENT - 1),
        page = if (page && !guide) book.locator?.let(::locatorOf)?.locations?.position else null,
    )
}

/** The name of the folder a book's file is in, which recently added shows. */
internal fun folderNameOf(path: String): String = nameOf(parentOf(path))

/** How many books there are among [copies], each once however many copies of it there are. */
private fun countOf(copies: List<ShelvedBook>): BookCount {
    val books = copies.map { it.book }.distinctBy { it.fingerprint }
    return BookCount(books.size, books.map { it.kind }.distinct().singleOrNull())
}

/** How many [books] there are, saying their kind when they're all one. */
internal fun bookCountOf(books: Collection<BookItem>): BookCount =
    BookCount(books.size, books.map { it.kind }.distinct().singleOrNull())

/** A size in Android's units (1 KB is 1,000 bytes), one decimal below 10: "520 KB", "4.2 MB". */
internal fun sizeLabel(bytes: Long, locale: Locale = Locale.getDefault()): String {
    var value = bytes.toDouble()
    var unit = 0
    while (abs(value) >= STEP && unit < UNITS.lastIndex) {
        value /= STEP
        unit++
    }
    val number =
        if (unit == 0 || value >= ONE_DECIMAL_BELOW) "%.0f".format(locale, value)
        else "%.1f".format(locale, value)
    return "$number ${UNITS[unit]}"
}

/** Whether [to] bytes is smaller than [from] as [sizeLabel] shows them: "35 MB to 35 MB" isn't. */
internal fun shownSmaller(from: Long, to: Long): Boolean =
    to < from && sizeLabel(to) != sizeLabel(from)

private const val PERCENT = 100

private val UNITS = listOf("B", "KB", "MB", "GB", "TB")
private const val STEP = 1000.0
private const val ONE_DECIMAL_BELOW = 10
