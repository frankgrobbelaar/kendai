package io.github.frankgrobbelaar.kendai.ui.reader.guide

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
import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.books.GuideSearch
import io.github.frankgrobbelaar.kendai.books.GuideSection
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.Searched
import io.github.frankgrobbelaar.kendai.books.SectionsFrom
import io.github.frankgrobbelaar.kendai.books.hasWords
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.places.Bookmark
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.places.toGuidePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.speech.GuideSentence
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.Speech
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.SpokenGuide
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkRow
import io.github.frankgrobbelaar.kendai.ui.reader.Bookmarking
import io.github.frankgrobbelaar.kendai.ui.reader.FoundRow
import io.github.frankgrobbelaar.kendai.ui.reader.Further
import io.github.frankgrobbelaar.kendai.ui.reader.FurtherOffer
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
import io.github.frankgrobbelaar.kendai.ui.reader.excerptOf
import io.github.frankgrobbelaar.kendai.ui.reader.jumpsKept
import io.github.frankgrobbelaar.kendai.ui.reader.keptJumps
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Locator

/**
 * The guide reader's screen: opening, a guide that couldn't be opened, or a guide being read, each
 * in the reading look, so a dark page doesn't flash light while a guide opens.
 */
sealed interface GuideUiState {
    val look: ReadingLook
    val eink: Boolean

    data class Opening(
        /** The guide's title, for the bar over it while it opens. */
        val title: String = "",
        /**
         * How far it's been read through, from 0 to 1, the first time it's opened; null until it
         * says, and if its index is kept.
         */
        val done: Float? = null,
        /**
         * Whether what it's read through for can be kept, so it's read through only this once, as
         * far as can be told before.
         */
        val keeping: Boolean = true,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : GuideUiState

    data class Failed(
        val why: OpenFailure,
        /** The guide's title, for the bar over it, and to say which guide it is. */
        val title: String,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : GuideUiState

    data class Reading(
        val title: String,
        /** The guide's lines, which the screen reads as it shows them. */
        val lines: GuideLines,
        val sections: ImmutableList<GuideSection>,
        val sectionsFrom: SectionsFrom,
        /** Where the guide opened. */
        val start: GuidePlace,
        /**
         * This opening of the guide, which differs once Android stopped kendai in the background
         * and it opened again: the screen, made anew, goes to [start] then, where the voice can
         * have read on to meanwhile, not back to where it was.
         */
        val opened: Long,
        /**
         * The lines on the screen, if only in part, counting from 0: from the first with half a row
         * of it or more on the screen.
         */
        val shown: IntRange,
        override val look: ReadingLook,
        override val eink: Boolean,
        /** The reader's bookmarks in the guide, in reading order. */
        val bookmarks: ImmutableList<BookmarkRow> = persistentListOf(),
        /** The ids of the bookmarks on the lines [shown], which the ribbon takes away. */
        val here: ImmutableList<String> = persistentListOf(),
        /** The jumps Back can undo, each from the place it started. */
        val jumps: Jumps<GuidePlace> = Jumps(),
        val search: SearchUi<GuideFound> = SearchUi(),
        /** Whether the screen stays on while the guide is open, as Settings chose for guides. */
        val screenOn: Boolean = false,
        /** Whether the volume keys turn a screen, as Settings chose. */
        val volumeTurnsPages: Boolean = true,
        /** What a tap at each side of the guide does, as Settings chose. */
        val tapSides: TapSides = TapSides.Sides,
        /** How often an e-ink screen is cleared as the guide turns, as Settings chose. */
        val fullRefresh: FullRefresh = FullRefresh.Every6,
        /** Reading the guide aloud, while it's starting, reading, or can't start. */
        val readAloud: ReadAloudUi? = null,
        /** The sentence read aloud last, which the guide follows and marks. */
        val voice: GuideVoice? = null,
        /** Where another of the user's devices got further in the guide, offered as it opens. */
        val further: Further<GuidePlace>? = null,
        /**
         * Whether the guide is finished, as it opened at its end, or marked finished, and the
         * screen is still there: it offers to start again.
         */
        val startAgain: Boolean = false,
    ) : GuideUiState {
        /** How many lines the guide has. */
        val total: Int
            get() = lines.count

        /** The line at the top of the screen, counting from 0. */
        val line: Int
            get() = shown.first

        /** The section the line at the top of the screen is in, if it's in one. */
        val section: GuideSection?
            get() = lines.index.sectionAt(line)

        /** How far through the guide, from 0 to 1, for the bar's knob: the top line's middle. */
        val progression: Double
            get() = (line + HALF) / total

        /** How far through the guide the screen is, in whole percent, as [readOf] says. */
        val percent: Int
            get() = (readOf(shown, total) * PERCENT).toInt()

        /** The sentence the guide marks: the voice's, while the guide is read aloud. */
        val marked: GuideSentence?
            get() = voice?.sentence?.takeIf { readAloud is ReadAloudUi.On }

        /**
         * Whether the volume keys turn a screen: as Settings says, but not while the guide is read
         * aloud, or starting to be, when they set its volume.
         */
        val volumeKeysTurnPages: Boolean
            get() =
                volumeTurnsPages &&
                    readAloud !is ReadAloudUi.On &&
                    readAloud != ReadAloudUi.Starting
    }
}

/**
 * The [sentence] of a guide read aloud last, and the [move] the voice made to it, counting from 1:
 * the guide follows each move once, as the voice reads on, or the reader skips a sentence. A
 * sentence the voice was jumped to is no move, as the reader's jump takes the guide there, so it
 * keeps the voice's last move. A move isn't followed again as the screen is made anew, and one made
 * while kendai was out of sight is followed as it comes back.
 */
@Immutable data class GuideVoice(val sentence: GuideSentence, val move: Int)

/**
 * How far through a guide of [total] lines the lines [shown] on the screen are, from 0 to 1: the
 * line at the top's share of the guide before it, so the first screen is none of it, and all of it
 * once its end is on the screen.
 */
private fun readOf(shown: IntRange, total: Int): Double =
    if (shown.last >= total - 1) 1.0 else shown.first.toDouble() / total

private const val HALF = 0.5
private const val PERCENT = 100

/** What the guide reader's screen asks for: moves are reported, choices are made. */
@Immutable
class GuideActions(
    val onMove: (place: GuidePlace, shown: IntRange) -> Unit,
    /** Marks the lines being read. */
    val bookmark: () -> Unit,
    val bookmarks: BookmarkActions,
    /**
     * The reader jumped from the place being read, the top of the screen landing at [GuidePlace],
     * to a line, which read-aloud reads on from, though the screen can't bring it to its top, as
     * near the guide's end: to words a search found on it, if it was a search's find.
     */
    val jumped: (to: GuidePlace, found: GuideFound?, line: Int) -> Unit,
    /** Forgets the latest jump, saying the place it started, for Back to go to; null if none. */
    val back: () -> GuidePlace?,
    val search: SearchActions,
    val toggleNight: () -> Unit,
    val readAloud: ReadAloudActions,
    /** The reader went where another device got further, or stayed: it isn't offered again. */
    val answerFurther: () -> Unit = {},
)

/**
 * Opens a plain-text guide and keeps its place: it opens where it was left, and the place is saved
 * a moment after each move, as kendai goes into the background, and as the guide is left, which
 * then closes. It reads the guide aloud, too, as [ReadAloud] reads a book ([SpokenGuide]).
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class GuideViewModel(
    private val book: ReadBook,
    private val guides: Guides,
    private val places: Places,
    marks: Marks,
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /** Where a place still being saved as the reader closes finishes saving. */
    private val appScope: CoroutineScope,
    private val readAloud: ReadAloud,
    /**
     * Where the jumps, and how many moves the voice made, are kept while Android stops kendai in
     * the background.
     */
    private val savedState: SavedStateHandle,
    /**
     * Told while the guide is open, until its last place is saved, which Clear reading data and a
     * job wait for.
     */
    private val openBooks: OpenBooks = OpenBooks(),
    /** Where the user's other devices left a book, newest first, as sync brings it in. */
    private val elsewhere: (fingerprint: String) -> Flow<Elsewhere?> = { flowOf(null) },
    /** How many times kendai's screen has been made anew, as when the phone turns. */
    turns: () -> Int = { 0 },
    /** Each time kendai comes back into the front, which opens the guide again. */
    private val cameBack: Flow<Unit> = emptyFlow(),
) : ViewModel() {
    private val mutableState =
        MutableStateFlow<GuideUiState>(
            GuideUiState.Opening(title = BookDetails.titleFromName(book.name))
        )

    /** Offers where another of the user's devices got further in the guide, as it opens. */
    val furtherOffer = FurtherOffer<GuidePlace> { offer -> reading { it.copy(further = offer) } }
    val state: StateFlow<GuideUiState> = mutableState.asStateFlow()

    private var opened: Guide? = null

    /** The reader's bookmarks in the guide. */
    val bookmarks = Bookmarking(marks, book.fingerprint, appScope)

    /** The search through the guide, which lists what's found as it's found. */
    val search =
        Searching(
            scope = viewModelScope,
            show = { change -> reading { it.copy(search = change(it.search)) } },
            find = ::find,
        )

    /** Where the screen is now, and how far through the guide that's read. */
    private val latest = MutableStateFlow<Moved?>(null)

    /** The reader's moves, told from where the guide is laid out, which isn't reading on. */
    private val moves = Moves<Moved>(turns)

    /** Whether the screen has said where it is yet: the first place says if it's the end. */
    private var located = false

    /** Whether the guide was marked finished as it opened, which offers to start again there. */
    private var markedFinished = false

    /** The guide as read-aloud reads it, once it's open. */
    private var spoken: SpokenGuide? = null

    /** Read-aloud starting, or why it can't; null while it reads, and once that's put away. */
    private val readAloudTrouble = MutableStateFlow<ReadAloudUi?>(null)

    /** Read-aloud starting, until it reads or says why it can't. */
    private var startingToRead: Job? = null

    /** The voice being sent where the reader jumped, until it's there. */
    private var voiceJump: Job? = null

    /**
     * How many moves the voice has made for the guide to follow, kept while Android stops kendai in
     * the background, as the screen keeps the last it followed.
     */
    private var voiceMoves: Int = savedState[VOICE_MOVES] ?: 0

    /**
     * The sentence the voice moved to last, since it started or jumped: said again, as the first is
     * by Readium once the voice has started there, it's no move.
     */
    private var movedTo: GuideSentence? = null

    /** Sentences skipped, which the guide finds itself after a jump while the voice is paused. */
    private val sentenceSkips =
        SentenceSkips(viewModelScope, ::speech, { spoken }) { heard(it, follow = true) }

    /** The sentence the voice was reading where each jump started, for Back to read on from. */
    private val readBefore = mutableMapOf<GuidePlace, GuideSentence>()

    /** This opening of the guide, for the screen to tell from the one before Android stopped it. */
    private val thisOpening = Random.nextLong()

    /** This guide being read aloud, while it is. */
    private val speaking: Flow<SpeechState?> =
        readAloud.speech.flatMapLatest { speech ->
            speech?.takeIf { it.publication === spoken?.publication }?.state ?: flowOf(null)
        }

    init {
        openBooks.opened(book.fingerprint)
        // The look follows Settings and the other readers' night button.
        viewModelScope.launch {
            settings.choices.collect { now ->
                val eink = now.einkMode.isOn(einkScreen)
                mutableState.update { it.withChoices(now, eink) }
            }
        }
        viewModelScope.launch { open() }
        viewModelScope.launch {
            state
                .mapNotNull { it as? GuideUiState.Reading }
                .distinctUntilChangedBy { it.jumps.made }
                .collect { reading ->
                    savedState[KEPT_JUMPS] =
                        keptJumps(reading.jumps) { place ->
                            place.toLocator(reading.total).toJSON().toString()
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
        viewModelScope.launch { stopWithTheVoice() }
    }

    /**
     * Finds each sentence Readium's speech reader says it reads, for the guide to mark and follow
     * wherever the voice goes: as it reads on, or is skipped a sentence back or on, from the
     * reader, the notification or a headset, playing or paused. Once the voice starts again or
     * jumps, Readium doesn't say the first sentence it reads, which the reader finds itself, and it
     * can still say one it read before: one from before isn't found ([SpokenGuide.sentenceOn]). The
     * last is found even once reading ends, so the guide shows where it ended.
     */
    private suspend fun followTheVoice() {
        speaking
            .filterNotNull()
            .distinctUntilChangedBy { it.sentence }
            .collectLatest { speech ->
                val sentence = spoken?.sentenceOn(speech.sentence) ?: return@collectLatest
                heard(sentence, follow = true)
            }
    }

    /**
     * As the guide's voice stops, from wherever, as from the notification, or once it's read to the
     * end, or another book's starts, the guide stops being read for it, its parts read ahead too,
     * and a jump still finding where to read on from is let go: so the voice isn't sent on, nor is
     * it said there's nothing more to read. As any book's voice stops, as from the notification,
     * read-aloud starting stops too, so it doesn't start after that: starting doesn't stop the
     * voice before it, but lets it go only once it reads itself ([ReadAloud.startAt]).
     */
    private suspend fun stopWithTheVoice() {
        var before: Speech? = null
        readAloud.speech.collect { speech ->
            val was = before
            before = speech
            if (was != null && speech == null) {
                startingToRead?.cancel()
                readAloudTrouble.update { if (it == ReadAloudUi.Starting) null else it }
            }
            val guide = spoken?.publication
            if (was != null && was.publication === guide && speech?.publication !== guide) {
                voiceJump?.cancel()
                spoken?.stopReading()
            }
        }
    }

    /**
     * The voice reads [sentence]: the guide marks it, and as a move to it, unless it's the last
     * move's, [follow]s it. The guide follows the voice only while kendai is on the screen, so the
     * place follows a move to a line that isn't on the screen too, zoomed in and across as it was,
     * to be kept when the guide is listened to out of sight.
     */
    private fun heard(sentence: GuideSentence, follow: Boolean) {
        if (follow && sentence != movedTo) {
            movedTo = sentence
            voiceMoves++
            savedState[VOICE_MOVES] = voiceMoves
            val reading = mutableState.value as? GuideUiState.Reading
            if (reading != null && sentence.line !in reading.shown) {
                val moved = latest.value ?: Moved(reading.start, reading.shown.last)
                val last = sentence.line + moved.last - moved.place.line
                latest.value =
                    Moved(
                        moved.place.copy(line = sentence.line, down = 0f),
                        last = last.coerceAtMost(reading.total - 1),
                    )
            }
        }
        val voice = GuideVoice(sentence, voiceMoves)
        reading { it.copy(voice = voice) }
    }

    /** Changes the state while the guide is opening, as [change] says, and not once it's open. */
    private fun whileOpening(change: (GuideUiState.Opening) -> GuideUiState.Opening) {
        mutableState.update { if (it is GuideUiState.Opening) change(it) else it }
    }

    private suspend fun open() {
        // The first time, the guide is read through, which stops if the reader is left meanwhile;
        // once it's read, it's opened in full all the same, so it can be closed again.
        val opening =
            guides.open(
                book.path,
                book.fingerprint,
                onReading = { keeps -> whileOpening { it.copy(keeping = keeps) } },
                onProgress = { done -> whileOpening { it.copy(done = done) } },
            )
        if (!currentCoroutineContext().isActive) {
            (opening as? Opening.Ready)?.book?.close()
            return
        }
        if (opening is Opening.Failed) {
            mutableState.update {
                GuideUiState.Failed(
                    opening.why,
                    BookDetails.titleFromName(book.name),
                    it.look,
                    it.eink,
                )
            }
            return
        }
        val guide = (opening as Opening.Ready).book
        opened = guide
        spoken = SpokenGuide(guide, BookDetails.titleFromName(book.name))
        val index = guide.index
        fun placeOf(locator: Locator) =
            locator.toGuidePlace()?.let { it.copy(line = it.line.coerceAtMost(index.lines - 1)) }
        // This device's own place, before the place it opens at is kept.
        val here = places.here(book.fingerprint)
        markedFinished = places.markedFinished(book.fingerprint)
        val start = places.of(book.fingerprint)?.let(::placeOf) ?: GuidePlace(line = 0)
        val lines = GuideLines(guide)
        // The first screen's lines are there as it opens.
        lines.line(start.line)
        val choices = settings.choices.first()
        mutableState.value =
            GuideUiState.Reading(
                    title = BookDetails.titleFromName(book.name),
                    lines = lines,
                    sections = index.sections.toImmutableList(),
                    sectionsFrom = index.sectionsFrom,
                    start = start,
                    opened = thisOpening,
                    shown = start.line..start.line,
                    look = choices.reading,
                    eink = choices.einkMode.isOn(einkScreen),
                    // Back still goes back after Android stopped kendai in the background.
                    jumps = jumpsKept(savedState[KEPT_JUMPS]) { locatorOf(it)?.toGuidePlace() },
                )
                .following(choices.defaults)
        offerFurther(here, ::placeOf)
        bookmarks.all.collect { bookmarks ->
            reading { reading ->
                val rows = bookmarks.mapNotNull { rowOf(it, reading) }
                reading.copy(bookmarks = rows.toImmutableList(), here = hereOf(rows, reading.shown))
            }
        }
    }

    /**
     * Where the reader is now: [place] to keep, and the lines [shown] on the screen. A guide that
     * opens at its end, its last line on the screen but not its first, offers to start again, until
     * the screen is somewhere else; so does one marked finished, anywhere but its first screen,
     * until the reader moves on from there.
     */
    fun onMove(place: GuidePlace, shown: IntRange) {
        if (opened == null) return
        val moved = Moved(place, shown.last)
        latest.value = moved
        val opening = !located
        located = true
        val move = moves.on(shown.first + 1, moved)
        if (move == Move.Moved) furtherOffer.readOn() else furtherOffer.laidOut()
        // Only the lines: the place changes with every frame of a scroll, and the screen has it.
        reading {
            val atTheEnd = it.total - 1 in shown && 0 !in shown
            val finished = atTheEnd || markedFinished && move != Move.Moved && 0 !in shown
            val startAgain = (opening || it.startAgain) && finished
            when {
                shown != it.shown ->
                    it.copy(
                        shown = shown,
                        here = hereOf(it.bookmarks, shown),
                        jumps = it.jumps.movedTo(shown.first),
                        startAgain = startAgain,
                    )
                startAgain != it.startAgain -> it.copy(startAgain = startAgain)
                else -> it
            }
        }
    }

    /**
     * Marks the line at the top of the screen at once, so it's marked even if the guide is left
     * straight after, and then says it's known by the first words on the screen, leaving out rules
     * and pictures drawn in symbols, once they're read; those let go of since are read again.
     */
    fun bookmark() {
        val reading = mutableState.value as? GuideUiState.Reading ?: return
        val locator = GuidePlace(reading.line).toLocator(reading.total)
        bookmarks.add(locator)
        viewModelScope.launch {
            val words = reading.shown.map { reading.lines.line(it) }.filter(::hasWords)
            bookmarks.describe(locator, excerptOf(words.joinToString(" ")))
        }
    }

    /**
     * The reader jumped from the place being read, the top of the screen landing at [to]: the
     * screen shows it at once. A guide's jumps count in lines, and Back is there until the reader
     * reads on five screens of lines, as long as the screens were as the jump was made: the phone
     * turning, or the bar hiding, doesn't forget it. One that leaves the top of the screen on the
     * line it was on, less than a row up or down it and a column across, went nowhere, and Back has
     * nothing to go back to. Read aloud, the guide reads on from [line], the line jumped to, or the
     * words [found] on it, though the screen can't bring it to its top.
     */
    fun jumped(to: GuidePlace, found: GuideFound? = null, line: Int = found?.line ?: to.line) {
        val reading = mutableState.value as? GuideUiState.Reading ?: return
        moves.jumped()
        val from = latest.value?.place ?: reading.start
        val said = reading.voice?.sentence
        if (said != null && speech() != null) readBefore[from] = said else readBefore.remove(from)
        reading {
            val readOn = Jumps.READ_ON_PAGES * it.shown.count()
            val jumping = it.jumps.jumping(from, it.line, readOn)
            val elsewhere =
                to.line != from.line ||
                    abs(to.down - from.down) >= 1f ||
                    abs(to.across - from.across) >= 1f
            it.copy(
                jumps =
                    if (elsewhere) jumping.arrived(to.line, elsewhere = true)
                    else jumping.arrived(it.line)
            )
        }
        // Only the sentences of the jumps Back can undo are kept.
        val froms = (mutableState.value as? GuideUiState.Reading)?.jumps?.made?.map { it.from }
        readBefore.keys.retainAll(froms.orEmpty().toSet())
        readOnFrom(line, found?.column ?: 0)
    }

    /**
     * Forgets the latest jump, saying the place it started, for Back to go to; null if none. A
     * guide read aloud reads on from the sentence it was reading there, or the top of the screen.
     */
    fun back(): GuidePlace? {
        val reading = mutableState.value as? GuideUiState.Reading ?: return null
        val from = reading.jumps.latest?.from ?: return null
        reading { it.copy(jumps = it.jumps.back().arrived(from.line)) }
        val said = readBefore.remove(from)
        if (said != null) readOnFrom(said.line, said.column) else readOnFrom(from.line)
        return from
    }

    /**
     * Reads the guide aloud from the line at the top of the screen; or says there's nothing to
     * read, without starting a voice, if there are no words from there to the guide's end.
     */
    fun startReadingAloud() {
        val reading = mutableState.value as? GuideUiState.Reading ?: return
        startReadingAloud(reading.line)
    }

    /**
     * Reads the guide aloud from the sentence holding [column] of [line], the guide following it;
     * or says why it can't, without starting a voice.
     */
    private fun startReadingAloud(line: Int, column: Int = 0) {
        val guide = spoken ?: return
        startingToRead?.cancel()
        voiceJump?.cancel()
        guide.newTurn()
        movedTo = null
        readAloudTrouble.value = ReadAloudUi.Starting
        startingToRead = viewModelScope.launch {
            val start = guide.startAt(line, column)
            if (start == null) {
                readAloudTrouble.value = ReadAloudUi.CantStart(ReadAloudTrouble.NothingToRead)
                return@launch
            }
            val trouble = readAloud.startAt(guide.publication, guide.readFrom(start))
            // Unless what was read aloud before was stopped meanwhile, so it didn't start.
            if (trouble == null && speech() != null) heard(start, follow = true)
            readAloudTrouble.value = trouble?.let(ReadAloudUi::CantStart)
        }
    }

    /** Stops reading aloud, or starting to, or saying why it couldn't. */
    fun stopReadingAloud() {
        startingToRead?.cancel()
        voiceJump?.cancel()
        readAloudTrouble.value = null
        spoken?.let {
            it.stopReading()
            readAloud.stop(it.publication)
        }
    }

    /**
     * Reads on from the sentence holding [column] of [line], where the reader jumped, if the guide
     * is being read aloud, or starts reading there if read-aloud is still starting. The voice holds
     * meanwhile, so the guide isn't taken back to the sentences it reads, and the mark goes until
     * the sentence it reads first there is found; a jump made before that is passed over. With
     * nothing to read from there, reading aloud stops, saying so.
     */
    private fun readOnFrom(line: Int, column: Int = 0) {
        if (startingToRead?.isActive == true) return startReadingAloud(line, column)
        val guide = spoken ?: return
        val speech = speech() ?: return
        speech.hold()
        voiceJump?.cancel()
        sentenceSkips.forget()
        guide.newTurn()
        movedTo = null
        reading { it.copy(voice = null) }
        voiceJump = viewModelScope.launch {
            val start = guide.startAt(line, column)
            // Unless reading aloud stopped meanwhile, as from the notification.
            if (speech() !== speech) return@launch
            if (start == null) {
                stopReadingAloud()
                readAloudTrouble.value = ReadAloudUi.CantStart(ReadAloudTrouble.NothingToRead)
            } else {
                heard(start, follow = false)
                // Said by Readium after all, it's no move either.
                movedTo = start
                speech.readOn(guide.readFrom(start))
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

    /** What's reading this guide aloud, if anything is. */
    private fun speech(): Speech? =
        readAloud.speech.value?.takeIf { it.publication === spoken?.publication }

    /** Night, or back from it to the day theme, as the night button on the bar asks. */
    fun toggleNight() {
        viewModelScope.launch { settings.toggleNight() }
    }

    /** Looks for [words] through the guide, once it's open, each find as the search lists it. */
    private fun find(words: String): Flow<Searched<FoundRow<GuideFound>>>? {
        val guide = opened ?: return null
        return GuideSearch(guide).find(words).map { searched ->
            Searched(
                found = searched.found.map(::foundRowOf),
                done = searched.done,
                full = searched.full,
            )
        }
    }

    /** Saves the place now, as when kendai goes into the background. */
    fun saveNow() {
        latest.value?.let { moved -> appScope.launch { save(moved) } }
    }

    /**
     * Offers where another device got further in the guide than [here], this device's place as it
     * opened, which [placeOf] reads: at its line's start, as a bookmark is, as the other device's
     * rows and pan are its own. Offered again, from this device's place then, each time kendai
     * comes back into the front, which opens the guide again.
     */
    private fun offerFurther(here: PlaceEntity?, placeOf: (Locator) -> GuidePlace?) {
        val lineIn = { json: String -> locatorOf(json)?.let(placeOf)?.let { GuidePlace(it.line) } }
        val watch = { from: PlaceEntity?, shown: GuidePlace? ->
            furtherOffer.watch(viewModelScope, from, elsewhere(book.fingerprint), lineIn, shown) {
                it.line + 1
            }
        }
        watch(here, null)
        viewModelScope.launch {
            cameBack.collect {
                moves.cameBack()
                watch(places.here(book.fingerprint), latest.value?.place)
            }
        }
    }

    private suspend fun save(moved: Moved) {
        val reading = mutableState.value as? GuideUiState.Reading ?: return
        val total = reading.total
        val shown = moved.place.line..moved.last
        places.keep(
            book.fingerprint,
            moved.place.toLocator(total, through = readOf(shown, total)),
            opening = moves.laidOut(moved),
        ) { kept ->
            kept.toGuidePlace()?.line?.let { it in shown } == true
        }
    }

    private inline fun reading(transform: (GuideUiState.Reading) -> GuideUiState.Reading) {
        mutableState.update { if (it is GuideUiState.Reading) transform(it) else it }
    }

    /** The reader as Settings has it now: in its look, and following its reading defaults. */
    private fun GuideUiState.withChoices(choices: Choices, eink: Boolean): GuideUiState {
        val look = choices.reading
        return when (this) {
            is GuideUiState.Opening -> copy(look = look, eink = eink)
            is GuideUiState.Failed -> copy(look = look, eink = eink)
            is GuideUiState.Reading -> copy(look = look, eink = eink).following(choices.defaults)
        }
    }

    /**
     * Keeping the screen on, the volume keys turning a screen and the taps at the sides, as
     * [defaults] has for guides.
     */
    private fun GuideUiState.Reading.following(defaults: ReadingDefaults) =
        copy(
            screenOn = ReadingKind.Guides in defaults.screenOn,
            volumeTurnsPages = defaults.volumeTurnsPages,
            tapSides = defaults.tapSides,
            fullRefresh = defaults.fullRefresh,
        )

    override fun onCleared() {
        val moved = latest.value
        val guide = opened
        // Read-aloud reads the guide, so it stops before the guide is closed.
        spoken?.let {
            it.stopReading()
            readAloud.stop(it.publication)
        }
        // The last place is saved, and only then is the guide closed, whether or not that works,
        // once a search has stopped reading it.
        appScope.launch {
            try {
                if (moved != null) save(moved)
            } finally {
                search.stopped()
                guide?.close()
                openBooks.closed(book.fingerprint)
            }
        }
    }

    /** Where the screen is, at [place], down to the [last] line it shows. */
    private class Moved(val place: GuidePlace, val last: Int)

    companion object {
        private const val SAVE_AFTER_MILLIS = 1_000L

        fun factory(book: ReadBook) = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                GuideViewModel(
                    book = book,
                    guides = container.guides,
                    places = container.places,
                    marks = container.marks,
                    settings = container.settings,
                    einkScreen = container.einkScreen,
                    appScope = container.scope,
                    readAloud = container.readAloud,
                    savedState = createSavedStateHandle(),
                    openBooks = container.openBooks,
                    elsewhere = container.sync::elsewhere,
                    turns = { container.front.turns },
                    cameBack = container.front.cameBack,
                )
            }
        }
    }
}

/** [bookmark] as the Bookmarks tab shows it, with its section; null if it has no line. */
private fun rowOf(bookmark: Bookmark, reading: GuideUiState.Reading): BookmarkRow? {
    val line = bookmark.locator.toGuidePlace()?.line ?: return null
    return BookmarkRow(
        id = bookmark.id,
        locator = bookmark.locator,
        name = bookmark.name,
        excerpt = bookmark.excerpt,
        page = line + 1,
        chapter = reading.lines.index.sectionAt(line)?.title,
        countsLines = true,
    )
}

/** [found] as the search lists it, on its line, in its section. */
private fun foundRowOf(found: GuideFound) =
    FoundRow(
        key = "${found.line}:${found.column}",
        at = found,
        page = found.line + 1,
        chapter = found.section?.title,
        snippet = found.snippet,
    )

/** The ids of those of [bookmarks] on the lines [shown], counting from 0. */
private fun hereOf(bookmarks: List<BookmarkRow>, shown: IntRange): ImmutableList<String> =
    bookmarks.filter { it.page - 1 in shown }.map { it.id }.toImmutableList()

/** The key the jumps Back can undo are kept under. */
private const val KEPT_JUMPS = "jumps"

/** The key how many moves the voice made is kept under ([GuideVoice]). */
private const val VOICE_MOVES = "voiceMoves"
