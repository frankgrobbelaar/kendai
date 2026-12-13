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
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.files.serverPathOf
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.FolderSuggestions
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.servers.Servers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A folder to choose: where it is, its name, and the books in it, or null while they're counted.
 */
@Immutable
data class FolderChoice(val location: String, val name: String, val count: BookCount?) {
    /** Whether it can be chosen, or opened: a folder without books has nothing to offer. */
    val holdsBooks: Boolean
        get() = count == null || count.books > 0
}

@Immutable
data class ChooseFoldersUiState(
    /** The server's name. */
    val server: String = "",
    /** The folders from the server's top down to the one open, by name. */
    val crumbs: List<String> = emptyList(),
    /** The folder open, if it holds books itself, to choose with all it holds. */
    val here: FolderChoice? = null,
    /** The folders in the one open, or null while they're listed. */
    val folders: List<FolderChoice>? = null,
    /** Where the folders chosen are. */
    val chosen: Set<String> = emptySet(),
    /** The server couldn't be reached, or the folder couldn't be listed. */
    val failed: Boolean = false,
    /** The folders chosen were added to the library: the chooser can close. */
    val added: Boolean = false,
    /** Where the library's folders on the server are, which are chosen already. */
    val held: Set<String> = emptySet(),
) {
    /** Whether the folder at [location] is chosen, itself or as part of one it's in. */
    fun ticked(location: String): Boolean = location in chosen || fixed(location)

    /**
     * Whether the folder at [location] can't be chosen or put back on its own: it's in the library
     * already, or in a folder that's chosen or in the library, which chooses it too.
     */
    fun fixed(location: String): Boolean =
        location in held || (chosen + held).any { location.startsWith("$it/") }
}

/**
 * Choosing which folders on a server join the library: the server's folders, a level at a time,
 * each with the books it holds, as kendai's own folder chooser shows them.
 */
class ChooseFoldersViewModel(
    private val serverId: String,
    private val servers: Servers,
    private val files: FileSystem,
    private val library: Library,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ChooseFoldersUiState())
    val state: StateFlow<ChooseFoldersUiState> = mutableState.asStateFlow()

    private val counter = FolderSuggestions(files, root = "")
    private var listing: Job? = null

    /** The server's top folder, as a location. */
    private var top = serverLocation(serverId, "/")

    init {
        mutableState.update { it.copy(chosen = saved.get<List<String>>(CHOSEN).orEmpty().toSet()) }
        viewModelScope.launch {
            val server = servers.find(serverId) ?: return@launch
            top = serverLocation(serverId, server.root)
            mutableState.update { it.copy(server = server.name) }
            list(saved[FOLDER] ?: top)
        }
        viewModelScope.launch {
            library.folders.collect { roots ->
                val held = roots.filterTo(mutableSetOf()) { serverIdOf(it) == serverId }
                mutableState.update { it.copy(held = held) }
            }
        }
    }

    /** Opens [location], one of the folders shown. */
    fun open(location: String) {
        list(location)
    }

    /** Up a folder; false at the server's top, where Back leaves the chooser. */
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

    /** Chooses the folder at [location], or puts it back. */
    fun toggle(location: String) {
        if (mutableState.value.fixed(location)) return
        val chosen = mutableState.value.chosen
        val now = if (location in chosen) chosen - location else chosen + location
        saved[CHOSEN] = ArrayList(now)
        mutableState.update { it.copy(chosen = now) }
    }

    /** Adds the folders chosen to the library, and looks through them. */
    fun add() {
        val chosen = mutableState.value.chosen.toList()
        if (chosen.isEmpty()) return
        viewModelScope.launch {
            library.addFolders(chosen)
            library.lookSoon(setOf(serverId))
            mutableState.update { it.copy(added = true) }
        }
    }

    private fun list(location: String) {
        saved[FOLDER] = location
        listing?.cancel()
        mutableState.update {
            it.copy(
                crumbs = crumbsOf(location, it.server),
                here = null,
                folders = null,
                failed = false,
            )
        }
        listing = viewModelScope.launch {
            val entries =
                try {
                    files.list(location).filterNot { it.name.startsWith(".") }
                } catch (_: FileSystemException) {
                    mutableState.update { it.copy(failed = true) }
                    return@launch
                }
            val books = entries.filter { !it.isFolder }.mapNotNull { BookFormat.of(it.name) }
            val name = mutableState.value.crumbs.lastOrNull().orEmpty()
            val here =
                if (books.isEmpty()) null
                else
                    FolderChoice(
                        location,
                        name,
                        BookCount(books.size, books.map { it.kind }.distinct().singleOrNull()),
                    )
            val folders =
                entries
                    .filter { it.isFolder }
                    .sortedBy { it.name.lowercase() }
                    .map { FolderChoice(it.path, it.name, null) }
            mutableState.update { it.copy(here = here, folders = folders) }
            // Counted one at a time, each shown as it's known.
            for (folder in folders) {
                val count = counter.count(folder.location)
                mutableState.update { state ->
                    state.copy(
                        folders =
                            state.folders?.map {
                                if (it.location == folder.location) it.copy(count = count) else it
                            }
                    )
                }
            }
        }
    }

    /** The names from the server's top down to [location], the top named after the server. */
    private fun crumbsOf(location: String, server: String): List<String> =
        listOf(server) + serverPathOf(location).split('/').filter { it.isNotEmpty() }

    companion object {
        private const val FOLDER = "folder"
        private const val CHOSEN = "chosen"

        fun factory(serverId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                ChooseFoldersViewModel(
                    serverId = serverId,
                    servers = container.servers,
                    files = container.locations,
                    library = container.library,
                    saved = createSavedStateHandle(),
                )
            }
        }
    }
}
