package io.github.frankgrobbelaar.kendai.ui.details

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavKey
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.cleanup.PageSource
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Edits
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Edit details, for the books with files at [paths], in the order they were chosen. */
@Serializable data class EditBooks(val paths: List<String>) : NavKey

/**
 * The most books Edit details takes at a time: as many as the library keeps chosen through kendai
 * being closed behind its back, as their files' paths are kept with the screen too.
 */
const val MOST_EDITED = 500

/**
 * A book whose file is to be written, as the question before it names it: its [title], its
 * [folders] on the device, from its storage's top down, and its file's [size].
 */
@Immutable data class AskedBook(val title: String, val folders: List<String>, val size: Long)

/** Choosing one of a book's pages as its cover: how many it has, null while they're counted. */
@Immutable data class PagesChoice(val count: Int? = null, val failed: Boolean = false)

/** Edit details: the form, once it's ready, and what's being asked or chosen over it. */
@Immutable
data class EditUiState(
    /** The form, once the books are read, and one book's file. */
    val form: EditForm? = null,
    /** Whether none of the books is in the library any more. */
    val gone: Boolean = false,
    /** The languages to choose from, as BCP 47 tags, the device's first. */
    val languages: List<String> = emptyList(),
    /** Choosing one of the one book's pages as its cover, if that's under way. */
    val pages: PagesChoice? = null,
    /** Why the picture picked last, or the page chosen, couldn't be the cover, if it couldn't. */
    val refused: PictureProblem? = null,
    /** The books whose files are to be written, while that's asked; null otherwise. */
    val asking: List<AskedBook>? = null,
    val saving: Boolean = false,
    /** Saved, so the screen closes. */
    val saved: Boolean = false,
)

/**
 * Edit details, for one book or several, as on the design's Editing three books board: what's
 * typed, kept through kendai being closed behind its back, is saved in kendai ([Edits]) and, if
 * asked and once the user says so, written into the files that can take it, each by a Clean up job
 * that replaces its book. One book's cover can be one of its pages, if it's a PDF or a comic on the
 * device, or a picture from the device.
 */
class EditBooksViewModel
internal constructor(
    private val key: EditBooks,
    private val booksAt: suspend (List<String>) -> List<ShelvedBook>,
    private val edits: Edits,
    private val about: suspend (String) -> About,
    private val jobs: Jobs,
    /** The file of the cover with a name: a book's own, by its fingerprint, or one kept for it. */
    private val coverOf: (String) -> File,
    private val openPages: suspend (File, BookFormat) -> PageSource,
    private val keepPicture: (String) -> PickedCover,
    /** Where saving goes on once begun, however soon the screen closes. */
    private val appScope: CoroutineScope,
    private val saved: SavedStateHandle,
    /** The top of the device's storage, where a file's folders start. */
    private val root: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    languages: suspend () -> List<String> = {
        withContext(Dispatchers.Default) { languageChoices() }
    },
) : ViewModel() {
    private val _state = MutableStateFlow(EditUiState())
    val state: StateFlow<EditUiState> = _state.asStateFlow()

    private val pages = BookPages {
        val book = checkNotNull(_state.value.form?.books?.singleOrNull()) { "No one book" }
        openPages(File(book.path), book.format)
    }

    init {
        viewModelScope.launch { _state.update { it.copy(languages = languages()) } }
        viewModelScope.launch { load() }
    }

    /**
     * Reads the books, and shows the form; then, for one book, reads the description and language
     * its file has, which, on a server, may take a while, into the fields not typed in yet.
     */
    private suspend fun load() {
        val own = booksAt(key.paths)
        if (own.isEmpty()) {
            _state.update { it.copy(gone = true) }
            return
        }
        val kept = edits.of(own.map { it.book.fingerprint })
        val books = own.map { EditedBook(it, kept[it.book.fingerprint]) }
        val start = EditFields.of(books, about = null)
        val typed = saved.get<String>(TYPED)?.let { JSON.decodeFromString<EditFields>(it) } ?: start
        _state.update { it.copy(form = EditForm(books, start, typed)) }
        val one = books.singleOrNull() ?: return
        val about = about(one.path)
        _state.update { state ->
            val form = state.form ?: return@update state
            val read = EditFields.of(books, about)
            val typing = form.typed
            fun field(value: (EditFields) -> String) =
                if (value(typing) == value(form.start)) value(read) else value(typing)
            val now =
                typing.copy(
                    language = field { it.language },
                    description = field { it.description },
                )
            state.copy(form = form.copy(start = read, typed = now, about = about))
        }
    }

    /** The fields, as they're typed now. */
    fun type(fields: EditFields) = change { fields }

    /** Moves the book [fingerprint] [by] places in the order its series numbers it in. */
    fun move(fingerprint: String, by: Int) = change { typed ->
        val order = typed.order.toMutableList()
        val from = order.indexOf(fingerprint)
        val to = from + by
        if (from >= 0 && to in order.indices) order.add(to, order.removeAt(from))
        typed.copy(order = order)
    }

    /** Opens the book's pages, to choose one as its cover. */
    fun choosePage() {
        _state.update { it.copy(pages = PagesChoice(), refused = null) }
        viewModelScope.launch {
            val count = pages.count()
            _state.update { state ->
                state.pages?.let { state.copy(pages = PagesChoice(count, failed = count == null)) }
                    ?: state
            }
        }
    }

    /** Makes the book's [page] its cover. */
    fun pickPage(page: Int) {
        _state.update { it.copy(pages = null) }
        change { it.copy(cover = CoverPick.Page(page)) }
    }

    /** Goes back from the pages to the form. */
    fun closePages() = _state.update { it.copy(pages = null) }

    /** Makes the picture [picked] from the device the book's cover, or says why it can't be. */
    fun pickPicture(picked: String) {
        viewModelScope.launch {
            val kept =
                try {
                    withContext(io) { keepPicture(picked) }
                } catch (e: IOException) {
                    Log.w(TAG, "The picture picked can't be read", e)
                    PickedCover.Refused(PictureProblem.Unreadable)
                } catch (e: SecurityException) {
                    Log.w(TAG, "The picture picked can't be read", e)
                    PickedCover.Refused(PictureProblem.Unreadable)
                }
            _state.first { it.form != null }
            when (kept) {
                is PickedCover.Kept -> {
                    _state.update { it.copy(refused = null) }
                    change { it.copy(cover = CoverPick.Picture(kept.file.path)) }
                }
                is PickedCover.Refused -> _state.update { it.copy(refused = kept.why) }
            }
        }
    }

    /** Gives the book back its own cover, as its file has it. */
    fun ownCover() {
        _state.update { it.copy(refused = null) }
        change { it.copy(cover = CoverPick.Own) }
    }

    /** One of the book's pages, small, to choose it by; null if it can't be drawn. */
    suspend fun thumbnail(page: Int): ImageBitmap? = pages.thumbnail(page)

    /** The cover [pick] gives the one book, small; null if there's none, or it can't be drawn. */
    suspend fun coverOf(pick: CoverPick): ImageBitmap? {
        val book = _state.value.form?.books?.singleOrNull() ?: return null
        val own = book.fingerprint.takeIf { book.own.book.hasCover }
        return when (pick) {
            is CoverPick.Page -> pages.thumbnail(pick.index)
            is CoverPick.Picture -> small(File(pick.file))
            CoverPick.Own -> own?.let { small(coverOf(it)) }
            CoverPick.Keep -> (book.edit?.cover ?: own)?.let { small(coverOf(it)) }
        }
    }

    private suspend fun small(file: File): ImageBitmap? =
        withContext(io) {
            try {
                CoverPictures.smallOf(file.readBytes())?.asImageBitmap()
            } catch (_: IOException) {
                null
            }
        }

    /**
     * Saves what's typed, first asking before writing into files, if that's asked for and there's
     * something to write.
     */
    fun save() {
        val form = _state.value.form ?: return
        if (!form.changed || _state.value.saving) return
        val written = if (form.typed.write) form.written() else emptyMap()
        if (written.isEmpty()) {
            commit(form, written)
        } else {
            val asked =
                form.books
                    .filter { it.fingerprint in written }
                    .map {
                        AskedBook(it.title, foldersOf(parentOf(it.path), root), it.own.book.size)
                    }
            _state.update { it.copy(asking = asked) }
        }
    }

    /** Saves, writing into the files asked about too. */
    fun write() {
        val form = _state.value.form ?: return
        _state.update { it.copy(asking = null) }
        commit(form, form.written())
    }

    /** Doesn't save after all, back at the form. */
    fun dontWrite() = _state.update { it.copy(asking = null) }

    /**
     * Keeps the cover picked, if one was, then the edits, then adds a job for each file [written],
     * in kendai's own scope, so it all happens however soon the screen closes.
     */
    private fun commit(form: EditForm, written: Map<String, NewDetails>) {
        _state.update { it.copy(saving = true) }
        appScope.launch {
            val cover =
                try {
                    keptCover(form)
                } catch (e: IOException) {
                    Log.w(TAG, "The cover chosen can't be kept", e)
                    _state.update { it.copy(saving = false, refused = PictureProblem.Unreadable) }
                    return@launch
                } catch (e: ConvertException) {
                    Log.w(TAG, "The page chosen can't be drawn", e)
                    _state.update { it.copy(saving = false, refused = PictureProblem.Unreadable) }
                    return@launch
                }
            edits.save(form.editsAfter(cover))
            for ((fingerprint, details) in written) {
                val book = form.books.first { it.fingerprint == fingerprint }
                jobs.cleanUp(
                    JobBook(book.path, book.title, fingerprint, book.own.book.size),
                    Cleanup(Fixes.none, pages = emptyList(), details = details),
                    into = book.format,
                    replaces = true,
                )
            }
            _state.update { it.copy(saving = false, saved = true) }
        }
    }

    /**
     * The name of the cover kept for the one book from the page or picture picked, if one was.
     * Throws an [IOException] if the picture can't be read, or isn't one, or a [ConvertException]
     * if the page can't be drawn.
     */
    private suspend fun keptCover(form: EditForm): String? {
        val book = form.books.singleOrNull() ?: return null
        val picture =
            when (val pick = form.typed.cover) {
                is CoverPick.Page -> jpegOf(pages.cover(pick.index))
                is CoverPick.Picture -> withContext(io) { File(pick.file).readBytes() }
                CoverPick.Keep,
                CoverPick.Own -> return null
            }
        return edits.keepCover(book.fingerprint, picture)
            ?: throw IOException("The cover chosen isn't a picture")
    }

    private suspend fun jpegOf(page: Bitmap): ByteArray =
        withContext(io) {
            ByteArrayOutputStream()
                .also { page.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
                .toByteArray()
        }

    /** Changes what's typed, keeping it, so it outlives Android closing kendai. */
    private fun change(change: (EditFields) -> EditFields) {
        _state.update { state ->
            state.form?.let { state.copy(form = it.copy(typed = change(it.typed))) } ?: state
        }
        _state.value.form?.let { saved[TYPED] = JSON.encodeToString(it.typed) }
    }

    override fun onCleared() {
        appScope.launch { pages.close() }
    }

    companion object {
        private const val TAG = "EditBooks"
        private const val TYPED = "typed"
        private const val QUALITY = 90
        private val JSON = Json { ignoreUnknownKeys = true }

        fun factory(key: EditBooks) = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                val library = container.library
                // Kept apart from Clean up's, for this screen alone.
                val cache = File(application.cacheDir, "edit-details")
                EditBooksViewModel(
                    key = key,
                    booksAt = library::ownBooksAt,
                    edits = container.edits,
                    about = library::aboutOf,
                    jobs = container.jobs,
                    coverOf = library::coverOf,
                    openPages = { file, format ->
                        val pages = File(cache, "pages")
                        withContext(Dispatchers.IO) {
                            pages.deleteRecursively()
                            pages.mkdirs()
                        }
                        PageSource.open(file, format, pages)
                    },
                    keepPicture = { picked ->
                        CoverPictures.keep(
                            read = { application.contentResolver.openInputStream(picked.toUri()) },
                            folder = File(cache, "cover"),
                        )
                    },
                    appScope = container.scope,
                    saved = createSavedStateHandle(),
                    root = deviceStorageRoot(),
                )
            }
        }
    }
}
