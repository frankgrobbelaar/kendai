package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.Choices
import io.github.frankgrobbelaar.kendai.FullRefresh
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.OpenPdfs
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.books.PdfText
import io.github.frankgrobbelaar.kendai.books.Searched
import io.github.frankgrobbelaar.kendai.books.searchTextOf
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.ShownBook
import io.github.frankgrobbelaar.kendai.places.Bookmark
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.places.pageNumber
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.speech.PdfSentence
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.Speech
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.SpokenPdf
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkRow
import io.github.frankgrobbelaar.kendai.ui.reader.Bookmarking
import io.github.frankgrobbelaar.kendai.ui.reader.FoundRow
import io.github.frankgrobbelaar.kendai.ui.reader.Further
import io.github.frankgrobbelaar.kendai.ui.reader.FurtherOffer
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightActions
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightRow
import io.github.frankgrobbelaar.kendai.ui.reader.Highlighting
import io.github.frankgrobbelaar.kendai.ui.reader.Jumps
import io.github.frankgrobbelaar.kendai.ui.reader.Move
import io.github.frankgrobbelaar.kendai.ui.reader.Moves
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.reader.SearchUi
import io.github.frankgrobbelaar.kendai.ui.reader.Searching
import io.github.frankgrobbelaar.kendai.ui.reader.SentenceSkips
import io.github.frankgrobbelaar.kendai.ui.reader.atTheEnd
import io.github.frankgrobbelaar.kendai.ui.reader.excerptOf
import io.github.frankgrobbelaar.kendai.ui.reader.exportText
import io.github.frankgrobbelaar.kendai.ui.reader.jumpsKept
import io.github.frankgrobbelaar.kendai.ui.reader.keptJumps
import io.github.frankgrobbelaar.kendai.ui.reader.readThrough
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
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
import org.readium.r2.shared.publication.Locator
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

    /**
     * The book called [title] opening: a comic read through first, as one in a RAR is, says how far
     * it's [listed].
     */
    data class Opening(
        override val kind: PagesKind,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
        val title: String = "",
        val listed: Float? = null,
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

    /**
     * A PDF locked with a password, named [name], asking for it: the last one tried was [wrong],
     * and while one is [trying], it waits. The password isn't part of the state, nor kept anywhere.
     */
    data class Password(
        val name: String,
        override val kind: PagesKind,
        val wrong: Boolean = false,
        val trying: Boolean = false,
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
        /**
         * This opening of the book, which differs once Android stopped kendai in the background and
         * it opened again: the pages, made anew, go to [start] then, where the voice can have read
         * on to meanwhile, not back to where they were.
         */
        val opened: Long,
        /** The pages on the screen, counting from 0: one, or two side by side. */
        val shown: IntRange,
        val layout: PageLayout,
        /** Whether the book itself says it's read right to left. */
        val bookRightToLeft: Boolean,
        /** The pages' pictures, which the screen draws as they're shown. */
        val pictures: PagePictures,
        /** The links on a PDF's pages, which the screen reads as they're shown. */
        val links: PageLinks = PageLinks(null),
        /** The text on a PDF's pages, which the screen reads as words are selected on them. */
        val texts: PageTexts = PageTexts(null),
        override val look: ReadingLook,
        override val eink: Boolean,
        /** The reader's bookmarks in the book, in reading order. */
        val bookmarks: ImmutableList<BookmarkRow> = persistentListOf(),
        /** The ids of the bookmarks on the pages [shown], which the ribbon takes away. */
        val here: ImmutableList<String> = persistentListOf(),
        /** The reader's highlights in a PDF, in reading order; null until they're read. */
        val highlights: ImmutableList<HighlightRow>? = null,
        /** The highlights as the pages draw them, by page, counting from 0. */
        val pageHighlights: ImmutableMap<Int, ImmutableList<PageHighlight>> = persistentMapOf(),
        /** The jumps Back can undo, each from the place it started. */
        val jumps: Jumps<PagePlace> = Jumps(),
        /** The search through a PDF's text; a comic has none. */
        val search: SearchUi<PdfFound> = SearchUi(),
        /**
         * Whether a PDF scrolls down the screen or turns pages, as chosen for it, or else as
         * Settings chose for PDFs.
         */
        val scroll: Boolean = false,
        /** Whether the screen stays on while the book is open, as Settings chose for its kind. */
        val screenOn: Boolean = false,
        /** Whether the volume keys turn pages, as Settings chose. */
        val volumeTurnsPages: Boolean = true,
        /** What a tap at each side of the page does, as Settings chose. */
        val tapSides: TapSides = TapSides.Sides,
        /** How often an e-ink screen is cleared as pages turn, as Settings chose. */
        val fullRefresh: FullRefresh = FullRefresh.Every6,
        /**
         * Whether a wide page shows a half at a time where pages turn one by one, as chosen for
         * every comic and PDF.
         */
        val splitWide: Boolean = false,
        /**
         * Whether the book is finished, as it opened at its end, or marked finished, and the reader
         * is still there: it offers to start again.
         */
        val startAgain: Boolean = false,
        /** Reading a PDF aloud, while it's starting, reading, or can't start; a comic has none. */
        val readAloud: ReadAloudUi? = null,
        /** The sentence read aloud last, which the pages follow and mark. */
        val voice: VoiceAt? = null,
        /** Where another of the user's devices got further in the book, offered as it opens. */
        val further: Further<PagePlace>? = null,
    ) : PagesUiState {
        /** The page being read, counting from 0: the first of those shown. */
        val page: Int
            get() = shown.first

        /**
         * A PDF scrolls down the screen unless pages were chosen for it, or for PDFs in Settings; a
         * comic turns a page at a time, as everything does in e-ink.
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

        /** The sentence the pages mark: the voice's, while the PDF is read aloud. */
        val marked: PdfSentence?
            get() = voice?.sentence?.takeIf { readAloud is ReadAloudUi.On }

        /**
         * Whether the volume keys turn pages: as Settings says, but not while the PDF is read
         * aloud, when they set its volume.
         */
        val volumeKeysTurnPages: Boolean
            get() = volumeTurnsPages && readAloud !is ReadAloudUi.On
    }
}

/**
 * The [sentence] of a PDF read aloud last, and the [move] the voice made to it, counting from 1:
 * the pages follow each move once, as the voice reads on while it plays, or the reader skips a
 * sentence. A sentence the voice was jumped to is no move, as the reader's jump takes the pages
 * there, so it keeps the voice's last move. A move isn't followed again as the screen is made anew,
 * and one made while kendai was out of sight is followed as it comes back.
 */
@Immutable data class VoiceAt(val sentence: PdfSentence, val move: Int)

private const val HALF = 0.5
private const val PERCENT = 100.0

/** What the page reader's screen asks for: moves are reported, choices are made. */
@Immutable
class PagesActions(
    /** Tries a password on a PDF locked with one. */
    val unlock: (password: String) -> Unit,
    /**
     * Where the reader is: the place to keep, the pages showing, and whether only a wide page's
     * first half of two shows.
     */
    val onMove: (place: PagePlace, showing: IntRange, firstHalf: Boolean) -> Unit,
    val setFit: (Fit) -> Unit,
    /** A PDF scrolls down the screen, or turns pages. */
    val setScroll: (Boolean) -> Unit,
    val setTwoPages: (Boolean) -> Unit,
    /** A wide page shows a half at a time, or whole, in every comic and PDF. */
    val setSplitWide: (Boolean) -> Unit,
    val setRightToLeft: (Boolean) -> Unit,
    /** Marks the page being read. */
    val bookmark: () -> Unit,
    val bookmarks: BookmarkActions,
    val highlights: HighlightActions,
    /**
     * The reader jumped from the page being read to a page, counting from 0: to words a search
     * found there, if it was a search's find.
     */
    val jumped: (page: Int, found: PdfFound?) -> Unit,
    /** Forgets the latest jump, saying the place it started, for Back to go to; null if none. */
    val back: () -> PagePlace?,
    val search: SearchActions,
    val readAloud: ReadAloudActions,
    /** The reader went where another device got further, or stayed: it isn't offered again. */
    val answerFurther: () -> Unit = {},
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
    /** Whose files the highlights are exported to, in whose words. */
    private val application: Application,
    /**
     * Opens the book's file as its pages, as [io.github.frankgrobbelaar.kendai.books.BookOpener]
     * does, a comic's first read saying how far it's got and stopping once the reader no longer
     * wants it, and a PDF locked with a password opening with the password given, if it's that one.
     */
    private val openPages:
        suspend (
            path: String,
            wanted: () -> Boolean,
            password: String?,
            listed: (Float) -> Unit,
        ) -> Opening<PagedBook>,
    private val places: Places,
    private val marks: Marks,
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /** Where a place still being saved as the reader closes finishes saving. */
    private val appScope: CoroutineScope,
    private val readAloud: ReadAloud,
    /** Where the jumps are kept while Android stops kendai in the background. */
    private val savedState: SavedStateHandle,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    /** Told while a PDF is open, which a server's PDFs wait for, as PDFium serves one at a time. */
    private val openPdfs: OpenPdfs = OpenPdfs(),
    /** Told while the book is open, until its last place is saved, which a job waits for. */
    private val openBooks: OpenBooks = OpenBooks(),
    /** Where the user's other devices left a book, newest first, as sync brings it in. */
    private val elsewhere: (fingerprint: String) -> Flow<Elsewhere?> = { flowOf(null) },
    /** How many times kendai's screen has been made anew, as when the phone turns. */
    turns: () -> Int = { 0 },
    /** Each time kendai comes back into the front, which opens the book again. */
    private val cameBack: Flow<Unit> = emptyFlow(),
    /** The book with this fingerprint as the library shows it, if it has it. */
    private val shownOf: suspend (fingerprint: String) -> ShownBook? = { null },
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

    private val mutableState =
        MutableStateFlow<PagesUiState>(PagesUiState.Opening(kind, title = title))
    val state: StateFlow<PagesUiState> = mutableState.asStateFlow()

    /** Offers where another of the user's devices got further in the book, as it opens. */
    val furtherOffer = FurtherOffer<PagePlace> { offer -> reading { it.copy(further = offer) } }

    private var opened: PagedBook? = null

    /** The PDF as read-aloud reads it, once it's open; a comic has no text to read. */
    private var spoken: SpokenPdf? = null

    /** The PDF's search, which keeps its text while it's open; a comic has no text to search. */
    private var pdfSearch: PdfSearch? = null

    /** Whether the pages have said where they are yet: the first place says if it's the end. */
    private var located = false

    /**
     * Whether the book was marked finished as it opened, which offers to start again from there.
     */
    private var markedFinished = false

    /** The reader's bookmarks in the book. */
    val bookmarks = Bookmarking(marks, book.fingerprint, appScope)

    /** The reader's highlights in a PDF. */
    val highlights =
        Highlighting(
            marks = marks,
            fingerprint = book.fingerprint,
            scope = appScope,
            documents = application.contentResolver,
            // A PDF's highlight is in the outline's entry its page is in, whatever words it takes.
            rowOf = { highlight, _ -> rowOf(highlight) },
            text = ::highlightsText,
        )

    /** The search through a PDF's text, which lists what's found as it's found. */
    val search =
        Searching(
            scope = viewModelScope,
            show = { change -> reading { it.copy(search = change(it.search)) } },
            find = ::find,
        )
    private val latest = MutableStateFlow<PagePlace?>(null)

    /**
     * The reader's moves, told from where the book is laid out, which isn't reading on: each place
     * with whether only the first half of its page shows, so turning to the second half is the
     * reader's doing, though the place is the same.
     */
    private val moves = Moves<Pair<PagePlace, Boolean>>(turns)

    /** Whether only the first half of a wide page split in two shows, so its end doesn't yet. */
    private val firstHalf = MutableStateFlow(false)

    /** Whether the place the book opened at, kept as it was left, was its end. */
    private var openedAtTheEnd = false

    /** How the pages are laid out, as the page bar chooses. */
    val layout = PageChoices(mutableState, book.fingerprint, places, settings, appScope)

    /** Read-aloud starting, or why it couldn't, until it's reading the PDF. */
    private val readAloudTrouble = MutableStateFlow<ReadAloudUi?>(null)
    private var startingToRead: Job? = null

    /**
     * The look for text after the pages without text reading aloud stopped in, while it looks
     * ([sayWhereReadingStopped]).
     */
    private var lookingForText: Job? = null

    /**
     * The look for text after reading aloud stops ends if it goes wrong, logging only how. A page
     * PDFium can't open doesn't end it, but has no text, as reading has it.
     */
    private val failedLookingForText = CoroutineExceptionHandler { _, e ->
        // Only what went wrong: what it says can hold the page's text.
        Log.w(TAG, "Looking for text after read-aloud stopped failed: ${e.javaClass.name}")
    }

    /** The voice going where the reader jumped, until it reads on from there. */
    private var voiceJump: Job? = null

    /**
     * How many moves the voice has made for the pages to follow, kept while Android stops kendai in
     * the background, as the screen keeps the last it followed.
     */
    private var voiceMoves: Int = savedState[VOICE_MOVES] ?: 0

    /**
     * The sentence the voice moved to last, since it started or jumped: said again, as the first is
     * by Readium once the voice has started there, it's no move.
     */
    private var movedTo: PdfSentence? = null

    /**
     * How many skips the voice had made as it read the last sentence heard: a sentence it's skipped
     * to is followed even while it's paused.
     */
    private var skipsSeen = 0

    /** Sentences skipped, which the PDF finds itself after a jump while the voice is paused. */
    private val sentenceSkips =
        SentenceSkips(viewModelScope, ::speech, { spoken }) { heard(it, follow = true) }

    /** This opening of the book, for the screen to tell from the one before Android stopped it. */
    private val thisOpening = Random.nextLong()

    /** The sentence the voice was reading where each jump started, for Back to read on from. */
    private val readBefore = mutableMapOf<PagePlace, PdfSentence>()

    /** This PDF being read aloud, while it is. */
    private val speaking: Flow<SpeechState?> =
        readAloud.speech.flatMapLatest { speech ->
            speech?.takeIf { it.publication === spoken?.publication }?.state ?: flowOf(null)
        }

    init {
        if (kind == PagesKind.Pdf) openPdfs.opened()
        openBooks.opened(book.fingerprint)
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
            combine(latest.filterNotNull(), firstHalf) { place, _ -> place }
                .debounce(SAVE_AFTER_MILLIS)
                .collect { save(it) }
        }
        viewModelScope.launch {
            combine(speaking, readAloudTrouble) { speech, trouble ->
                    speech?.let(ReadAloudUi::On) ?: trouble
                }
                .collect { readAloud -> reading { it.copy(readAloud = readAloud) } }
        }
        viewModelScope.launch { followTheVoice() }
        viewModelScope.launch { stopWithTheVoice() }
    }

    /**
     * As the voice stops, from wherever, the PDF stops being read for it, its pages read ahead too,
     * and a jump finding where it reads on from. If it read on into a long run of pages without
     * text, it says which page it stopped after ([sayWhereReadingStopped]): once the voice has read
     * to them, not if it's stopped before, as from the notification, as Readium's speech reader
     * gives up a sentence early. As any book's voice stops, read-aloud starting stops too, so it
     * doesn't start, nor say it's starting, after that: starting holds the voice before it, which
     * goes only once the PDF reads ([ReadAloud.startAt]).
     */
    private suspend fun stopWithTheVoice() {
        var voice: Speech? = null
        var reading: Speech? = null
        readAloud.speech.collect { speech ->
            if (voice != null && speech == null) {
                startingToRead?.cancel()
                readAloudTrouble.update { if (it == ReadAloudUi.Starting) null else it }
            }
            voice = speech
            val stopped = reading?.takeIf { speech?.publication !== it.publication }
            reading = speech?.takeIf { it.publication === spoken?.publication }
            val pdf = spoken
            if (stopped == null || pdf == null) return@collect
            voiceJump?.cancel()
            val after = pdf.gaveUpAfter()
            pdf.stopReading()
            if (stopped.ended && after != null) sayWhereReadingStopped(pdf, after)
        }
    }

    /**
     * Says reading aloud stopped [after] that page, at a long run of pages without text, if the PDF
     * has text after them ([SpokenPdf.goesOnAfter]); if not, that's its end, where reading ends
     * quietly. As PDFium opens page after page for it, the look stops once reading aloud starts
     * again, jumps or stops; and it says nothing if read-aloud has said something else meanwhile.
     */
    private fun sayWhereReadingStopped(pdf: SpokenPdf, after: Int) {
        lookingForText =
            viewModelScope.launch(failedLookingForText) {
                if (pdf.goesOnAfter(after)) {
                    val stopped = ReadAloudUi.CantStart(ReadAloudTrouble.NoTextAfter(after))
                    readAloudTrouble.compareAndSet(null, stopped)
                }
            }
    }

    /**
     * Finds each sentence Readium's speech reader says it reads on its page, for the pages to mark,
     * and to follow while it plays, or as it's skipped to, from wherever it's skipped. Once the
     * voice starts again or jumps, Readium doesn't say the first sentence it reads, which the
     * reader finds itself, and it can still say one it read, or was skipped to, before: one from
     * before isn't found ([SpokenPdf.sentenceOn]). The last is found even once reading ends, so the
     * pages show where it ended.
     */
    private suspend fun followTheVoice() {
        speaking
            .filterNotNull()
            .distinctUntilChangedBy { it.sentence }
            .collectLatest { speech ->
                val sentence = spoken?.sentenceOn(speech.sentence) ?: return@collectLatest
                heard(sentence, follow = speech.playing || speech.skips != skipsSeen)
                skipsSeen = speech.skips
            }
    }

    /**
     * The voice reads [sentence]: the pages mark it, and as a move to it, unless it's the last
     * move's, [follow] it. The pages follow the voice only while kendai is on the screen, so the
     * place follows a move's page too, zoomed in as it was, to be kept when the PDF is listened to
     * out of sight; a place on that page already, as the pages have it, stays as it is.
     */
    private fun heard(sentence: PdfSentence, follow: Boolean) {
        val last = movedTo
        if (follow && (last?.page != sentence.page || last.index != sentence.index)) {
            movedTo = sentence
            voiceMoves++
            savedState[VOICE_MOVES] = voiceMoves
            val place = latest.value
            if (place?.page != sentence.page) {
                latest.value = place?.copy(page = sentence.page, y = 0f) ?: PagePlace(sentence.page)
            }
        }
        val voice = VoiceAt(sentence, voiceMoves)
        reading { it.copy(voice = voice) }
    }

    /**
     * Opens the book, with [password] if it's a PDF locked with one, and reads it; or says why it
     * can't, asking for the password of a PDF locked with one, as it does again if [password] isn't
     * it.
     */
    private suspend fun open(password: String? = null) {
        // Opened in full even if the reader is left meanwhile, so it can be closed again; only a
        // comic's long first read through its archive stops early.
        val reader = currentCoroutineContext().job
        val opening =
            withContext(NonCancellable) {
                openPages(book.path, reader::isActive, password, ::listed)
            }
        if (!currentCoroutineContext().isActive) {
            (opening as? Opening.Ready)?.book?.close()
            return
        }
        when (opening) {
            is Opening.Ready -> read(opening.book)
            is Opening.Failed ->
                mutableState.update {
                    if (opening.why == OpenFailure.Password) {
                        val wrong = password != null
                        PagesUiState.Password(
                            book.name,
                            kind,
                            wrong,
                            look = it.look,
                            eink = it.eink,
                        )
                    } else {
                        PagesUiState.Failed(opening.why, title, book.name, kind, it.look, it.eink)
                    }
                }
        }
    }

    /** How far a comic's first read through its archive has got, while it opens. */
    private fun listed(far: Float) = mutableState.update {
        if (it is PagesUiState.Opening) it.copy(listed = far) else it
    }

    /**
     * Tries [password] on a PDF locked with one, unless one is being tried already. It's only
     * passed on to open the PDF, and isn't kept, so the PDF asks for it again each time it opens.
     */
    fun unlock(password: String) {
        val asking = mutableState.value as? PagesUiState.Password ?: return
        if (asking.trying) return
        // A wrong password's message goes as the next is tried, to come back if it's wrong too.
        mutableState.value = asking.copy(wrong = false, trying = true)
        viewModelScope.launch { open(password) }
    }

    /** Reads [pagedBook], now that it's open, where it was left. */
    private suspend fun read(pagedBook: PagedBook) {
        opened = pagedBook
        spoken = (pagedBook as? PdfText)?.let { SpokenPdf(it, title, compute) }
        pdfSearch = (pagedBook as? PdfText)?.let(::PdfSearch)
        val pages = pagedBook.pageCount
        fun placeOf(locator: Locator) =
            locator.toPagePlace()?.let { it.copy(page = it.page.coerceAtMost(pages - 1)) }
        // This device's own place, before the place it opens at is kept.
        val here = places.here(book.fingerprint)
        markedFinished = places.markedFinished(book.fingerprint)
        val kept = places.of(book.fingerprint)
        openedAtTheEnd = kept?.atTheEnd == true
        val start = kept?.let(::placeOf) ?: PagePlace(page = 0)
        val choices = settings.choices.first()
        mutableState.value =
            PagesUiState.Reading(
                    title = title,
                    kind = kind,
                    pages = pages,
                    aspects = pagedBook.aspects?.toImmutableList(),
                    outline = pagedBook.outline.toImmutableList(),
                    start = start,
                    opened = thisOpening,
                    shown = start.page..start.page,
                    layout = places.pageLayoutOf(book.fingerprint),
                    bookRightToLeft = pagedBook.rightToLeft ?: false,
                    pictures = PagePictures(pagedBook),
                    links = PageLinks(pagedBook as? PdfText),
                    texts = PageTexts(pagedBook as? PdfText),
                    look = choices.reading,
                    eink = choices.einkMode.isOn(einkScreen),
                    // Back still goes back after Android stopped kendai in the background.
                    jumps = jumpsKept(savedState[KEPT_JUMPS]) { locatorOf(it)?.toPagePlace() },
                    scroll =
                        places.scrollOf(book.fingerprint)
                            ?: (readingKind in choices.defaults.scrolling),
                )
                .following(choices.defaults)
        offerFurther(here, ::placeOf)
        coroutineScope {
            launch {
                bookmarks.all.collect { bookmarks ->
                    reading { reading ->
                        val rows = bookmarks.mapNotNull { rowOf(it, reading.outline) }
                        reading.copy(
                            bookmarks = rows.toImmutableList(),
                            here = hereOf(rows, reading.shown),
                        )
                    }
                }
            }
            highlights.all.collect { highlights ->
                reading { reading ->
                    val rows = highlights.mapNotNull { rowOf(it, reading.outline) }
                    reading.copy(
                        highlights = rows.toImmutableList(),
                        pageHighlights = pageHighlightsOf(rows),
                    )
                }
            }
        }
    }

    /** [highlight] as the Highlights tab lists it; null until the book is open. */
    private fun rowOf(highlight: Highlight): HighlightRow? {
        val reading = state.value as? PagesUiState.Reading ?: return null
        return rowOf(highlight, reading.outline)
    }

    /**
     * The PDF's highlights as text, to save or share, once it's open: as they're kept, rather than
     * as the screen has them, which may not be yet, as when Android stopped kendai while the reader
     * chose where to save them, and the PDF is opening again.
     */
    private suspend fun highlightsText(): String {
        val reading = state.filterIsInstance<PagesUiState.Reading>().first()
        val rows = highlights.all.first().mapNotNull { rowOf(it, reading.outline) }
        return exportText(application.resources, reading.title, rows)
    }

    /**
     * Where the reader is now: [place] to keep, and the pages [showing] to say, of which only the
     * first half of two shows, if [firstHalf], of a wide page split in two. A book that opens at
     * its end offers to start again, until other pages show; so does one marked finished, anywhere
     * but its first page, until the reader moves on from there. A last page split in two is the end
     * only at its second half, unless the book opened there having been read to its end, as only
     * the page is kept.
     */
    fun onMove(place: PagePlace, showing: IntRange, firstHalf: Boolean = false) {
        if (opened == null) return
        latest.value = place
        this.firstHalf.value = firstHalf
        val opening = !located
        located = true
        // The page being read: the place's, if it's one of two shown, as a spread laid out anew
        // keeps the one the reader was on.
        val page = (place.page.takeIf { it in showing } ?: showing.first) + 1
        val move = moves.on(page, place to firstHalf)
        if (move == Move.Moved) furtherOffer.readOn() else furtherOffer.laidOut()
        // Only the pages: the zoom changes every frame of a pinch, and the screen has it already.
        reading {
            val ended = atTheEnd(showing, it.pages) && (!firstHalf || opening && openedAtTheEnd)
            val finished = ended || markedFinished && move != Move.Moved && 0 !in showing
            it.copy(
                shown = showing,
                here = if (showing == it.shown) it.here else hereOf(it.bookmarks, showing),
                jumps = it.jumps.movedTo(showing.first + 1),
                startAgain = (opening || it.startAgain) && finished,
            )
        }
    }

    /**
     * Marks the page being read, which is known by its first words once a PDF's page has been read
     * for them.
     */
    fun bookmark() {
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        val page = PagePlace(reading.page).toLocator(reading.pages, mediaType)
        bookmarks.add(page)
        val pdf = opened as? PdfText ?: return
        viewModelScope.launch {
            val words =
                try {
                    pdf.readText(reading.page) { excerptOf(searchTextOf(it.text).text) }
                } catch (_: IOException) {
                    // A page PDFium can't open has no words to know it by.
                    null
                }
            if (!words.isNullOrEmpty()) bookmarks.describe(page, words)
        }
    }

    /**
     * The reader jumped from the place being read to [page], to words a search [found] there if it
     * was a search's find: the pages show it at once, so it's there already. A PDF read aloud reads
     * on from the top of the page, or from the start of the paragraph that holds the words found.
     */
    fun jumped(page: Int, found: PdfFound?) {
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        moves.jumped()
        val from = latest.value ?: reading.start
        val said = reading.voice?.sentence
        if (said != null && speech() != null) readBefore[from] = said else readBefore.remove(from)
        reading { it.copy(jumps = it.jumps.jumping(from, it.page + 1).arrived(page + 1)) }
        // Only the sentences of the jumps Back can undo are kept.
        val froms = (mutableState.value as? PagesUiState.Reading)?.jumps?.made?.map { it.from }
        readBefore.keys.retainAll(froms.orEmpty().toSet())
        readOnFrom(page, found = found)
    }

    /**
     * Forgets the latest jump, saying the place it started, for Back to go to; null if none. A PDF
     * read aloud reads on from the sentence it was reading there, or the top of its page.
     */
    fun back(): PagePlace? {
        val reading = mutableState.value as? PagesUiState.Reading ?: return null
        val from = reading.jumps.latest?.from ?: return null
        reading { it.copy(jumps = it.jumps.back().arrived(from.page + 1)) }
        val said = readBefore.remove(from)
        if (said != null) readOnFrom(said.page, said.index) else readOnFrom(from.page)
        return from
    }

    /** Looks for [words] through a PDF, once it's open, each find as the search lists it. */
    private fun find(words: String): Flow<Searched<FoundRow<PdfFound>>>? {
        val search = pdfSearch ?: return null
        val outline = (mutableState.value as? PagesUiState.Reading)?.outline ?: return null
        return search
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
            .flowOn(compute)
    }

    /**
     * Reads the PDF aloud from the top of the page being read, the first of two side by side; or
     * says there's nothing to read, without starting a voice, if there's no text on the page or the
     * pages after it ([SpokenPdf.startAt]).
     */
    fun startReadingAloud() {
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        startReadingAloud(reading.page)
    }

    /**
     * Reads the PDF aloud from [sentence] of [page], or the paragraph there holding words [found],
     * the pages following it; or says why it can't, without starting a voice.
     */
    private fun startReadingAloud(page: Int, sentence: Int = 0, found: PdfFound? = null) {
        val pdf = spoken ?: return
        startingToRead?.cancel()
        voiceJump?.cancel()
        lookingForText?.cancel()
        pdf.newTurn()
        movedTo = null
        skipsSeen = 0
        readAloudTrouble.value = ReadAloudUi.Starting
        startingToRead = viewModelScope.launch {
            val start = pdf.startAt(page, sentence, found)
            if (start == null) {
                readAloudTrouble.value = ReadAloudUi.CantStart(pdf.nothingFrom(page))
                return@launch
            }
            val shown = shownOf(book.fingerprint)
            val trouble =
                readAloud.startAt(
                    pdf.publication,
                    pdf.readFrom(start),
                    author = shown?.author,
                    cover = shown?.cover,
                    // As for a PDF opened from outside the library, which keeps no cover for it.
                    drawn = { opened?.let { firstPageSmall(it) } },
                )
            // Unless what was read aloud before was stopped meanwhile, so it didn't start.
            if (trouble == null && speech() != null) heard(start, follow = true)
            readAloudTrouble.value = trouble?.let(ReadAloudUi::CantStart)
        }
    }

    /** Stops reading aloud, or starting to, or saying why it couldn't. */
    fun stopReadingAloud() {
        startingToRead?.cancel()
        voiceJump?.cancel()
        lookingForText?.cancel()
        readAloudTrouble.value = null
        spoken?.let {
            it.stopReading()
            readAloud.stop(it.publication)
        }
    }

    /**
     * Reads on from [sentence] of [page], where the reader jumped, or the paragraph there holding
     * words [found], if the PDF is being read aloud, or starts reading there if read-aloud is still
     * starting. The voice holds meanwhile, so the pages aren't taken back to the sentences it
     * reads, and the mark goes until the sentence it reads first there is found; a jump made before
     * that is passed over. With nothing to read from there, reading aloud stops, saying so.
     */
    private fun readOnFrom(page: Int, sentence: Int = 0, found: PdfFound? = null) {
        if (startingToRead?.isActive == true) return startReadingAloud(page, sentence, found)
        // Even after reading aloud has stopped: it's said where it stopped only if it's still
        // there.
        lookingForText?.cancel()
        val pdf = spoken ?: return
        val speech = speech() ?: return
        speech.hold()
        voiceJump?.cancel()
        sentenceSkips.forget()
        pdf.newTurn()
        movedTo = null
        skipsSeen = speech.skips
        reading { it.copy(voice = null) }
        voiceJump = viewModelScope.launch {
            val start = pdf.startAt(page, sentence, found)
            // Unless reading aloud stopped meanwhile, as from the notification.
            if (speech() !== speech) return@launch
            if (start == null) {
                stopReadingAloud()
                readAloudTrouble.value = ReadAloudUi.CantStart(pdf.nothingFrom(page))
            } else {
                heard(start, follow = false)
                speech.readOn(pdf.readFrom(start))
            }
        }
    }

    fun playOrPause() {
        speech()?.playOrPause()
    }

    fun previousSentence() = sentenceSkips.skip(-1)

    fun nextSentence() = sentenceSkips.skip(1)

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

    /**
     * Lets go of what a PDF holds to say where its links go ([PdfText.releaseLinks]), as kendai
     * goes into the background, where Android may want the memory.
     */
    fun releaseLinks() {
        (opened as? PdfText)?.releaseLinks()
    }

    /**
     * Offers where another device got further in the book than [here], this device's place as it
     * opened, which [placeOf] reads; and again, from this device's place then, each time kendai
     * comes back into the front, which opens the book again.
     */
    private fun offerFurther(here: PlaceEntity?, placeOf: (Locator) -> PagePlace?) {
        val placeIn = { json: String -> locatorOf(json)?.let(placeOf) }
        val watch = { from: PlaceEntity?, shown: PagePlace? ->
            furtherOffer.watch(viewModelScope, from, elsewhere(book.fingerprint), placeIn, shown) {
                it.page + 1
            }
        }
        watch(here, null)
        viewModelScope.launch {
            cameBack.collect {
                moves.cameBack()
                watch(places.here(book.fingerprint), latest.value)
            }
        }
    }

    private suspend fun save(place: PagePlace) {
        val reading = mutableState.value as? PagesUiState.Reading ?: return
        // Read through once the last page shows, as the other readers count their last screen,
        // though the book opens again at the place kept: the top row's page, or a spread's first.
        // A page split in two shows whole only at its second half.
        val half = firstHalf.value
        val last = reading.pages - 1 in reading.shown && !half
        val locator =
            place.toLocator(reading.pages, mediaType).readThrough(reading.pages, last, half)
        places.keep(book.fingerprint, locator, opening = moves.laidOut(place to half)) { kept ->
            kept.pageNumber()?.let { it - 1 in reading.shown } == true
        }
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
            is PagesUiState.Password -> copy(look = look, eink = eink)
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
            tapSides = defaults.tapSides,
            fullRefresh = defaults.fullRefresh,
            splitWide = defaults.splitWide,
        )

    override fun onCleared() {
        if (kind == PagesKind.Pdf) openPdfs.closed()
        val place = latest.value
        val pagedBook = opened
        // Read-aloud reads the PDF, so it stops before the PDF is closed.
        spoken?.let {
            it.stopReading()
            readAloud.stop(it.publication)
        }
        // The last place is saved, and only then is the book closed, whether or not that works,
        // once a search has stopped reading it.
        appScope.launch {
            try {
                if (place != null) save(place)
            } finally {
                search.stopped()
                pagedBook?.close()
                openBooks.closed(book.fingerprint)
            }
        }
    }

    companion object {
        private const val SAVE_AFTER_MILLIS = 1_000L

        fun factory(book: ReadBook) = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                PagesViewModel(
                    book = book,
                    application = application,
                    openPages = container.opener::openPages,
                    places = container.places,
                    marks = container.marks,
                    settings = container.settings,
                    einkScreen = container.einkScreen,
                    appScope = container.scope,
                    readAloud = container.readAloud,
                    savedState = createSavedStateHandle(),
                    openPdfs = container.openPdfs,
                    openBooks = container.openBooks,
                    elsewhere = container.sync::elsewhere,
                    turns = { container.front.turns },
                    cameBack = container.front.cameBack,
                    shownOf = container.library::shownOf,
                )
            }
        }
    }
}

/**
 * [highlight] as the Highlights tab lists it, with its page and its line of [outline]; null if it's
 * on no page.
 */
private fun rowOf(highlight: Highlight, outline: List<OutlineEntry>): HighlightRow? {
    val page = highlight.locator.toPagePlace()?.page ?: return null
    return HighlightRow(
        id = highlight.id,
        locator = highlight.locator,
        colour = highlight.colour,
        note = highlight.note,
        page = page + 1,
        chapter = outline.getOrNull(outlineLineAt(outline, page))?.title,
    )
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

/** The key the voice's moves are counted under. */
private const val VOICE_MOVES = "voiceMoves"

private const val TAG = "PagesViewModel"

/**
 * [book]'s first page drawn small, as a JPEG's bytes, the picture read-aloud shows of it; null if
 * it can't be drawn, as once the book is closed.
 */
private suspend fun firstPageSmall(book: PagedBook): ByteArray? {
    val page = book.page(0, COVER_SIDE, COVER_SIDE) ?: return null
    return withContext(Dispatchers.Default) {
        try {
            ByteArrayOutputStream()
                .also { page.compress(Bitmap.CompressFormat.JPEG, COVER_QUALITY, it) }
                .toByteArray()
        } finally {
            page.recycle()
        }
    }
}

/** The longest side of read-aloud's picture of a PDF, as big as Readium makes a book's cover. */
private const val COVER_SIDE = 400

private const val COVER_QUALITY = 85

/** The sentence reading starts at for [sentence] of [page], or for words [found] there. */
private suspend fun SpokenPdf.startAt(page: Int, sentence: Int, found: PdfFound?): PdfSentence? =
    if (found != null) startAt(found) else startAt(page, sentence)
