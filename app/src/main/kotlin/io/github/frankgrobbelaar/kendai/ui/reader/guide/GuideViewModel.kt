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
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.books.GuideSearch
import io.github.frankgrobbelaar.kendai.books.GuideSection
import io.github.frankgrobbelaar.kendai.books.Guides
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
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.places.toGuidePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkRow
import io.github.frankgrobbelaar.kendai.ui.reader.Bookmarking
import io.github.frankgrobbelaar.kendai.ui.reader.FoundRow
import io.github.frankgrobbelaar.kendai.ui.reader.Jumps
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.reader.SearchUi
import io.github.frankgrobbelaar.kendai.ui.reader.Searching
import io.github.frankgrobbelaar.kendai.ui.reader.excerptOf
import io.github.frankgrobbelaar.kendai.ui.reader.jumpsKept
import io.github.frankgrobbelaar.kendai.ui.reader.keptJumps
import kotlin.math.abs
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    }
}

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
     * The reader jumped from the place being read, the top of the screen landing at [GuidePlace].
     */
    val jumped: (to: GuidePlace) -> Unit,
    /** Forgets the latest jump, saying the place it started, for Back to go to; null if none. */
    val back: () -> GuidePlace?,
    val search: SearchActions,
    val toggleNight: () -> Unit,
)

/**
 * Opens a plain-text guide and keeps its place: it opens where it was left, and the place is saved
 * a moment after each move, as kendai goes into the background, and as the guide is left, which
 * then closes.
 */
@OptIn(FlowPreview::class)
class GuideViewModel(
    private val book: ReadBook,
    private val guides: Guides,
    private val places: Places,
    marks: Marks,
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /** Where a place still being saved as the reader closes finishes saving. */
    private val appScope: CoroutineScope,
    /** Where the jumps are kept while Android stops kendai in the background. */
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val mutableState =
        MutableStateFlow<GuideUiState>(
            GuideUiState.Opening(title = BookDetails.titleFromName(book.name))
        )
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

    init {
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
        val index = guide.index
        val start =
            places.of(book.fingerprint)?.toGuidePlace()?.let {
                it.copy(line = it.line.coerceAtMost(index.lines - 1))
            } ?: GuidePlace(line = 0)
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
                    shown = start.line..start.line,
                    look = choices.reading,
                    eink = choices.einkMode.isOn(einkScreen),
                    // Back still goes back after Android stopped kendai in the background.
                    jumps = jumpsKept(savedState[KEPT_JUMPS]) { locatorOf(it)?.toGuidePlace() },
                )
                .following(choices.defaults)
        bookmarks.all.collect { bookmarks ->
            reading { reading ->
                val rows = bookmarks.mapNotNull { rowOf(it, reading) }
                reading.copy(bookmarks = rows.toImmutableList(), here = hereOf(rows, reading.shown))
            }
        }
    }

    /** Where the reader is now: [place] to keep, and the lines [shown] on the screen. */
    fun onMove(place: GuidePlace, shown: IntRange) {
        if (opened == null) return
        latest.value = Moved(place, shown.last)
        // Only the lines: the place changes with every frame of a scroll, and the screen has it.
        reading {
            if (shown == it.shown) {
                it
            } else {
                it.copy(
                    shown = shown,
                    here = hereOf(it.bookmarks, shown),
                    jumps = it.jumps.movedTo(shown.first),
                )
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
     * nothing to go back to.
     */
    fun jumped(to: GuidePlace) {
        reading {
            val from = latest.value?.place ?: it.start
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
    }

    /** Forgets the latest jump, saying the place it started, for Back to go to; null if none. */
    fun back(): GuidePlace? {
        val reading = mutableState.value as? GuideUiState.Reading ?: return null
        val from = reading.jumps.latest?.from ?: return null
        reading { it.copy(jumps = it.jumps.back().arrived(from.line)) }
        return from
    }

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

    private suspend fun save(moved: Moved) {
        val reading = mutableState.value as? GuideUiState.Reading ?: return
        val total = reading.total
        places.keep(
            book.fingerprint,
            moved.place.toLocator(total, through = readOf(moved.place.line..moved.last, total)),
        )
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
     * Keeping the screen on, and the volume keys turning a screen, as [defaults] has for guides.
     */
    private fun GuideUiState.Reading.following(defaults: ReadingDefaults) =
        copy(
            screenOn = ReadingKind.Guides in defaults.screenOn,
            volumeTurnsPages = defaults.volumeTurnsPages,
        )

    override fun onCleared() {
        val moved = latest.value
        val guide = opened
        // The last place is saved, and only then is the guide closed, whether or not that works,
        // once a search has stopped reading it.
        appScope.launch {
            try {
                if (moved != null) save(moved)
            } finally {
                search.stopped()
                guide?.close()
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
                    savedState = createSavedStateHandle(),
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
