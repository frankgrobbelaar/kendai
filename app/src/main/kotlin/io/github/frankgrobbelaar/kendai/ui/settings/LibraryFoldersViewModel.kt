package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.files.isServerTop
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.HiddenFolder
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.NaturalOrder
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.FolderItem
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.library.itemOf
import io.github.frankgrobbelaar.kendai.ui.library.libraryFoldersOn
import io.github.frankgrobbelaar.kendai.ui.library.placeOf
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
    /** The folders hidden from the library, the device's first, then by name. */
    val hiddenFolders: List<HiddenFolderItem> = emptyList(),
    /**
     * The books hidden from the library, each with one of its files, the device's first, then by
     * title.
     */
    val hiddenBooks: List<BookItem> = emptyList(),
)

/** The library's [folders] on [place]. */
@Immutable data class PlaceFolders(val place: Place, val folders: List<FolderItem>)

/**
 * A folder at [path] hidden from the library: its [name], [where] it is, unless it's a server's top
 * folder, named after the server, and the books in it.
 */
@Immutable
data class HiddenFolderItem(
    val path: String,
    val name: String,
    val where: String?,
    val count: BookCount,
)

class LibraryFoldersViewModel(
    private val library: Library,
    servers: Servers,
    /** The books and folders hidden from the library. */
    private val states: BookStates,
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

    // What's hidden, each said to be where the servers say, as they're named now.
    private val hidden =
        combine(states.hiddenFolders, states.hiddenBooks, servers.all) { folders, books, servers ->
                folders.map { hiddenFolderOf(it, servers) }.sortedWith(HIDDEN_FOLDERS) to
                    books.map { hiddenBookOf(it, servers) }.sortedWith(HIDDEN_BOOKS)
            }
            .flowOn(compute)

    val state: StateFlow<LibraryFoldersUiState> =
        combine(folders, notOnDevice, hidden) { folders, notOnDevice, (hiddenFolders, hiddenBooks)
                ->
                folders.copy(
                    notOnDevice = notOnDevice,
                    hiddenFolders = hiddenFolders,
                    hiddenBooks = hiddenBooks,
                )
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

    /** Brings the folder at [path] back into the library, with the books in it. */
    fun unhideFolder(path: String) {
        viewModelScope.launch { states.unhideFolder(path) }
    }

    /** Brings the book with [fingerprint] back into the library, wherever its files are. */
    fun unhide(fingerprint: String) {
        viewModelScope.launch { states.unhide(fingerprint) }
    }

    /** [folder] as Settings lists it, said to be where the [servers] say. */
    private fun hiddenFolderOf(folder: HiddenFolder, servers: List<Server>): HiddenFolderItem {
        val top = isServerTop(folder.path)
        val server = servers.find { it.id == serverIdOf(folder.path) }
        return HiddenFolderItem(
            path = folder.path,
            name = if (top) server?.name.orEmpty() else nameOf(folder.path),
            where = if (top) null else placeOf(folder.path, servers),
            count = BookCount(folder.books, folder.kind),
        )
    }

    /** [book] as Settings lists it: its format and where it is, as on the design's board. */
    private fun hiddenBookOf(book: ShelvedBook, servers: List<Server>): BookItem {
        val where = placeOf(book.path, servers)
        return itemOf(book, library::coverOf, where)
            .copy(meta = "${book.book.format.label} · $where")
    }

    companion object {
        private const val STOP_AFTER_MILLIS = 5_000L

        /** The device's hidden folders first, then by where they are, then by name. */
        private val HIDDEN_FOLDERS =
            compareBy<HiddenFolderItem> { serverIdOf(it.path) != null }
                .thenBy(NaturalOrder) { it.where.orEmpty() }
                .thenBy(NaturalOrder) { it.name }

        /** The device's hidden books first, then by where they are, then by title. */
        private val HIDDEN_BOOKS =
            compareBy<BookItem> { serverIdOf(it.path) != null }
                .thenBy(NaturalOrder) { it.where.orEmpty() }
                .thenBy(NaturalOrder) { it.title }

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                LibraryFoldersViewModel(container.library, container.servers, container.states)
            }
        }
    }
}
