package io.github.frankgrobbelaar.kendai.ui.cleanup

import android.util.Log
import android.util.LruCache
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
import io.github.frankgrobbelaar.kendai.cleanup.DetailsOffer
import io.github.frankgrobbelaar.kendai.cleanup.DrawnPage
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.LOOK_SIDE
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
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
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Found
import io.github.frankgrobbelaar.kendai.recognition.Language
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.recognition.Languages
import io.github.frankgrobbelaar.kendai.recognition.installedOf
import io.github.frankgrobbelaar.kendai.ui.details.CoverPictures
import io.github.frankgrobbelaar.kendai.ui.details.DetailsActions
import io.github.frankgrobbelaar.kendai.ui.details.DetailsFields
import io.github.frankgrobbelaar.kendai.ui.details.DetailsFormState
import io.github.frankgrobbelaar.kendai.ui.details.PickedCover
import io.github.frankgrobbelaar.kendai.ui.details.PictureProblem
import io.github.frankgrobbelaar.kendai.ui.library.placeOf
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Clean up for the book at [path], with its [fingerprint] and [title], opened from the library: for
 * its fixes and details, or, as Fix the details opens it, for its [detailsOnly].
 */
@Serializable
data class CleanUpBook(
    val fingerprint: String,
    val path: String,
    val title: String,
    val detailsOnly: Boolean = false,
) : NavKey

/**
 * Where Clean up is: choosing the fixes and details, then the pages, or a comic's cover, or looking
 * at a page before and after.
 */
enum class CleanUpStep {
    Fixes,
    Pages,
    Cover,
    Preview,
}

/**
 * One of the book's pages as chosen: the original's [page], [turns] quarter turns clockwise,
 * whether it's [removed], and whether it's kept even if it's blank, as it was put back.
 */
@Immutable
data class PageChoice(
    val page: Int,
    val turns: Int = 0,
    val removed: Boolean = false,
    val keepBlank: Boolean = false,
)

/**
 * What looking at a page turned [turns] quarter turns found, as the job will: how many [pieces] it
 * makes, one, or a two-page scan's two, and how many of them are [blank].
 */
@Immutable data class PageLook(val turns: Int, val pieces: Int, val blank: Int)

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
 * Recognise text's languages: those [installed], in the order it reads text in them, but for those
 * [leftOut], by their codes; or, with none, the one it [offers] to download, where that [stands],
 * whether Clean up is [asking] to download it, and whether Recognise text was turned off as it
 * [lost] the language it was waiting for: a download failed or cancelled, or one lost with kendai
 * as Android closed it.
 */
@Immutable
data class Recognition(
    val installed: ImmutableList<Language> = persistentListOf(),
    val leftOut: ImmutableSet<String> = persistentSetOf(),
    val offers: Language? = null,
    val stands: LanguageState = LanguageState.Available,
    val asking: Boolean = false,
    val lost: Boolean = false,
) {
    /** Whether there's a language to read text in. */
    val ready: Boolean
        get() = installed.isNotEmpty()

    /**
     * The languages it reads text in, in order: those installed but those left out, or every one,
     * if that would leave none, as when those it read in were removed.
     */
    val reads: List<Language>
        get() = installed.filterNot { it.code in leftOut }.ifEmpty { installed }

    /** Whether the language offered is on its way, with none installed. */
    val downloading: Boolean
        get() = !ready && stands is LanguageState.Downloading
}

/**
 * Cleaning up a book: its [title] and [format], [size] bytes in its [folder]; its [count] pages
 * once it's open, whether it [hasText], is [protectedFromChanges] by a password and is read
 * [rightToLeft]; or why it can't be cleaned up. The [fixes] and [pages] chosen, the pages [chosen]
 * on the pages step, the [step] it's at and the page it previews; what looking at the pages found
 * of those it's [looked] at, as the job will, and whether it's still [looking]; the languages for
 * [recognition]; and the book's [details], once they're read, if its format has room for them, and
 * whether Fix the details opened it for those alone ([fixingDetails]). Once the job's [started],
 * the screen goes.
 */
@Immutable
data class CleanUpUiState(
    val title: String,
    val format: BookFormat?,
    val size: Long = 0,
    val folder: String = "",
    val count: Int = 0,
    val hasText: Boolean = false,
    val protectedFromChanges: Boolean = false,
    val rightToLeft: Boolean = false,
    val failure: ConvertFailure? = null,
    val fixes: Fixes = Fixes(),
    val pages: ImmutableList<PageChoice> = persistentListOf(),
    val chosen: ImmutableSet<Int> = persistentSetOf(),
    val step: CleanUpStep = CleanUpStep.Fixes,
    val preview: PreviewPage? = null,
    val looked: ImmutableMap<Int, PageLook> = persistentMapOf(),
    val looking: Boolean = false,
    val recognition: Recognition = Recognition(),
    val details: DetailsFormState? = null,
    val fixingDetails: Boolean = false,
    val started: Boolean = false,
) {
    /** Whether the book has no pages to fix, as an EPUB or an FB2 hasn't. */
    val pageless: Boolean
        get() = format == BookFormat.Epub || format == BookFormat.Fb2

    /**
     * Whether its details are all Clean up changes: it's [pageless], or Fix the details opened it,
     * as [fixingDetails] says.
     */
    val detailsOnly: Boolean
        get() = fixingDetails || pageless

    /** Whether every page is kept as it was, in its place, unturned. */
    private val pagesAsTheyWere: Boolean
        get() =
            pages.withIndex().all { (index, page) ->
                page.page == index && page.turns == 0 && !page.removed
            }

    /**
     * Whether all the job does is write the details, so there's nothing to preview: they're
     * changed, no fix is chosen, and every page is kept as it was.
     */
    val writesDetailsOnly: Boolean
        get() =
            detailsOnly ||
                details?.changes != null &&
                    fixes.copy(recognise = recognisable && fixes.recognise).count == 0 &&
                    pagesAsTheyWere

    /**
     * Whether the details can be written now: they're changed, and the book's open, if it has
     * pages.
     */
    val detailsReady: Boolean
        get() = details?.let { it.valid && it.changes != null } == true && (pageless || open)

    /** Whether the details, if there are any, can be written as they're typed. */
    val detailsValid: Boolean
        get() = details?.valid != false

    /** Whether the book's open, so its pages can be shown. */
    val open: Boolean
        get() = count > 0

    /**
     * Whether its text can be recognised: it's a PDF whose pages are only pictures, as a scan's
     * are, not a comic or a PDF with text.
     */
    val recognisable: Boolean
        get() = format == BookFormat.Pdf && open && !hasText

    /** Whether the job waits to start for the language Recognise text needs to download. */
    val waitsForLanguage: Boolean
        get() = recognisable && fixes.recognise && !recognition.ready

    // Counted once for each state, not each time it's drawn.

    /** How many pages can be looked at before and after: all but those removed. */
    val shown: Int = pages.count { !it.removed }

    /** How many of the book's pages are kept: neither removed nor left out as blank. */
    val kept: Int = pages.count { !it.removed && !blank(it) }

    /**
     * How many pages the cleaned-up book will have, as far as looking at its pages has found: a
     * two-page scan split is two, a blank one left out, or its blank half, none.
     */
    val made: Int =
        pages
            .filterNot { it.removed }
            .sumOf { choice ->
                val look = lookOf(choice)
                when {
                    look == null -> 1
                    leavesOutBlank(choice) -> look.pieces - look.blank
                    else -> look.pieces
                }
            }

    /** Whether the pages chosen are all left out, or partly, so they can be put back. */
    val chosenLeftOut: Boolean =
        chosen.isNotEmpty() &&
            pages.filter { it.page in chosen }.all { it.removed || blank(it) || halfBlank(it) }

    /** What looking at [choice]'s page found, turned as it is now; null if it's not looked yet. */
    fun lookOf(choice: PageChoice): PageLook? =
        looked[choice.page]?.takeIf { it.turns == choice.turns }

    /** Whether [choice]'s page is left out as blank, every piece of it blank. */
    fun blank(choice: PageChoice): Boolean =
        leavesOutBlank(choice) && lookOf(choice)?.let { it.blank == it.pieces } == true

    /** Whether [choice]'s page is a two-page scan with one half blank, which is left out. */
    fun halfBlank(choice: PageChoice): Boolean =
        leavesOutBlank(choice) && lookOf(choice)?.let { it.blank in 1 until it.pieces } == true

    private fun leavesOutBlank(choice: PageChoice) = fixes.dropBlank && !choice.keepBlank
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
    /** Turns Recognise text on, or asks to download a language first, or off. */
    val recognise: (on: Boolean) -> Unit,
    /** Downloads the language offered, and recognises text once it's there. */
    val downloadLanguage: () -> Unit,
    /** Leaves the language offered, and Recognise text off. */
    val dismissLanguage: () -> Unit,
    /** Reads text in the languages installed but those with these codes, from this job on. */
    val leaveOutLanguages: (codes: Set<String>) -> Unit,
    /** The details form's. */
    val details: DetailsActions,
    /** Chooses an original's page as the comic's cover. */
    val chooseCover: (page: Int) -> Unit,
)

/**
 * Clean up for [book], as on the design's Clean up boards: the fixes, the pages turned, moved or
 * removed, a preview of any page before and after, and then a job that cleans it up, through
 * [jobs]. The book's pages come from [openPages], drawn one at a time, and are let go of in
 * [appScope] once the screen's gone. It's read right to left if [chosenRightToLeft] says the reader
 * was set so for it, or if it says nothing and the book says so. A scan's text is recognised in the
 * [languages] installed, but those the last job [leftOut], which [keepLeftOut] keeps for the next,
 * or, with none, Clean up offers the one [suggested] to download. Its details are read from its
 * file, and a picture picked to be its cover is kept by [keepPicture] until the job has it. What's
 * chosen and typed outlives Android closing kendai behind it. The book's [file] on the phone, its
 * own or a server's book's copy, is read on [io], and its pages are looked at and fixed on
 * [compute]; where it is, its folder or its server, is said as [placeNamed] names it.
 */
internal class CleanUpViewModel(
    private val book: CleanUpBook,
    private val jobs: Jobs,
    private val languages: Languages,
    private val openPages: suspend (File, BookFormat) -> PageSource,
    private val chosenRightToLeft: suspend () -> Boolean?,
    private val keepPicture: (picked: String) -> PickedCover,
    private val appScope: CoroutineScope,
    private val saved: SavedStateHandle,
    private val leftOut: Flow<Set<String>> = flowOf(emptySet()),
    private val keepLeftOut: suspend (Set<String>) -> Unit = {},
    private val suggested: Language =
        Languages.suggestedFor(Locale.getDefault(), languages.offered),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    private val file: File = File(book.path),
    private val placeNamed: suspend (String) -> String = { File(it).parentFile?.name.orEmpty() },
) : ViewModel() {
    private val format = BookFormat.of(book.path)
    private val _state =
        MutableStateFlow(
            CleanUpUiState(title = book.title, format = format, fixingDetails = book.detailsOnly)
        )
    val state: StateFlow<CleanUpUiState> = _state.asStateFlow()

    /** The book's pages once it's open, or null if it can't be. */
    private val opened = CompletableDeferred<PageSource?>()

    /** What the book says about itself, and its cover, once read; null if it has no details. */
    private val found = CompletableDeferred<Found?>()

    /** One drawing at a time, as PDFium and a comic's archive want. */
    private val drawing = Mutex()

    /**
     * One page fixed or looked at at a time, for memory's sake: fixing a page can't stop halfway,
     * so a preview no longer wanted that's waiting for its turn is dropped instead.
     */
    private val fixing = Mutex()
    private val thumbnails =
        object : LruCache<Int, ImageBitmap>(THUMBNAIL_BYTES) {
            override fun sizeOf(key: Int, value: ImageBitmap) = value.width * value.height * PIXEL
        }

    /** The page last drawn for the preview, as chosen, before it's fixed. */
    private var drawn: Pair<PageChoice, DrawnPage>? = null

    /** The language the screen asked to download, while it's on its way. */
    private var downloadAsked: String? = null

    /** The language a PDF says its text is in, once it's open, if it says and it's offered. */
    private var bookLanguage: Language? = null
    private var previewing: Job? = null
    private var lookingThrough: Job? = null
    private var starting = false

    init {
        viewModelScope.launch {
            try {
                open()
            } finally {
                opened.complete(null)
            }
        }
        viewModelScope.launch {
            try {
                readDetails()
            } finally {
                found.complete(null)
            }
        }
        viewModelScope.launch {
            languages.states.collect { states ->
                // Done, failed or cancelled, it's no longer the screen's to cancel.
                val asked = downloadAsked
                if (asked != null && states?.get(asked) !is LanguageState.Downloading) {
                    downloadAsked = null
                }
                val before = _state.value.fixes
                _state.update { settled(it.copy(recognition = recognitionNow(it.recognition))) }
                if (_state.value.fixes != before) keep()
            }
        }
        viewModelScope.launch { leftOut.collect(::leaveOut) }
    }

    /** Reads text in the languages installed but those with these [codes]. */
    private fun leaveOut(codes: Set<String>) = _state.update {
        it.copy(recognition = it.recognition.copy(leftOut = codes.toImmutableSet()))
    }

    private suspend fun open() {
        val format = format ?: return fail(ConvertFailure.Damaged)
        // An EPUB or an FB2 has no pages to fix, only its details.
        if (_state.value.pageless) return openDetailsOnly()
        val pages =
            try {
                // Handed on even if the screen's gone meanwhile, so it's closed rather than lost.
                withContext(NonCancellable) { openPages(file, format).also(opened::complete) }
            } catch (e: ConvertException) {
                return fail(e.why)
            }
        val rightToLeft = chosenRightToLeft() ?: pages.rightToLeft
        val text = (pages as? PdfPages)?.hasText() == true
        val protected = (pages as? PdfPages)?.protectedFromChanges() == true
        bookLanguage =
            (pages as? PdfPages)?.language()?.let {
                Languages.offeredFor(Locale.forLanguageTag(it), languages.offered)
            }
        val size = withContext(io) { file.length() }
        val folder = placeNamed(book.path)
        val restored = restore(pages.count)
        // Once the languages kept are found, as a scan's text is recognised if there's one.
        languages.states.filterNotNull().first()
        _state.update {
            val recognition = recognitionNow(it.recognition)
            val opened =
                it.copy(
                    size = size,
                    folder = folder,
                    count = pages.count,
                    hasText = text,
                    protectedFromChanges = protected,
                    rightToLeft = rightToLeft,
                    fixes =
                        restored?.fixes
                            ?: if (book.detailsOnly) Fixes.none
                            else fixesFor(format, text, recognition.ready),
                    recognition = recognition,
                    pages =
                        restored?.pages
                            ?: List(pages.count) { page -> PageChoice(page) }.toImmutableList(),
                    step = restored?.step ?: CleanUpStep.Fixes,
                )
            settled(opened)
        }
        if (_state.value.step == CleanUpStep.Preview) preview(saved[AT] ?: 0)
        lookThrough(again = true)
    }

    /**
     * Recognition as the languages stand now, still asking if it was [now]: those installed, the
     * one the book says it's in first, if it says, and then the device's; or, with none, the one
     * downloading, if one is, or else the book's, or the one suggested.
     */
    private fun recognitionNow(now: Recognition): Recognition {
        val states = languages.states.value ?: return now
        val offered = languages.offered
        val book = bookLanguage
        val offers =
            offered.firstOrNull { states[it.code] is LanguageState.Downloading }
                ?: book
                ?: suggested
        // The job reads them in this order, and Tesseract lays a page out in the first: with
        // English first, a Japanese page's title was once read as Latin.
        val installed =
            installedOf(offered, states)
                .sortedWith(
                    compareByDescending<Language> { it.code == book?.code }
                        .thenByDescending { it.code == suggested.code }
                )
                .toImmutableList()
        return now.copy(
            installed = installed,
            offers = offers,
            stands = states[offers.code] ?: LanguageState.Available,
            // Not lost once there's one, though Recognise text stays off till it's turned on.
            lost = now.lost && installed.isEmpty(),
        )
    }

    /**
     * [state], with Recognise text off, saying it lost its language, if there's none to read text
     * in and none on its way: a download failed or cancelled, or a language removed meanwhile.
     */
    private fun settled(state: CleanUpUiState): CleanUpUiState {
        val recognition = state.recognition
        val none = !recognition.ready && !recognition.downloading
        return if (state.fixes.recognise && none) {
            state.copy(
                fixes = state.fixes.copy(recognise = false),
                recognition = recognition.copy(lost = true),
            )
        } else {
            state
        }
    }

    /**
     * Turns Recognise text [on], if there's a language for it, or one on its way; with none, asks
     * to download the one offered first. Or turns it off, cancelling the download it asked for, if
     * that's still on its way, though not one asked for in Settings.
     */
    fun recognise(on: Boolean) {
        val recognition = recognitionNow(_state.value.recognition)
        if (on && !recognition.ready && !recognition.downloading) {
            _state.update {
                it.copy(recognition = recognitionNow(it.recognition).copy(asking = true))
            }
        } else {
            if (!on) {
                downloadAsked?.let(languages::cancel)
                downloadAsked = null
            }
            change {
                it.copy(
                    fixes = it.fixes.copy(recognise = on),
                    recognition = it.recognition.copy(lost = false),
                )
            }
        }
    }

    /** Downloads the language offered, and recognises text once it's there. */
    fun downloadLanguage() {
        val language = _state.value.recognition.offers ?: return
        languages.download(language.code)
        downloadAsked = language.code
        _state.update {
            it.copy(recognition = recognitionNow(it.recognition).copy(asking = false, lost = false))
        }
        change { it.copy(fixes = it.fixes.copy(recognise = true)) }
    }

    /**
     * Reads text in the languages installed but those with these [codes], from this job on, kept
     * for the next even if the screen goes at once; never in none.
     */
    fun leaveOutLanguages(codes: Set<String>) {
        if (_state.value.recognition.installed.all { it.code in codes }) return
        leaveOut(codes)
        appScope.launch { keepLeftOut(codes) }
    }

    /** Leaves the language offered, and Recognise text off. */
    fun dismissLanguage() = _state.update {
        it.copy(recognition = it.recognition.copy(asking = false))
    }

    private fun fail(why: ConvertFailure) {
        _state.update { it.copy(failure = why) }
    }

    /** Opens an EPUB or an FB2, whose details are all there is to change: its size and folder. */
    private suspend fun openDetailsOnly() {
        val size = withContext(io) { file.length() }
        val folder = placeNamed(book.path)
        _state.update { it.copy(size = size, folder = folder) }
    }

    /**
     * Reads what the book says about itself, to fill in its details, if its format has room for
     * any, with what was typed before Android closed kendai, if it did.
     */
    private suspend fun readDetails() {
        val format = format ?: return
        val offer = DetailsOffer.of(format) ?: return
        val typed = saved.get<String>(DETAILS)?.let { JSON.decodeFromString<DetailsFields>(it) }
        val cover = saved.get<String>(COVER)?.let { JSON.decodeFromString<NewCover>(it) }
        val form =
            withContext(io) {
                val book = BookDetails.read(file, format)
                found.complete(book)
                val has = DetailsFields.of(book.details, offer.apart)
                // A picture picked is let go of with Android's cache, so it's picked again if
                // it's gone.
                val kept = cover?.takeIf { it !is NewCover.Picture || File(it.file).exists() }
                DetailsFormState(has, offer, typed = typed ?: has, cover = kept)
            }
        _state.update { it.copy(details = form) }
    }

    /** The details as typed now. */
    fun typeDetails(typed: DetailsFields) = changeDetails { it.copy(typed = typed) }

    /** Shows a comic's pages, to choose its cover from. */
    fun showCover() = change { it.copy(step = CleanUpStep.Cover) }

    /** Chooses the original's [page] as the comic's cover, back on the fixes. */
    fun chooseCover(page: Int) {
        changeDetails { it.copy(cover = NewCover.Page(page), refused = null) }
        change { it.copy(step = CleanUpStep.Fixes) }
    }

    /** Keeps the cover the book has. */
    fun keepCover() = changeDetails { it.copy(cover = null, refused = null) }

    /**
     * Makes the picture [picked] from the device the book's cover, once it's kept and the details
     * are read, as they're read again if Android closed kendai while the picture was picked; or
     * says why it isn't taken.
     */
    fun pickCover(picked: String) {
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
            _state.first { it.details != null }
            changeDetails {
                when (kept) {
                    is PickedCover.Kept ->
                        it.copy(cover = NewCover.Picture(kept.file.path), refused = null)
                    is PickedCover.Refused -> it.copy(refused = kept.why)
                }
            }
        }
    }

    /**
     * The cover chosen, or the book's own if it's null, drawn small for the details; null if
     * there's none, or it can't be drawn.
     */
    suspend fun coverOf(cover: NewCover?): ImageBitmap? {
        if (cover is NewCover.Page) return thumbnail(cover.index)
        val picture =
            when (cover) {
                is NewCover.Picture ->
                    withContext(io) {
                        try {
                            File(cover.file).readBytes()
                        } catch (_: IOException) {
                            null
                        }
                    }
                else -> found.await()?.cover
            } ?: return null
        return withContext(io) { CoverPictures.smallOf(picture) }?.asImageBitmap()
    }

    /** Changes the details, keeping them, so they outlive Android closing kendai. */
    private fun changeDetails(change: (DetailsFormState) -> DetailsFormState) {
        _state.update { state -> state.details?.let { state.copy(details = change(it)) } ?: state }
        val form = _state.value.details ?: return
        saved[DETAILS] = JSON.encodeToString(form.typed)
        val cover = form.cover
        if (cover == null) saved.remove<String>(COVER)
        else saved[COVER] = JSON.encodeToString<NewCover>(cover)
    }

    fun setFixes(fixes: Fixes) {
        val before = _state.value.fixes
        change { it.copy(fixes = fixes) }
        // Only these change what looking at a page finds, or whether it's looked at.
        val looks = { f: Fixes -> Triple(f.straighten, f.split, f.dropBlank || f.split) }
        if (looks(before) != looks(fixes)) lookThrough(again = true)
    }

    /**
     * Looks through the pages, as the job will, for those left out as blank and two-page scans
     * split, if blank pages are left out or scans split: from the first, [again] if what's found no
     * longer holds, or carrying on with pages turned since they were looked at.
     */
    private fun lookThrough(again: Boolean) {
        val now = _state.value
        val wanted = now.fixes.dropBlank || now.fixes.split
        if (again || !wanted) {
            lookingThrough?.cancel()
            _state.update { it.copy(looked = persistentMapOf(), looking = wanted) }
        }
        if (!wanted || lookingThrough?.isActive == true) return
        val fixes = now.fixes
        _state.update { it.copy(looking = true) }
        lookingThrough = viewModelScope.launch {
            val pages = opened.await() ?: return@launch
            while (true) {
                val state = _state.value
                val next = state.pages.firstOrNull { state.lookOf(it) == null } ?: break
                val look = lookAt(pages, next, fixes, state.rightToLeft)
                _state.update {
                    it.copy(looked = (it.looked + (next.page to look)).toImmutableMap())
                }
            }
            _state.update { it.copy(looking = false) }
        }
    }

    /** What looking at [choice]'s page with [fixes] finds; a page that can't be drawn is kept. */
    // A page PDFium or a comic's archive trips over in a way nobody foresaw is only kept, as the
    // job, which draws it again, says what's wrong with it.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun lookAt(
        pages: PageSource,
        choice: PageChoice,
        fixes: Fixes,
        rightToLeft: Boolean,
    ): PageLook =
        try {
            val small = drawing.withLock { pages.draw(choice.page, LOOK_SIDE) }
            fixing.withLock {
                withContext(compute) {
                    val picture = small.picture.turned(choice.turns)
                    val plans = PageFixer(fixes).look(picture, small.dpi, rightToLeft)
                    PageLook(choice.turns, plans.size, plans.count { it.blank })
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            PageLook(choice.turns, pieces = 1, blank = 0)
        }

    fun showPages() = change { it.copy(step = CleanUpStep.Pages) }

    fun showPreview() {
        if (!_state.value.open || _state.value.shown == 0) return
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
    fun turnChosen(quarters: Int) {
        changeChosen { it.copy(turns = Math.floorMod(it.turns + quarters, QUARTERS)) }
        lookThrough(again = false)
    }

    fun removeChosen() = changeChosen { it.copy(removed = true) }

    /** Puts the pages chosen back, kept whole even if they're blank. */
    fun putBackChosen() = changeChosen { it.copy(removed = false, keepBlank = true) }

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
        keep()
    }

    /** Keeps what's chosen, so it outlives Android closing kendai. */
    private fun keep() {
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
            val page = previewOrFailed(at, choice, now.fixes, now.rightToLeft)
            _state.update { if (it.preview?.at == at) it.copy(preview = page) else it }
        }
    }

    /** [previewOf] the page, or that it can't be shown, whatever stops it, as memory can. */
    // A page PDFium, a comic's archive or the fixes trip over in a way nobody foresaw, or that
    // takes more memory than there is, only says it can't be shown, rather than closing kendai.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun previewOrFailed(
        at: Int,
        choice: PageChoice,
        fixes: Fixes,
        rightToLeft: Boolean,
    ): PreviewPage =
        try {
            previewOf(at, choice, fixes, rightToLeft)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "Page ${choice.page} can't be previewed", e)
            PreviewPage(at, choice.page, failed = true)
        }

    private suspend fun previewOf(
        at: Int,
        choice: PageChoice,
        fixes: Fixes,
        rightToLeft: Boolean,
    ): PreviewPage {
        val page = drawnFor(choice)
        return fixing.withLock {
            withContext(compute) {
                val before = page.picture.turned(choice.turns)
                val fixed = PageFixer(fixes).preview(before, page.dpi, rightToLeft)
                PreviewPage(
                    at = at,
                    page = choice.page,
                    before = before.toBitmap().asImageBitmap(),
                    after = fixed.after.toBitmap().asImageBitmap(),
                    keeps = fixed.keeps.toImmutableList(),
                    gutter = fixed.gutter,
                    blank = fixed.blank && !choice.keepBlank,
                )
            }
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

    /**
     * Starts the job that cleans the book up, with the fixes and pages chosen, its text recognised
     * in the languages installed it reads in, once there's one, and the details changed; or only
     * the details, if that's all it does.
     */
    fun start() {
        val now = _state.value
        if (starting || !now.detailsValid) return
        if (now.writesDetailsOnly) startDetails(now) else startCleanUp(now)
    }

    /**
     * Starts the job that writes the book's details alone, once they're changed: into the book as
     * it is, in its own format, every page kept as it was, so its places, bookmarks, highlights and
     * page layout stay with it.
     */
    private fun startDetails(now: CleanUpUiState) {
        val changes = now.details?.changes ?: return
        val format = format ?: return
        if (!now.detailsReady) return
        starting = true
        val pages = if (now.pageless) emptyList() else List(now.count) { PlannedPage(it) }
        val cleanup =
            Cleanup(Fixes.none, pages, now.rightToLeft, details = changes, count = pages.size)
        add(cleanup, into = format, now)
    }

    private fun startCleanUp(now: CleanUpUiState) {
        val format = format ?: return
        val kept = now.pages.filterNot { it.removed }
        if (!now.open || kept.isEmpty()) return
        // Not until the language Recognise text needs is there.
        if (now.waitsForLanguage) return
        starting = true
        val planned = kept.map { PlannedPage(it.page, it.turns, it.keepBlank) }
        val recognises = now.recognisable && now.fixes.recognise
        val cleanup =
            Cleanup(
                now.fixes.copy(recognise = recognises),
                planned,
                now.rightToLeft,
                languages = if (recognises) now.recognition.reads.map { it.code } else emptyList(),
                details = now.details?.changes,
                count = now.count,
            )
        // Comics come out as CBZs, whatever their archive was.
        val into = if (format == BookFormat.Pdf) BookFormat.Pdf else BookFormat.Cbz
        add(cleanup, into, now)
    }

    /**
     * Adds the job that cleans the book up as [cleanup] says into a book in [into], as it is [now],
     * and goes; a picture picked to be its cover goes with the job, and if it's gone meanwhile,
     * Clean up says it can't be read.
     */
    private fun add(cleanup: Cleanup, into: BookFormat, now: CleanUpUiState) {
        val picture = cleanup.details?.cover as? NewCover.Picture
        viewModelScope.launch {
            val original = JobBook(book.path, book.title, book.fingerprint, now.size)
            try {
                jobs.cleanUp(original, cleanup, into)
            } catch (e: IOException) {
                Log.w(TAG, "The picture picked can't be kept with the job", e)
                starting = false
                changeDetails { it.copy(cover = null, refused = PictureProblem.Unreadable) }
                return@launch
            }
            // The job has its own copy.
            picture?.let { withContext(io) { File(it.file).delete() } }
            _state.update { it.copy(started = true) }
        }
    }

    override fun onCleared() {
        previewing?.cancel()
        // A picture picked for a job that never started isn't wanted any more; one on its way to a
        // job is left to it.
        val now = _state.value
        val picked =
            (now.details?.cover as? NewCover.Picture)?.takeUnless { now.started || starting }
        appScope.launch {
            picked?.let { withContext(io) { File(it.file).delete() } }
            opened.await()?.let { pages -> drawing.withLock { pages.close() } }
        }
    }

    companion object {
        private const val TAG = "CleanUp"

        /** The longest side of a page drawn for the preview, in pixels, as the job looks at it. */
        private const val PREVIEW_SIDE = LOOK_SIDE
        private const val THUMBNAIL_SIDE = 320

        /** How much the pages step's thumbnails keep, as an e-ink reader's memory is small. */
        private const val THUMBNAIL_BYTES = 16 * 1024 * 1024
        private const val PIXEL = 4
        private const val FIXES = "fixes"
        private const val PAGES = "pages"
        private const val STEP = "step"
        private const val AT = "at"
        private const val DETAILS = "details"
        private const val COVER = "cover"

        /**
         * Where a packed page's number starts, after whether it's removed, its turns and whether
         * it's kept if blank.
         */
        private const val PAGE_SHIFT = 4
        private const val TURNS = 0b11
        private const val KEEP_BLANK_SHIFT = 3
        private val JSON = Json { ignoreUnknownKeys = true }

        /** [choice] as one number, so a long book's pages fit in what Android keeps. */
        private fun packed(choice: PageChoice): Int =
            (choice.page shl PAGE_SHIFT) or
                ((if (choice.keepBlank) 1 else 0) shl KEEP_BLANK_SHIFT) or
                (choice.turns shl 1) or
                (if (choice.removed) 1 else 0)

        private fun unpacked(packed: Int) =
            PageChoice(
                page = packed ushr PAGE_SHIFT,
                turns = (packed ushr 1) and TURNS,
                removed = packed and 1 == 1,
                keepBlank = (packed ushr KEEP_BLANK_SHIFT) and 1 == 1,
            )

        /**
         * How a book in [format] starts out: a scan's fixes, its text recognised if it [reads] any
         * language; a comic's; or a PDF with text's.
         */
        private fun fixesFor(format: BookFormat, hasText: Boolean, reads: Boolean): Fixes =
            when {
                format != BookFormat.Pdf -> Fixes.forComics
                hasText -> Fixes.forText
                else -> Fixes.forScans.copy(recognise = reads)
            }

        /** For [book], read from its [copy] on the phone if it's a server's. */
        fun factory(book: CleanUpBook, copy: String? = null) = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                // What a comic's archive needs kept while it's open, for this book alone.
                val cache = File(application.cacheDir, "clean-up/${book.fingerprint}")
                CleanUpViewModel(
                    book = book,
                    jobs = container.jobs,
                    languages = container.languages,
                    openPages = { file, format ->
                        withContext(Dispatchers.IO) {
                            cache.deleteRecursively()
                            cache.mkdirs()
                        }
                        PageSource.open(file, format, cache)
                    },
                    // As the reader turns its pages.
                    chosenRightToLeft = {
                        container.places.pageLayoutOf(book.fingerprint).rightToLeft
                    },
                    // Kept apart from the comic's cache, which is emptied as the book's opened.
                    keepPicture = { picked ->
                        CoverPictures.keep(
                            read = {
                                application.contentResolver.openInputStream(picked.toUri())
                            },
                            folder =
                                File(application.cacheDir, "clean-up-cover/${book.fingerprint}"),
                        )
                    },
                    appScope = container.scope,
                    saved = createSavedStateHandle(),
                    leftOut = container.settings.languagesLeftOut,
                    keepLeftOut = container.settings::setLanguagesLeftOut,
                    file = File(copy ?: book.path),
                    // As the library says where a book is.
                    placeNamed = { placeOf(it, container.servers.all.first()) },
                )
            }
        }
    }
}
