package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.SortAndView
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.files.StorageAccess
import io.github.frankgrobbelaar.kendai.files.isServerTop
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.FailedLook
import io.github.frankgrobbelaar.kendai.library.Finding
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.Looks
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.Servers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The library's ways in, as its chips show them. Groups, Authors and Series come later. */
enum class LibraryView {
    Home,
    Folders,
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
    /** The books found most recently, or null until they're read. */
    val recent: List<BookItem>? = null,
    /** What the folder view shows, or null until it's worked out. */
    val shelf: Shelf? = null,
    /** The folder view's order and layout. */
    val folders: SortAndView = SortAndView(),
    /** The look for books under way, if there is one. */
    val finding: Finding? = null,
    /** Whether a look asked for by pulling the list down, or by Try again, is under way. */
    val refreshing: Boolean = false,
    /** The books chosen in the view, by their files; none while books aren't being chosen. */
    val selected: Set<String> = emptySet(),
    /** The chosen books, in the view's order. */
    val chosen: List<BookItem> = emptyList(),
    /** What the chosen books can be converted into, and which of them can. */
    val conversions: List<Conversion> = emptyList(),
    /** The book chosen, if it's the only one and Clean up can mend it. */
    val cleanUp: BookItem? = null,
    /** The book chosen, if it's the only one and Fix the details can write its details. */
    val fixDetails: BookItem? = null,
    /**
     * The book chosen, if it's the only one and a guide, which Convert to UTF-8 can write again.
     */
    val convertGuide: BookItem? = null,
    /** What Keep offline can do with the chosen books on servers. */
    val offline: OfflineChoice = OfflineChoice(),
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
) {
    /** The place the folder view shows, with what it shows of it, so they're never out of step. */
    val place: Place
        get() = shelf?.place ?: Place.Device

    /**
     * The books the view shows, which Select all chooses: on a server out of reach, those on its
     * card, kept offline.
     */
    val books: List<BookItem>
        get() =
            when (view) {
                LibraryView.Home -> recent.orEmpty()
                LibraryView.Folders -> unreached?.kept ?: shelf?.books.orEmpty()
            }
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
        else Unreached(server, why, reach.kept[id].orEmpty().sortedWith(orderOf(folders.sort)))
    return copy(outOfReach = reach.why, unreached = unreached)
}

/** The server called [name], just added, with the [books] found on it so far. */
@Immutable data class ServerAdded(val name: String, val books: Int)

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

/** Converting those of the chosen [books] that can become [into], all [from] one format or not. */
@Immutable
data class Conversion(val into: BookFormat, val books: List<BookItem>, val from: BookFormat?)

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModel(
    private val library: Library,
    private val settings: KendaiSettings,
    private val storageAccess: StorageAccess,
    private val jobs: Jobs,
    servers: Servers,
    private val saved: SavedStateHandle,
    /** The books kept offline. */
    private val offline: FetchedBooks,
    compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    // No list until the servers are read, so Home doesn't offer to add one while they are.
    private val serverList = servers.all.shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)
    private val view = saved.getStateFlow(VIEW, LibraryView.Home.name).map(LibraryView::valueOf)
    private val folder = saved.getStateFlow<String?>(FOLDER, null)
    private val access = MutableStateFlow(storageAccess.granted())
    private val refreshing = MutableStateFlow(false)
    private val selection = saved.getStateFlow(SELECTION, emptyList<String>()).map { it.toSet() }
    private val sortAndView = settings.choices.map { it.folders }.distinctUntilChanged()
    private val roots = library.folders.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // The place whose tab the folder view shows: the one chosen while it's still a place, or else
    // the first. It's kept by the server's id, null for the device.
    private val placed =
        combine(roots, serverList, saved.getStateFlow<String?>(PLACE, null)) { roots, servers, id ->
            val places = placesOf(roots, servers)
            Placed(
                places,
                places.find { it.serverId == id } ?: places.firstOrNull() ?: Place.Device,
            )
        }

    // The servers out of reach, and the books kept offline from each, which still open.
    private val reach =
        combine(
            library.looks.map { it.outOfReach }.distinctUntilChanged(),
            serverList,
            library.shelved,
            offline.fingerprints,
        ) { why, servers, shelved, kept ->
            val stranded =
                shelved
                    .filter { serverIdOf(it.path) in why && it.book.fingerprint in kept }
                    .groupBy { serverIdOf(it.path).orEmpty() }
                    .mapValues { (_, books) ->
                        books
                            .distinctBy { it.book.fingerprint }
                            .map { itemOf(it, library::coverOf, null) }
                    }
            Reach(why, servers.filter { it.id in why }.associateBy { it.id }, stranded)
        }

    // The books kept offline, and those on their way in a job keeping them, by their fingerprints.
    private val keeping =
        combine(offline.fingerprints, jobs.all) { kept, all ->
            val coming = all.filter { it.keepsOffline && it.active }.flatMap { it.left }
            kept to coming.mapTo(HashSet()) { it.fingerprint }
        }

    private val recent =
        combine(library.recentlyAdded, serverList) { books, servers ->
                books.map { itemOf(it, library::coverOf, where = placeOf(it.path, servers)) }
            }
            .flowOn(compute)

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
            combine(library.shelved, library.folders, placed, folder, sortAndView) {
                    shelved,
                    roots,
                    placed,
                    folder,
                    choice ->
                    shelfOf(shelved, roots, placed.shown, folder, choice.sort, library::coverOf)
                }
                .flowOn(compute)
        }
    }

    private val around =
        combine(view, access, refreshing, library.finding, sortAndView) {
            view,
            access,
            refreshing,
            finding,
            choice ->
            LibraryUiState(
                view = view,
                access = access,
                refreshing = refreshing,
                finding = finding,
                folders = choice,
            )
        }

    val state: StateFlow<LibraryUiState> =
        combine(around, roots, recent, shelf, folder) { around, roots, recent, shelf, folder ->
                around.copy(
                    folder = folder,
                    hasFolders = roots.isNotEmpty(),
                    recent = recent,
                    shelf = shelf,
                )
            }
            // Before choosing, which is of the books shown, and a server out of reach shows its
            // card.
            .combine(reach) { state, reach -> state.reaching(reach) }
            .combine(selection) { state, selection -> state.choosing(selection, jobs::targetOf) }
            .combine(combine(offerServer, added, lookFailed, ::Triple)) {
                state,
                (offer, added, failed) ->
                state.copy(offerServer = offer, added = added, lookFailed = failed)
            }
            .combine(placed) { state, placed -> state.copy(places = placed.places) }
            .combine(keeping) { state, (kept, coming) -> state.withOffline(kept, coming) }
            .flowOn(compute)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS),
                LibraryUiState(),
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
        saved[VIEW] = view.name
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
        val shown = state.value.books.mapTo(mutableSetOf()) { it.path }
        val chosen = saved.get<List<String>>(SELECTION).orEmpty().filter { it in shown }
        choose(if (book.path in chosen) chosen - book.path else chosen + book.path)
    }

    /** Chooses every book in the view. */
    fun selectAll() {
        choose(state.value.books.map { it.path })
    }

    fun clearSelection() {
        choose(emptyList())
    }

    /**
     * Keeps the chosen books on servers that aren't kept yet offline, as a job for each server, and
     * stops choosing.
     */
    fun keepOffline() {
        val state = state.value
        val names =
            state.places.filterIsInstance<Place.OnServer>().associate { it.serverId to it.name }
        val byServer = state.offline.keep.groupBy { serverIdOf(it.path).orEmpty() }
        clearSelection()
        viewModelScope.launch {
            byServer.forEach { (serverId, books) ->
                val asked = books.map { JobBook(it.path, it.title, it.fingerprint, it.size) }
                jobs.keepOffline(asked, from = names[serverId].orEmpty())
            }
        }
    }

    /** Frees the room the chosen books kept offline take, and stops choosing. */
    fun freeOffline() {
        val books = state.value.offline.free
        clearSelection()
        viewModelScope.launch { books.forEach { offline.remove(it.fingerprint) } }
    }

    /** Converts the chosen books that can become [into], as a job, and stops choosing. */
    fun convert(into: BookFormat) {
        val books = state.value.conversions.find { it.into == into }?.books ?: return
        val asked = books.map { JobBook(it.path, it.title, it.fingerprint) }
        clearSelection()
        viewModelScope.launch { jobs.convert(asked, into) }
    }

    /** Chooses the books with these [paths], which outlive kendai being closed behind its back. */
    private fun choose(paths: List<String>) {
        saved[SELECTION] = ArrayList(paths)
    }

    /** Up a folder in the folder view; from a library folder, to the view's top. */
    fun up() {
        val current = folder.value ?: return
        val root =
            roots.value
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

    /** Looks for books again, as a pull on the list asks, saying how it went. */
    fun refresh() {
        // A pull looks through the servers too, unlike a look when kendai opens.
        askShowing(roots.value.mapNotNull(::serverIdOf).toSet())
    }

    /**
     * Asks for a look through the [servers], showing it under way, as a pull does, until it's done.
     */
    private fun askShowing(servers: Set<String>) {
        refreshing.value = true
        val asked = ask(servers)
        viewModelScope.launch {
            asked.await()
            refreshing.value = false
        }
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

    fun setSort(sort: SortBy) {
        viewModelScope.launch { settings.setFoldersSort(sort) }
    }

    fun setLayout(layout: Layout) {
        viewModelScope.launch { settings.setFoldersLayout(layout) }
    }

    companion object {
        private const val VIEW = "view"
        private const val FOLDER = "folder"
        private const val SELECTION = "selection"
        private const val ADDED = "added"
        private const val PLACE = "place"
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                LibraryViewModel(
                    library = container.library,
                    settings = container.settings,
                    storageAccess = container.storageAccess,
                    jobs = container.jobs,
                    servers = container.servers,
                    offline = container.offline,
                    saved = createSavedStateHandle(),
                )
            }
        }
    }
}

/**
 * This state with its [selection] of the view's books, and what [targetOf] says they can be
 * converted into. Books chosen that the view no longer shows drop out.
 */
internal fun LibraryUiState.choosing(
    selection: Set<String>,
    targetOf: (BookFormat) -> BookFormat?,
): LibraryUiState {
    if (selection.isEmpty()) return this
    val chosen = books.filter { it.path in selection }
    // A book on a server isn't converted where it is: that's left for later.
    val conversions =
        chosen
            .filter { serverIdOf(it.path) == null }
            .groupBy { targetOf(it.format) }
            .mapNotNull { (into, books) ->
                into?.let {
                    Conversion(it, books, books.map { it.format }.distinct().singleOrNull())
                }
            }
    // Clean up mends one PDF or comic at a time, Fix the details writes one book's details, and
    // Convert to UTF-8 writes one guide again, on the device: a server's are left for later.
    val one = chosen.singleOrNull()?.takeIf { serverIdOf(it.path) == null }
    return copy(
        selected = chosen.mapTo(mutableSetOf()) { it.path },
        chosen = chosen,
        conversions = conversions,
        cleanUp = one?.takeIf { it.format in CLEANED_UP },
        fixDetails = one?.takeIf { DetailsOffer.of(it.format) != null },
        convertGuide = one?.takeIf { it.format == BookFormat.Txt },
    )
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
    return copy(
        offline = OfflineChoice(keep, servers, free = onServers.filter { it.fingerprint in kept })
    )
}

/** Where the book at [path] is, as a list says: its folder's name, or the name of its server. */
internal fun placeOf(path: String, servers: List<Server>): String {
    val serverId = serverIdOf(path) ?: return folderNameOf(path)
    return servers.find { it.id == serverId }?.name.orEmpty()
}
