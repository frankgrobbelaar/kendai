package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.FetchedCopy
import io.github.frankgrobbelaar.kendai.books.NoRoom
import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A book on a server opening, in the reading [look], so a dark page doesn't flash light: on its
 * way, its copy ready to read, or why it couldn't be fetched.
 */
@Immutable
sealed interface ServerBookUiState {
    val look: ReadingLook
    val eink: Boolean

    /**
     * The book, by the [title] its reader shows, on its way from its [server], by name: [done] of
     * its [size] bytes, once its size is known.
     */
    data class Fetching(
        val title: String,
        val server: String = "",
        val done: Long = 0,
        val size: Long? = null,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : ServerBookUiState

    /** The book's copy on the phone, to read as a book on the device is. */
    data class Ready(
        val book: ReadBook,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : ServerBookUiState

    /**
     * The book, by its [title], couldn't be fetched from [server], none if it's no longer one of
     * kendai's: [why], naming its file, [name].
     */
    data class Failed(
        val why: FetchFailure,
        val title: String,
        val name: String,
        val server: Server?,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : ServerBookUiState
}

/** Why a server's book couldn't be fetched. */
enum class FetchFailure {
    /** The server didn't answer, or stopped answering, or its connection kept dropping. */
    OutOfReach,

    /** The server says the file isn't there. */
    Gone,

    /** The server isn't one of kendai's any more. */
    ServerGone,
    LoginRefused,

    /** The server doesn't let guests in. */
    GuestRefused,

    /** Kendai can't open the private key. */
    BadKey,

    /** The private key signs only with a security key plugged in, which kendai can't ask for. */
    SecurityKey,

    /** Kendai and the server have no way of connecting in common. */
    Incompatible,

    /** The SMB share the server's books are on isn't there any more. */
    ShareMissing,

    /** The server's key isn't the one trusted. */
    KeyChanged,

    /** The server's key was never checked. */
    KeyUnknown,

    /** The server won't let this login open the book. */
    Locked,

    /** The server couldn't read the file. */
    Unreadable,

    /** There's no room for the book on the phone. */
    NoRoom,
}

/**
 * Opens a book on a server. Its copy kept from before opens at once, without asking the server, so
 * a book opened lately opens even when its server is out of reach: the library reads a file's
 * fingerprint again whenever its size or date changes, so the copy kept for the fingerprint it
 * knows is the file as it was when it last looked. Otherwise the book's fetched, saying how far
 * it's got. A copy whose fingerprint isn't the one the library knows is a file changed since it
 * looked: it opens as the new book it is, as a changed file on the device would, and the library is
 * told ([onChanged]). The copy stays open, so it isn't dropped to make room, until the reader is
 * left.
 */
class ServerBookViewModel(
    private val book: ReadBook,
    private val fetched: FetchedBooks,
    /** The server with an id, or null if there's none. */
    private val serverOf: suspend (String) -> Server?,
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /** Told the server whose file changed since the library last looked through it. */
    private val onChanged: (serverId: String) -> Unit,
) : ViewModel() {
    private val serverId = checkNotNull(serverIdOf(book.path)) { "${book.path} isn't on a server" }

    /** The title the book's reader shows, so it stays put as the reader takes over. */
    private val title =
        if (book.isGuide) BookDetails.titleFromName(book.name) else book.title.ifBlank { book.name }

    private val mutableState =
        MutableStateFlow<ServerBookUiState>(ServerBookUiState.Fetching(title))
    val state: StateFlow<ServerBookUiState> = mutableState.asStateFlow()

    private var copy: FetchedCopy? = null
    private var opening: Job? = null

    init {
        viewModelScope.launch {
            settings.choices.collect { choices ->
                val eink = choices.einkMode.isOn(einkScreen)
                mutableState.update { it.inLook(choices.reading, eink) }
            }
        }
        opening = viewModelScope.launch { open() }
    }

    /** Fetches the book again, after it couldn't be fetched. */
    fun retry() {
        if (opening?.isActive == true) return
        mutableState.update { ServerBookUiState.Fetching(title, look = it.look, eink = it.eink) }
        opening = viewModelScope.launch { open() }
    }

    override fun onCleared() {
        copy?.close()
    }

    private suspend fun open() {
        // Opened even if the reader is left meanwhile, so it can be closed again.
        val kept = withContext(NonCancellable) { fetched.kept(book.fingerprint) }
        if (kept != null) return ready(kept)
        val server = serverOf(serverId) ?: return fail(FetchFailure.ServerGone, server = null)
        mutableState.update {
            ServerBookUiState.Fetching(title, server.name, look = it.look, eink = it.eink)
        }
        val fetchedCopy =
            try {
                fetched.fetch(book.path, ::fetching)
            } catch (e: FileSystemException) {
                return failFetching(failureOf(e))
            } catch (e: IOException) {
                return failFetching(failureOf(e))
            }
        if (fetchedCopy.fingerprint != book.fingerprint) onChanged(serverId)
        ready(fetchedCopy)
    }

    /** Hands [copy] to the reader, unless the reader's been left meanwhile. */
    private suspend fun ready(copy: FetchedCopy) {
        if (!currentCoroutineContext().isActive) {
            copy.close()
            return
        }
        this.copy = copy
        val read = ReadBook(copy.fingerprint, copy.file.invariantSeparatorsPath, book.title)
        mutableState.update { ServerBookUiState.Ready(read, it.look, it.eink) }
    }

    /** Says [why] the fetch failed, or that the server was removed meanwhile, if it was. */
    private suspend fun failFetching(why: FetchFailure) {
        val server = serverOf(serverId) ?: return fail(FetchFailure.ServerGone, server = null)
        fail(why, server)
    }

    private fun fail(why: FetchFailure, server: Server?) {
        mutableState.update {
            ServerBookUiState.Failed(why, title, book.name, server, it.look, it.eink)
        }
    }

    /**
     * Shows how far the fetch has got, to a hundredth, or to a tenth in e-ink mode, where the line
     * showing it redraws the screen each time it moves.
     */
    private fun fetching(done: Long, size: Long) {
        mutableState.update { state ->
            if (state !is ServerBookUiState.Fetching) return@update state
            val steps = if (state.eink) TENTHS else HUNDREDTHS
            val same =
                state.size == size && stepOf(state.done, size, steps) == stepOf(done, size, steps)
            if (same) state else state.copy(done = done, size = size)
        }
    }

    companion object {
        fun factory(book: ReadBook) = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                ServerBookViewModel(
                    book = book,
                    fetched = container.fetched,
                    serverOf = container.servers::find,
                    settings = container.settings,
                    einkScreen = container.einkScreen,
                    onChanged = { container.library.lookSoon(setOf(it)) },
                )
            }
        }
    }
}

/** How far through [size] bytes [done] is, in [steps]. */
private fun stepOf(done: Long, size: Long, steps: Int): Long =
    if (size == 0L) steps.toLong() else done * steps / size

private const val HUNDREDTHS = 100
private const val TENTHS = 10

private fun ServerBookUiState.inLook(look: ReadingLook, eink: Boolean): ServerBookUiState =
    when (this) {
        is ServerBookUiState.Fetching -> copy(look = look, eink = eink)
        is ServerBookUiState.Ready -> copy(look = look, eink = eink)
        is ServerBookUiState.Failed -> copy(look = look, eink = eink)
    }

/** What [e], fetching a book, says went wrong. */
private fun failureOf(e: FileSystemException): FetchFailure =
    when (e) {
        is FileSystemException.Unreachable -> FetchFailure.OutOfReach
        is FileSystemException.NotFound -> FetchFailure.Gone
        is FileSystemException.AuthFailed -> FetchFailure.LoginRefused
        is FileSystemException.GuestRefused -> FetchFailure.GuestRefused
        is FileSystemException.BadKey -> FetchFailure.BadKey
        is FileSystemException.SecurityKeyNeeded -> FetchFailure.SecurityKey
        is FileSystemException.Incompatible -> FetchFailure.Incompatible
        is FileSystemException.ShareMissing -> FetchFailure.ShareMissing
        is FileSystemException.HostKeyChanged -> FetchFailure.KeyChanged
        is FileSystemException.HostKeyUnknown -> FetchFailure.KeyUnknown
        is FileSystemException.AccessDenied -> FetchFailure.Locked
        is FileSystemException.Unreadable -> FetchFailure.Unreadable
    }

/**
 * What [e], reading the book from its server, says went wrong: the connection kept dropping, the
 * phone has no room for it, or the server couldn't read it.
 */
private fun failureOf(e: IOException): FetchFailure =
    when (e) {
        is ConnectionLost -> FetchFailure.OutOfReach
        is NoRoom -> FetchFailure.NoRoom
        else -> FetchFailure.Unreadable
    }
