package io.github.frankgrobbelaar.kendai.ui.sync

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
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.sync.KENDAI_FOLDER
import io.github.frankgrobbelaar.kendai.sync.syncNameIn
import io.github.frankgrobbelaar.kendai.ui.folders.ListingFailure
import io.github.frankgrobbelaar.kendai.ui.folders.listingFailureOf
import io.github.frankgrobbelaar.kendai.ui.move.Crumb
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * Choosing the folder sync goes through on the server with [serverId], opening at [folder] if it's
 * on that server, or else at its top.
 */
@Serializable data class ChooseSyncFolder(val serverId: String, val folder: String? = null) : NavKey

@Immutable
data class SyncFolderUiState(
    /** The server's name. */
    val server: String = "",
    /** The folders from the server's top down to the one open, which is last. */
    val crumbs: List<Crumb> = emptyList(),
    /**
     * The folders in the one open, each by its name and where it is, or null while they're listed.
     */
    val folders: List<Crumb>? = null,
    /** Why the folder open couldn't be listed, or null if nothing went wrong. */
    val failure: ListingFailure? = null,
    /** Whether kendai syncs through the folder open already, from another device. */
    val used: Boolean = false,
    /** Sync goes through the folder chosen from now on: the screen can close. */
    val chosen: Boolean = false,
) {
    /** Whether sync can go through the folder open. */
    val canChoose: Boolean
        get() = folders != null && failure == null && !chosen
}

/**
 * Choosing the folder sync goes through, on one server: its folders a level at a time, through
 * [files], from where kendai starts on it. [syncThrough] starts syncing through the one chosen.
 */
class SyncFolderViewModel(
    private val key: ChooseSyncFolder,
    find: suspend (serverId: String) -> Server?,
    private val files: FileSystem,
    private val syncThrough: suspend (folder: String) -> Unit,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SyncFolderUiState())
    val state: StateFlow<SyncFolderUiState> = mutableState.asStateFlow()

    /** Where kendai starts on the server, as a location. */
    private var top = serverLocation(key.serverId, "/")
    private var listing: Job? = null
    private var choosing = false

    init {
        viewModelScope.launch {
            val server = find(key.serverId)
            if (server == null) {
                mutableState.update { it.copy(failure = ListingFailure.Gone) }
                return@launch
            }
            top = serverLocation(server.id, server.root)
            mutableState.update { it.copy(server = server.name) }
            list(saved[FOLDER] ?: key.folder?.takeIf(::onTop) ?: top)
        }
    }

    /** Opens the folder at [location], one shown or one on the way down to it. */
    fun open(location: String) {
        list(location)
    }

    /** Up a folder; false at the server's top, where Back leaves. */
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

    /** Syncs through the folder open from now on. */
    fun choose() {
        val state = mutableState.value
        val folder = state.crumbs.lastOrNull()?.location
        if (!state.canChoose || folder == null || choosing) return
        choosing = true
        viewModelScope.launch {
            syncThrough(folder)
            mutableState.update { it.copy(chosen = true) }
        }
    }

    private fun list(location: String) {
        saved[FOLDER] = location
        listing?.cancel()
        mutableState.update {
            it.copy(crumbs = crumbsOf(location), folders = null, failure = null, used = false)
        }
        listing = viewModelScope.launch {
            val entries =
                try {
                    files.list(location)
                } catch (e: FileSystemException) {
                    mutableState.update { it.copy(failure = listingFailureOf(e)) }
                    return@launch
                }
            val listed = entries.filter { it.isFolder && !it.name.startsWith(".") }
            val used = listed.any { it.name == KENDAI_FOLDER } && holdsSyncFiles(location)
            // A kendai folder that holds sync files is sync's own: syncing through it would make
            // another inside. A folder of the user's own of that name is just a folder.
            val folders =
                listed
                    .filterNot { used && it.name == KENDAI_FOLDER }
                    .sortedBy { it.name.lowercase() }
                    .map { Crumb(it.name, it.path) }
            mutableState.update { it.copy(folders = folders, used = used) }
        }
    }

    /** Whether the kendai folder in the one at [location] holds sync files: another device's. */
    private suspend fun holdsSyncFiles(location: String): Boolean =
        try {
            files.list(join(location, KENDAI_FOLDER)).any { syncNameIn(it.name) != null }
        } catch (_: FileSystemException) {
            // Only a note: the folder can still be chosen.
            false
        }

    /** Whether [location] is where kendai starts on the server, or in it. */
    private fun onTop(location: String): Boolean = location == top || location.startsWith("$top/")

    /**
     * The folders from the server's top down to [location], the top's name left for the server's.
     */
    private fun crumbsOf(location: String): List<Crumb> =
        location
            .removePrefix(top)
            .split('/')
            .filter { it.isNotEmpty() }
            .runningFold(Crumb("", top)) { crumb, name -> Crumb(name, join(crumb.location, name)) }

    companion object {
        private const val FOLDER = "folder"

        fun factory(key: ChooseSyncFolder): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                SyncFolderViewModel(
                    key = key,
                    find = container.servers::find,
                    files = container.locations,
                    syncThrough = container.sync::syncThrough,
                    saved = createSavedStateHandle(),
                )
            }
        }
    }
}
