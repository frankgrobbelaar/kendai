package io.github.frankgrobbelaar.kendai.ui.details

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavKey
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverPathOf
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.GroupBookEntity
import io.github.frankgrobbelaar.kendai.library.GroupEntity
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.aboutBookAt
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.itemOf
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Details, for the book [fingerprint], opened from its file at [path]. */
@Serializable data class BookDetailsPage(val fingerprint: String, val path: String) : NavKey

/**
 * How many pages a book has, as its reader counted them, or its file says: [exact]ly, in a PDF or
 * comic, or about.
 */
@Immutable data class PageCount(val count: Int, val exact: Boolean)

/**
 * Where one of a book's files, at [path], is: on the [server] by its name, or on the device if
 * that's null, in [folders], from the top down.
 */
@Immutable data class CopyPlace(val path: String, val server: String?, val folders: List<String>)

/** A book's details, as Details shows them. */
@Immutable
data class ShownDetails(
    /** The book as the library shows it, with its edits, how far it's read and when. */
    val book: BookItem,
    val series: String,
    val seriesNumber: String,
    val kind: BookKind,
    /**
     * How many pages it has, if its reader has counted them, or, for a PDF or comic, its file says.
     */
    val pages: PageCount?,
    /** Where each of its files in the library is. */
    val copies: List<CopyPlace>,
    /** The names of the groups it's in. */
    val groups: List<String>,
    /** Its language, as a BCP 47 tag, or empty if neither it nor its edits say. */
    val language: String,
    val description: String,
)

/**
 * Details: the book, once it's read, or [gone], if it isn't in the library any more, as when its
 * last file has gone from the library's folders. A hidden book still has its details.
 */
@Immutable data class BookDetailsUiState(val shown: ShownDetails? = null, val gone: Boolean = false)

/**
 * What Details reads of a book in the library, by its fingerprint: the [book], where its files are
 * ([copies]) and its [edit]s; and the fingerprint of the book whose file is at a path ([at]).
 */
class DetailsLookup(
    val book: (String) -> Flow<LibraryBook?>,
    val copies: (String) -> Flow<List<String>>,
    val edit: (String) -> Flow<EditEntity?>,
    val at: (String) -> Flow<String?>,
)

/**
 * Details for one book, as on the design's Details board: what the library knows of it, with its
 * edits, and what its file says beyond that, read once as the screen opens. Once the book's last
 * file is gone, as when details were written into it, which makes it a new file, it's the book now
 * at the path it was opened from, if there's one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailsViewModel(
    page: BookDetailsPage,
    lookup: DetailsLookup,
    groups: Flow<Pair<List<GroupEntity>, List<GroupBookEntity>>>,
    servers: Flow<List<Server>>,
    coverOf: (String) -> File,
    about: suspend (String) -> About,
    /** The top of the device's storage, where a file's folders start. */
    root: String,
) : ViewModel() {
    private val read = MutableStateFlow<About?>(null)

    /** The book shown: the one opened, or, once its last file's gone, the one at its path. */
    private val fingerprint: Flow<String> =
        combine(lookup.copies(page.fingerprint), lookup.at(page.path)) { copies, at ->
                if (copies.isEmpty() && at != null) at else page.fingerprint
            }
            .distinctUntilChanged()

    private val shown = fingerprint.flatMapLatest {
        combine(lookup.book(it), lookup.copies(it), lookup.edit(it), ::Triple)
    }

    val state: StateFlow<BookDetailsUiState> =
        combine(shown, groups, servers, read) { (book, copies, edit), (all, members), servers, about
                ->
                if (book == null) {
                    BookDetailsUiState(gone = true)
                } else {
                    val wanted = Wanted(coverOf, root, servers)
                    BookDetailsUiState(
                        wanted.shown(book, copies, edit, groupsOf(book, all, members), about)
                    )
                }
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER),
                BookDetailsUiState(),
            )

    init {
        viewModelScope.launch { read.value = about(page.path) }
    }

    /** What makes the book's details shown: its cover's file, and where its files are. */
    private class Wanted(
        val coverOf: (String) -> File,
        val root: String,
        val servers: List<Server>,
    ) {
        fun shown(
            book: LibraryBook,
            copies: List<String>,
            edit: EditEntity?,
            groups: List<String>,
            about: About?,
        ) =
            ShownDetails(
                book = itemOf(book, coverOf, where = null),
                series = book.book.series,
                seriesNumber = book.book.seriesNumber,
                kind = book.book.kind,
                pages = pageCountOf(book) ?: about?.pages?.let { PageCount(it, exact = true) },
                copies = copies.map(::placeOf),
                groups = groups,
                language = edit?.language ?: about?.language.orEmpty(),
                description = edit?.description ?: about?.description.orEmpty(),
            )

        fun placeOf(path: String): CopyPlace {
            val folder = parentOf(path)
            val server = serverIdOf(path) ?: return CopyPlace(path, null, foldersOf(folder, root))
            val name = servers.find { it.id == server }?.name.orEmpty()
            return CopyPlace(path, name, foldersOf(serverPathOf(folder), "/"))
        }
    }

    companion object {
        /** How long the book's details are kept up to date once nothing shows them. */
        private const val STOP_AFTER = 5_000L

        fun factory(page: BookDetailsPage) = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                val groups = container.groups
                val library = container.library
                BookDetailsViewModel(
                    page = page,
                    lookup =
                        DetailsLookup(
                            book = library::bookOf,
                            copies = library::copiesOf,
                            edit = container.edits::of,
                            at = library::fingerprintAt,
                        ),
                    groups = combine(groups.all, groups.members, ::Pair),
                    servers = container.servers.all,
                    coverOf = container.library::coverOf,
                    about = { container.locations.aboutBookAt(it) },
                    root = deviceStorageRoot(),
                )
            }
        }
    }
}

/**
 * The folders [folder] is in from [top] down, itself last: none for [top] itself. A folder on an SD
 * card, `/storage/1234-5678/Books`, is counted from its card's top, not [top], the main storage.
 */
internal fun foldersOf(folder: String, top: String): List<String> =
    (if (folder.startsWith(top)) folder.removePrefix(top) else folder.replace(SD_CARD, ""))
        .split('/')
        .filter { it.isNotEmpty() }

private val SD_CARD = Regex("^/storage/[^/]+")

/** The names of the groups [book] is in, by name. */
private fun groupsOf(
    book: LibraryBook,
    groups: List<GroupEntity>,
    members: List<GroupBookEntity>,
): List<String> {
    val its =
        members
            .filter { it.fingerprint == book.book.fingerprint }
            .mapTo(mutableSetOf()) {
                it.groupId
            }
    return groups.filter { it.id in its }.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER)
}

/**
 * How many pages [book] has, from where it was left: its reader says which page that is, and how
 * far through the book. A PDF's or a comic's place is a page, which counts as read to its end, so
 * the two say exactly. A reflowed book's pages are Readium's, about a thousand letters each, and
 * its place is somewhere on one, so only once it's [FAR_ENOUGH] in do they say about how many. Null
 * for a book never opened, or not far enough in, or a guide, whose places are lines.
 */
internal fun pageCountOf(book: LibraryBook): PageCount? {
    val format = book.book.format
    if (format == BookFormat.Txt) return null
    val locations = book.locator?.let(::locatorOf)?.locations ?: return null
    val page = locations.position ?: return null
    val through = locations.totalProgression?.takeIf { it > 0 } ?: return null
    val exact = format == BookFormat.Pdf || format.kind == BookKind.Comic
    if (!exact && page < FAR_ENOUGH) return null
    // Somewhere on a reflowed book's page: halfway, give or take half a page.
    val count = (if (exact) page / through else (page - HALF_A_PAGE) / through).roundToInt()
    return PageCount(count, exact).takeIf { count > 0 }
}

/**
 * How far into a reflowed book its place must be to say about how many pages it has: within a
 * twentieth either way.
 */
private const val FAR_ENOUGH = 10

private const val HALF_A_PAGE = 0.5
