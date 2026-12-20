package io.github.frankgrobbelaar.kendai.ui.folders

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.pathWithin
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.files.serverPathOf
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.FolderChanges
import io.github.frankgrobbelaar.kendai.library.FolderSuggestions
import io.github.frankgrobbelaar.kendai.library.FolderTree
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.servers.Servers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** A folder to choose: where it is, its name, and what's known of the books in it. */
@Immutable
data class FolderChoice(val location: String, val name: String, val holding: Holding) {
    /** Whether it can be opened: a folder found to hold no books has nothing to offer. */
    val holdsBooks: Boolean
        get() = holding !is Holding.Books || holding.count.books > 0 || holding.count.atLeast
}

/** What's known of the books in a folder to choose. */
@Immutable
sealed interface Holding {
    /** They're being counted. */
    data object Counting : Holding

    /** The folder couldn't be looked in, so they couldn't be counted. */
    data object Unknown : Holding

    data class Books(val count: BookCount) : Holding
}

/** Why the folder open couldn't be listed, as the chooser puts it. */
@Immutable
sealed interface ListingFailure {
    /** The server didn't answer, or nothing it said could be read. */
    data object NoAnswer : ListingFailure

    /** The folder isn't on the server any more. */
    data object Missing : ListingFailure

    /** The SMB [share] the server's folders are in isn't on it any more. */
    data class ShareGone(val share: String) : ListingFailure

    /** The server keeps kendai out of the folder. */
    data object Locked : ListingFailure

    /**
     * The server turned kendai away as it's set up: its login, its key, the server's own, or a way
     * of connecting they have in common.
     */
    data object SetUp : ListingFailure

    /** The server isn't one of kendai's any more. */
    data object Gone : ListingFailure
}

/** How the chooser puts [e], an error listing a folder. */
internal fun listingFailureOf(e: FileSystemException): ListingFailure =
    when (e) {
        is FileSystemException.Unreachable,
        is FileSystemException.Unreadable,
        is FileSystemException.Unwritable -> ListingFailure.NoAnswer
        is FileSystemException.NotFound -> ListingFailure.Missing
        is FileSystemException.ShareMissing -> ListingFailure.ShareGone(e.share)
        is FileSystemException.AccessDenied -> ListingFailure.Locked
        is FileSystemException.AuthFailed,
        is FileSystemException.BadKey,
        is FileSystemException.SecurityKeyNeeded,
        is FileSystemException.GuestRefused,
        is FileSystemException.HostKeyUnknown,
        is FileSystemException.HostKeyChanged,
        is FileSystemException.Incompatible -> ListingFailure.SetUp
    }

/** Why a folder's tick is as it is, for TalkBack, where the tick alone doesn't say. */
enum class TickWhy {
    /** It's one of the library's folders. */
    InLibrary,

    /** It's in the library as part of one of the library's folders it's in. */
    InLibraryWithFolder,

    /** It's chosen as part of a folder it's in. */
    WithFolder,

    /** It's left out of the folder it's in. */
    LeftOut,

    /** It's left out as part of a folder it's in. */
    LeftOutWithFolder,
}

@Immutable
data class ChooseFoldersUiState(
    /** The server's name, or empty on the device ([onDevice]) or for a server that's gone. */
    val server: String = "",
    /** Whether the folders are the device's own, not a server's. */
    val onDevice: Boolean = false,
    /**
     * The folders from the top of the device or the server down to the one open, by name, but for
     * the top, which is named after the device or the server.
     */
    val crumbs: List<String> = emptyList(),
    /**
     * The folder open, if it holds books itself, to choose with all it holds: unnamed at a server's
     * top, which is named after the server, and never the device's top.
     */
    val here: FolderChoice? = null,
    /** The folders in the one open, or null while they're listed. */
    val folders: List<FolderChoice>? = null,
    /** Where the folders chosen to add to the library are. */
    val chosen: Set<String> = emptySet(),
    /** Where the folders to leave out of the library's, or of those chosen, are. */
    val leavingOut: Set<String> = emptySet(),
    /** Where the folders left out of the library's to put back are. */
    val puttingBack: Set<String> = emptySet(),
    /** Where the library's folders to take out of it are. */
    val takingOut: Set<String> = emptySet(),
    /** Why the folder open couldn't be listed, or null if nothing went wrong. */
    val failure: ListingFailure? = null,
    /** The changes were made: the chooser can close. */
    val saved: Boolean = false,
    /** Where the library's folders on the device or the server are, which are chosen already. */
    val held: Set<String> = emptySet(),
    /** Where the folders left out of the library's on the device or the server are. */
    val leftOut: Set<String> = emptySet(),
) {
    /**
     * The library's folders on the device or the server, and those left out of them, as the changes
     * make them.
     */
    val tree = FolderTree(held - takingOut + chosen, leftOut - puttingBack + leavingOut)

    /** Whether anything's changed, to save. */
    val changed: Boolean
        get() =
            chosen.isNotEmpty() ||
                leavingOut.isNotEmpty() ||
                puttingBack.isNotEmpty() ||
                takingOut.isNotEmpty()

    /** Whether the folder at [location] is ticked: in the library, as the changes make it. */
    fun ticked(location: String): Boolean = tree.includes(location)

    /** Why the folder at [location]'s tick is as it is, if the tick alone doesn't say. */
    fun whyOf(location: String): TickWhy? =
        when {
            location in held && location !in takingOut -> TickWhy.InLibrary
            location in chosen -> null
            ticked(location) ->
                if (tree.holderOf(location) in held) TickWhy.InLibraryWithFolder
                else TickWhy.WithFolder
            location in tree.leftOut -> TickWhy.LeftOut
            tree.leftOutAbove(location) -> TickWhy.LeftOutWithFolder
            else -> null
        }

    /**
     * Whether a folder inside the one at [location] is chosen, in the library or left out, so it
     * opens, to change it, even with no books to count.
     */
    fun decidedInside(location: String): Boolean =
        (tree.folders + tree.leftOut).any { it.startsWith("$location/") }

    /**
     * Ticks the folder at [location], unticked. One unticked just now is as it was before, with
     * what's inside it. One left out of the library's folders is put back, with what's left out
     * inside it. Any other is chosen, with everything in it but what's left out inside it. The
     * folders chosen inside it give way to it.
     */
    fun ticking(location: String): ChooseFoldersUiState {
        val inside = { path: String -> path.startsWith("$location/") }
        if (location in leavingOut || location in takingOut) {
            return copy(
                chosen = chosen.filterNotTo(mutableSetOf(), inside),
                leavingOut = leavingOut - location,
                takingOut = takingOut - location,
            )
        }
        val putBack =
            if (location !in leftOut) this
            else
                copy(
                    leavingOut = leavingOut.filterNotTo(mutableSetOf(), inside),
                    puttingBack = puttingBack + location + leftOut.filter(inside),
                )
        val changed = putBack.copy(chosen = chosen.filterNotTo(mutableSetOf(), inside))
        return if (changed.ticked(location)) changed
        else changed.copy(chosen = changed.chosen + location)
    }

    /**
     * Unticks the folder at [location], ticked: it's no longer chosen, it's taken out of the
     * library if it's one of the library's folders, and it's left out of the folder it's in if
     * that's still in, with everything in it, but for the library's other folders inside it.
     */
    fun unticking(location: String): ChooseFoldersUiState {
        val within = { path: String -> path == location || path.startsWith("$location/") }
        val changed =
            copy(
                chosen = chosen.filterNotTo(mutableSetOf(), within),
                leavingOut = leavingOut.filterNotTo(mutableSetOf()) { it.startsWith("$location/") },
                puttingBack = puttingBack.filterNotTo(mutableSetOf(), within),
                takingOut = if (location in held) takingOut + location else takingOut,
            )
        return if (changed.ticked(location)) {
            changed.copy(leavingOut = changed.leavingOut + location)
        } else {
            changed
        }
    }
}

/**
 * Choosing which folders on the device, or on the server with [serverId], join the library: its
 * folders, a level at a time, each with the books it holds, as kendai's own folder chooser shows
 * them. Saving makes the changes in the library, or, for the first run, hands them to it to make
 * with the rest it adds ([arrange]).
 */
class ChooseFoldersViewModel(
    private val serverId: String?,
    private val servers: Servers,
    private val files: FileSystem,
    private val library: Library,
    private val saved: SavedStateHandle,
    private val arrange: suspend (FolderChanges) -> Unit = library::arrange,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ChooseFoldersUiState(onDevice = serverId == null))
    val state: StateFlow<ChooseFoldersUiState> = mutableState.asStateFlow()

    private val counter = FolderSuggestions(files, root = "", onServer = serverId != null)

    /** Where the folder open is listed and counted, cancelled as another opens. */
    private var opened = folderScope()

    /** What identifies each folder in the one open, to count it from. */
    private var folderIds: Map<String, String> = emptyMap()

    /**
     * Known once the library's folders on the server and those left out of them are, to count by.
     */
    private val treeKnown = CompletableDeferred<Unit>()

    /** The top folder: the device's storage, or the server's, as a location. */
    private var top = serverId?.let { serverLocation(it, "/") } ?: library.storageRoot

    /** The device's Android folder, which the library doesn't look in, so isn't offered. */
    private val android = "${library.storageRoot}/Android".takeIf { serverId == null }

    init {
        mutableState.update {
            it.copy(
                chosen = restored(CHOSEN),
                leavingOut = restored(LEAVING_OUT),
                puttingBack = restored(PUTTING_BACK),
                takingOut = restored(TAKING_OUT),
            )
        }
        viewModelScope.launch {
            if (serverId != null) {
                val server = servers.find(serverId)
                if (server == null) {
                    mutableState.update { it.copy(failure = ListingFailure.Gone) }
                    return@launch
                }
                top = serverLocation(serverId, server.root)
                mutableState.update { it.copy(server = server.name) }
            }
            list(saved[FOLDER] ?: top)
        }
        viewModelScope.launch {
            library.tree.collect { tree ->
                val inPlace = { path: String -> serverIdOf(path) == serverId }
                mutableState.update {
                    it.copy(
                        held = tree.folders.filterTo(mutableSetOf(), inPlace),
                        leftOut = tree.leftOut.filterTo(mutableSetOf(), inPlace),
                    )
                }
                treeKnown.complete(Unit)
            }
        }
    }

    /** Opens [location], one of the folders shown. */
    fun open(location: String) {
        list(location)
    }

    /** Up a folder; false at the top, where Back leaves the chooser. */
    fun up(): Boolean {
        val open = saved.get<String>(FOLDER) ?: top
        if (open == top) return false
        list(parentOf(open))
        return true
    }

    /** Lists the folder that couldn't be listed again. */
    fun retry() {
        list(saved[FOLDER] ?: top)
    }

    /**
     * Ticks the folder at [location] or unticks it, with everything in it. A folder shown whose
     * count changes as what's left out inside it does, it or the folder open, is counted again.
     */
    fun toggle(location: String) {
        val before = mutableState.value
        val after = mutableState.updateAndGet {
            if (it.ticked(location)) it.unticking(location) else it.ticking(location)
        }
        saved[CHOSEN] = ArrayList(after.chosen)
        saved[LEAVING_OUT] = ArrayList(after.leavingOut)
        saved[PUTTING_BACK] = ArrayList(after.puttingBack)
        saved[TAKING_OUT] = ArrayList(after.takingOut)
        after.folders
            .orEmpty()
            .map { it.location }
            .filter { before.tree.within(it) != after.tree.within(it) }
            .forEach(::recount)
    }

    /**
     * Makes the changes: adds the folders chosen to the library, takes out its folders unticked,
     * leaves out those unticked inside its folders and puts back those ticked again, then looks
     * through them; or, for the first run, hands them to it ([arrange]).
     */
    fun save() {
        val state = mutableState.value
        if (!state.changed) return
        viewModelScope.launch {
            arrange(
                FolderChanges(state.chosen, state.leavingOut, state.puttingBack, state.takingOut)
            )
            mutableState.update { it.copy(saved = true) }
        }
    }

    /** The folders kept under [key] as kendai was closed behind the user's back, if it was. */
    private fun restored(key: String): Set<String> = saved.get<List<String>>(key).orEmpty().toSet()

    /** A scope for the next folder opened, within the screen's. */
    private fun folderScope(): CoroutineScope =
        CoroutineScope(viewModelScope.coroutineContext + Job(viewModelScope.coroutineContext.job))

    private fun list(location: String) {
        saved[FOLDER] = location
        opened.cancel()
        opened = folderScope()
        mutableState.update {
            it.copy(
                crumbs = crumbsOf(location),
                here = null,
                folders = null,
                failure = null,
            )
        }
        opened.launch {
            val (entries, ids) =
                try {
                    // In its turn among the counts, as the last folder's may still be asked for.
                    val entries =
                        counter.listAfresh(location).filterNot {
                            it.name.startsWith(".") || it.path == android
                        }
                    entries to idsOf(location, entries.filter { it.isFolder })
                } catch (e: FileSystemException) {
                    mutableState.update { it.copy(failure = listingFailureOf(e)) }
                    return@launch
                }
            val books = entries.filter { !it.isFolder }.mapNotNull { BookFormat.of(it.name) }
            val name = mutableState.value.crumbs.lastOrNull().orEmpty()
            // The top of the device's storage isn't offered itself: kendai names a folder by its
            // own name, and the top's is a number, as 0.
            val here =
                if (books.isEmpty() || serverId == null && location == top) null
                else
                    FolderChoice(
                        location,
                        name,
                        Holding.Books(
                            BookCount(books.size, books.map { it.kind }.distinct().singleOrNull())
                        ),
                    )
            val folders =
                entries
                    .filter { it.isFolder }
                    .sortedBy { it.name.lowercase() }
                    .map { FolderChoice(it.path, it.name, Holding.Counting) }
            folderIds = ids
            mutableState.update { it.copy(here = here, folders = folders) }
            treeKnown.await()
            count(folders, ids)
        }
    }

    /**
     * Counts the folder at [location] again, if it's shown, as what's left out inside it changed,
     * showing the count it had until then.
     */
    private fun recount(location: String) {
        if (mutableState.value.folders.orEmpty().none { it.location == location }) return
        opened.launch {
            val tree = mutableState.value.tree
            val holding =
                try {
                    Holding.Books(counter.count(location, folderIds[location], tree))
                } catch (_: FileSystemException) {
                    Holding.Unknown
                }
            // A count overtaken by the folder's being ticked or unticked again isn't shown.
            if (mutableState.value.tree.within(location) == tree.within(location)) {
                show(holding) { it.location == location }
            }
        }
    }

    /**
     * What identifies each of [folders], in the one at [location], to count it from: what its
     * listing says, or else its path from what identifies the folder it's in, which the server's
     * asked once, rather than once for each of them.
     */
    private suspend fun idsOf(location: String, folders: List<Entry>): Map<String, String> {
        val inside =
            if (folders.all { it.id != null }) ""
            else counter.idOf(location) ?: pathWithin(location)
        return folders.associate { it.path to (it.id ?: join(inside, it.name)) }
    }

    /**
     * Counts the books in [folders], known by their [ids], a few at once ([countEach]), each shown
     * as it's known, but for those in the folders left out inside them.
     */
    private suspend fun count(folders: List<FolderChoice>, ids: Map<String, String>) =
        countEach(
            folders,
            count = { counter.count(it.location, ids[it.location], mutableState.value.tree) },
            shows = ::show,
        )

    /** Shows the folders that match [which] holding [holding]. */
    private fun show(holding: Holding, which: (FolderChoice) -> Boolean) {
        mutableState.update { state ->
            state.copy(
                folders = state.folders?.map { if (which(it)) it.copy(holding = holding) else it }
            )
        }
    }

    /** The names of the folders from the top of the device or the server down to [location]. */
    private fun crumbsOf(location: String): List<String> {
        val path =
            if (serverId == null) location.removePrefix(library.storageRoot)
            else serverPathOf(location)
        return path.split('/').filter { it.isNotEmpty() }
    }

    companion object {
        private const val FOLDER = "folder"
        private const val CHOSEN = "chosen"
        private const val LEAVING_OUT = "leavingOut"
        private const val PUTTING_BACK = "puttingBack"
        private const val TAKING_OUT = "takingOut"

        /**
         * The chooser for the device's folders, or the server's with [serverId], making the changes
         * in the library, or, for the first run, handing them to [arrange].
         */
        fun factory(
            serverId: String?,
            arrange: (suspend (FolderChanges) -> Unit)? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                ChooseFoldersViewModel(
                    serverId = serverId,
                    servers = container.servers,
                    files = container.locations,
                    library = container.library,
                    saved = createSavedStateHandle(),
                    arrange = arrange ?: container.library::arrange,
                )
            }
        }
    }
}
