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
import io.github.frankgrobbelaar.kendai.library.meansOutOfReach
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.folders.FolderChoice
import io.github.frankgrobbelaar.kendai.ui.folders.Holding
import io.github.frankgrobbelaar.kendai.ui.folders.ListingFailure
import io.github.frankgrobbelaar.kendai.ui.folders.listingFailureOf
import io.github.frankgrobbelaar.kendai.ui.library.Place
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Move or copy, for the books with files at [paths], in the order they were chosen. */
@Serializable data class MoveBooks(val paths: List<String>) : NavKey

/** A folder on the way down to the one open: its [name], empty for its place's top, and where. */
@Immutable data class Crumb(val name: String, val location: String)

@Immutable
data class MoveBooksUiState(
    /** How many books there are to move or copy, once they're read. */
    val count: Int = 0,
    /** How much they hold. */
    val size: Long = 0,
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
    /** Whether every book is in the folder open already, so there's nothing to do there. */
    val here: Boolean = false,
    /** Whether the folder open is one of the library's, or in one, so the books stay in it. */
    val inLibrary: Boolean = true,
    /** The books were handed to a job: the screen can close. */
    val started: Boolean = false,
) {
    /** Whether the books can be moved or copied into the folder open. */
    val canStart: Boolean
        get() = count > 0 && folders != null && failure == null && !here && !started
}

/**
 * Move or copy, as on the design's board: [books] go into a folder chosen on the device or a
 * server, a level at a time through [files], each folder with the books it holds. [start] hands
 * them to a job. The device's storage starts at [root].
 */
class MoveBooksViewModel(
    books: suspend () -> List<JobBook>,
    servers: Flow<List<Server>>,
    roots: Flow<List<String>>,
    private val files: FileSystem,
    private val start: suspend (books: List<JobBook>, change: FileChange, servers: String) -> Unit,
    private val saved: SavedStateHandle,
    private val root: String = deviceStorageRoot(),
) : ViewModel() {
    private val mutableState = MutableStateFlow(MoveBooksUiState())
    val state: StateFlow<MoveBooksUiState> = mutableState.asStateFlow()

    /** The books to move or copy, once they're read. */
    private var moving: List<JobBook> = emptyList()

    /** Kendai's servers, by their ids. */
    private var known: Map<String, Server> = emptyMap()

    /** The library's folders. */
    private var held: List<String> = emptyList()

    private var listing: Job? = null
    private var starting = false

    init {
        viewModelScope.launch {
            moving = books()
            mutableState.update { it.copy(count = moving.size, size = moving.sumOf(JobBook::size)) }
            servers.collect { all ->
                known = all.associateBy { it.id }
                val places = listOf(Place.Device) + all.map { Place.OnServer(it.id, it.name) }
                mutableState.update { it.copy(places = places) }
                if (listing == null) list(saved[FOLDER] ?: firstFolder())
            }
        }
        viewModelScope.launch {
            roots.collect { folders ->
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
     * names the folder as the screen does ([named]).
     */
    fun start(copies: Boolean, named: String) {
        val state = mutableState.value
        val into = state.crumbs.lastOrNull()?.location
        if (!state.canStart || into == null || starting) return
        starting = true
        val reached =
            (moving.map { it.path } + into)
                .mapNotNull(::serverIdOf)
                .distinct()
                .mapNotNull { known[it]?.name }
                .joinToString(", ")
        viewModelScope.launch {
            start(moving, FileChange.Move(into, copies, named), reached)
            mutableState.update { it.copy(started = true) }
        }
    }

    private fun list(location: String) {
        saved[FOLDER] = location
        listing?.cancel()
        val top = topOf(location)
        mutableState.update {
            it.copy(
                place = placeOf(location),
                crumbs = if (top == null) emptyList() else crumbsOf(location, top),
                folders = null,
                failure = if (top == null) ListingFailure.Gone else null,
                here =
                    moving.isNotEmpty() && moving.all { book -> parentOf(book.path) == location },
                inLibrary = inLibrary(Crumb("", location)),
            )
        }
        listing = viewModelScope.launch {
            if (top == null) return@launch
            val folders =
                try {
                    files
                        .list(location)
                        .filter { it.isFolder && shows(it.name, at = location) }
                        .sortedBy { it.name.lowercase() }
                        .map { FolderChoice(it.path, it.name, Holding.Counting) }
                } catch (e: FileSystemException) {
                    mutableState.update { it.copy(failure = listingFailureOf(e)) }
                    return@launch
                }
            mutableState.update { it.copy(folders = folders) }
            count(folders, onServer = serverIdOf(location) != null)
        }
    }

    /**
     * Counts the books in [folders], one at a time, each shown as it's known. Once a server stops
     * answering, the rest aren't asked about, as each would wait out the timeout.
     */
    private suspend fun count(folders: List<FolderChoice>, onServer: Boolean) {
        val counter = FolderSuggestions(files, root = root, onServer = onServer)
        for (folder in folders) {
            val holding =
                try {
                    Holding.Books(counter.count(folder.location))
                } catch (e: FileSystemException) {
                    if (e.meansOutOfReach) {
                        show(Holding.Unknown) { it.holding == Holding.Counting }
                        return
                    }
                    Holding.Unknown
                }
            show(holding) { it.location == folder.location }
        }
    }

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
        val folder = moving.firstOrNull()?.path?.let(::parentOf) ?: return root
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

    /** Whether the folder at [open] is one of the library's, or in one. */
    private fun inLibrary(open: Crumb?): Boolean =
        open == null || held.any { open.location == it || open.location.startsWith("$it/") }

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
                        container.library.shelvedAt(key.paths).map {
                            JobBook(it.path, it.book.title, it.book.fingerprint, it.book.size)
                        }
                    },
                    servers = container.servers.all,
                    roots = container.library.folders,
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
