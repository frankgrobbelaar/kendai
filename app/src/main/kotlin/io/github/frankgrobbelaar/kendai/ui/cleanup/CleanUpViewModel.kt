package io.github.frankgrobbelaar.kendai.ui.cleanup

import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import io.github.frankgrobbelaar.kendai.cleanup.DrawnPage
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.PageFixer
import io.github.frankgrobbelaar.kendai.cleanup.PageSource
import io.github.frankgrobbelaar.kendai.cleanup.PdfPages
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.cleanup.QUARTERS
import io.github.frankgrobbelaar.kendai.cleanup.Share
import io.github.frankgrobbelaar.kendai.cleanup.toBitmap
import io.github.frankgrobbelaar.kendai.cleanup.turned
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Clean up for the book at [path], with its [fingerprint] and [title], opened from the library. */
@Serializable
data class CleanUpBook(val fingerprint: String, val path: String, val title: String) : NavKey

/** Where Clean up is: choosing the fixes, then the pages, or looking at a page before and after. */
enum class CleanUpStep {
    Fixes,
    Pages,
    Preview,
}

/** One of the book's pages as chosen: the original's [page], [turns] quarter turns clockwise. */
@Immutable data class PageChoice(val page: Int, val turns: Int = 0, val removed: Boolean = false)

/**
 * A page shown before and after: the [at]th of the pages kept, the original's [page]. Once drawn,
 * [before] and [after], the boxes the crop [keeps], where it splits at its [gutter], and whether
 * it's left out as [blank]; or it [failed] to draw.
 */
@Immutable
data class PreviewPage(
    val at: Int,
    val page: Int,
    val before: ImageBitmap? = null,
    val after: ImageBitmap? = null,
    val keeps: ImmutableList<Share> = persistentListOf(),
    val gutter: Float? = null,
    val blank: Boolean = false,
    val failed: Boolean = false,
)

/**
 * Cleaning up a book: its [title] and [format], [size] bytes in its [folder]; its [count] pages
 * once it's open, whether it [hasText] and is read [rightToLeft]; or why it can't be cleaned up.
 * The [fixes] and [pages] chosen, the pages [chosen] on the pages step, the [step] it's at and the
 * page it previews. Once the job's [started], the screen goes.
 */
@Immutable
data class CleanUpUiState(
    val title: String,
    val format: BookFormat?,
    val size: Long = 0,
    val folder: String = "",
    val count: Int = 0,
    val hasText: Boolean = false,
    val rightToLeft: Boolean = false,
    val failure: ConvertFailure? = null,
    val fixes: Fixes = Fixes(),
    val pages: ImmutableList<PageChoice> = persistentListOf(),
    val chosen: ImmutableSet<Int> = persistentSetOf(),
    val step: CleanUpStep = CleanUpStep.Fixes,
    val preview: PreviewPage? = null,
    val started: Boolean = false,
) {
    /** Whether the book's open, so its pages can be shown. */
    val open: Boolean
        get() = count > 0

    /** How many pages are kept. */
    val kept: Int
        get() = pages.count { !it.removed }
}

/** What Clean up's screen asks for, as the user chooses. */
@Immutable
internal class CleanUpActions(
    val setFixes: (Fixes) -> Unit,
    val showPages: () -> Unit,
    val showPreview: () -> Unit,
    /** Back a step, to choosing the fixes. */
    val back: () -> Unit,
    /** Chooses an original's page on the pages step, or lets it go. */
    val toggle: (page: Int) -> Unit,
    /** Turns the pages chosen this many quarter turns clockwise. */
    val turn: (quarters: Int) -> Unit,
    /** Moves the pages chosen a place earlier, if it's less than 0, or later. */
    val move: (by: Int) -> Unit,
    val remove: () -> Unit,
    val putBack: () -> Unit,
    /** Shows this page of those kept, before and after. */
    val preview: (at: Int) -> Unit,
    val start: () -> Unit,
    /** An original's page, small; null if it can't be drawn. */
    val thumbnail: suspend (page: Int) -> ImageBitmap?,
)

/**
 * Clean up for [book], as on the design's Clean up boards: the fixes, the pages turned, moved or
 * removed, a preview of any page before and after, and then a job that cleans it up, through
 * [jobs]. The book's pages come from [openPages], drawn one at a time, and are let go of in
 * [appScope] once the screen's gone. What's chosen outlives Android closing kendai behind it.
 */
internal class CleanUpViewModel(
    private val book: CleanUpBook,
    private val jobs: Jobs,
    private val openPages: suspend (File, BookFormat) -> PageSource,
    private val appScope: CoroutineScope,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val file = File(book.path)
    private val format = BookFormat.of(book.path)
    private val _state = MutableStateFlow(CleanUpUiState(title = book.title, format = format))
    val state: StateFlow<CleanUpUiState> = _state.asStateFlow()

    /** The book's pages once it's open, or null if it can't be. */
    private val opened = CompletableDeferred<PageSource?>()

    /** One drawing at a time, as PDFium and a comic's archive want. */
    private val drawing = Mutex()
    private val thumbnails =
        object : LruCache<Int, ImageBitmap>(THUMBNAIL_BYTES) {
            override fun sizeOf(key: Int, value: ImageBitmap) = value.width * value.height * PIXEL
        }

    /** The page last drawn for the preview, as chosen, before it's fixed. */
    private var drawn: Pair<PageChoice, DrawnPage>? = null
    private var previewing: Job? = null
    private var starting = false

    init {
        viewModelScope.launch {
            try {
                open()
            } finally {
                opened.complete(null)
            }
        }
    }

    private suspend fun open() {
        val format = format ?: return fail(ConvertFailure.Damaged)
        val pages =
            try {
                openPages(file, format)
            } catch (e: ConvertException) {
                return fail(e.why)
            }
        opened.complete(pages)
        val text = (pages as? PdfPages)?.hasText() == true
        val (size, folder) = withContext(Dispatchers.IO) { file.length() to file.parentFile?.name }
        val restored = restore(pages.count)
        _state.update {
            it.copy(
                size = size,
                folder = folder.orEmpty(),
                count = pages.count,
                hasText = text,
                rightToLeft = pages.rightToLeft,
                fixes = restored?.fixes ?: fixesFor(format, text),
                pages =
                    restored?.pages
                        ?: List(pages.count) { page -> PageChoice(page) }.toImmutableList(),
                step = restored?.step ?: CleanUpStep.Fixes,
            )
        }
        if (_state.value.step == CleanUpStep.Preview) preview(saved[AT] ?: 0)
    }

    private fun fail(why: ConvertFailure) {
        _state.update { it.copy(failure = why) }
    }

    fun setFixes(fixes: Fixes) = change { it.copy(fixes = fixes) }

    fun showPages() = change { it.copy(step = CleanUpStep.Pages) }

    fun showPreview() {
        if (!_state.value.open || _state.value.kept == 0) return
        change { it.copy(step = CleanUpStep.Preview, chosen = persistentSetOf()) }
        preview(at = 0)
    }

    /** Back a step, to choosing the fixes. */
    fun back() {
        previewing?.cancel()
        change { it.copy(step = CleanUpStep.Fixes, chosen = persistentSetOf(), preview = null) }
    }

    /** Chooses the original's [page] on the pages step, or lets it go. */
    fun toggle(page: Int) = _state.update {
        val chosen = if (page in it.chosen) it.chosen - page else it.chosen + page
        it.copy(chosen = chosen.toImmutableSet())
    }

    /** Turns the pages chosen [quarters] quarter turns clockwise, or back if it's less than 0. */
    fun turnChosen(quarters: Int) = changeChosen {
        it.copy(turns = Math.floorMod(it.turns + quarters, QUARTERS))
    }

    fun removeChosen() = changeChosen { it.copy(removed = true) }

    fun putBackChosen() = changeChosen { it.copy(removed = false) }

    /**
     * Moves the pages chosen a place earlier, if [by] is less than 0, or later: together, as a run
     * of pages goes, and no further than the first or the last place.
     */
    fun moveChosen(by: Int) = change { state ->
        val pages = state.pages.toMutableList()
        val order = if (by < 0) pages.indices.drop(1) else pages.indices.reversed().drop(1)
        val step = if (by < 0) -1 else 1
        for (i in order) {
            val other = i + step
            if (pages[i].page in state.chosen && pages[other].page !in state.chosen) {
                pages[i] = pages[other].also { pages[other] = pages[i] }
            }
        }
        state.copy(pages = pages.toImmutableList())
    }

    private fun changeChosen(change: (PageChoice) -> PageChoice) = change { state ->
        state.copy(
            pages =
                state.pages
                    .map { if (it.page in state.chosen) change(it) else it }
                    .toImmutableList()
        )
    }

    /** Changes what's chosen, keeping it, so it outlives Android closing kendai. */
    private fun change(change: (CleanUpUiState) -> CleanUpUiState) {
        _state.update(change)
        val now = _state.value
        if (!now.open) return
        saved[FIXES] = JSON.encodeToString(now.fixes)
        saved[PAGES] = IntArray(now.pages.size) { packed(now.pages[it]) }
        saved[STEP] = now.step.name
    }

    /** What was chosen before Android closed kendai, for a book of [count] pages, if anything. */
    private fun restore(count: Int): Restored? {
        val fixes =
            saved.get<String>(FIXES)?.let { JSON.decodeFromString<Fixes>(it) } ?: return null
        val pages =
            saved.get<IntArray>(PAGES)?.map(::unpacked)?.takeIf { pages ->
                pages.all { it.page in 0 until count }
            } ?: return null
        val step = saved.get<String>(STEP)?.let(CleanUpStep::valueOf) ?: CleanUpStep.Fixes
        return Restored(fixes, pages.toImmutableList(), step)
    }

    private class Restored(
        val fixes: Fixes,
        val pages: ImmutableList<PageChoice>,
        val step: CleanUpStep,
    )

    /** Shows the [at]th page kept, before and after, drawn and fixed away from the main thread. */
    fun preview(at: Int) {
        val now = _state.value
        val choice = now.pages.filterNot { it.removed }.getOrNull(at) ?: return
        previewing?.cancel()
        saved[AT] = at
        _state.update { it.copy(preview = PreviewPage(at, choice.page)) }
        previewing = viewModelScope.launch {
            val page =
                try {
                    previewOf(at, choice, now.fixes, now.rightToLeft)
                } catch (_: ConvertException) {
                    PreviewPage(at, choice.page, failed = true)
                }
            _state.update { if (it.preview?.at == at) it.copy(preview = page) else it }
        }
    }

    private suspend fun previewOf(
        at: Int,
        choice: PageChoice,
        fixes: Fixes,
        rightToLeft: Boolean,
    ): PreviewPage {
        val page = drawnFor(choice)
        return withContext(Dispatchers.Default) {
            val before = page.picture.turned(choice.turns)
            val fixed = PageFixer(fixes).preview(before, page.dpi, rightToLeft)
            PreviewPage(
                at = at,
                page = choice.page,
                before = before.toBitmap().asImageBitmap(),
                after = fixed.after.toBitmap().asImageBitmap(),
                keeps = fixed.keeps.toImmutableList(),
                gutter = fixed.gutter,
                blank = fixed.blank,
            )
        }
    }

    /** The page [choice] is, drawn as big as the preview needs, or as it was last time. */
    private suspend fun drawnFor(choice: PageChoice): DrawnPage {
        drawn?.let { (last, page) -> if (last.page == choice.page) return page }
        val pages = opened.await() ?: throw ConvertException(ConvertFailure.Damaged)
        val page = drawing.withLock { pages.draw(choice.page, PREVIEW_SIDE) }
        drawn = choice to page
        return page
    }

    /** The original's [page], small, for the pages step; null if it can't be drawn. */
    suspend fun thumbnail(page: Int): ImageBitmap? =
        thumbnails.get(page) ?: drawnSmall(page)?.also { thumbnails.put(page, it) }

    private suspend fun drawnSmall(page: Int): ImageBitmap? {
        val pages = opened.await() ?: return null
        return try {
            drawing.withLock { pages.thumbnail(page, THUMBNAIL_SIDE) }.asImageBitmap()
        } catch (_: ConvertException) {
            null
        }
    }

    /** Starts the job that cleans the book up, with the fixes and pages chosen. */
    fun start() {
        val now = _state.value
        val format = format ?: return
        val kept = now.pages.filterNot { it.removed }
        if (!now.open || kept.isEmpty() || starting) return
        starting = true
        val cleanup =
            Cleanup(now.fixes, kept.map { PlannedPage(it.page, it.turns) }, now.rightToLeft)
        // Comics come out as CBZs, whatever their archive was.
        val into = if (format == BookFormat.Pdf) BookFormat.Pdf else BookFormat.Cbz
        viewModelScope.launch {
            jobs.cleanUp(JobBook(book.path, book.title, book.fingerprint, now.size), cleanup, into)
            _state.update { it.copy(started = true) }
        }
    }

    override fun onCleared() {
        previewing?.cancel()
        appScope.launch { opened.await()?.let { pages -> drawing.withLock { pages.close() } } }
    }

    companion object {
        /** The longest side of a page drawn for the preview, in pixels. */
        private const val PREVIEW_SIDE = 1600
        private const val THUMBNAIL_SIDE = 320

        /** How much the pages step's thumbnails keep, as an e-ink reader's memory is small. */
        private const val THUMBNAIL_BYTES = 16 * 1024 * 1024
        private const val PIXEL = 4
        private const val FIXES = "fixes"
        private const val PAGES = "pages"
        private const val STEP = "step"
        private const val AT = "at"

        /** Where a packed page's number starts, after its turns and whether it's removed. */
        private const val PAGE_SHIFT = 3
        private const val TURNS = 0b11
        private val JSON = Json { ignoreUnknownKeys = true }

        /** [choice] as one number, so a long book's pages fit in what Android keeps. */
        private fun packed(choice: PageChoice): Int =
            (choice.page shl PAGE_SHIFT) or (choice.turns shl 1) or (if (choice.removed) 1 else 0)

        private fun unpacked(packed: Int) =
            PageChoice(
                page = packed ushr PAGE_SHIFT,
                turns = (packed ushr 1) and TURNS,
                removed = packed and 1 == 1,
            )

        /** How a book in [format] starts out: a scan's fixes, a comic's, or a PDF with text's. */
        private fun fixesFor(format: BookFormat, hasText: Boolean): Fixes =
            when {
                format != BookFormat.Pdf -> Fixes.forComics
                hasText -> Fixes.forText
                else -> Fixes.forScans
            }

        fun factory(book: CleanUpBook) = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                // What a comic's archive needs kept while it's open, for this book alone.
                val cache = File(application.cacheDir, "clean-up/${book.fingerprint}")
                CleanUpViewModel(
                    book = book,
                    jobs = container.jobs,
                    openPages = { file, format ->
                        withContext(Dispatchers.IO) {
                            cache.deleteRecursively()
                            cache.mkdirs()
                        }
                        PageSource.open(file, format, cache)
                    },
                    appScope = container.scope,
                    saved = createSavedStateHandle(),
                )
            }
        }
    }
}
