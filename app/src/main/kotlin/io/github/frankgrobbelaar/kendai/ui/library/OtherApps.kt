package io.github.frankgrobbelaar.kendai.ui.library

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import io.github.frankgrobbelaar.kendai.ui.kit.deviceWord
import io.github.frankgrobbelaar.kendai.ui.reader.EDITED
import io.github.frankgrobbelaar.kendai.ui.reader.RETRIED
import io.github.frankgrobbelaar.kendai.ui.reader.stepOf
import io.github.frankgrobbelaar.kendai.ui.reader.wordsFor
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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

    /**
     * The [files] are on the phone, for another app to be handed as [how] says; the books whose
     * titles are [gone] have gone from this device since the library last looked, and are left out.
     */
    data class Ready(
        val how: HandOver,
        val files: List<Handed>,
        val gone: List<String> = emptyList(),
    ) : Handing

    /**
     * The books chosen, by their [titles], have all gone from this device since the library last
     * looked, so there's nothing to hand over.
     */
    data class Gone(val titles: List<String>) : Handing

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
 * the user's waiting for. The copies are held open, so none is dropped to make room, until they're
 * all here; those in the cache, with the books opened from servers, are then marked as handed over,
 * so they stay a day for the other app, which may read them a while later.
 */
class OtherAppsViewModel(
    private val fetched: FetchedBooks,
    /** The books kept offline. */
    private val offline: FetchedBooks,
    /** The server with an id, or null if there's none. */
    private val serverOf: suspend (String) -> Server?,
    /** Where the device's files are looked for, as they may have gone since the library looked. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val mutableState = MutableStateFlow<Handing>(Handing.Idle)
    val state: StateFlow<Handing> = mutableState.asStateFlow()

    private var handing: Job? = null

    /** What was asked for last, to ask for again with Try again. */
    private var asked: Asked? = null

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
        mutableState.value = Handing.Idle
    }

    /**
     * The other app's been asked to take the files. Their copies in the cache were marked as handed
     * over, so they stay for it a day.
     */
    fun handedOver() {
        asked = null
        mutableState.value = Handing.Idle
    }

    private fun start(asked: Asked) {
        if (asked.books.isEmpty()) return
        handing?.cancel()
        this.asked = asked
        mutableState.value = Handing.Idle
        handing = viewModelScope.launch { hand(asked) }
    }

    /**
     * Hands over a file of each book [asked] for, but those gone from this device since the library
     * last looked, or says they've all gone.
     */
    private suspend fun hand(asked: Asked) {
        val chosen = withContext(io) { asked.books.map { handedOf(it, ::isOnDevice) } }
        val gone = asked.books.filterIndexed { i, _ -> chosen[i] == null }.map { it.first().title }
        val books = chosen.filterNotNull()
        if (books.isEmpty()) mutableState.value = Handing.Gone(gone) else gather(asked, books, gone)
    }

    /**
     * Finds a file on this phone for each of the [books] [asked] for, fetching those it must, one
     * at a time, and once they're all here, has them handed over, saying which books are [gone].
     * The copies opened on the way are held open until then.
     */
    private suspend fun gather(asked: Asked, books: List<BookItem>, gone: List<String>) {
        val held = mutableListOf<FetchedCopy>()
        try {
            val found = books.map { book -> onPhone(book, held) }.toMutableList()
            val missing = books.indices.filter { found[it] == null }
            for ((number, i) in missing.withIndex()) {
                found[i] = fetch(books[i], number + 1, missing.size, asked.eink, held) ?: return
            }
            // Those in the cache stay a day for the other app, which may read them a while later.
            held.forEach { fetched.handedOver(it.fingerprint) }
            // Cancelled as the last of them was found on the phone, nothing's handed over.
            if (!currentCoroutineContext().isActive) return
            val files = found.filterNotNull().map { Handed(it, BookFormat.of(it.name)) }
            mutableState.value = Handing.Ready(asked.how, files, gone)
        } finally {
            held.forEach(FetchedCopy::close)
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
                val name = nameOf(book.path)
                (offline.kept(book.fingerprint, name) ?: fetched.kept(book.fingerprint, name))
                    ?.also(held::add)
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
                val copy = fetched.fetch(book.path, book.fingerprint, ::fetching)
                held += copy
                return copy.file
            } catch (_: FetchedBooks.CalledOff) {
                null
            } catch (e: FileSystemException) {
                failureOf(e)
            } catch (e: IOException) {
                failureOf(e)
            }
        return if (why == null) calledOff() else fail(why, book, server)
    }

    /**
     * Stops, as [cancel] does, the fetch having been called off from its notification: null, for no
     * file.
     */
    private fun calledOff(): File? {
        asked = null
        mutableState.value = Handing.Idle
        return null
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
 * Which of a book's [files], the one chosen first, another app is handed: the first on this device
 * that's still there, as [isOnDevice] says, which needs no fetching, or else the first on a server;
 * or none, if its files on this device have all gone since the library last looked, and it has none
 * on a server.
 */
internal fun handedOf(files: List<BookItem>, isOnDevice: (String) -> Boolean): BookItem? {
    val (onDevice, onServers) = files.partition { serverIdOf(it.path) == null }
    return onDevice.firstOrNull { isOnDevice(it.path) } ?: onServers.firstOrNull()
}

/** Whether the file at [path] on this device is still there. */
private fun isOnDevice(path: String): Boolean = File(path).isFile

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
 * help, and Edit server ([onEditServer]) where the server's details might; and once they're all on
 * the phone, Android's share sheet, or the app that opens the book, after which [onHandedOver] is
 * told. Books gone from the device since the library last looked are said to be left out, or that
 * they're gone, if that leaves nothing to hand over.
 */
@Composable
internal fun HandingOver(
    state: Handing,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onEditServer: (Server) -> Unit,
    onHandedOver: () -> Unit,
) {
    when (state) {
        Handing.Idle -> Unit
        is Handing.Fetching -> FetchingDialog(state, onCancel)
        is Handing.Failed -> NotFetchedDialog(state, onCancel, onRetry, onEditServer)
        is Handing.Ready ->
            HandOverOnce(
                state = state,
                said = if (state.gone.isEmpty()) null else goneOf(state.gone, leftOut = true),
                onDone = onHandedOver,
            )
        is Handing.Gone -> HandOverOnce(state, goneOf(state.titles, leftOut = false), onHandedOver)
    }
}

/**
 * Says [said], if there's anything to, and hands the files [state] has ready to another app, once,
 * then tells [onDone].
 */
@Composable
private fun HandOverOnce(state: Handing, said: String?, onDone: () -> Unit) {
    val context = LocalContext.current
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(state) {
        if (said != null) Toast.makeText(context, said, LENGTH).show()
        if (state is Handing.Ready) handOver(context, state.how, state.files)
        done()
    }
}

/**
 * That the books with these [titles] aren't on the device any more, and if others are handed over,
 * that these are [leftOut].
 */
@Composable
private fun goneOf(titles: List<String>, leftOut: Boolean): String {
    val names = namesOf(titles)
    val one = titles.size == 1
    val device = deviceWord()
    return when {
        leftOut && one -> stringResource(R.string.hand_gone_one, names, device)
        leftOut -> stringResource(R.string.hand_gone, names, device)
        one -> stringResource(R.string.hand_gone_all_one, names, device)
        else -> stringResource(R.string.hand_gone_all, names, device)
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
 * where that might help, or else Edit server ([onEditServer]), which closes it ([onClose]) first,
 * where its words send the user to the server's details, as for a login refused or a key changed or
 * not checked yet.
 */
@Composable
private fun NotFetchedDialog(
    state: Handing.Failed,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onEditServer: (Server) -> Unit,
) {
    val (title, body) = wordsFor(state.why, state.server, state.name)
    // A server out of reach has the reader's Edit server too, but its words say to try again, and
    // three buttons don't fit a phone's dialog.
    val edited = state.server?.takeIf { state.why in EDITED && state.why !in RETRIED }
    KendaiDialog(
        title = title,
        onDismiss = onClose,
        buttons = {
            LinkButton(text = stringResource(R.string.close), onClick = onClose)
            if (state.why in RETRIED) {
                InkButton(text = stringResource(R.string.fetch_try_again), onClick = onRetry)
            }
            if (edited != null) {
                InkButton(
                    text = stringResource(R.string.fetch_edit_server),
                    onClick = {
                        onClose()
                        onEditServer(edited)
                    },
                )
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
private suspend fun handOver(context: Context, how: HandOver, files: List<Handed>) {
    // Up to 500 links, each finding its file's real path: not on the main thread.
    val uris = withContext(Dispatchers.IO) { files.map { linkTo(context, it.file) } }
    val unlinked = files.zip(uris).firstOrNull { (_, uri) -> uri == null }?.first
    if (unlinked != null) {
        // Somewhere the provider doesn't reach, as a storage device that isn't the phone's.
        val said = context.getString(R.string.hand_failed, unlinked.file.name)
        Toast.makeText(context, said, LENGTH).show()
        return
    }
    val linked = uris.filterNotNull()
    when (how) {
        HandOver.Share -> share(context, linked, files)
        HandOver.OpenWith -> openWith(context, linked.single(), files.single())
    }
}

/** The link kendai's FileProvider gives [file], for another app to read it; null if it can't. */
private fun linkTo(context: Context, file: File): Uri? =
    try {
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    } catch (_: IllegalArgumentException) {
        null
    }

/**
 * Sends the [files], at [uris], to the app the user picks in Android's share sheet, typed by what
 * they have in common: the grant to read them goes with the clip, which holds every one. Android
 * can turn away a share too big for it to pass on, as of hundreds of files with long names, which
 * is said plainly.
 */
internal fun share(context: Context, uris: List<Uri>, files: List<Handed>) {
    val send =
        if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
    send.setType(typeOfAll(files.map { it.type })).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData =
        ClipData.newRawUri(null, uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: RuntimeException) {
        // As a TransactionTooLargeException, which Android hands back wrapped.
        val said =
            files.singleOrNull()?.let { context.getString(R.string.hand_failed, it.file.name) }
                ?: context.getString(R.string.share_failed)
        Toast.makeText(context, said, LENGTH).show()
    }
}

/**
 * Opens the [file] at [uri] in the app the user picks, every time, in Android's chooser, even with
 * an app set to open its kind of file: from those that open it as its type, and a comic's from
 * those that open it as the older type many comic readers know it by too. Or says no app can, or
 * that Android wouldn't hand it over.
 */
internal fun openWith(context: Context, uri: Uri, file: Handed) {
    val views =
        listOfNotNull(file.type, OLDER_COMIC_TYPES[file.format])
            .map { type ->
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            .filter { opensAny(context, it) }
    if (views.isEmpty()) {
        val kind = file.format?.label ?: file.file.extension.uppercase()
        val said = context.getString(R.string.open_with_none, kind, deviceWord(context))
        Toast.makeText(context, said, LENGTH).show()
        return
    }
    val chooser = Intent.createChooser(views.first(), context.getString(R.string.open_with_title))
    if (views.size > 1) {
        chooser.putExtra(Intent.EXTRA_ALTERNATE_INTENTS, views.drop(1).toTypedArray())
    }
    try {
        context.startActivity(chooser)
    } catch (_: RuntimeException) {
        val said = context.getString(R.string.hand_failed, file.file.name)
        Toast.makeText(context, said, LENGTH).show()
    }
}

/**
 * Whether an app on the phone opens what [view] asks to, as the chooser would offer it: Android
 * shows kendai the apps that view files, as its manifest asks.
 */
private fun opensAny(context: Context, view: Intent): Boolean =
    context.packageManager
        .queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
        .isNotEmpty()

/** What a file of a kind kendai doesn't know is to another app. */
private const val ANY_FILE = "application/octet-stream"

/**
 * The types many comic readers know comics by, from before CBZ and CBR had types of their own (CB7
 * and CBT have only these).
 */
private val OLDER_COMIC_TYPES =
    mapOf(BookFormat.Cbz to "application/x-cbz", BookFormat.Cbr to "application/x-cbr")

private const val LENGTH = Toast.LENGTH_LONG
private const val PERCENT = 100
private const val HUNDREDTHS = 100
private const val TENTHS = 10
