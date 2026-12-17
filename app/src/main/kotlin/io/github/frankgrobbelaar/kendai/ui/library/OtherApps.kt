package io.github.frankgrobbelaar.kendai.ui.library

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.FetchedCopy
import io.github.frankgrobbelaar.kendai.books.failureOf
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.mediaType
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.reader.RETRIED
import io.github.frankgrobbelaar.kendai.ui.reader.stepOf
import io.github.frankgrobbelaar.kendai.ui.reader.wordsFor
import java.io.File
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

/** How a book's file is handed to another app: sent by Share, or opened by Open with. */
enum class HandOver {
    Share,
    OpenWith,
}

/** A book's file on this phone, to hand another app, in [format], if its name says one. */
@Immutable
data class Handed(val file: File, val format: BookFormat?) {
    /** What it is, as the other app is told. */
    val type: String
        get() = format?.mediaType ?: ANY_FILE
}

/** The books chosen, on their way to another app, for Share and Open with. */
@Immutable
sealed interface Handing {
    /** Nothing's being handed over. */
    data object Idle : Handing

    /**
     * The book [title] coming from the server called [server], the [book]th of [books] fetched for
     * the app: [done] of its [size] bytes, once its size is known. In e-ink, how far it's got is
     * shown a tenth at a time, so the screen isn't redrawn over and over.
     */
    data class Fetching(
        val title: String,
        val server: String,
        val book: Int,
        val books: Int,
        val done: Long = 0,
        val size: Long? = null,
        val eink: Boolean = false,
    ) : Handing

    /** The [files] are on the phone, for another app to be handed as [how] says. */
    data class Ready(val how: HandOver, val files: List<Handed>) : Handing

    /**
     * The book file [name] couldn't be fetched from [server], none if it's no longer one of
     * kendai's, [why].
     */
    data class Failed(val why: FetchFailure, val name: String, val server: Server?) : Handing
}

/**
 * Hands books' files to other apps, as Share and Open with do: a file of each book on this device,
 * or else its copy kept offline or fetched before, or else one fetched from its server for it,
 * saying how far it's got, which can be cancelled. Like the reader's, the fetch is for now, while
 * the library waits for it, not a job: Android's share sheet, or the app opening the book, is what
 * the user's waiting for. The copies are held open, so none is dropped to make room, until the
 * other app has been asked to take them; they're kept in the cache with the books opened from
 * servers, whose room the oldest give up.
 */
class OtherAppsViewModel(
    private val fetched: FetchedBooks,
    /** The books kept offline. */
    private val offline: FetchedBooks,
    /** The server with an id, or null if there's none. */
    private val serverOf: suspend (String) -> Server?,
) : ViewModel() {
    private val mutableState = MutableStateFlow<Handing>(Handing.Idle)
    val state: StateFlow<Handing> = mutableState.asStateFlow()

    private var handing: Job? = null

    /** What was asked for last, to ask for again with Try again. */
    private var asked: Asked? = null

    /** The copies held open for the files handed over, until the app's been asked to take them. */
    private val copies = mutableListOf<FetchedCopy>()

    /**
     * Shares a file of each of the [books], each by its files, the one chosen first, as [handedOf]
     * picks it; fetched in tenths in [eink].
     */
    fun share(books: List<List<BookItem>>, eink: Boolean = false) =
        start(Asked(HandOver.Share, books, eink))

    /** Opens a file of [book], by its files, in another app, as [share] picks it. */
    fun openWith(book: List<BookItem>, eink: Boolean = false) =
        start(Asked(HandOver.OpenWith, listOf(book), eink))

    /** Asks again for what couldn't be fetched. */
    fun retry() {
        asked?.let(::start)
    }

    /** Stops fetching, or saying why a book couldn't be fetched. */
    fun cancel() {
        handing?.cancel()
        handing = null
        asked = null
        letGo()
    }

    /** The other app's been asked to take the files: their copies can go when room's needed. */
    fun handedOver() {
        asked = null
        letGo()
    }

    override fun onCleared() {
        copies.forEach(FetchedCopy::close)
    }

    private fun letGo() {
        copies.forEach(FetchedCopy::close)
        copies.clear()
        mutableState.value = Handing.Idle
    }

    private fun start(asked: Asked) {
        if (asked.books.isEmpty()) return
        handing?.cancel()
        letGo()
        this.asked = asked
        handing = viewModelScope.launch { hand(asked) }
    }

    /**
     * Finds a file on this phone for each book [asked] for, fetching those it must, one at a time,
     * and once they're all here, has them handed over. The copies opened on the way are closed
     * again if it doesn't get that far.
     */
    private suspend fun hand(asked: Asked) {
        val held = mutableListOf<FetchedCopy>()
        var ready = false
        try {
            val chosen = asked.books.map(::handedOf)
            val found = chosen.map { book -> onPhone(book, held) }.toMutableList()
            val missing = chosen.indices.filter { found[it] == null }
            for ((number, i) in missing.withIndex()) {
                found[i] = fetch(chosen[i], number + 1, missing.size, asked.eink, held) ?: return
            }
            // Cancelled as the last of them was found on the phone, nothing's handed over.
            if (!currentCoroutineContext().isActive) return
            copies += held
            ready = true
            val files = found.filterNotNull().map { Handed(it, BookFormat.of(it.name)) }
            mutableState.value = Handing.Ready(asked.how, files)
        } finally {
            if (!ready) held.forEach(FetchedCopy::close)
        }
    }

    /**
     * The file of [book] on this phone: the book's own, on the device, or its copy kept offline or
     * fetched before, held open in [held]; null if it must be fetched.
     */
    private suspend fun onPhone(book: BookItem, held: MutableList<FetchedCopy>): File? {
        if (serverIdOf(book.path) == null) return File(book.path)
        // Held even if the library stops waiting meanwhile, so it's closed again.
        val kept =
            withContext(NonCancellable) {
                (offline.kept(book.fingerprint) ?: fetched.kept(book.fingerprint))?.also(held::add)
            }
        return kept?.file
    }

    /**
     * Fetches [book] from its server, the [number]th of [count], held open in [held]: its copy, or
     * null once it's said why it couldn't be fetched.
     */
    private suspend fun fetch(
        book: BookItem,
        number: Int,
        count: Int,
        eink: Boolean,
        held: MutableList<FetchedCopy>,
    ): File? {
        val serverId = serverIdOf(book.path) ?: return File(book.path)
        val server = serverOf(serverId) ?: return fail(FetchFailure.ServerGone, book, server = null)
        mutableState.value = Handing.Fetching(book.title, server.name, number, count, eink = eink)
        val why =
            try {
                val copy = fetched.fetch(book.path, ::fetching)
                held += copy
                return copy.file
            } catch (e: FileSystemException) {
                failureOf(e)
            } catch (e: IOException) {
                failureOf(e)
            }
        return fail(why, book, server)
    }

    /** Says why [book]'s file couldn't be fetched from [server]: null, for no file. */
    private fun fail(why: FetchFailure, book: BookItem, server: Server?): File? {
        mutableState.value = Handing.Failed(why, nameOf(book.path), server)
        return null
    }

    /**
     * Shows how far the fetch has got, to a hundredth, or to a tenth in e-ink, where the line
     * showing it redraws the screen each time it moves.
     */
    private fun fetching(done: Long, size: Long) {
        mutableState.update { state ->
            if (state !is Handing.Fetching) return@update state
            val steps = if (state.eink) TENTHS else HUNDREDTHS
            val same =
                state.size == size && stepOf(state.done, size, steps) == stepOf(done, size, steps)
            if (same) state else state.copy(done = done, size = size)
        }
    }

    /** What was asked for: [books], each by its files, handed over [how]. */
    private class Asked(val how: HandOver, val books: List<List<BookItem>>, val eink: Boolean)

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                OtherAppsViewModel(
                    fetched = container.fetched,
                    offline = container.offline,
                    serverOf = container.servers::find,
                )
            }
        }
    }
}

/**
 * Which of a book's [files], the one chosen first, another app is handed: the first on this device,
 * which needs no fetching, or else the first.
 */
internal fun handedOf(files: List<BookItem>): BookItem =
    files.firstOrNull { serverIdOf(it.path) == null } ?: files.first()

/**
 * The type files of these [types] are together: theirs, if they share one; else the kind they
 * share, of any subtype, as a PDF and an EPUB are both applications; else any type at all.
 */
internal fun typeOfAll(types: List<String>): String {
    val distinct = types.distinct()
    if (distinct.size == 1) return distinct.single()
    val kinds = distinct.map { it.substringBefore('/') }.distinct()
    return "${kinds.singleOrNull() ?: "*"}/*"
}

/**
 * The books chosen on their way to another app, as [state] says: how far a book fetched for it has
 * got, with Cancel ([onCancel]); why one couldn't be, with Try again ([onRetry]) where that might
 * help; and once they're all on the phone, Android's share sheet, or the app that opens the book,
 * after which [onHandedOver] is told.
 */
@Composable
internal fun HandingOver(
    state: Handing,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onHandedOver: () -> Unit,
) {
    when (state) {
        Handing.Idle -> Unit
        is Handing.Fetching -> FetchingDialog(state, onCancel)
        is Handing.Failed -> NotFetchedDialog(state, onClose = onCancel, onRetry = onRetry)
        is Handing.Ready -> {
            val context = LocalContext.current
            val handed by rememberUpdatedState(onHandedOver)
            LaunchedEffect(state) {
                handOver(context, state.how, state.files)
                handed()
            }
        }
    }
}

/** How far a book fetched for another app has got, with Cancel ([onCancel]). */
@Composable
private fun FetchingDialog(state: Handing.Fetching, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    KendaiDialog(
        title = state.title,
        onDismiss = onCancel,
        buttons = { LinkButton(text = stringResource(R.string.cancel), onClick = onCancel) },
    ) {
        Text(
            text = stringResource(R.string.fetch_getting, state.server),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (state.books > 1) {
            Text(
                text = stringResource(R.string.hand_book_of, state.book, state.books),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        val size = state.size
        if (size != null) {
            val fraction = if (size == 0L) 1f else state.done.toFloat() / size
            // Not a live region: the bytes change all the time.
            Text(
                text =
                    stringResource(
                        R.string.fetch_progress,
                        sizeLabel(state.done),
                        sizeLabel(size),
                        (fraction * PERCENT).toInt(),
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            ProgressLine(
                fraction = fraction,
                track = colors.outlineVariant,
                fill = colors.primary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Why a book couldn't be fetched for another app, as the reader says it, with Try again ([onRetry])
 * where that might help.
 */
@Composable
private fun NotFetchedDialog(state: Handing.Failed, onClose: () -> Unit, onRetry: () -> Unit) {
    val (title, body) = wordsFor(state.why, state.server, state.name)
    KendaiDialog(
        title = title,
        onDismiss = onClose,
        buttons = {
            LinkButton(text = stringResource(R.string.close), onClick = onClose)
            if (state.why in RETRIED) {
                InkButton(text = stringResource(R.string.fetch_try_again), onClick = onRetry)
            }
        },
    ) {
        Text(text = body, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Hands [files] to another app, as [how] asks, through kendai's FileProvider, which lets the app
 * read those files alone: with nothing about where they came from, not their server, nor how kendai
 * signs in to it. A file the provider can't hand over, or one no app opens, is said so.
 */
private fun handOver(context: Context, how: HandOver, files: List<Handed>) {
    val uris = files.map { handed ->
        try {
            FileProvider.getUriForFile(context, "${context.packageName}.files", handed.file)
        } catch (_: IllegalArgumentException) {
            // Somewhere the provider doesn't reach, as a storage device that isn't the phone's.
            val said = context.getString(R.string.hand_failed, handed.file.name)
            Toast.makeText(context, said, LENGTH).show()
            return
        }
    }
    when (how) {
        HandOver.Share -> share(context, uris, typeOfAll(files.map { it.type }))
        HandOver.OpenWith -> openWith(context, uris.single(), files.single())
    }
}

/**
 * Sends the files at [uris], of [type] together, to the app the user picks in Android's share
 * sheet: the grant to read them goes with the clip, which holds every one.
 */
private fun share(context: Context, uris: List<Uri>, type: String) {
    val send =
        if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
    send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData =
        ClipData.newRawUri(null, uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    context.startActivity(Intent.createChooser(send, null))
}

/**
 * Opens the [file] at [uri] in another app: the one set to open its kind of file, or else the one
 * the user picks from those that can, in Android's own Open with; or says no app can.
 */
private fun openWith(context: Context, uri: Uri, file: Handed) {
    val view =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, file.type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(view)
    } catch (_: ActivityNotFoundException) {
        val kind = file.format?.label ?: file.file.extension.uppercase()
        Toast.makeText(context, context.getString(R.string.open_with_none, kind), LENGTH).show()
    }
}

/** What a file of a kind kendai doesn't know is to another app. */
private const val ANY_FILE = "application/octet-stream"

private const val LENGTH = Toast.LENGTH_LONG
private const val PERCENT = 100
private const val HUNDREDTHS = 100
private const val TENTHS = 10
