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
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.FetchedCopy
import io.github.frankgrobbelaar.kendai.books.failureOf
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
     * its [size] bytes, once its size is known; or [calledOff] from its notification, when the
     * reader goes back, as its own Cancel does, showing how far it got until it's gone.
     */
    data class Fetching(
        val title: String,
        val server: String = "",
        val done: Long = 0,
        val size: Long? = null,
        val calledOff: Boolean = false,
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

/**
 * Opens a book on a server. Its copy kept offline, or kept from before, opens at once, without
 * asking the server, so a book kept offline or opened lately opens even when its server is out of
 * reach: the library reads a file's fingerprint again whenever its size or date changes, so the
 * copy kept for the fingerprint it knows is the file as it was when it last looked. Otherwise the
 * book's fetched, saying how far it's got. A copy whose fingerprint isn't the one the library knows
 * is a file changed since it looked: it opens as the new book it is, as a changed file on the
 * device would, and the library is told ([onChanged]). The copy stays open, so it isn't dropped to
 * make room, until the reader is left.
 */
class ServerBookViewModel(
    private val book: ReadBook,
    private val fetched: FetchedBooks,
    /** The books kept offline. */
    private val offline: FetchedBooks,
    /** The server with an id, or null if there's none. */
    private val serverOf: suspend (String) -> Server?,
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /**
     * Told the server to look through again: its file changed since the library last did, or it
     * couldn't be reached, which a look finds too, so the library lists its books by their copies
     * on the device, if they have them, as it does for one it found out of reach itself.
     */
    private val onChanged: (serverId: String) -> Unit,
    /**
     * Completes the book a copy is of from the copy, before the reader opens it, if the library
     * knows it only in part, as there was too much of it to read on its server.
     */
    private val complete: suspend (FetchedCopy) -> Unit = {},
    /**
     * Told the book's file on its server was written again since its copy was kept, at the same
     * size and date, which a look, going by them, wouldn't notice: the library forgets the file, so
     * the look it's then told to take ([onChanged]) reads it again.
     */
    private val onRewritten: suspend () -> Unit = {},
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
        val kept =
            withContext(NonCancellable) {
                offline.kept(book.fingerprint, book.name)
                    ?: fetched.kept(book.fingerprint, book.name)
            }
        if (kept != null) {
            ready(kept)
            // Once it's open, asked of the server if it answers: the copy is read meanwhile.
            if (fetched.rewritten(book.path, kept)) {
                onRewritten()
                onChanged(serverId)
            }
            return
        }
        val server = serverOf(serverId) ?: return fail(FetchFailure.ServerGone, server = null)
        mutableState.update {
            ServerBookUiState.Fetching(title, server.name, look = it.look, eink = it.eink)
        }
        val fetchedCopy =
            try {
                fetched.fetch(book.path, book.fingerprint, ::fetching)
            } catch (_: FetchedBooks.CalledOff) {
                null
            } catch (e: FileSystemException) {
                return failFetching(failureOf(e))
            } catch (e: IOException) {
                return failFetching(failureOf(e))
            }
        if (fetchedCopy == null) {
            mutableState.update {
                (it as? ServerBookUiState.Fetching)?.copy(calledOff = true) ?: it
            }
        } else {
            if (fetchedCopy.fingerprint != book.fingerprint) onChanged(serverId)
            ready(fetchedCopy)
        }
    }

    /** Hands [copy] to the reader, unless the reader's been left meanwhile. */
    private suspend fun ready(copy: FetchedCopy) {
        if (!currentCoroutineContext().isActive) {
            copy.close()
            return
        }
        this.copy = copy
        complete(copy)
        val read =
            ReadBook(
                copy.fingerprint,
                copy.file.invariantSeparatorsPath,
                book.title,
                asBook = book.asBook,
            )
        mutableState.update { ServerBookUiState.Ready(read, it.look, it.eink) }
    }

    /** Says [why] the fetch failed, or that the server was removed meanwhile, if it was. */
    private suspend fun failFetching(why: FetchFailure) {
        val server = serverOf(serverId) ?: return fail(FetchFailure.ServerGone, server = null)
        if (why == FetchFailure.OutOfReach) onChanged(serverId)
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
                    offline = container.offline,
                    serverOf = container.servers::find,
                    settings = container.settings,
                    einkScreen = container.einkScreen,
                    onChanged = { container.library.lookSoon(setOf(it)) },
                    complete = { container.library.complete(it.fingerprint, it.file) },
                    onRewritten = {
                        container.library.filesChanged(
                            book.fingerprint,
                            from = book.path,
                            to = null,
                        )
                    },
                )
            }
        }
    }
}

/** How far through [size] bytes [done] is, in [steps]. */
internal fun stepOf(done: Long, size: Long, steps: Int): Long =
    if (size == 0L) steps.toLong() else done * steps / size

private const val HUNDREDTHS = 100
private const val TENTHS = 10

private fun ServerBookUiState.inLook(look: ReadingLook, eink: Boolean): ServerBookUiState =
    when (this) {
        is ServerBookUiState.Fetching -> copy(look = look, eink = eink)
        is ServerBookUiState.Ready -> copy(look = look, eink = eink)
        is ServerBookUiState.Failed -> copy(look = look, eink = eink)
    }
