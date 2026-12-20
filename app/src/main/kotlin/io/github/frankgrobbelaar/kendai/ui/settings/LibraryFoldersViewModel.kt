package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.files.isServerTop
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.FolderChanges
import io.github.frankgrobbelaar.kendai.library.HiddenFolder
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.NaturalOrder
import io.github.frankgrobbelaar.kendai.library.RemovedFolder
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.FolderItem
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.library.folderNameOf
import io.github.frankgrobbelaar.kendai.ui.library.itemOf
import io.github.frankgrobbelaar.kendai.ui.library.libraryFoldersOn
import io.github.frankgrobbelaar.kendai.ui.library.placesOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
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
    /** The folder just taken out of the library, which Undo puts back; null for none. */
    val removed: RemovedItem? = null,
)

/**
 * A folder at [path] just taken out of the library, by its [name]: the [id]th the screen took out,
 * as the same folder can be taken out again, added back between, each time for Undo of its own.
 */
@Immutable data class RemovedItem(val path: String, val name: String, val id: Int = 0)

/**
 * The library's [folders] on [place], which of them are [hidden], and the folders [leftOut] of
 * each, by its path.
 */
@Immutable
data class PlaceFolders(
    val place: Place,
    val folders: List<FolderItem>,
    val hidden: Set<String> = emptySet(),
    val leftOut: Map<String, List<LeftOutItem>> = emptyMap(),
)

/**
 * A folder at [path] left out of one of the library's: its [name], and the folder it's [inside].
 */
@Immutable data class LeftOutItem(val path: String, val name: String, val inside: String)

/**
 * A folder at [path] hidden from the library: its [name], [where] it is, unless it's a server's top
 * folder, named after the server, or on a server that's gone, and the books in it.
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
    /** What the device is called, as what's hidden at the top of its storage says where it is. */
    private val device: String,
    /** Where the device's storage starts, as Android has it. */
    private val storageRoot: String,
    compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val notOnDevice = MutableStateFlow(false)

    /** The folder just taken out, with what went with it once it's gone. */
    private val removal = MutableStateFlow<Removal?>(null)

    /** How many folders the screen's taken out. */
    private var removals = 0

    private class Removal(val item: RemovedItem, val folder: Deferred<RemovedFolder>)

    // A section for each place with folders, saying which are hidden, as they show no books, with
    // the folders left out of each, and every server to add one to, each named as it is now.
    private val folders =
        combine(
                library.shelved,
                library.folders,
                servers.all,
                states.hiddenFolderPaths,
                library.leftOut,
            ) { shelved, roots, servers, hidden, leftOut ->
                LibraryFoldersUiState(
                    places =
                        placesOf(roots, servers).map { place ->
                            val folders = libraryFoldersOn(shelved, roots, place)
                            PlaceFolders(
                                place,
                                folders,
                                hidden =
                                    folders
                                        .map { it.path }
                                        .filterTo(mutableSetOf()) { root ->
                                            hidden.any { root == it || root.startsWith("$it/") }
                                        },
                                leftOut = leftOutOf(leftOut, roots, place),
                            )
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
        combine(folders, notOnDevice, hidden, removal) {
                folders,
                notOnDevice,
                (hiddenFolders, hiddenBooks),
                removal ->
                folders.copy(
                    notOnDevice = notOnDevice,
                    hiddenFolders = hiddenFolders,
                    hiddenBooks = hiddenBooks,
                    removed = removal?.item,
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

    /**
     * Takes [path] out of the library; its files stay where they are. Until [forgetRemoved], [undo]
     * puts it back, and the folder taken out before it is let go. Taken out and put back in the
     * library's own scope, so either's done however soon the screen closes, and letting go never
     * waits for a folder that was never taken out.
     */
    fun remove(path: String) {
        notOnDevice.update { false }
        val name =
            state.value.places.orEmpty().flatMap { it.folders }.find { it.path == path }?.name
                ?: nameOf(path)
        val removed = Removal(RemovedItem(path, name, ++removals), library.removeFolderSoon(path))
        removal.getAndUpdate { removed }?.let(::letGo)
    }

    /** Puts the folder just taken out back in the library, as it was. */
    fun undo() {
        val undone = removal.getAndUpdate { null } ?: return
        library.putBackSoon(undone.folder)
    }

    /**
     * Lets the folder taken out the [id]th go, as Undo is no longer offered for it, if it's still
     * the one just taken out: one taken out since, whose Undo is offered, stays as it is.
     */
    fun forgetRemoved(id: Int) {
        val now = removal.value ?: return
        if (now.item.id == id && removal.compareAndSet(now, null)) letGo(now)
    }

    /** Lets the folder just taken out go as the screen closes, as Undo isn't offered after. */
    override fun onCleared() {
        removal.value?.let(::letGo)
    }

    /** Lets the folder [removal] took out go, freeing the room of its books kept offline. */
    private fun letGo(removal: Removal) {
        library.letGo(removal.folder)
    }

    /** Puts the folder left out at [path] back into the library, to be looked through. */
    fun putBack(path: String) {
        viewModelScope.launch { library.arrange(FolderChanges(putBack = setOf(path))) }
    }

    /** Brings the folder at [path] back into the library, with the books in it. */
    fun unhideFolder(path: String) {
        viewModelScope.launch { states.unhideFolder(path) }
    }

    /** Brings the book with [fingerprint] back into the library, wherever its files are. */
    fun unhide(fingerprint: String) {
        viewModelScope.launch { states.unhide(fingerprint) }
    }

    /**
     * The folders [leftOut] of the library's folders [roots] on [place], by the path of the one
     * each is left out of, the nearest it's in, in order.
     */
    private fun leftOutOf(
        leftOut: List<String>,
        roots: List<String>,
        place: Place,
    ): Map<String, List<LeftOutItem>> =
        leftOut
            .filter { serverIdOf(it) == place.serverId }
            .mapNotNull { path ->
                val root =
                    roots.filter { path.startsWith("$it/") }.maxByOrNull { it.length }
                        ?: return@mapNotNull null
                // A server's top folder is named after the server.
                val above = parentOf(path)
                val inside =
                    if (place is Place.OnServer && isServerTop(above)) place.name else nameOf(above)
                root to LeftOutItem(path, nameOf(path), inside)
            }
            .sortedWith(compareBy(NaturalOrder) { it.second.path })
            .groupBy({ it.first }, { it.second })

    /** [folder] as Settings lists it, said to be where the [servers] say. */
    private fun hiddenFolderOf(folder: HiddenFolder, servers: List<Server>): HiddenFolderItem {
        val top = isServerTop(folder.path)
        val server = servers.find { it.id == serverIdOf(folder.path) }
        return HiddenFolderItem(
            path = folder.path,
            name = if (top) server?.name.orEmpty() else nameOf(folder.path),
            where = if (top) null else whereOf(folder.path, servers),
            count = BookCount(folder.books, folder.kind),
        )
    }

    /** [book] as Settings lists it: its format and where it is, as on the design's board. */
    private fun hiddenBookOf(book: ShelvedBook, servers: List<Server>): BookItem {
        val where = whereOf(book.path, servers)
        return itemOf(book, library::coverOf, where)
            .copy(meta = listOfNotNull(book.book.format.label, where).joinToString(" · "))
    }

    /**
     * Where [path] is, as Settings says it: the server it's on, or the folder it's in on the
     * device, the device itself at the top of its storage; null on a server that's gone.
     */
    private fun whereOf(path: String, servers: List<Server>): String? {
        val serverId = serverIdOf(path)
        return when {
            serverId != null -> servers.find { it.id == serverId }?.name
            parentOf(path) == storageRoot -> device
            else -> folderNameOf(path)
        }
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
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                LibraryFoldersViewModel(
                    library = container.library,
                    servers = container.servers,
                    states = container.states,
                    device = application.getString(R.string.library_device),
                    storageRoot = deviceStorageRoot(),
                )
            }
        }
    }
}
