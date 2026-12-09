package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.Choices
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.books.PdfBook
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.books.PdfText
import io.github.frankgrobbelaar.kendai.books.Searched
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.places.Bookmark
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.speech.PdfSentence
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.Speech
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.SpokenPdf
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.speech.startOf
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkRow
import io.github.frankgrobbelaar.kendai.ui.reader.Bookmarking
import io.github.frankgrobbelaar.kendai.ui.reader.FoundRow
import io.github.frankgrobbelaar.kendai.ui.reader.Jumps
import io.github.frankgrobbelaar.kendai.ui.reader.LatestSave
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.reader.SearchUi
import io.github.frankgrobbelaar.kendai.ui.reader.Searching
import io.github.frankgrobbelaar.kendai.ui.reader.jumpsKept
import io.github.frankgrobbelaar.kendai.ui.reader.keptJumps
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.r2.shared.util.mediatype.MediaType

/** Whether a book of pages is a PDF, read down the screen, or a comic, read a page at a time. */
enum class PagesKind {
    Pdf,
    Comic,
}

/**
 * The page reader's screen: opening, a book that couldn't be opened, or a PDF or a comic being
 * read, each in the reading look, so a dark page doesn't flash light while a book opens.
 */
sealed interface PagesUiState {
    val kind: PagesKind
    val look: ReadingLook
    val eink: Boolean

    data class Opening(
        override val kind: PagesKind,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : PagesUiState

    /** The book couldn't be opened: why, by its [title] in the library, naming its file, [name]. */
    data class Failed(
        val why: OpenFailure,
        val title: String,
        val name: String,
        override val kind: PagesKind,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : PagesUiState

    data class Reading(
        val title: String,
        override val kind: PagesKind,
        val pages: Int,
        /** Each page's width over its height, for a PDF; a comic's are known as they're drawn. */
        val aspects: ImmutableList<Float>?,
        val outline: ImmutableList<OutlineEntry>,
        /** Where the book opened. */
        val start: PagePlace,
        /** The pages on the screen, counting from 0: one, or two side by side. */
        val shown: IntRange,
        val layout: PageLayout,
        /** Whether the book itself says it's read right to left. */
        val bookRightToLeft: Boolean,
        /** The pages' pictures, which the screen draws as they're shown. */
        val pictures: PagePictures,
        override val look: ReadingLook,
        override val eink: Boolean,
        /** The reader's bookmarks in the book, in reading order. */
        val bookmarks: ImmutableList<BookmarkRow> = persistentListOf(),
        /** The ids of the bookmarks on the pages [shown], which the ribbon takes away. */
        val here: ImmutableList<String> = persistentListOf(),
        /** The jumps Back can undo, each from the place it started. */
        val jumps: Jumps<PagePlace> = Jumps(),
        /** The search through a PDF's text; a comic has none. */
        val search: SearchUi<PdfFound> = SearchUi(),
        /** Whether a PDF scrolls down the screen, as Settings chose for PDFs, or turns pages. */
        val scroll: Boolean = false,
        /** Whether the screen stays on while the book is open, as Settings chose for its kind. */
        val screenOn: Boolean = false,
        /** Whether the volume keys turn pages, as Settings chose. */
        val volumeTurnsPages: Boolean = true,
        /** Whether the book opened at its end, and is still there: it offers to start again. */
        val startAgain: Boolean = false,
        /** Reading a PDF aloud, while it's starting, reading, or can't start; a comic has none. */
        val readAloud: ReadAloudUi? = null,
        /** The sentence being read aloud, which the pages follow and mark. */
        val sentence: PdfSentence? = null,
    ) : PagesUiState {
        /** The page being read, counting from 0: the first of those shown. */
        val page: Int
            get() = shown.first

        /**
         * A PDF scrolls down the screen unless Settings chose pages for PDFs; a comic turns a page
         * at a time, as everything does in e-ink.
         */
        val scrolling: Boolean
            get() = kind == PagesKind.Pdf && scroll && !eink

        /** What pages are fitted to: a page turned whole fits the screen. */
        val fit: Fit
            get() = if (scrolling) layout.fit else Fit.Page

        val rightToLeft: Boolean
            get() = layout.rightToLeft ?: bookRightToLeft

        /** How far through the book, from 0 to 1, for the bar's knob: the page's middle. */
        val progression: Double
            get() = (page + HALF) / pages

        /** How far through the book the page counts as read, as the footer says it. */
        val percent: Int
            get() = ((page + 1) * PERCENT / pages).roundToInt()
    }
}

private const val HALF = 0.5
private const val PERCENT = 100.0

/** What the page reader's screen asks for: moves are reported, choices are made. */
@Immutable
class PagesActions(
    val onMove: (place: PagePlace, showing: IntRange) -> Unit,
    val setFit: (Fit) -> Unit,
    val setTwoPages: (Boolean) -> Unit,
    val setRightToLeft: (Boolean) -> Unit,
    /** Marks the page being read. */
    val bookmark: () -> Unit,
    val bookmarks: BookmarkActions,
    /** The reader jumped from the page being read to a page, counting from 0. */
    val jumped: (Int) -> Unit,
    /** Forgets the latest jump, saying the place it started, for Back to go to; null if none. */
    val back: () -> PagePlace?,
    val search: SearchActions,
    val readAloud: ReadAloudActions,
)

/**
 * Opens a PDF or a comic and keeps its place and layout: it opens where it was left, and the place,
 * or the page of the sentence being read aloud, is saved a moment after each move, as kendai goes
 * into the background, and as the book is left, which then closes. A PDF is read aloud as a book
 * is, its pages following the voice.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class PagesViewModel(
    private val book: ReadBook,
    /**
     * Opens the book's file as its pages, as [io.github.frankgrobbelaar.kendai.books.BookOpener]
     * does, a comic's first read stopping once the reader no longer wants it.
     */
    private val openPages: suspend (path: String, wanted: () -> Boolean) -> Opening<PagedBook>,
    private val places: Places,
    private val marks: Marks,
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /** Where a place still being saved as the reader closes finishes saving. */
    private val appScope: CoroutineScope,
    private val readAloud: ReadAloud,
    /** Where the jumps are kept while Android stops kendai in the background. */
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val format = BookFormat.of(book.name)
    private val kind = if (format == BookFormat.Pdf) PagesKind.Pdf else PagesKind.Comic

    /** What Settings › Reading defaults calls the book's kind. */
    private val readingKind = if (kind == PagesKind.Pdf) ReadingKind.Pdfs else ReadingKind.Comics
    /**
     * The book's title, as the library has it, so it's the same whether the book opens or not,
     * whatever title the book gives itself.
     */
    private val title = book.title.ifBlank { book.name }

    private val mutableState = MutableStateFlow<PagesUiState>(PagesUiState.Opening(kind))
    val state: StateFlow<PagesUiState> = mutableState.asStateFlow()

    private var opened: PagedBook? = null

    /** The PDF as read-aloud reads it, once it's open; a comic has no text to read. */
    private var spoken: SpokenPdf? = null

    /** Whether the pages have said where they are yet: the first place says if it's the end. */
    private var located = false

    /** The reader's bookmarks in the book. */
    val bookmarks = Bookmarking(marks, book.fingerprint, appScope)

    /** The search through a PDF's text, which lists what's found as it's found. */
    val search =
        Searching(
            scope = viewModelScope,
            show = { change -> reading { it.copy(search = change(it.search)) } },
            find = ::find,
        )
    private val latest = MutableStateFlow<PagePlace?>(null)
    private val saveLayout =
        LatestSave<PageLayout>(appScope) { places.setPageLayout(book.fingerprint, it) }

    /** Read-aloud starting, or why it couldn't, until it's reading the PDF. */
    private val readAloudTrouble = MutableStateFlow<ReadAloudUi?>(null)
    private var startingToRead: Job? = null

    /** This PDF being read aloud, while it is. */
    private val speaking: Flow<SpeechState?> =
        readAloud.speech.flatMapLatest { speech ->
            speech?.takeIf { it.publication === spoken?.publication }?.state ?: flowOf(null)
        }

    init {
        // The look follows Settings and the EPUB reader's Appearance sheet.
        viewModelScope.launch {
            settings.choices.collect { now ->
                val eink = now.einkMode.isOn(einkScreen)
                mutableState.update { it.withChoices(now, eink) }
            }
        }
        viewModelScope.launch { open() }
        viewModelScope.launch {
            state
                .mapNotNull { it as? PagesUiState.Reading }
                .distinctUntilChangedBy { it.jumps.made }
                .collect { reading ->
                    savedState[KEPT_JUMPS] =
                        keptJumps(reading.jumps) { place ->
                            place.toLocator(reading.pages, mediaType).toJSON().toString()
                        }
                }
        }
        viewModelScope.launch {
            latest.filterNotNull().debounce(SAVE_AFTER_MILLIS).collect { save(it) }
        }
        viewModelScope.launch {
            combine(speaking, readAloudTrouble) { speech, trouble ->
                    speech?.let(ReadAloudUi::On) ?: trouble
                }
                .collect { readAloud -> reading { it.copy(readAloud = readAloud) } }
        }
        viewModelScope.launch { followTheVoice() }
    }

    /**
     * Finds each sentence read aloud on its page, for the pages to follow and mark. The pages
     * follow the voice only while kendai is on the screen, so the place follows the sentence's page
     * too, to be kept when the PDF is listened to out of sight; a place on that page already, as
     * the pages have it, stays as it is.
     */
    private suspend fun followTheVoice() {
        speaking
            .map { it?.sentence }
            .distinctUntilChanged()
            .collectLatest { said ->
                val sentence = said?.let { spoken?.sentenceOn(it) }
                if (sentence != null && latest.value?.page != sentence.page) {
                    latest.value = PagePlace(sentence.page)
                }
                reading { it.copy(sentence = sentence) }
            }
    }

    private suspend fun open() {
        // Opened in full even if the reader is left meanwhile, so it can be closed again; only a
        // comic's long first read through its archive stops early.
        val reader = currentCoroutineContext().job
        val opening = withContext(NonCancellable) { openPages(book.path, reader::isActive) }
        if (!currentCoroutineContext().isActive) {
            (opening as? Opening.Ready)?.book?.close()
            return
        }
        if (opening is Opening.Failed) {
            mutableState.update {
                PagesUiState.Failed(opening.why, title, book.name, kind, it.look, it.eink)
            }
            return
        }
        val pagedBook = (opening as Opening.Ready).book
        opened = pagedBook
        spoken = (pagedBook as? PdfText)?.let { SpokenPdf(it, title) }
        val pages = pagedBook.pageCount
        val start =
            places.of(book.fingerprint)?.toPagePlace()?.let {
                it.copy(page = it.page.coerceAtMost(pages - 1))
            } ?: PagePlace(page = 0)
        val choices = settings.choices.first()
        mutableState.value =
            PagesUiState.Reading(
                    title = title,
                    kind = kind,
                    pages = pages,
                    aspects = pagedBook.aspects?.toImmutableList(),
                    outline = pagedBook.outline.toImmutableList(),
                    start = start,
                    shown = start.page..start.page,
                    layout = places.pageLayoutOf(book.fingerprint),
                    bookRightToLeft = pagedBook.rightToLeft ?: false,
                    pictures = PagePictures(pagedBook),
                    look = choices.reading,
                    eink = choices.einkMode.isOn(einkScreen),
                    // Back still goes back after Android stopped kendai in the background.
                    jumps = jumpsKept(savedState[KEPT_JUMPS]) { locatorOf(it)?.toPagePlace() },
                    scroll = readingKind in choices.defaults.scrolling,
                )
                .following(choices.defaults)
        bookmarks.all.collect { bookmarks ->
            reading { reading ->
                val rows = bookmarks.mapNotNull { rowOf(it, reading.outline) }
                reading.copy(bookmarks = rows.toImmutableList(), here = hereOf(rows, reading.shown))
            }
        }
    }

    /**
     * Where the reader is now: [place] to keep, and the pages [showing] to say. A book that opens
     * at its end offers to start again, until other pages show.
     */
    fun onMove(place: PagePlace, showing: IntRange) {
        if (opened == null) return
        latest.value = place
        val opening = !located
        located = true
        // Only the pages: the zoom changes every frame of a pinch, and the screen has it already.
        reading {
            it.copy(
                shown = showing,
                here = if (showing == it.shown) it.here else hereOf(it.bookmarks, showing),
                jumps = it.jumps.movedTo(showing.first + 1),
                startAgain = (opening || it.startAgain) && atTheEnd(showing, it.pages),
            )
        }
    }

    /** Marks the page being read. */
    fun bookmark() {
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        bookmarks.add(PagePlace(reading.page).toLocator(reading.pages, mediaType))
    }

    /**
     * The reader jumped from the place being read to [page]: the pages show it at once, so it's
     * there already.
     */
    fun jumped(page: Int) {
        reading {
            val from = latest.value ?: it.start
            it.copy(jumps = it.jumps.jumping(from, it.page + 1).arrived(page + 1))
        }
        readAloudFrom(page)
    }

    /** Forgets the latest jump, saying the place it started, for Back to go to; null if none. */
    fun back(): PagePlace? {
        val reading = mutableState.value as? PagesUiState.Reading ?: return null
        val from = reading.jumps.latest?.from ?: return null
        reading { it.copy(jumps = it.jumps.back().arrived(from.page + 1)) }
        readAloudFrom(from.page)
        return from
    }

    /** Looks for [words] through a PDF, once it's open, each find as the search lists it. */
    private fun find(words: String): Flow<Searched<FoundRow<PdfFound>>>? {
        val pdf = opened as? PdfBook ?: return null
        val outline = (mutableState.value as? PagesUiState.Reading)?.outline ?: return null
        return PdfSearch(pdf)
            .find(words)
            .map { searched ->
                Searched(
                    found = searched.found.map { foundRowOf(it, outline) },
                    done = searched.done,
                    full = searched.full,
                )
            }
            // Reading the pages, and finding each find's line in a long outline, is work for a
            // background thread.
            .flowOn(Dispatchers.Default)
    }

    /** Reads the PDF aloud from the top of the page being read, the first of two side by side. */
    fun startReadingAloud() {
        val pdf = spoken ?: return
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        startingToRead?.cancel()
        readAloudTrouble.value = ReadAloudUi.Starting
        startingToRead = viewModelScope.launch {
            readAloudTrouble.value =
                readAloud
                    .start(pdf.publication, pdf.pageInView(reading.page))
                    ?.let(ReadAloudUi::CantStart)
        }
    }

    /** Stops reading aloud, or starting to, or saying why it couldn't. */
    fun stopReadingAloud() {
        startingToRead?.cancel()
        readAloudTrouble.value = null
        spoken?.let { readAloud.stop(it.publication) }
    }

    /**
     * Reads on from the top of [page], where the reader jumped to, if the PDF is being read aloud:
     * the voice holds meanwhile, so the pages aren't taken back to the sentences it reads.
     */
    private fun readAloudFrom(page: Int) {
        val pdf = spoken ?: return
        val speech = speech() ?: return
        speech.hold()
        viewModelScope.launch { speech.readOn(startOf(pdf.publication, pdf.pageInView(page))) }
    }

    fun playOrPause() {
        speech()?.playOrPause()
    }

    fun previousSentence() {
        speech()?.previous()
    }

    fun nextSentence() {
        speech()?.next()
    }

    fun setReadingSpeed(speed: Double) {
        speech()?.setSpeed(speed)
    }

    /** Pauses reading aloud [minutes] from now, or not at all for null. */
    fun sleepIn(minutes: Int?) {
        speech()?.sleepIn(minutes)
    }

    fun chooseVoice(voice: VoiceChoice) {
        speech()?.choose(voice)
    }

    /** Says the sentence being read in [voice], to hear it before choosing it. */
    fun sampleVoice(voice: VoiceChoice) {
        speech()?.sample(voice)
    }

    fun stopSample() {
        speech()?.stopSample()
    }

    fun refreshVoices() {
        speech()?.refreshVoices()
    }

    /** What's reading this PDF aloud, if anything is. */
    private fun speech(): Speech? =
        readAloud.speech.value?.takeIf { it.publication === spoken?.publication }

    /** Saves the place now, as when kendai goes into the background. */
    fun saveNow() {
        latest.value?.let { place -> appScope.launch { save(place) } }
    }

    fun setFit(fit: Fit) = setLayout { it.copy(fit = fit) }

    fun setTwoPages(twoPages: Boolean) = setLayout { it.copy(twoPages = twoPages) }

    fun setRightToLeft(rightToLeft: Boolean) = setLayout { it.copy(rightToLeft = rightToLeft) }

    private fun setLayout(change: (PageLayout) -> PageLayout) {
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        val layout = change(reading.layout)
        reading { it.copy(layout = layout) }
        saveLayout(layout)
    }

    private suspend fun save(place: PagePlace) {
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        places.keep(book.fingerprint, place.toLocator(reading.pages, mediaType))
    }

    /** What Readium would call the book's type, for its locators. */
    private val mediaType: MediaType
        get() =
            when (format) {
                BookFormat.Pdf -> MediaType.PDF
                BookFormat.Cbr -> MediaType.CBR
                else -> MediaType.CBZ
            }

    private inline fun reading(transform: (PagesUiState.Reading) -> PagesUiState.Reading) {
        mutableState.update { if (it is PagesUiState.Reading) transform(it) else it }
    }

    /** The reader as Settings has it now: in its look, and following its reading defaults. */
    private fun PagesUiState.withChoices(choices: Choices, eink: Boolean): PagesUiState {
        val look = choices.reading
        return when (this) {
            is PagesUiState.Opening -> copy(look = look, eink = eink)
            is PagesUiState.Failed -> copy(look = look, eink = eink)
            is PagesUiState.Reading -> copy(look = look, eink = eink).following(choices.defaults)
        }
    }

    /**
     * Keeping the screen on, and the volume keys turning pages, as [defaults] has for the book's
     * kind. Pages or scrolling stays as the book opened.
     */
    private fun PagesUiState.Reading.following(defaults: ReadingDefaults) =
        copy(
            screenOn = readingKind in defaults.screenOn,
            volumeTurnsPages = defaults.volumeTurnsPages,
        )

    override fun onCleared() {
        val place = latest.value
        val pagedBook = opened
        // Read-aloud reads the PDF, so it stops before the PDF is closed.
        spoken?.let { readAloud.stop(it.publication) }
        // The last place is saved, and only then is the book closed, whether or not that works,
        // once a search has stopped reading it.
        appScope.launch {
            try {
                if (place != null) save(place)
            } finally {
                search.stopped()
                pagedBook?.close()
            }
        }
    }

    companion object {
        private const val SAVE_AFTER_MILLIS = 1_000L

        fun factory(book: ReadBook) = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                PagesViewModel(
                    book = book,
                    openPages = container.opener::openPages,
                    places = container.places,
                    marks = container.marks,
                    settings = container.settings,
                    einkScreen = container.einkScreen,
                    appScope = container.scope,
                    readAloud = container.readAloud,
                    savedState = createSavedStateHandle(),
                )
            }
        }
    }
}

/** [bookmark] as the Bookmarks tab shows it, with its line of [outline]; null if it has no page. */
private fun rowOf(bookmark: Bookmark, outline: List<OutlineEntry>): BookmarkRow? {
    val page = bookmark.locator.toPagePlace()?.page ?: return null
    return BookmarkRow(
        id = bookmark.id,
        locator = bookmark.locator,
        name = bookmark.name,
        excerpt = bookmark.excerpt,
        page = page + 1,
        chapter = outline.getOrNull(outlineLineAt(outline, page))?.title,
    )
}

/** [found] as the search lists it, with its page and its line of [outline]. */
private fun foundRowOf(found: PdfFound, outline: List<OutlineEntry>) =
    FoundRow(
        key = "${found.page}:${found.at}",
        at = found,
        page = found.page + 1,
        chapter = outline.getOrNull(outlineLineAt(outline, found.page))?.title,
        snippet = found.snippet,
    )

/** The ids of those of [bookmarks] on the pages [shown], counting from 0. */
private fun hereOf(bookmarks: List<BookmarkRow>, shown: IntRange): ImmutableList<String> =
    bookmarks.filter { it.page - 1 in shown }.map { it.id }.toImmutableList()

/** Whether the pages [showing] hold the last of a book's [pages], but not its first. */
private fun atTheEnd(showing: IntRange, pages: Int): Boolean = pages - 1 in showing && 0 !in showing

/** The key the jumps Back can undo are kept under. */
private const val KEPT_JUMPS = "jumps"
