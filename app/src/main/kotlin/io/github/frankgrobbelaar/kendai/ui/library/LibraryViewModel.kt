package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.convert.PdfiumLocks
import io.github.frankgrobbelaar.kendai.files.StorageAccess
import io.github.frankgrobbelaar.kendai.files.isServerTop
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverPathOf
import io.github.frankgrobbelaar.kendai.jobs.FileChange
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.AuthorEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.FailedLook
import io.github.frankgrobbelaar.kendai.library.Finding
import io.github.frankgrobbelaar.kendai.library.GroupBookEntity
import io.github.frankgrobbelaar.kendai.library.GroupEntity
import io.github.frankgrobbelaar.kendai.library.Groups
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import io.github.frankgrobbelaar.kendai.library.Looks
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.library.alphabetical
import io.github.frankgrobbelaar.kendai.places.ExportedHighlight
import io.github.frankgrobbelaar.kendai.places.ReadingData
import io.github.frankgrobbelaar.kendai.places.ReadingTally
import io.github.frankgrobbelaar.kendai.places.readingKeysOf
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.ui.details.foldersOf
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch

/**
 * The library's ways in, as its chips show them: Home, the user's groups, the real folders, and the
 * views kendai works out from the books' own details, by author, series and kind. Each but Home has
 * [pages] of books, which keep one sort and view between them.
 */
enum class LibraryView(val pages: BookList?) {
    Home(null),
    Groups(BookList.Groups),
    Folders(BookList.Folders),
    Authors(BookList.Authors),
    Series(BookList.Series),
    Kinds(BookList.Kinds),
}

/** Home's lists that See all opens on a [page] of their own, which keeps its own sort and view. */
enum class HomeList(val page: BookList) {
    ContinueReading(BookList.ContinueReading),
    RecentlyAdded(BookList.RecentlyAdded),
}

/**
 * What a group made for the books chosen does with them: puts them in it as well as their groups,
 * or moves them into it.
 */
enum class ForChosen {
    Add,
    Move,
}

@Immutable
data class LibraryUiState(
    val view: LibraryView = LibraryView.Home,
    /** The folder open in the folder view, or null at its top. */
    val folder: String? = null,
    /** Whether kendai can read the device's storage. */
    val access: Boolean = true,
    /** Whether the library holds any folders. */
    val hasFolders: Boolean = true,
    /** Whether every folder the library holds is hidden, so it says why it shows no books. */
    val foldersHidden: Boolean = false,
    /**
     * The books found most recently, or null until they're read: the first few, or every one on
     * Recently added's page.
     */
    val recent: List<BookItem>? = null,
    /**
     * The books being read, the one read last first, or null until they're read: the first few, or
     * every one on Continue reading's page.
     */
    val reading: List<BookItem>? = null,
    /** Home's list open on a page of its own, after See all, or null for Home. */
    val seeing: HomeList? = null,
    /** Whether the page See all opened leaves out finished books, so, left empty, it says why. */
    val finishedHidden: Boolean = false,
    /**
     * The order the page See all opened is in, as its Sort and view arranged it, which comes with
     * its books, after the choice, as they're arranged again; null on Home.
     */
    val seeingSortedBy: SortBy? = null,
    /** The groups pinned to Home, in order of name. */
    val pinned: List<GroupItem> = emptyList(),
    /** Every group, each after the group it's in, for choosing one. */
    val groups: List<GroupLine> = emptyList(),
    /** What the groups view shows, or null until it's worked out. */
    val groupShelf: GroupShelf? = null,
    /**
     * What the view by author, series or kind shows, or null until it's worked out, and in the
     * other views.
     */
    val categories: CategoryShelf? = null,
    /** The groups that hold every one of the books chosen. */
    val ticked: Set<String> = emptySet(),
    /** What the books chosen are marked, for the actions that would change it. */
    val marks: ChosenMarks = ChosenMarks(),
    /** What the folder view shows, or null until it's worked out. */
    val shelf: Shelf? = null,
    /** How each list of books is sorted and laid out. */
    val lists: Map<BookList, SortAndView> = BookList.entries.associateWith { it.default },
    /** The look for books under way, if there is one. */
    val finding: Finding? = null,
    /** Whether a look asked for by pulling the list down, or by Try again, is under way. */
    val refreshing: Boolean = false,
    /** The books chosen in the view, by their files; none while books aren't being chosen. */
    val selected: Set<String> = emptySet(),
    /** The chosen books, in the view's order. */
    val chosen: List<BookItem> = emptyList(),
    /**
     * The files of each book chosen, the one chosen first: all of the book's where a book is the
     * whole book ([choosesBooks]); in Folders, the file in that folder alone.
     */
    val chosenFiles: List<List<BookItem>> = emptyList(),
    /** What the chosen books can be converted into, and which of them can. */
    val conversions: List<Conversion> = emptyList(),
    /** The book chosen, if it's the only one and Clean up can mend it. */
    val cleanUp: BookItem? = null,
    /** The book chosen, if it's the only one and Fix the details can write its details. */
    val fixDetails: BookItem? = null,
    /**
     * The book chosen, if it's the only one and a guide, which Convert to UTF-8 can write again,
     * and Read as a book open.
     */
    val convertGuide: BookItem? = null,
    /** What Keep offline can do with the chosen books on servers. */
    val offline: OfflineChoice = OfflineChoice(),
    /** What reading has left of the chosen books, for Clear reading data and Export. */
    val chosenReading: ChosenReading = ChosenReading(),
    /**
     * The book file Show in folder asked the folder view to point out, until it has, by scrolling
     * to it.
     */
    val pointed: String? = null,
    /** Whether Home offers to add a server: there's none yet, and the offer wasn't turned down. */
    val offerServer: Boolean = false,
    /** A server just added, with the books found on it so far, or null. */
    val added: ServerAdded? = null,
    /** What went wrong looking for books, while it's said, or null. */
    val lookFailed: LookFailed? = null,
    /** Where the library's folders are, a tab each in the folder view. */
    val places: List<Place> = emptyList(),
    /** The servers the last look through each couldn't reach, and why. */
    val outOfReach: Map<String, FetchFailure> = emptyMap(),
    /** The server the folder view shows, while it's out of reach, with its books kept offline. */
    val unreached: Unreached? = null,
    /** The library's search, over the view, while it's open, or null. */
    val search: SearchShelf? = null,
    /** The missing book Find it looked for, while its sheet says how that went, or null. */
    val seeking: Seeking? = null,
    /**
     * Whether the library's state has come, with the books chosen: not yet as the screen opens, as
     * when kendai comes back after Android closed it behind its back.
     */
    val loaded: Boolean = true,
) {
    /** The place the folder view shows, with what it shows of it, so they're never out of step. */
    val place: Place
        get() = shelf?.place ?: Place.Device

    /** Whether the library has books to show: it holds folders, and not every one is hidden. */
    val showsBooks: Boolean
        get() = hasFolders && !foldersHidden

    /**
     * The books shown, which Select all chooses: those the search found while it's open, or else
     * the view's.
     */
    val books: List<BookItem>
        get() = search?.books ?: viewBooks

    /**
     * The books the view shows: Home's lists, or the whole of the one See all opened; the open
     * group's own books; a folder's, and on a server out of reach, those on its card, kept offline;
     * or those of the author, series or kind open.
     */
    private val viewBooks: List<BookItem>
        get() =
            when (view) {
                LibraryView.Home ->
                    when (seeing) {
                        null -> (reading.orEmpty() + recent.orEmpty()).distinctBy { it.path }
                        HomeList.ContinueReading -> reading.orEmpty()
                        HomeList.RecentlyAdded -> recent.orEmpty()
                    }
                LibraryView.Groups -> groupShelf?.books.orEmpty()
                LibraryView.Folders -> unreached?.kept ?: shelf?.books.orEmpty()
                LibraryView.Authors,
                LibraryView.Series,
                LibraryView.Kinds -> categories?.books.orEmpty()
            }

    /**
     * Whether a book chosen is the whole book, all its files, as in every view but Folders, and in
     * the search; in Folders a row is the file in that folder.
     */
    val choosesBooks: Boolean
        get() = search != null || view != LibraryView.Folders

    /**
     * What a book chosen is known by: its fingerprint where it's the whole book ([choosesBooks]),
     * so it stays chosen as a look finds another file of it that it's then listed by; in Folders,
     * its file's path.
     */
    fun keyOf(book: BookItem): String = if (choosesBooks) book.fingerprint else book.path

    /**
     * The list the selecting line names, which Select all chooses: on Home, Recently added, or the
     * list See all opened; elsewhere, and in the search, the books shown.
     */
    val listed: List<BookItem>
        get() =
            if (search == null && view == LibraryView.Home && seeing == null) recent.orEmpty()
            else books

    /**
     * The group the groups view has open, or null at its top, in another view, or in the search,
     * whose books aren't taken out of it.
     */
    val group: GroupItem?
        get() = groupShelf?.group?.takeIf { view == LibraryView.Groups && search == null }

    /**
     * The author, series or kind whose page is open, or null at its view's top, elsewhere, or in
     * the search.
     */
    val category: CategoryItem?
        get() = categories?.open?.takeIf { search == null }

    /**
     * The list of books showing, which its Sort and view sheet sorts and lays out: what the search
     * found, a page of Home's, the group open, the folder view's, or an author's, a series' or a
     * kind's page. Null on Home and at the top of the views by group, author, series and kind.
     */
    val bookList: BookList?
        get() =
            when {
                search != null -> BookList.Search
                view == LibraryView.Home -> seeing?.page
                view == LibraryView.Folders || group != null || category != null -> view.pages
                else -> null
            }

    /** How the list of books showing is sorted and laid out. */
    val sortAndView: SortAndView
        get() = bookList?.let(lists::getValue) ?: SortAndView()

    /**
     * Whether Back goes up first: out of the search, or from a page of Home's, a group, a folder,
     * or an author's page.
     */
    val canGoUp: Boolean
        get() =
            search != null ||
                when (view) {
                    LibraryView.Home -> seeing != null
                    LibraryView.Groups -> group != null
                    LibraryView.Folders -> folder != null
                    LibraryView.Authors,
                    LibraryView.Series,
                    LibraryView.Kinds -> category != null
                }
}

/**
 * What reading has left of the books chosen, each counted once: their [highlights], how many of
 * those have [notes], their [bookmarks], and how many have a place ([placed]), where they were
 * left; and those with highlights to export, in the view's order ([exported]).
 */
@Immutable
data class ChosenReading(
    val highlights: Int = 0,
    val notes: Int = 0,
    val bookmarks: Int = 0,
    val placed: Int = 0,
    val exported: List<BookItem> = emptyList(),
) {
    /** Whether Clear reading data has anything to forget. */
    val clears: Boolean
        get() = highlights > 0 || bookmarks > 0 || placed > 0
}

/**
 * What reading has left of the [chosen] books, as [tallies] say by the keys it's kept by: a book's
 * fingerprint, and a guide's key as a book too ([readingKeysOf]).
 */
internal fun chosenReadingOf(
    chosen: List<BookItem>,
    tallies: Map<String, ReadingTally>,
): ChosenReading {
    if (tallies.isEmpty()) return ChosenReading()
    val books = chosen.distinctBy { it.fingerprint }
    val found = books.associateWith { book ->
        readingKeysOf(book.fingerprint, book.format).mapNotNull { tallies[it] }
    }
    val all = found.values.flatten()
    return ChosenReading(
        highlights = all.sumOf { it.highlights },
        notes = all.sumOf { it.notes },
        bookmarks = all.sumOf { it.bookmarks },
        placed = found.values.count { kept -> kept.any { it.placed } },
        exported = books.filter { book -> found.getValue(book).any { it.highlights > 0 } },
    )
}

/** The [book]'s highlights as Export writes them, under its title and author. */
@Immutable data class ExportedBook(val book: BookItem, val highlights: List<ExportedHighlight>)

/**
 * The [statuses] the books chosen have, and whether some are [favourites] and some [others], so the
 * actions offer only what would change one of them; every status, while a book's isn't known.
 */
@Immutable
data class ChosenMarks(
    val statuses: Set<ReadingStatus> = emptySet(),
    val favourites: Boolean = false,
    val others: Boolean = false,
) {
    /** Whether marking the books [status] would change one of them. */
    fun changes(status: ReadingStatus): Boolean = statuses != setOf(status)
}

/**
 * A [server] the last look couldn't reach, [why], and its books [kept] offline, which still open
 * from this phone's own copy.
 */
@Immutable data class Unreached(val server: Server, val why: FetchFailure, val kept: List<BookItem>)

/** The servers out of reach and [why], with the books [kept] offline from each, by server id. */
private class Reach(
    val why: Map<String, FetchFailure>,
    val servers: Map<String, Server>,
    val kept: Map<String, List<BookItem>>,
)

/** This state with the servers out of reach, and the one its folder view shows, if it's one. */
private fun LibraryUiState.reaching(reach: Reach): LibraryUiState {
    val id = place.serverId
    val server = id?.let(reach.servers::get)
    val why = id?.let(reach.why::get)
    val unreached =
        if (server == null || why == null) null
        else {
            // Every book kept offline shows, finished or not, as the card says they still open.
            val choice = lists.getValue(BookList.Folders).copy(finished = true)
            val kept = reach.kept[id].orEmpty().arranged(choice)
            Unreached(server, why, kept)
        }
    return copy(outOfReach = reach.why, unreached = unreached)
}

/** The server called [name], just added, with the [books] found on it so far. */
@Immutable data class ServerAdded(val name: String, val books: Int)

/**
 * The missing book [fingerprint], which Find it looks for through every folder of the library's,
 * and how that went, once the look's done: null while it's under way.
 */
@Immutable data class Seeking(val fingerprint: String, val outcome: Sought? = null)

/** How Find it went. */
@Immutable
sealed interface Sought {
    /** It found the book, which its group shows found as it catches up, closing its sheet. */
    data object Found : Sought

    /**
     * It didn't find the book in the folders it looked in: all of them, or not those [why] says it
     * couldn't, as on a server out of reach, where the book may be.
     */
    data class NotFound(val why: LookFailed? = null) : Sought
}

/** Something that went wrong looking for books, as Home says it, with Try again. */
@Immutable
sealed interface LookFailed {
    /** A look that couldn't finish, through the server called [server] if it was through one. */
    data class Unfinished(val server: String?) : LookFailed

    /** Servers a look couldn't reach: the one called [server], if it's one, or [count] of them. */
    data class OutOfReach(val server: String?, val count: Int = 1) : LookFailed
}

/**
 * What went wrong looking for books, by what it's about: the servers by id, so a server renamed
 * isn't something new.
 */
private data class Wrong(val failed: FailedLook?, val outOfReach: Set<String>)

/** What went wrong in [looks], or null if nothing did. */
/** The library's folders [roots] that aren't [hidden], nor in a hidden folder. */
private fun shownOf(roots: List<String>, hidden: List<String>): List<String> =
    roots.filterNot { root ->
        hidden.any { root == it || root.startsWith("$it/") }
    }

private fun wrongOf(looks: Looks): Wrong? =
    if (looks.failed == null && looks.outOfReach.isEmpty()) null
    else Wrong(looks.failed, looks.outOfReach.keys)

/**
 * What went wrong looking for books, as Home says it: a look that couldn't finish, named after its
 * server if it was looking through one, or else those of the [servers] a look couldn't reach.
 */
private fun lookFailedOf(wrong: Wrong, servers: List<Server>): LookFailed? {
    val failed = wrong.failed
    if (failed != null) {
        return LookFailed.Unfinished(servers.find { it.id == failed.servers.singleOrNull() }?.name)
    }
    val reachless = servers.filter { it.id in wrong.outOfReach }
    return if (reachless.isEmpty()) null
    else LookFailed.OutOfReach(reachless.singleOrNull()?.name, reachless.size)
}

/** The [places] the folder view has a tab for, and the one [shown]. */
private class Placed(val places: List<Place>, val shown: Place)

/**
 * The library's [books], with every one of their [authors], and its groups, from which Home, the
 * groups view, the views by author, series and kind, and the search are worked out, each book said
 * to be where the [servers] say: off the main thread, as they go through every book. The books
 * [missing] are listed only in their groups.
 */
private class Organised(
    private val books: List<LibraryBook>,
    private val authors: List<AuthorEntity>,
    groups: List<GroupEntity>,
    members: List<GroupBookEntity>,
    private val servers: List<Server>,
    private val coverOf: (String) -> File,
    /** What the device is called, as the lines of a group's books say it. */
    private val device: String,
    missing: List<ShelvedBook> = emptyList(),
    /** The top of the device's storage, where the folders a missing book was last seen in start. */
    private val storageRoot: String = "",
) {
    private val byFingerprint = books.associateBy { it.book.fingerprint }

    private val authorKeys = authorKeysOf(books, authors)

    /** The kinds and formats of the books, which the search's filters offer. */
    val kinds: List<BookKind> = kindsOf(books)
    val formats: List<BookFormat> = formatsOf(books)

    val tree: GroupTree = run {
        val held = members.mapTo(mutableSetOf()) { it.fingerprint }
        val items =
            books
                .filter { it.book.fingerprint in held }
                .associate { book ->
                    val where = serverNameOf(book.path, servers) ?: device
                    book.book.fingerprint to itemOf(book, coverOf, where, authorKey = keyOf(book))
                }
        val gone =
            missing
                .filter { it.book.fingerprint in held }
                .associate { it.book.fingerprint to missingOf(it) }
        groupTreeOf(groups, members, items, { byFingerprint[it]?.status }, gone)
    }

    /**
     * [shelved], a book missing, as its group lists it, as on the design's board 10.5: its author
     * and format, and where its last file was, as Details names a place, "Device › Books".
     */
    private fun missingOf(shelved: ShelvedBook): MissingBook {
        val book = shelved.book
        val meta = listOf(book.author, book.format.label).filter { it.isNotBlank() }
        val item = itemOf(shelved, coverOf, where = null).copy(meta = meta.joinToString(" · "))
        val folder = parentOf(shelved.path)
        val serverId = serverIdOf(shelved.path)
        val (place, folders) =
            if (serverId == null) {
                device to foldersOf(folder, storageRoot)
            } else {
                serverNameOf(shelved.path, servers) to foldersOf(serverPathOf(folder), "/")
            }
        // A server removed since has no name to give.
        val lastSeen = listOfNotNull(place?.ifEmpty { null }) + folders
        return MissingBook(item, lastSeen.joinToString(" › "))
    }

    /**
     * The books being read, whether by reading or marked so: the first few, the one read or marked
     * last first; or on their own [page], every one, as it arranges them.
     */
    fun reading(page: SortAndView?): List<BookItem> {
        val reading = books.filter { it.status == ReadingStatus.Reading }
        return if (page != null) {
            reading.map { item(it, page = true) }.arranged(page)
        } else {
            reading.sortedByDescending(::lastReadOf).take(HOME_READING).map {
                item(it, page = true)
            }
        }
    }

    /** Whether any book is finished. */
    fun hasFinished(): Boolean = books.any { it.status == ReadingStatus.Finished }

    /** What the books with these [fingerprints] are marked. */
    fun marksOf(fingerprints: Collection<String>): ChosenMarks {
        if (fingerprints.isEmpty()) return ChosenMarks()
        val known = fingerprints.map(byFingerprint::get)
        val statuses =
            if (known.any { it == null }) ReadingStatus.entries.toSet()
            else known.mapNotNullTo(mutableSetOf()) { it?.status }
        return ChosenMarks(
            statuses = statuses,
            favourites = known.any { it?.favourite == true },
            others = known.any { it?.favourite != true },
        )
    }

    /**
     * What the view by author, series or kind [view] shows, each book by the authors it names, with
     * the page known by [open], its books said to be where they are, as a group's are.
     */
    fun categories(view: LibraryView, open: String?): CategoryShelf? =
        categoryShelfOf(view, books, authors, open, ::placed)

    /** The books as the search looks through them, by the authors each names and its [files]. */
    fun searchIndex(files: List<ShelvedBook>): SearchIndex =
        SearchIndex(books, authors, files, ::placed)

    /**
     * The books found most recently: the first few, the one found last first; or on their own
     * [page], every one, as it arranges them.
     */
    fun recent(page: SortAndView?): List<BookItem> =
        if (page != null) {
            books.map { item(it) }.arranged(page)
        } else {
            books
                .sortedWith(
                    compareByDescending<LibraryBook> { it.book.addedAt }
                        .thenBy(alphabetical()) { it.book.title }
                )
                .take(HOME_RECENT)
                .map { item(it) }
        }

    /** [shelved], a file of a book, as the folder view lists it, with how far it's read. */
    fun item(shelved: ShelvedBook): BookItem {
        val book = byFingerprint[shelved.book.fingerprint]
        return if (book == null) itemOf(shelved, coverOf, where = null)
        else itemOf(book.copy(path = shelved.path), coverOf, where = null, authorKey = keyOf(book))
    }

    private fun item(book: LibraryBook, page: Boolean = false) =
        itemOf(book, coverOf, placeOf(book.path, servers), page, authorKey = keyOf(book))

    /** [book] said to be on the device or its server, as a group's books are. */
    private fun placed(book: LibraryBook) =
        itemOf(book, coverOf, serverNameOf(book.path, servers) ?: device, authorKey = keyOf(book))

    /** What [book] is sorted by by author: its first author's sort name, or its author line. */
    private fun keyOf(book: LibraryBook) = authorKeys[book.book.fingerprint] ?: book.book.author

    private companion object {
        /** How many books Home shows under Continue reading, and under Recently added. */
        const val HOME_READING = 10
        const val HOME_RECENT = 20
    }
}

/**
 * What Home shows: its own lists, or the one open on a page of its own, in the order it was
 * [sortedBy], which may leave out finished books ([finishedHidden]).
 */
private class HomeLists(
    val seeing: HomeList?,
    val reading: List<BookItem>,
    val recent: List<BookItem>,
    val finishedHidden: Boolean,
    val sortedBy: SortBy?,
)

/** What the view by author, series or kind [view] shows, with the page [key] asked for open. */
private class CategoriesShown(val view: LibraryView, val key: String?, val shelf: CategoryShelf)

/**
 * What's shown of the groups: those pinned, all of them, and the groups view, from [organised],
 * which also says what the books chosen are marked.
 */
private class GroupsShown(val organised: Organised, val shelf: GroupShelf?) {
    val tree: GroupTree
        get() = organised.tree
}

/** Converting those of the chosen [books] that can become [into], all [from] one format or not. */
@Immutable
data class Conversion(val into: BookFormat, val books: List<BookItem>, val from: BookFormat?)

/**
 * The library's books, those missing, and their authors, the [groups] and what's in them, and the
 * [servers], organised as the library's views need them, as each changes.
 */
private fun organisedFrom(
    library: Library,
    groups: Groups,
    servers: Flow<List<Server>>,
    device: String,
): Flow<Organised> =
    combine(
        combine(library.books, library.missing, ::Pair),
        library.authors,
        groups.all,
        groups.members,
        servers,
    ) { (books, missing), authors, all, members, servers ->
        Organised(
            books = books,
            authors = authors,
            groups = all,
            members = members,
            servers = servers,
            coverOf = library::coverOf,
            device = device,
            missing = missing,
            storageRoot = library.storageRoot,
        )
    }

/**
 * The books missing from their groups, as on the design's board 10.5: Find it looks for one, and
 * Remove from library stops showing it on this device.
 */
class MissingFinder
internal constructor(
    private val scope: CoroutineScope,
    private val library: Library,
    /** The servers, to name those a look couldn't reach. */
    private val servers: Flow<List<Server>>,
    /** Looks through the device and every server, as a pull does, done once the look is. */
    private val look: () -> Deferred<Unit>,
) {
    private val looking = MutableStateFlow<Seeking?>(null)

    /** The missing book Find it is looking for, and how the look it asked for went. */
    internal val seeking: StateFlow<Seeking?> = looking.asStateFlow()

    /**
     * Looks through the device and every server for the missing book [fingerprint], then says how
     * that went ([seeking]).
     */
    fun find(fingerprint: String) {
        looking.value = Seeking(fingerprint)
        val asked = look()
        scope.launch {
            asked.await()
            val outcome = outcomeFor(fingerprint)
            looking.update {
                if (it?.fingerprint == fingerprint) it.copy(outcome = outcome) else it
            }
        }
    }

    /**
     * How the look for the book [fingerprint] went, by the books missing as they are now, read
     * afresh, as those its group shows may not have caught up with the look yet; and, if it wasn't
     * found, what kept the look from going through every folder, if anything did.
     */
    private suspend fun outcomeFor(fingerprint: String): Sought {
        val missing = library.missing.first()
        if (missing.none { it.book.fingerprint == fingerprint }) return Sought.Found
        return Sought.NotFound(
            wrongOf(library.looks.value)?.let { lookFailedOf(it, servers.first()) }
        )
    }

    /** Stops saying how Find it went, as its sheet closes. */
    fun forget() {
        looking.value = null
    }

    /**
     * Stops showing the missing book [fingerprint] on this device, if it's still missing. Its
     * groups keep it, here and on the user's other devices, where its file may still be, and its
     * place, bookmarks and highlights stay: it's back in them as it was if it turns up.
     */
    fun remove(fingerprint: String) {
        forget()
        scope.launch { library.removeMissing(fingerprint) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LibraryViewModel(
    private val library: Library,
    private val settings: KendaiSettings,
    private val storageAccess: StorageAccess,
    private val jobs: Jobs,
    servers: Servers,
    private val groups: Groups,
    /** The books' statuses marked by hand, the favourites, and the books and folders hidden. */
    private val states: BookStates,
    private val saved: SavedStateHandle,
    /** The books kept offline. */
    private val offline: FetchedBooks,
    /** What the device is called, as the lines of a group's books say it. */
    private val deviceName: String,
    /** What reading has left of each book, which Clear reading data forgets and Export writes. */
    private val readingData: ReadingData,
    /** Syncs with the user's other devices soon, as a pull asks too. */
    private val syncSoon: () -> Unit = {},
    compute: CoroutineDispatcher = Dispatchers.Default,
    /** The library's folders, as they change. */
    folders: Flow<List<String>> = library.folders,
    /** Starts conversions: kendai's, so one asking for a password outlives the library. */
    converting: Converting? = null,
) : ViewModel() {
    // No list until the servers are read, so Home doesn't offer to add one while they are.
    private val serverList = servers.all.shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)
    private val view = saved.getStateFlow(VIEW, LibraryView.Home.name).map(LibraryView::valueOf)
    private val folder = saved.getStateFlow<String?>(FOLDER, null)
    private val seeing =
        saved.getStateFlow<String?>(SEEING, null).map { it?.let(HomeList::valueOf) }
    private val group = saved.getStateFlow<String?>(GROUP, null)
    private val access = MutableStateFlow(storageAccess.granted())
    private val refreshing = MutableStateFlow(false)

    /** Looks for the books missing from their groups, or takes them out. */
    val missing = MissingFinder(viewModelScope, library, serverList) { askShowing(everyServer()) }

    // The books chosen, in memory, and in the saved state as far as it takes them.
    private val choice = Choosing(saved)

    // Every file of every book, and what reading has left of each, while books are chosen, for
    // theirs.
    private val chosenShelved = whileChosen(choice.books, library.shelved, none = emptyList())
    private val chosenTallies = whileChosen(choice.books, readingData.tallies, none = emptyMap())

    private val lists = settings.choices.map { it.lists }.distinctUntilChanged()
    // The library's folders as they're read: null until they are, not an empty list, so the
    // library isn't loaded before them as though it held none, which would drop its search, show
    // Folders empty and let its books chosen go.
    private val rootsRead = folders.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val roots = rootsRead.filterNotNull()

    // The library's folders the folder view shows: not those hidden, nor those in a hidden folder.
    private val shownRoots = combine(roots, states.hiddenFolderPaths, ::shownOf)

    // Whether the library holds any folders, and whether every one it holds is hidden: from the
    // folders themselves, as the ones shown can lag a moment behind them.
    private val held =
        combine(roots, states.hiddenFolderPaths) { roots, hidden ->
            roots.isNotEmpty() to (roots.isNotEmpty() && shownOf(roots, hidden).isEmpty())
        }

    // The place whose tab the folder view shows: the one chosen while it's still a place, or else
    // the first. It's kept by the server's id, null for the device.
    private val placed =
        combine(shownRoots, serverList, saved.getStateFlow<String?>(PLACE, null)) {
            roots,
            servers,
            id ->
            val places = placesOf(roots, servers)
            Placed(
                places,
                places.find { it.serverId == id } ?: places.firstOrNull() ?: Place.Device,
            )
        }

    /** How [list] is sorted and laid out, as it changes. */
    private fun choiceOf(list: BookList) = lists.map { it.getValue(list) }.distinctUntilChanged()

    // The books kept offline, and those on their way in a job keeping them, by their fingerprints.
    private val keeping =
        combine(offline.fingerprints, jobs.all) { kept, all ->
            val coming = all.filter { it.keepsOffline && it.active }.flatMap { it.left }
            kept to coming.mapTo(HashSet()) { it.fingerprint }
        }

    // Shared by Home and the groups view, so the books are read once for both.
    private val organised =
        organisedFrom(library, groups, serverList, deviceName)
            .flowOn(compute)
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(), replay = 1)

    // The servers out of reach, and the books kept offline from each, which still open.
    private val reach =
        combine(
            library.looks.map { it.outOfReach }.distinctUntilChanged(),
            serverList,
            library.shelved,
            offline.fingerprints,
            organised,
        ) { why, servers, shelved, kept, organised ->
            val stranded =
                shelved
                    .filter { serverIdOf(it.path) in why && it.book.fingerprint in kept }
                    .groupBy { serverIdOf(it.path).orEmpty() }
                    .mapValues { (_, books) ->
                        books.distinctBy { it.book.fingerprint }.map(organised::item)
                    }
            Reach(why, servers.filter { it.id in why }.associateBy { it.id }, stranded)
        }

    // Home's own lists, or the one See all opened, as its page arranges it.
    private val home =
        combine(organised, seeing, lists) { organised, seeing, lists ->
                val page = seeing?.let { lists.getValue(it.page) }
                HomeLists(
                    seeing = seeing,
                    reading =
                        organised.reading(page?.takeIf { seeing == HomeList.ContinueReading }),
                    recent = organised.recent(page?.takeIf { seeing == HomeList.RecentlyAdded }),
                    // Recently added's page lists every book, so it leaves out any finished.
                    finishedHidden =
                        seeing == HomeList.RecentlyAdded &&
                            page?.finished == false &&
                            organised.hasFinished(),
                    sortedBy = page?.sort,
                )
            }
            .flowOn(compute)

    // The groups view's shelf is worked out only while it's showing.
    private val groupsShown =
        combine(organised, view, group, choiceOf(BookList.Groups)) { organised, view, open, choice
                ->
                GroupsShown(
                    organised = organised,
                    shelf =
                        if (view != LibraryView.Groups) null
                        else
                            organised.tree.shelfOf(open).let {
                                it.copy(books = it.books.arranged(choice), sortedBy = choice.sort)
                            },
                )
            }
            .flowOn(compute)

    // A view by author, series or kind is worked out only while it's showing, from the books Home
    // and the groups have, with their authors, and says which it is, so it's never shown in
    // another.
    private val categoryShelf = view.flatMapLatest { view ->
        val open = openKeyOf(view)
        if (open == null) {
            flowOf(null)
        } else {
            val choice = view.pages?.let(::choiceOf) ?: flowOf(SortAndView())
            combine(organised, saved.getStateFlow<String?>(open, null), choice) {
                    organised,
                    key,
                    choice ->
                    organised.categories(view, key)?.let {
                        val arranged = it.books.arranged(choice)
                        CategoriesShown(
                            view,
                            key,
                            it.copy(books = arranged, sortedBy = choice.sort),
                        )
                    }
                }
                .flowOn(compute)
                .onEach { shown -> if (shown != null) closeIfGone(open, shown) }
        }
    }

    /**
     * Closes the page [shown] had open if its books have all gone, as when they're hidden, so it
     * doesn't open again by itself when they're back; unless another's been opened since.
     */
    private fun closeIfGone(open: String, shown: CategoriesShown) {
        if (shown.key != null && shown.shelf.open == null && saved.get<String>(open) == shown.key) {
            saved[open] = null
        }
    }

    // What's typed in the search while it's open; null while it's closed.
    private val typed = saved.getStateFlow<String?>(QUERY, null)

    // The search's filters, a place on a server named as it is now.
    private val filters =
        combine(saved.getStateFlow<List<String>?>(FILTERS, null), serverList, ::filtersOf)
            .distinctUntilChanged()

    // The books the search finds, worked out only while it's open, from the books Home and the
    // groups have, with their authors, and their files, once the typing pauses; at once for words
    // cleared, for those it opens with, as after kendai's closed behind its back, and for the
    // filters. Opened again with words, as the screen comes back, it shows what it found before
    // until it's found them again.
    private val found =
        typed
            .map { it != null }
            .distinctUntilChanged()
            .flatMapLatest { open ->
                if (!open) {
                    flowOf(null)
                } else {
                    // A look's burst of changes builds the index once, for the last of them.
                    val looking =
                        combine(organised, library.shelved, ::Pair).conflate().map {
                            (organised, files) ->
                            organised.searchIndex(files)
                        }
                    val asked =
                        typed.filterNotNull().withIndex().debounce { (i, words) ->
                            if (i == 0 || words.isBlank()) 0L else SEARCH_PAUSE_MILLIS
                        }
                    // A book on a server out of reach, and on the device too, opens from there.
                    val unreached = library.looks.map { it.outOfReach.keys }.distinctUntilChanged()
                    combine(looking, asked, filters, choiceOf(BookList.Search), unreached) {
                            index,
                            (_, words),
                            filters,
                            choice,
                            unreached ->
                            val books = index.find(words, filters, unreached).arranged(choice)
                            SearchShelf(
                                words = words,
                                looked = words.isNotBlank() || filters.set,
                                books = books,
                                count = bookCountOf(books),
                                sortedBy = choice.sort,
                            )
                        }
                        .flowOn(compute)
                }
            }

    // The filters show as they're set, ahead of the books found with them.
    // The kinds and formats they offer come with the books, not the index, which a big library
    // takes
    // a while to build, so the chips don't come in late and shift the others along.
    private val searchShelf =
        combine(typed, filters, found, organised) { typed, filters, found, organised ->
            typed?.let {
                (found ?: SearchShelf()).copy(
                    typed = it,
                    filters = filters,
                    kinds = organised.kinds,
                    formats = organised.formats,
                )
            }
        }

    // A server just added, which the library says how it's going with until it's seen.
    private val added =
        saved.getStateFlow<String?>(ADDED, null).flatMapLatest { id ->
            if (id == null) {
                flowOf(null)
            } else {
                combine(serverList, library.countOn(id)) { servers, books ->
                    servers.find { it.id == id }?.let { ServerAdded(it.name, books) }
                }
            }
        }

    // What went wrong that's been said: it isn't said again until it's put right and something
    // goes wrong, or a pull or Try again asks. Held here, so the screen turning doesn't say it
    // again.
    private val heard = MutableStateFlow<Wrong?>(null)

    // Whether what was heard is still being said, for the snackbar's time from when it first
    // showed, which a look starting cuts short, as the look may put it right.
    private val saying = MutableStateFlow(false)
    private var sayingFor: Job? = null

    // How many looks a pull or Try again asked for are on their way. What went wrong isn't said
    // until they're done, then it's said again if it's still wrong.
    private val asking = MutableStateFlow(0)

    // What went wrong, from the same look as the state's progress, so a look is never shown done
    // with what went wrong before it.
    private val lookFailed =
        combine(library.looks, serverList, heard, saying, asking) {
            looks,
            servers,
            heard,
            saying,
            asking ->
            val wrong = wrongOf(looks)
            val said = looks.finding == null && asking == 0 && (wrong != heard || saying)
            if (wrong != null && said) lookFailedOf(wrong, servers) else null
        }

    private val offerServer =
        combine(serverList, settings.choices) { servers, choices ->
            servers.isEmpty() && !choices.serverOfferDeclined
        }

    // Worked out only while the folder view is showing, as it goes through every book.
    private val shelf = view.flatMapLatest { view ->
        if (view != LibraryView.Folders) {
            flowOf(null)
        } else {
            combine(
                    combine(library.shelved, organised, ::Pair),
                    shownRoots,
                    placed,
                    folder,
                    choiceOf(BookList.Folders),
                ) { (shelved, organised), roots, placed, folder, choice ->
                    shelfOf(shelved, roots, placed.shown, folder, choice, organised::item)
                }
                .flowOn(compute)
        }
    }

    private val around =
        combine(view, access, refreshing, library.finding, lists) {
            view,
            access,
            refreshing,
            finding,
            lists ->
            LibraryUiState(
                view = view,
                access = access,
                refreshing = refreshing,
                finding = finding,
                lists = lists,
            )
        }

    val state: StateFlow<LibraryUiState> =
        combine(around, held, home, shelf, folder) { around, (has, hidden), home, shelf, folder ->
                around.copy(
                    folder = folder,
                    hasFolders = has,
                    foldersHidden = hidden,
                    recent = home.recent,
                    reading = home.reading,
                    seeing = home.seeing,
                    finishedHidden = home.finishedHidden,
                    seeingSortedBy = home.sortedBy,
                    shelf = shelf,
                )
            }
            // Before choosing, which is of the books shown: an author's, a series' or a kind's, a
            // group's, or a server's card while it's out of reach.
            .combine(categoryShelf) { state, shown ->
                state.copy(categories = shown?.takeIf { it.view == state.view }?.shelf)
            }
            .combine(reach) { state, reach -> state.reaching(reach) }
            // The search's books are chosen in its place, while the library can show books.
            .combine(searchShelf) { state, search ->
                state.copy(search = search?.takeIf { state.access && state.showsBooks })
            }
            .combine(groupsShown) { state, shown ->
                state.copy(
                    pinned = shown.tree.pinned,
                    groups = shown.tree.lines,
                    groupShelf = shown.shelf,
                ) to shown.organised
            }
            .combine(combine(choice.books, chosenShelved, chosenTallies, ::Triple)) {
                (state, organised),
                (books, shelved, tallies) ->
                val chosen =
                    state
                        .choosing(books.keysIn(state.listed, state::keyOf), jobs::targetsOf)
                        .withFiles(shelved, organised::item)
                val fingerprints = chosen.chosen.map { it.fingerprint }.distinct()
                chosen.copy(
                    ticked = organised.tree.holdingAll(fingerprints),
                    marks = organised.marksOf(fingerprints),
                    chosenReading = chosenReadingOf(chosen.chosen, tallies),
                )
            }
            .combine(combine(offerServer, added, lookFailed, ::Triple)) {
                state,
                (offer, added, failed) ->
                state.copy(offerServer = offer, added = added, lookFailed = failed)
            }
            .combine(placed) { state, placed -> state.copy(places = placed.places) }
            .combine(choice.pointed) { state, pointed -> state.copy(pointed = pointed) }
            .combine(missing.seeking) { state, seeking -> state.copy(seeking = seeking) }
            .combine(keeping) { state, (kept, coming) -> state.withOffline(kept, coming) }
            .flowOn(compute)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS),
                LibraryUiState(loaded = false),
            )

    init {
        // Kendai looks for new, changed and gone books each time it opens.
        library.lookSoon()
        viewModelScope.launch {
            library.looks.collect { looks ->
                if (looks.finding != null) stopSaying()
                // Whatever goes wrong next is something new.
                if (wrongOf(looks) == null) heard.value = null
            }
        }
    }

    fun show(view: LibraryView) {
        clearSelection()
        saved[QUERY] = null
        // Chosen from the chips, the groups view is its own, not a way back to Home.
        saved[ENTERED] = null
        saved[VIEW] = view.name
    }

    /** Shows Home's [list] on a page of its own, or Home again when it's null. */
    fun seeAll(list: HomeList?) {
        clearSelection()
        saved[SEEING] = list?.name
    }

    /** Opens the group with [id] in the groups view, or the view's top when it's null. */
    fun openGroup(id: String?) {
        clearSelection()
        // Gone up past the pinned group opened from Home, Back no longer goes back there.
        val entered = saved.get<String>(ENTERED)
        if (entered != null && (id == null || entered !in upFrom(id))) saved[ENTERED] = null
        saved[GROUP] = id
    }

    /** Opens the pinned group with [id] from Home: Back from it goes back to Home. */
    fun openPinned(id: String) {
        clearSelection()
        saved[VIEW] = LibraryView.Groups.name
        saved[GROUP] = id
        saved[ENTERED] = id
    }

    /** The group with [id] and the groups it's in, up to the top. */
    private fun upFrom(id: String): Set<String> {
        val parents = state.value.groups.associate { it.group.id to it.group.parent }
        return generateSequence(id) { parents[it] }.take(parents.size + 1).toSet()
    }

    /**
     * Opens [folder] in the folder view, on its place's tab, or the tab's top when it's null. A
     * server's top folder is its tab's top.
     */
    fun open(folder: String?) {
        clearSelection()
        saved[FOLDER] = folder?.takeUnless(::isServerTop)
        if (folder != null) saved[PLACE] = serverIdOf(folder)
        // A server's folder is looked through when it's opened, now and then.
        folder?.let(::serverIdOf)?.let(library::freshen)
    }

    /** Says how the server with [serverId], just added, is going, until it's seen. */
    fun announce(serverId: String) {
        saved[ADDED] = serverId
    }

    fun dismissAdded() {
        saved[ADDED] = null
    }

    /**
     * Shows the server just added in the folder view, on its tab, and stops saying how it's going.
     * It's being looked through already.
     */
    fun viewAdded() {
        val added = saved.get<String>(ADDED)
        dismissAdded()
        if (added != null) {
            saved[PLACE] = added
            saved[FOLDER] = null
        }
        show(LibraryView.Folders)
    }

    /**
     * Shows [place]'s tab in the folder view, at its top. A server's is looked through now and
     * then.
     */
    fun showPlace(place: Place) {
        clearSelection()
        saved[PLACE] = place.serverId
        saved[FOLDER] = null
        place.serverId?.let(library::freshen)
    }

    /** Stops Home offering to add a server. */
    fun declineServerOffer() {
        viewModelScope.launch { settings.declineServerOffer() }
    }

    /**
     * Chooses [book], or puts it back; a long press on a book starts choosing with it. Books chosen
     * that the view no longer shows are let go, so they aren't chosen again if they come back.
     */
    fun toggle(book: BookItem) {
        val now = state.value
        val key = now.keyOf(book)
        val shown = now.books.mapTo(mutableSetOf(), now::keyOf)
        // The choice as it is, not as the state last showed it, so taps in a row all count.
        val chosen = choice.books.value.keysIn(now.listed, now::keyOf).filter { it in shown }
        choose(if (key in chosen) chosen - key else chosen + key)
    }

    /** Chooses every book of the list the selecting line names ([LibraryUiState.listed]). */
    fun selectAll() {
        val now = state.value
        choose(now.listed.map(now::keyOf))
    }

    fun clearSelection() {
        choose(emptyList())
    }

    /**
     * Holds the books chosen as they are, as a question about them is asked, so it's about those
     * books: if kendai comes back to it after Android closed it behind its back, it's about those
     * of them still listed, not every book listed by then ([Choosing.hold]). A choice too big to
     * keep is lost then, and the question goes with it.
     */
    fun holdChosen() {
        val now = state.value
        if (now.chosen.isNotEmpty()) choice.hold(now.chosen.map(now::keyOf))
    }

    /**
     * Makes a group called [name] inside the group [parent], or at the top; for the books chosen,
     * it holds them as [forChosen] says, and moving them stops choosing.
     */
    fun makeGroup(name: String, parent: String?, forChosen: ForChosen? = null) {
        if (name.isBlank()) return
        val books = chosenBooks()
        val from = state.value.group?.id
        if (forChosen == ForChosen.Move) clearSelection()
        viewModelScope.launch {
            val id = groups.make(name, parent)
            when (forChosen) {
                ForChosen.Add -> groups.add(id, books)
                ForChosen.Move -> groups.moveBooks(books, from = from, to = id)
                null -> Unit
            }
        }
    }

    /** Shows the group with [id] on Home, or stops showing it there. */
    fun pinGroup(id: String, pinned: Boolean) {
        viewModelScope.launch { groups.pin(id, pinned) }
    }

    /** Renames the group with [id]; a name of only spaces leaves it as it is. */
    fun renameGroup(id: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch { groups.rename(id, name) }
    }

    /** Moves the group with [id] into the group [parent], or to the top. */
    fun moveGroup(id: String, parent: String?) {
        viewModelScope.launch { groups.move(id, parent) }
    }

    /**
     * Deletes the group with [id], and the groups in it if [withGroupsInside]; otherwise they move
     * up. A group open that goes with it leaves the view on the group it was in.
     */
    fun deleteGroup(id: String, withGroupsInside: Boolean) {
        val lines = state.value.groups
        val group = lines.find { it.group.id == id }?.group ?: return
        val gone = if (withGroupsInside) lines.inside(id).map { it.group.id } + id else listOf(id)
        if (saved.get<String>(GROUP) in gone) saved[GROUP] = group.parent
        if (saved.get<String>(ENTERED) in gone) saved[ENTERED] = null
        viewModelScope.launch { groups.delete(id, withGroupsInside) }
    }

    /** Puts the books chosen in the group with [id], or takes them out of it; choosing goes on. */
    fun setChosenIn(id: String, inside: Boolean) {
        val books = chosenBooks()
        viewModelScope.launch { if (inside) groups.add(id, books) else groups.remove(id, books) }
    }

    /**
     * Moves the books chosen out of the group open into the group with [id], and stops choosing.
     * With no group open, as a sheet left open over an older view can have, they're only put in it.
     */
    fun moveChosenTo(id: String) {
        val books = chosenBooks()
        val from = state.value.group?.id
        clearSelection()
        viewModelScope.launch { groups.moveBooks(books, from = from, to = id) }
    }

    /** Takes the books chosen out of the group open, and stops choosing. */
    fun removeChosen() {
        val books = chosenBooks()
        val from = state.value.group?.id ?: return
        clearSelection()
        viewModelScope.launch { groups.remove(from, books) }
    }

    /** The books chosen, by their fingerprints, each once however many of its files are chosen. */
    private fun chosenBooks(): List<String> = state.value.chosen.map { it.fingerprint }.distinct()

    /** Marks the books chosen and the folders shown in kendai, as their sheets ask. */
    val marking = Marking()

    /** Opens the pages of the views by author, series and kind. */
    val categories = Categories()

    /** Searches the library, over the view showing. */
    val search = Search()

    /** Changes the files of the books chosen. */
    val files = Files()

    /** Exports and forgets what reading has left of the books chosen. */
    val reading = Reading()

    /** Shows a book in the folder it's in. */
    val inFolder = InFolder()

    /** Sorts and lays out each list of books. */
    val sorting = Sorting()

    val converting = converting ?: Converting(viewModelScope, PdfiumLocks, jobs::convert)

    /**
     * Each list of books' sort and view, as its Sort and view sheet sets them, kept in the settings
     * so they outlive kendai.
     */
    inner class Sorting internal constructor() {
        /** Orders [list] by [sort], if it's one of the orders [list] offers. */
        fun sort(list: BookList, sort: SortBy) {
            viewModelScope.launch { settings.setSort(list, sort) }
        }

        fun layout(list: BookList, layout: Layout) {
            viewModelScope.launch { settings.setLayout(list, layout) }
        }

        /** Shows the books finished in [list], or hides them, if it offers to. */
        fun showFinished(list: BookList, show: Boolean) {
            viewModelScope.launch { settings.setShowFinished(list, show) }
        }
    }

    /**
     * The library's search, as on the design's search board: what's typed and the filters set are
     * kept in the saved state, so they outlive a turn of the screen or kendai being closed.
     */
    inner class Search internal constructor() {
        /** Opens the search, with nothing typed yet and no filters set. */
        fun open() {
            clearSelection()
            saved[FILTERS] = null
            saved[QUERY] = ""
        }

        /** Sets the search's [filters], while it's open. */
        fun filter(filters: SearchFilters) {
            if (saved.get<String>(QUERY) != null) saved[FILTERS] = savedOf(filters)
        }

        /** Searches for the [words] typed, once the typing pauses, while the search is open. */
        fun type(words: String) {
            if (saved.get<String>(QUERY) != null) saved[QUERY] = words
        }

        /** Closes the search, back to the view under it. */
        fun close() {
            clearSelection()
            saved[QUERY] = null
        }
    }

    /** The pages of the views by author, series and kind, each view keeping its own open. */
    inner class Categories internal constructor() {
        /**
         * Opens the page of the author, series or kind known by [key] in [view], or its top for
         * null, while [view] is showing: a tap on a row of a view gone opens nothing.
         */
        fun open(view: LibraryView, key: String?) {
            val open = openKeyOf(view) ?: return
            if (view != saved.get<String>(VIEW)?.let(LibraryView::valueOf)) return
            clearSelection()
            saved[open] = key
        }
    }

    /**
     * What's marked in kendai, never in the files: the books chosen, which each mark stops
     * choosing, and the folders the folder view shows.
     */
    inner class Marking internal constructor() {
        /** Marks the books chosen [status] by hand, until they're read on. */
        fun status(status: ReadingStatus) {
            val books = chosenBooks()
            clearSelection()
            viewModelScope.launch { states.mark(books, status) }
        }

        /** Stars the books chosen as favourites, or takes their stars away. */
        fun favourite(favourite: Boolean) {
            val books = chosenBooks()
            clearSelection()
            viewModelScope.launch { states.favour(books, favourite) }
        }

        /** Hides the books chosen from the library, wherever their files are. */
        fun hide() {
            val books = chosenBooks()
            clearSelection()
            viewModelScope.launch { states.hide(books) }
        }

        /**
         * Hides the folder at [path] from the library, with every book in it. Only a folder the
         * folder view shows is hidden, so a sheet left open over an older view hides nothing.
         */
        fun hideFolder(path: String) {
            val shown = state.value.shelf?.folders.orEmpty().any { it.path == path }
            if (!shown) return
            viewModelScope.launch { states.hideFolder(path) }
        }
    }

    /**
     * What changes the files of the books chosen, or makes others of them, in jobs, each of which
     * stops choosing: keeping them offline or freeing their room, deleting them, renaming them and
     * converting them.
     */
    inner class Files internal constructor() {
        /**
         * Keeps the chosen books on servers that aren't kept yet offline, as a job for each server.
         */
        fun keepOffline() {
            val state = state.value
            val names =
                state.places.filterIsInstance<Place.OnServer>().associate { it.serverId to it.name }
            val byServer = state.offline.keep.groupBy { serverIdOf(it.path).orEmpty() }
            clearSelection()
            viewModelScope.launch {
                byServer.forEach { (serverId, books) ->
                    val asked = books.map { book ->
                        // As the library last found its file, which a copy of it in the cache
                        // is checked against.
                        val file = library.fileAt(book.path)
                        val size = file?.size ?: book.size
                        JobBook(book.path, book.title, book.fingerprint, size, file?.modified ?: 0)
                    }
                    jobs.keepOffline(asked, from = names[serverId].orEmpty())
                }
            }
        }

        /** Frees the room the chosen books kept offline take. */
        fun freeOffline() {
            val books = state.value.offline.free
            clearSelection()
            viewModelScope.launch { books.forEach { offline.remove(it.fingerprint) } }
        }

        /** Deletes the files of the books chosen for good. */
        fun delete() = changeChosen(FileChange.Delete)

        /** Gives the files of the books chosen the [names] asked for, by their paths. */
        fun rename(names: Map<String, String>) =
            changeChosen(FileChange.Rename(names)) { it.path in names }

        /** Converts the chosen books that can become [into], as a job, through [converting]. */
        fun convert(into: BookFormat) {
            val books = state.value.conversions.find { it.into == into }?.books ?: return
            clearSelection()
            converting.convert(
                books.map { JobBook(it.path, it.title, it.fingerprint, it.size) },
                into,
            )
        }

        /** Changes the files of the books chosen, or [only] some of them, as [change] says. */
        private fun changeChosen(change: FileChange, only: (BookItem) -> Boolean = { true }) {
            val state = state.value
            val books = state.chosenFilesFor(only)
            if (books.isEmpty()) return
            val servers = serversNamed(books.map { it.path }, state.places)
            clearSelection()
            viewModelScope.launch { jobs.changeFiles(books, change, servers) }
        }
    }

    /** Show in folder: a book shown in the folder view, in the folder it's in. */
    inner class InFolder internal constructor() {
        /**
         * Opens the folder the book file at [path] is in, in the folder view, with the book chosen,
         * so it's pointed out, and the view scrolls to it ([LibraryUiState.pointed]).
         */
        fun show(path: String) {
            this@LibraryViewModel.show(LibraryView.Folders)
            open(parentOf(path))
            choice.point(path)
        }

        /** The folder view has pointed out the book Show in folder asked for, or can't. */
        fun pointedOut() = choice.pointedOut()
    }

    /**
     * What reading has left of the books chosen: Clear reading data forgets it, and Export writes
     * their highlights out.
     */
    inner class Reading internal constructor() {
        /**
         * Forgets where the books chosen were left, so they're new again, with their bookmarks and
         * highlights, a guide's read as a book too, and stops choosing.
         */
        fun clear() {
            val keys = state.value.chosen.flatMap { readingKeysOf(it.fingerprint, it.format) }
            clearSelection()
            viewModelScope.launch { readingData.clear(keys.distinct()) }
        }

        /**
         * The highlights of the books chosen that have any that can be read back, each book's in
         * reading order, the books in the view's order: read as they're kept, not as the screen
         * last counted them.
         */
        suspend fun exported(): List<ExportedBook> {
            val books = state.value.chosen.distinctBy { it.fingerprint }
            val keys = books.associateWith { readingKeysOf(it.fingerprint, it.format) }
            val highlights = readingData.highlights(keys.values.flatten())
            return books.mapNotNull { book ->
                keys
                    .getValue(book)
                    .flatMap { highlights[it].orEmpty() }
                    .takeIf { it.isNotEmpty() }
                    ?.let { ExportedBook(book, it) }
            }
        }
    }

    /**
     * Chooses the books with these [keys] ([LibraryUiState.keyOf]), which outlive kendai being
     * closed behind its back, as far as the saved state takes them ([Choosing]).
     */
    private fun choose(keys: Collection<String>) {
        val now = state.value
        choice.choose(keys, now.listed.map(now::keyOf))
    }

    /**
     * Up from where the view is: out of the search, from a page of Home's to Home, from a group to
     * the group it's in, or to Home from the pinned group opened there, up a folder in the folder
     * view, from a library folder, or a server out of reach's card, to the view's top, and from an
     * author's, a series' or a kind's page to its view's top.
     */
    fun up() {
        if (saved.get<String>(QUERY) != null) {
            search.close()
            return
        }
        when (val view = saved.get<String>(VIEW)?.let(LibraryView::valueOf) ?: LibraryView.Home) {
            LibraryView.Home -> seeAll(null)
            LibraryView.Groups -> upAGroup()
            LibraryView.Folders -> upAFolder()
            LibraryView.Authors,
            LibraryView.Series,
            LibraryView.Kinds -> categories.open(view, null)
        }
    }

    private fun upAGroup() {
        val open = saved.get<String>(GROUP) ?: return
        if (open == saved.get<String>(ENTERED)) {
            saved[GROUP] = null
            show(LibraryView.Home)
        } else {
            openGroup(state.value.groups.find { it.group.id == open }?.group?.parent)
        }
    }

    private fun upAFolder() {
        val current = folder.value ?: return
        // A server out of reach shows its card in place of its folders, so Back leaves them at
        // once.
        if (state.value.unreached != null) return open(null)
        val root =
            rootsRead.value
                .orEmpty()
                .filter { current == it || current.startsWith("$it/") }
                .maxByOrNull { it.length }
        open(if (root == null || current == root) null else parentOf(current))
    }

    /**
     * Looks again through what the look that couldn't finish was looking through, and the servers
     * out of reach.
     */
    fun retryLook() {
        val looks = library.looks.value
        askShowing(looks.failed?.servers.orEmpty() + looks.outOfReach.keys)
    }

    /**
     * Says what went wrong for [millis] from when the snackbar first shows it. Shown again as the
     * screen turns, it's said for the time it has left.
     */
    fun showLookFailed(millis: Long) {
        val wrong = wrongOf(library.looks.value) ?: return
        if (wrong == heard.value && saying.value) return
        sayingFor?.cancel()
        // Still said as it's heard.
        saying.value = true
        heard.value = wrong
        sayingFor = viewModelScope.launch {
            delay(millis)
            saying.value = false
        }
    }

    /**
     * Looks for books again, as a pull on the list asks, saying how it went, and syncs, quietly.
     */
    fun refresh() {
        // A pull looks through the servers too, unlike a look when kendai opens.
        askShowing(everyServer())
        syncSoon()
    }

    /** The servers the library has folders on. */
    private fun everyServer(): Set<String> =
        rootsRead.value.orEmpty().mapNotNull(::serverIdOf).toSet()

    /**
     * Asks for a look through the [servers], showing it under way, as a pull does, until it's done.
     */
    private fun askShowing(servers: Set<String>): Deferred<Unit> {
        refreshing.value = true
        val asked = ask(servers)
        viewModelScope.launch {
            asked.await()
            refreshing.value = false
        }
        return asked
    }

    /**
     * Looks through the device and [servers], as a pull or Try again asks. What went wrong isn't
     * said meanwhile, then it's said again if it's still wrong.
     */
    private fun ask(servers: Set<String>): Deferred<Unit> {
        stopSaying()
        asking.update { it + 1 }
        val look = library.lookSoon(servers)
        viewModelScope.launch {
            try {
                look.await()
            } finally {
                heard.value = null
                asking.update { it - 1 }
            }
        }
        return look
    }

    private fun stopSaying() {
        sayingFor?.cancel()
        saying.value = false
    }

    /** Whether kendai can still read the device, as Android's settings may have changed it. */
    fun recheckAccess() {
        val had = access.value
        access.value = storageAccess.granted()
        if (!had && access.value) library.lookSoon()
    }

    companion object {
        private const val VIEW = "view"
        private const val FOLDER = "folder"
        private const val ADDED = "added"
        private const val PLACE = "place"
        private const val SEEING = "seeing"
        private const val GROUP = "group"
        private const val ENTERED = "entered"
        private const val AUTHOR = "author"
        private const val SERIES = "series"
        private const val KIND = "kind"
        private const val QUERY = "query"
        private const val FILTERS = "search_filters"
        private const val STOP_AFTER_MILLIS = 5_000L

        /** How long the typing pauses before the search looks for what's typed. */
        private const val SEARCH_PAUSE_MILLIS = 300L

        /** Where the page open in [view] is kept, if it's a view by author, series or kind. */
        private fun openKeyOf(view: LibraryView): String? =
            when (view) {
                LibraryView.Authors -> AUTHOR
                LibraryView.Series -> SERIES
                LibraryView.Kinds -> KIND
                LibraryView.Home,
                LibraryView.Groups,
                LibraryView.Folders -> null
            }

        val Factory = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                LibraryViewModel(
                    library = container.library,
                    settings = container.settings,
                    storageAccess = container.storageAccess,
                    jobs = container.jobs,
                    servers = container.servers,
                    groups = container.groups,
                    states = container.states,
                    offline = container.offline,
                    deviceName = application.getString(R.string.library_device),
                    readingData = container.readingData,
                    syncSoon = { container.sync.syncSoon() },
                    saved = createSavedStateHandle(),
                    converting = container.converting,
                )
            }
        }
    }
}

/**
 * This state with its [selection] of the view's books, by their keys ([LibraryUiState.keyOf]), and
 * what [targetsOf] says they can be converted into, one conversion for each. Books chosen that the
 * view no longer shows drop out.
 */
internal fun LibraryUiState.choosing(
    selection: Set<String>,
    targetsOf: (BookFormat) -> List<BookFormat>,
): LibraryUiState {
    if (selection.isEmpty()) return this
    val chosen = books.filter { keyOf(it) in selection }
    val conversions =
        chosen
            .flatMap { book -> targetsOf(book.format).map { it to book } }
            .groupBy({ it.first }, { it.second })
            .map { (into, books) ->
                Conversion(into, books, books.map { it.format }.distinct().singleOrNull())
            }
    // Clean up mends one PDF or comic at a time, Fix the details writes one book's details, and
    // Convert to UTF-8 writes one guide again: on the device, or a server's, fetched first.
    val one = chosen.singleOrNull()
    return copy(
        selected = chosen.mapTo(mutableSetOf()) { it.path },
        chosen = chosen,
        conversions = conversions,
        cleanUp = one?.takeIf { it.format in CLEANED_UP },
        fixDetails = one?.takeIf { DetailsOffer.of(it.format) != null },
        convertGuide = one?.takeIf { it.format == BookFormat.Txt },
    )
}

/** What [flow] has while any books are [chosen]; else [none]. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun <T> whileChosen(chosen: Flow<Chosen>, flow: Flow<T>, none: T) =
    chosen
        .map { it != Chosen.Books(emptySet()) }
        .distinctUntilChanged()
        .flatMapLatest { choosing -> if (choosing) flow else flowOf(none) }

/** The state with the files of each book chosen among [shelved], each made an item by [item]. */
internal fun LibraryUiState.withFiles(shelved: List<ShelvedBook>, item: (ShelvedBook) -> BookItem) =
    copy(chosenFiles = filesOf(chosen, choosesBooks, shelved, item))

/** The files of the books chosen that are [only] some, each once, as a job takes them. */
internal fun LibraryUiState.chosenFilesFor(only: (BookItem) -> Boolean): List<JobBook> =
    chosenFiles
        .flatten()
        .distinctBy { it.path }
        .filter(only)
        .map {
            JobBook(it.path, it.title, it.fingerprint, it.size)
        }

/**
 * The files of each of the [chosen] books, the one chosen first: all of a book's among [shelved],
 * each made an item by [item], if [wholeBooks]; else the file chosen alone.
 */
internal fun filesOf(
    chosen: List<BookItem>,
    wholeBooks: Boolean,
    shelved: List<ShelvedBook>,
    item: (ShelvedBook) -> BookItem,
): List<List<BookItem>> {
    if (!wholeBooks) return chosen.map(::listOf)
    val wanted = chosen.mapTo(HashSet()) { it.fingerprint }
    val files = shelved.filter { it.book.fingerprint in wanted }.groupBy { it.book.fingerprint }
    return chosen
        .distinctBy { it.fingerprint }
        .map { book ->
            listOf(book) +
                files[book.fingerprint].orEmpty().filter { it.path != book.path }.map(item)
        }
}

/** The formats Clean up mends: PDFs, and comics, whatever their archive. */
private val CLEANED_UP =
    setOf(BookFormat.Pdf, BookFormat.Cbz, BookFormat.Cbr, BookFormat.Cb7, BookFormat.Cbt)

/**
 * What Keep offline can do with the chosen books on servers: [keep] those not kept or on their way
 * yet, on the [servers] with these names, or [free] the room of those kept.
 */
@Immutable
data class OfflineChoice(
    val keep: List<BookItem> = emptyList(),
    val servers: List<String> = emptyList(),
    val free: List<BookItem> = emptyList(),
)

/**
 * This state with what Keep offline can do with the chosen books, each once, as the books with
 * these fingerprints are [kept] offline or [coming], in a job keeping them.
 */
internal fun LibraryUiState.withOffline(kept: Set<String>, coming: Set<String>): LibraryUiState {
    if (chosen.isEmpty()) return this
    val onServers = chosen.filter { serverIdOf(it.path) != null }.distinctBy { it.fingerprint }
    val keep = onServers.filter { it.fingerprint !in kept && it.fingerprint !in coming }
    val names = places.filterIsInstance<Place.OnServer>().associate { it.serverId to it.name }
    val servers = keep.mapNotNull { serverIdOf(it.path) }.distinct().map { names[it].orEmpty() }
    // A kept book's room is freed whichever copy lists it: with its server away, the book is listed
    // by its copy on the device, which isn't on a server.
    val free = chosen.filter { it.fingerprint in kept }.distinctBy { it.fingerprint }
    return copy(offline = OfflineChoice(keep, servers, free))
}

/** Where the book at [path] is, as a list says: its folder's name, or the name of its server. */
internal fun placeOf(path: String, servers: List<Server>): String =
    serverNameOf(path, servers) ?: folderNameOf(path)

/** The names of the servers [paths] are on, among [places], as a job names them: "NAS, Seedbox". */
internal fun serversNamed(paths: List<String>, places: List<Place>): String {
    val names = places.filterIsInstance<Place.OnServer>().associate { it.serverId to it.name }
    return paths.mapNotNull(::serverIdOf).distinct().mapNotNull(names::get).joinToString(", ")
}

/** The name of the server [path] is on, as [servers] say it; null for a path on the device. */
private fun serverNameOf(path: String, servers: List<Server>): String? {
    val serverId = serverIdOf(path) ?: return null
    return servers.find { it.id == serverId }?.name.orEmpty()
}
