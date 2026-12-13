package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.ui.library.FolderItem
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.library.libraryFoldersOn
import io.github.frankgrobbelaar.kendai.ui.library.placesOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class LibraryFoldersUiState(
    /** The library's folders, a section for each place they're on, or null until they're read. */
    val places: List<PlaceFolders>? = null,
    /** Every server, as Add a folder offers them, each named as it is now. */
    val servers: List<Place.OnServer> = emptyList(),
    /** Whether the folder just picked turned out not to be on the device. */
    val notOnDevice: Boolean = false,
)

/** The library's [folders] on [place]. */
@Immutable data class PlaceFolders(val place: Place, val folders: List<FolderItem>)

class LibraryFoldersViewModel(
    private val library: Library,
    servers: Servers,
    compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val notOnDevice = MutableStateFlow(false)

    // A section for each place with folders, and every server to add one to, each named as it is
    // now.
    private val folders =
        combine(library.shelved, library.folders, servers.all) { shelved, roots, servers ->
                LibraryFoldersUiState(
                    places =
                        placesOf(roots, servers).map {
                            PlaceFolders(it, libraryFoldersOn(shelved, roots, it))
                        },
                    servers = servers.map { Place.OnServer(it.id, it.name) },
                )
            }
            .flowOn(compute)

    val state: StateFlow<LibraryFoldersUiState> =
        combine(folders, notOnDevice) { folders, notOnDevice ->
                folders.copy(notOnDevice = notOnDevice)
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS),
                LibraryFoldersUiState(),
            )

    /** Adds a folder picked with Android's picker; null for one that isn't on the device. */
    fun add(path: String?) {
        notOnDevice.value = path == null
        if (path == null) return
        viewModelScope.launch {
            library.addFolders(listOf(path))
            library.lookSoon()
        }
    }

    /** Takes [path] out of the library; its files stay where they are. */
    fun remove(path: String) {
        notOnDevice.update { false }
        viewModelScope.launch { library.removeFolder(path) }
    }

    companion object {
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                LibraryFoldersViewModel(container.library, container.servers)
            }
        }
    }
}
