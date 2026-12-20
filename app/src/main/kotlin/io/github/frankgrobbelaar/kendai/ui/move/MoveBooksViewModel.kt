package io.github.frankgrobbelaar.kendai.ui.move

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavKey
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.jobs.FileChange
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.FolderSuggestions
import io.github.frankgrobbelaar.kendai.library.FolderTree
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.folders.FolderChoice
import io.github.frankgrobbelaar.kendai.ui.folders.Holding
import io.github.frankgrobbelaar.kendai.ui.folders.ListingFailure
import io.github.frankgrobbelaar.kendai.ui.folders.countEach
import io.github.frankgrobbelaar.kendai.ui.folders.listingFailureOf
import io.github.frankgrobbelaar.kendai.ui.library.Place
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * Move or copy, for the [books] chosen, in the order they were chosen, each by the paths of its
 * files, the one chosen first.
 */
@Serializable data class MoveBooks(val books: List<List<String>>) : NavKey

/** A folder on the way down to the one open: its [name], empty for its place's top, and where. */
@Immutable data class Crumb(val name: String, val location: String)

@Immutable
data class MoveBooksUiState(
    /** How many books there are to move or copy, or null while they're read. */
    val count: Int? = null,
    /**
     * The files that go into the folder open, by their paths: one of each book's, but none of a
     * book with a copy there already.
     */
    val from: List<String> = emptyList(),
    /** How much the files that go into the folder open hold. */
    val size: Long = 0,
    /** How many of the books going have other copies, which stay where they are. */
    val others: Int = 0,
    /** Where a folder can be chosen: the device, then each server. */
    val places: List<Place> = listOf(Place.Device),
    /** The place open. */
    val place: Place = Place.Device,
    /** The folders from the place's top down to the one open, which is last. */
    val crumbs: List<Crumb> = emptyList(),
    /** The folders in the one open, or null while they're listed. */
    val folders: List<FolderChoice>? = null,
    /** Why the folder open couldn't be listed, or null if nothing went wrong. */
    val failure: ListingFailure? = null,
    /** Whether every book has a copy in the folder open already, so there's nothing to do there. */
    val here: Boolean = false,
    /** Whether the folder open is one of the library's, or in one, so the books stay in it. */
    val inLibrary: Boolean = true,
    /** The books were handed to a job: the screen can close. */
    val started: Boolean = false,
) {
    /** Whether the books can be moved or copied into the folder open. */
    val canStart: Boolean
        get() = from.isNotEmpty() && folders != null && failure == null && !started
}

/**
 * Move or copy, as on the design's board: [books], each by its files, go into a folder chosen on
 * the device or a server, a level at a time through [files], each folder with the books it holds.
 * [start] hands one file of each book to a job, as [pickedFor] picks it; a book with a copy in the
 * folder already, among its files or those the library knows ([copiesOf], by fingerprint), is
 * there, and stays as it is, as do the other copies, so two copies of a book never go into one of
 * the library's folders. The device's storage starts at [root].
 */
class MoveBooksViewModel(
    books: suspend () -> List<List<JobBook>>,
    copiesOf: suspend (fingerprint: String) -> List<String>,
    servers: Flow<List<Server>>,
    tree: Flow<FolderTree>,
    private val files: FileSystem,
    private val start: suspend (books: List<JobBook>, change: FileChange, servers: String) -> Unit,
    private val saved: SavedStateHandle,
    private val root: String = deviceStorageRoot(),
) : ViewModel() {
    private val mutableState = MutableStateFlow(MoveBooksUiState())
    val state: StateFlow<MoveBooksUiState> = mutableState.asStateFlow()

    /** The books to move or copy, each by its files, once they're read. */
    private var moving: List<List<JobBook>> = emptyList()

    /**
     * Where each book's files are, as the library knows them, by its fingerprint: in Folders, a
     * book chosen is the file chosen alone, but it's there already where any of them is.
     */
    private var copies: Map<String, List<String>> = emptyMap()

    /** Kendai's servers, by their ids. */
    private var known: Map<String, Server> = emptyMap()

    /** The library's folders, and those left out of them. */
    private var held = FolderTree(emptySet())

    private var listing: Job? = null
    private var starting = false

    /**
     * Counting on the device, and on servers, where what's listed is kept while the screen's open,
     * so going back up a folder doesn't ask a server again.
     */
    private val deviceCounter = FolderSuggestions(files, root = root)
    private val serverCounter = FolderSuggestions(files, root = root, onServer = true)

    init {
        viewModelScope.launch {
            moving = books().filter { it.isNotEmpty() }
            copies = moving.map { it.first().fingerprint }.associateWith { copiesOf(it) }
            mutableState.update { it.copy(count = moving.size) }
            servers.collect { all ->
                known = all.associateBy { it.id }
                val places = listOf(Place.Device) + all.map { Place.OnServer(it.id, it.name) }
                mutableState.update { it.copy(places = places) }
                if (listing == null) list(saved[FOLDER] ?: firstFolder())
            }
        }
        viewModelScope.launch {
            tree.collect { folders ->
                held = folders
                mutableState.update { it.copy(inLibrary = inLibrary(it.crumbs.lastOrNull())) }
            }
        }
    }

    /** Opens [place] at its top. */
    fun showPlace(place: Place) {
        list(place.serverId?.let { id -> known[id]?.let { serverLocation(id, it.root) } } ?: root)
    }

    /** Opens the folder at [location], one shown or one on the way down to it. */
    fun open(location: String) {
        list(location)
    }

    /** Up a folder; false at the place's top, where Back leaves. */
    fun up(): Boolean {
        val crumbs = mutableState.value.crumbs
        if (crumbs.size < 2) return false
        list(crumbs[crumbs.lastIndex - 1].location)
        return true
    }

    /** Lists the folder that couldn't be listed again. */
    fun retry() {
        mutableState.value.crumbs.lastOrNull()?.let { list(it.location) }
    }

    /**
     * Moves the books into the folder open, or copies them there if it [copies], in a job that
     * names the folder as the screen does ([named]): one file of each, as [pickedFor] picks it, but
     * none of a book with a copy there already.
     */
    fun start(copies: Boolean, named: String) {
        val state = mutableState.value
        val into = state.crumbs.lastOrNull()?.location
        if (!state.canStart || into == null || starting) return
        starting = true
        val picked = goingInto(into).map { pickedFor(it, into) }
        val reached =
            (picked.map { it.path } + into)
                .mapNotNull(::serverIdOf)
                .distinct()
                .mapNotNull { known[it]?.name }
                .joinToString(", ")
        viewModelScope.launch {
            start(picked, FileChange.Move(into, copies, named), reached)
            mutableState.update { it.copy(started = true) }
        }
    }

    private fun list(location: String) {
        saved[FOLDER] = location
        listing?.cancel()
        val top = topOf(location)
        val going = goingInto(location)
        val picked = going.map { pickedFor(it, location) }
        mutableState.update {
            it.copy(
                place = placeOf(location),
                crumbs = if (top == null) emptyList() else crumbsOf(location, top),
                folders = null,
                failure = if (top == null) ListingFailure.Gone else null,
                from = picked.map { file -> file.path },
                size = picked.sumOf { file -> file.size },
                others = going.count { files -> everyCopy(files).size > 1 },
                here = moving.isNotEmpty() && going.isEmpty(),
                inLibrary = inLibrary(Crumb("", location)),
            )
        }
        listing = viewModelScope.launch {
            if (top == null) return@launch
            val counter = counterFor(location)
            val folders =
                try {
                    // In its turn among the counts, as the last folder's may still be asked for.
                    counter
                        .listAfresh(location)
                        .filter { it.isFolder && shows(it.name, at = location) }
                        .sortedBy { it.name.lowercase() }
                        .map { FolderChoice(it.path, it.name, Holding.Counting) }
                } catch (e: FileSystemException) {
                    mutableState.update { it.copy(failure = listingFailureOf(e)) }
                    return@launch
                }
            mutableState.update { it.copy(folders = folders) }
            // A few at once ([countEach]), each shown as it's known.
            countEach(folders, count = { counter.count(it.location) }, shows = ::show)
        }
    }

    /**
     * The books that go [into] a folder, each by its files: those without a copy there already,
     * which are where they're to go.
     */
    private fun goingInto(into: String): List<List<JobBook>> = moving.filter { files ->
        everyCopy(files).none { parentOf(it) == into }
    }

    /** Where every copy of the book whose [files] were handed over is, as far as it's known. */
    private fun everyCopy(files: List<JobBook>): Set<String> =
        files.mapTo(HashSet()) { it.path } + copies[files.first().fingerprint].orEmpty()

    /**
     * The one of a book's [files] to move or copy [into] a folder: one on the same file system, as
     * a move there is a rename; or else the one on the device; or else the first. The others stay
     * where they are.
     */
    private fun pickedFor(files: List<JobBook>, into: String): JobBook =
        files.firstOrNull { serverIdOf(it.path) == serverIdOf(into) }
            ?: files.firstOrNull { serverIdOf(it.path) == null }
            ?: files.first()

    /** What lists [location] and counts the books in its folders: a server's, or the device's. */
    private fun counterFor(location: String): FolderSuggestions =
        if (serverIdOf(location) != null) serverCounter else deviceCounter

    /** Shows the folders that match [which] holding [holding]. */
    private fun show(holding: Holding, which: (FolderChoice) -> Boolean) {
        mutableState.update { state ->
            state.copy(
                folders = state.folders?.map { if (which(it)) it.copy(holding = holding) else it }
            )
        }
    }

    /**
     * Whether the folder called [name] in the one [at] is one to offer: not a hidden one, nor apps'
     * own at the top of the device's storage, which Android keeps them in.
     */
    private fun shows(name: String, at: String): Boolean =
        !name.startsWith(".") && !(at == root && name == "Android")

    /**
     * Where the first book is, if that's somewhere to choose from, as the books most likely go near
     * where they are; or else the top of the device's storage.
     */
    private fun firstFolder(): String {
        val folder = moving.firstOrNull()?.first()?.path?.let(::parentOf) ?: return root
        val top = topOf(folder) ?: return root
        return if (folder == top || folder.startsWith("$top/")) folder else root
    }

    /**
     * The top of [location]'s place: the device's storage, or where kendai starts on its server.
     */
    private fun topOf(location: String): String? {
        val serverId = serverIdOf(location) ?: return root
        return known[serverId]?.let { serverLocation(serverId, it.root) }
    }

    private fun placeOf(location: String): Place {
        val serverId = serverIdOf(location) ?: return Place.Device
        return Place.OnServer(serverId, known[serverId]?.name.orEmpty())
    }

    /** Whether the library looks in the folder at [open]. */
    private fun inLibrary(open: Crumb?): Boolean = open == null || held.includes(open.location)

    /** The folders from [top] down to [location], the top's name left for its place's. */
    private fun crumbsOf(location: String, top: String): List<Crumb> =
        location
            .removePrefix(top)
            .split('/')
            .filter { it.isNotEmpty() }
            .runningFold(Crumb("", top)) { crumb, name ->
                Crumb(name, join(crumb.location, name))
            }

    companion object {
        private const val FOLDER = "folder"

        fun factory(key: MoveBooks): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                MoveBooksViewModel(
                    books = {
                        val found =
                            container.library.shelvedAt(key.books.flatten()).associateBy { it.path }
                        key.books.map { paths ->
                            paths.mapNotNull(found::get).map {
                                JobBook(it.path, it.book.title, it.book.fingerprint, it.book.size)
                            }
                        }
                    },
                    copiesOf = { container.library.copiesOf(it).first() },
                    servers = container.servers.all,
                    tree = container.library.tree,
                    files = container.locations,
                    start = { books, change, servers ->
                        container.jobs.changeFiles(books, change, servers)
                    },
                    saved = createSavedStateHandle(),
                )
            }
        }
    }
}
