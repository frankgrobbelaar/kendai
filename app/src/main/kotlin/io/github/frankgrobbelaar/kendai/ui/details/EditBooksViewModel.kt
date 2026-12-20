package io.github.frankgrobbelaar.kendai.ui.details

import android.database.sqlite.SQLiteException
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
import io.github.frankgrobbelaar.kendai.cleanup.fittedCover
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Edits
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import io.github.frankgrobbelaar.kendai.library.aboutBookAt
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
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
 * A book whose file, at [path], is to be written, as the question before it names it: its [title],
 * its [folders] on the device, from its storage's top down, and its file's [size].
 */
@Immutable
data class AskedBook(
    val path: String,
    val title: String,
    val folders: List<String>,
    val size: Long,
)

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
    /** Whether saving last failed, as when the device is full, so it can be tried again. */
    val failed: Boolean = false,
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
    /**
     * The authors of the books with some fingerprints, as their files name them, by fingerprint.
     */
    private val authorsOf: suspend (List<String>) -> Map<String, List<String>>,
    private val edits: Edits,
    private val about: suspend (String) -> About,
    private val jobs: Jobs,
    /** The file of the cover with a name: a book's own, by its fingerprint, or one kept for it. */
    private val coverOf: (String) -> File,
    /** Opens a book's pages, keeping what that needs meanwhile in a folder. */
    private val openPages: suspend (File, BookFormat, File) -> PageSource,
    /** This screen's own folder for what opening a book's pages needs, which goes as it closes. */
    private val scratch: File,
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
        withContext(io) { scratch.mkdirs() }
        openPages(File(book.path), book.format, scratch)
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
        val fingerprints = own.map { it.book.fingerprint }
        val kept = edits.of(fingerprints)
        val picked = edits.pickedCovers(kept.values)
        val authors = authorsOf(fingerprints)
        val books = own.map {
            val fingerprint = it.book.fingerprint
            val edit = kept[fingerprint]
            // A book whose authors aren't kept yet, until the library reads it again, has its one.
            val names = authors[fingerprint] ?: listOfNotNull(it.book.author.ifBlank { null })
            EditedBook(it, edit, names, picked[fingerprint])
        }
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
        if (!form.changed || _state.value.saving || _state.value.asking != null) return
        val written = if (form.typed.write) form.written() else emptyMap()
        if (written.isEmpty()) {
            commit(form, written)
        } else {
            val asked =
                form.books
                    .filter { it.fingerprint in written }
                    .map {
                        AskedBook(
                            it.path,
                            it.title,
                            foldersOf(parentOf(it.path), root),
                            it.own.book.size,
                        )
                    }
            _state.update { it.copy(asking = asked) }
        }
    }

    /** Saves, writing into the files asked about too, once, however often it's asked. */
    fun write() {
        val form = _state.value.form ?: return
        val asked = _state.getAndUpdate { if (it.saving) it else it.copy(asking = null) }
        if (asked.asking == null || asked.saving) return
        commit(form, form.written())
    }

    /** Doesn't save after all, back at the form. */
    fun dontWrite() = _state.update { it.copy(asking = null) }

    /**
     * Keeps the cover picked, if one was, then the edits, then adds a job for each file [written],
     * in kendai's own scope, so it all happens however soon the screen closes. If that fails, as
     * when the device is full, it says so, for the user to save again or leave; saving again saves
     * it all again, a job in place of any it added already.
     */
    private fun commit(form: EditForm, written: Map<String, NewDetails>) {
        _state.update { it.copy(saving = true, failed = false) }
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
            val saved =
                try {
                    keep(form, cover, written)
                    true
                } catch (e: SQLiteException) {
                    Log.w(TAG, "The details couldn't be kept", e)
                    false
                } catch (e: IOException) {
                    Log.w(TAG, "The details couldn't be kept", e)
                    false
                }
            _state.update { it.copy(saving = false, failed = !saved, saved = saved) }
        }
    }

    /**
     * Keeps [form]'s edits, with the [cover] kept for it, and adds a job for each file [written].
     */
    private suspend fun keep(form: EditForm, cover: String?, written: Map<String, NewDetails>) {
        try {
            edits.save(form.editsAfter(cover))
        } catch (e: SQLiteException) {
            // The cover kept for them goes too, rather than stay where nothing names it.
            cover?.let { edits.forgetUnnamed(it) }
            throw e
        }
        for ((fingerprint, details) in written) {
            val book = form.books.first { it.fingerprint == fingerprint }
            jobs.cleanUp(
                JobBook(book.path, book.title, fingerprint, book.own.book.size),
                Cleanup(Fixes.none, pages = emptyList(), details = details),
                into = book.format,
                replaces = true,
            )
        }
    }

    /**
     * The name of the cover kept for the one book from the page or picture picked, if one was: a
     * picture kept as picked too, as long as Clean up would write it, so it's written into the file
     * as picked, not as small as kendai shows it, should that come later. Throws an [IOException]
     * if the picture can't be read, or isn't one, or a [ConvertException] if the page can't be
     * drawn.
     */
    private suspend fun keptCover(form: EditForm): String? {
        val book = form.books.singleOrNull() ?: return null
        val kept =
            when (val pick = form.typed.cover) {
                is CoverPick.Page ->
                    edits.keepCover(book.fingerprint, jpegOf(pages.cover(pick.index)))
                is CoverPick.Picture -> {
                    val picture = withContext(io) { File(pick.file).readBytes() }
                    val picked = withContext(io) { fittedCover(picture) }
                    edits.keepCover(book.fingerprint, picture, picked)
                }
                CoverPick.Keep,
                CoverPick.Own -> return null
            }
        return kept ?: throw IOException("The cover chosen isn't a picture")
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
        appScope.launch {
            pages.close()
            withContext(io) { scratch.deleteRecursively() }
        }
    }

    companion object {
        private const val TAG = "EditBooks"
        private const val TYPED = "typed"
        private const val QUALITY = 90
        private val JSON = Json { ignoreUnknownKeys = true }

        /** This run of kendai's: the screens' folders start with it, so earlier runs' can go. */
        private val RUN = UUID.randomUUID().toString()

        fun factory(key: EditBooks) = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                val library = container.library
                // Kept apart from Clean up's, for these screens alone.
                val cache = File(application.cacheDir, "edit-details")
                EditBooksViewModel(
                    key = key,
                    booksAt = library::ownBooksAt,
                    authorsOf = library::ownAuthorsOf,
                    edits = container.edits,
                    about = { container.locations.aboutBookAt(it) },
                    jobs = container.jobs,
                    coverOf = library::coverOf,
                    openPages = { file, format, folder ->
                        withContext(Dispatchers.IO) {
                            // Left by a run of kendai stopped while one of these screens was open.
                            folder.parentFile
                                ?.listFiles()
                                ?.filterNot { it.name.startsWith(RUN) }
                                ?.forEach { it.deleteRecursively() }
                        }
                        PageSource.open(file, format, folder)
                    },
                    // Each screen's own, so one closing late leaves the next one's be.
                    scratch = File(cache, "pages/$RUN-${UUID.randomUUID()}"),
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
