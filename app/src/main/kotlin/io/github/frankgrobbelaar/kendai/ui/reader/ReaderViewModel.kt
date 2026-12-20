@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.app.Application
import android.content.res.Configuration
import android.os.SystemClock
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
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.BookSearch
import io.github.frankgrobbelaar.kendai.books.Found
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.Searched
import io.github.frankgrobbelaar.kendai.books.withTextAt
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.places.Bookmark
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.speech.PageInView
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.Speech
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.speech.startOf
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import kotlin.math.floor
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.navigator.web.fixedlayout.FixedWebGoLocation
import org.readium.navigator.web.fixedlayout.FixedWebRenditionFactory
import org.readium.navigator.web.fixedlayout.FixedWebRenditionState
import org.readium.navigator.web.reflowable.ReflowableWebGoLocation
import org.readium.navigator.web.reflowable.ReflowableWebRenditionFactory
import org.readium.navigator.web.reflowable.ReflowableWebRenditionState
import org.readium.navigator.web.reflowable.preferences.ReflowableWebPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Page as PageSide
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.ReadingProgression
import org.readium.r2.shared.publication.page
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.use

/**
 * The reader's screen: opening, a book that couldn't be opened, or a book being read, each in the
 * reading look, so a dark page doesn't flash light while a book opens.
 */
sealed interface ReaderUiState {
    val look: ReadingLook
    val eink: Boolean

    /** The book opening, shown by its [title] until it's on the page. */
    data class Opening(
        val title: String = "",
        /**
         * How far converting it has got, from 0 to 1, if it's being converted: to a hundredth, or
         * to a tenth in e-ink mode, so the screen redraws less.
         */
        val progress: Float? = null,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : ReaderUiState

    /** The book couldn't be opened: why, by its [title] in the library, naming its file, [name]. */
    data class Failed(
        val why: OpenFailure,
        val title: String,
        val name: String,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : ReaderUiState

    data class Reading(
        val title: String,
        /** Readium's rendition of the book, which the screen composes. */
        val rendition: Rendition,
        val contents: List<ContentsItem>,
        val whereabouts: Whereabouts,
        override val look: ReadingLook,
        override val eink: Boolean,
        /** Reading the book aloud, if it's being read or about to be. */
        val readAloud: ReadAloudUi? = null,
        /** The reader's bookmarks in the book, in reading order. */
        val bookmarks: ImmutableList<BookmarkRow> = persistentListOf(),
        /** The reader's highlights in the book, in reading order; null until they're read. */
        val highlights: ImmutableList<HighlightRow>? = null,
        /** The jumps Back can undo. */
        val jumps: Jumps<Locator> = Jumps(),
        /** The search in the book, and what it's found. */
        val search: SearchUi<Locator> = SearchUi(),
        /** Whether the screen stays on while the book is open, as Settings chose for books. */
        val screenOn: Boolean = false,
        /** Whether the volume keys turn pages, as Settings chose. */
        val volumeTurnsPages: Boolean = true,
        /** What a tap at each side of the page does, as Settings chose. */
        val tapSides: TapSides = TapSides.Sides,
        /** How often an e-ink screen is cleared as pages turn, as Settings chose. */
        val fullRefresh: FullRefresh = FullRefresh.Every6,
        /**
         * Whether the book is finished, as it opened at its end, or marked finished, and the reader
         * is still there: it offers to start again.
         */
        val startAgain: Boolean = false,
        /** Where another of the user's devices got further in the book, offered as it opens. */
        val further: Further<Locator>? = null,
        /**
         * Whether Readium has taken far longer to show the book's page than any page takes, which
         * says the book may be damaged: Readium says nothing of a page it can't show.
         */
        val late: Boolean = false,
        /**
         * Where the book opened, while the reader is still there: its saved place, or the start of
         * the page standing in for it, if that can't be read; null for its start, or once they've
         * moved. The page is kept there as it's laid out again, as the reading font comes.
         */
        val openedAt: Locator? = null,
    ) : ReaderUiState {
        /** Whether the book scrolls now: e-ink turns pages, whatever was chosen. */
        val scrolling: Boolean
            get() = (rendition as? Rendition.Reflowed)?.scroll == true && !eink
    }
}

/** How Readium shows the book: its text reflowed in the reader's look, or its pages as made. */
sealed interface Rendition {
    data class Reflowed(
        val state: ReflowableWebRenditionState,
        /** Pages or scrolling, as chosen for this book. */
        val scroll: Boolean,
        /** What Readium shows the book with, from the look, the layout and e-ink mode. */
        val preferences: ReflowableWebPreferences,
    ) : Rendition

    /** A fixed-layout book's pages, as a picture book's or a comic's, each shown whole. */
    data class Fixed(
        val state: FixedWebRenditionState,
        val layout: PageLayout,
        /** Whether the book itself says it's read right to left. */
        val bookRightToLeft: Boolean,
        /** The book's pages, in reading order. */
        val pages: ImmutableList<Url>,
        /**
         * Where the book says each page goes when two are side by side, if it says; a page alone,
         * in the centre, as Readium's told ([centringAlone]).
         */
        val sides: ImmutableList<PageSide?> = persistentListOf(),
    ) : Rendition {
        val rightToLeft: Boolean
            get() = layout.rightToLeft ?: bookRightToLeft
    }
}

/** Reading the book aloud: starting, reading, or why it couldn't start. */
sealed interface ReadAloudUi {
    data object Starting : ReadAloudUi

    data class On(val speech: SpeechState) : ReadAloudUi

    data class CantStart(val why: ReadAloudTrouble) : ReadAloudUi
}

/**
 * Opens a book and keeps its place: it opens where it was left, and the place, or the sentence
 * being read aloud, is saved a moment after each move, as kendai goes into the background, and as
 * the book is left.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class ReaderViewModel(
    private val application: Application,
    private val book: ReadBook,
    private val opener: BookOpener,
    private val places: Places,
    private val marks: Marks,
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /** Where a place still being saved as the reader closes finishes saving. */
    private val appScope: CoroutineScope,
    private val webViews: OfflineWebViews,
    private val readAloud: ReadAloud,
    /** Where the jumps are kept while Android stops kendai in the background. */
    private val savedState: SavedStateHandle,
    /** Told while the book is open, until its last place is saved, which a job waits for. */
    private val openBooks: OpenBooks = OpenBooks(),
    /** Where the user's other devices left a book, newest first, as sync brings it in. */
    private val elsewhere: (fingerprint: String) -> Flow<Elsewhere?> = { flowOf(null) },
    /** How many times kendai's screen has been made anew, as when the phone turns. */
    turns: () -> Int = { 0 },
    /** Each time kendai comes back into the front, which opens the book again. */
    private val cameBack: Flow<Unit> = emptyFlow(),
    /** The time, in ms, which the reader's pages are timed by, to learn their pace. */
    now: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    /**
     * The book's title, as the library has it, shown as it opens and once it's open, so it doesn't
     * change under the reader's eyes, as the title the book gives itself could.
     */
    private val title = book.title.ifBlank { book.name }

    private val mutableState = MutableStateFlow<ReaderUiState>(ReaderUiState.Opening(title))
    val state: StateFlow<ReaderUiState> = mutableState.asStateFlow()

    /** Offers where another of the user's devices got further in the book, as it opens. */
    val furtherOffer = FurtherOffer<Locator> { offer -> reading { it.copy(further = offer) } }

    /**
     * The reader's pace, for the time left in a chapter, and where the screen is in the chapter's
     * text, as the page says it, which places the lines of the contents that point inside it.
     */
    val gauge =
        WhereaboutsGauge(
            now = now,
            keep = { learning -> appScope.launch { settings.updateReadingPace(learning) } },
            onShown = ::retell,
        )

    private var publication: Publication? = null

    /** The book's files Readium couldn't find or read, as [BookOpener] tells them. */
    private val unreadable = MutableStateFlow<Set<Url>>(emptySet())

    /**
     * The reader's bookmarks in the book, each placed as finely as its chapter allows, a
     * fixed-layout page's with the first words of its text, read from the book, as the page can't
     * be asked, while the book's open.
     */
    val bookmarks =
        Bookmarking(
            marks = marks,
            fingerprint = book.fingerprint,
            scope = appScope,
            place = ::placedFinely,
            reading = viewModelScope,
            wordsAt = { publication?.withTextAt(it) { page -> excerptOf(page.text) }.orEmpty() },
        )

    /** The reader's highlights in the book, each placed as finely as its chapter allows. */
    val highlights =
        Highlighting(
            marks = marks,
            fingerprint = book.fingerprint,
            scope = appScope,
            documents = application.contentResolver,
            place = ::placedFinely,
            rowOf = ::draftRowOf,
            text = ::highlightsText,
            lettersOf = ::lettersOf,
        )
    private val saveScroll =
        LatestSave<Boolean>(appScope) { places.setScroll(book.fingerprint, it) }
    private val savePageLayout =
        LatestSave<PageLayout>(appScope) { places.setPageLayout(book.fingerprint, it) }
    private var pages: Pages? = null

    /** The book's resources, in reading order, once it's open. */
    private var resources = emptyList<Url>()
    private val latest = MutableStateFlow<Locator?>(null)

    /** The place last reported, with whether a place is on its screen. */
    @Volatile private var screen: Pair<Locator, (Locator) -> Boolean>? = null

    /** Whether the reader has said where the book is yet: the first place says if it's the end. */
    private var located = false

    /**
     * Whether the book was marked finished as it opened, which offers to start again from there.
     */
    private var markedFinished = false

    /**
     * The start of the page the book opened at in place of its saved one, which couldn't be read,
     * while the reader is still there: the saved place stays saved until they move, so a page that
     * fails once, as a huge one can on a phone short of memory, doesn't lose it for good.
     */
    @Volatile private var standIn: Locator? = null

    /** The reader's moves, told from where the book is laid out, which isn't reading on. */
    private val moves = Moves<Locator>(turns)

    /** Whether the reader is on the screen, the only time the wait for Readium's page counts. */
    private val started = MutableStateFlow(false)

    /** The search in the book, which lists what's found as it's found. */
    val search =
        Searching(
            scope = viewModelScope,
            show = { change -> reading { it.copy(search = change(it.search)) } },
            find = ::find,
        )

    /** Read-aloud starting, or why it couldn't, until it's reading the book. */
    private val readAloudTrouble = MutableStateFlow<ReadAloudUi?>(null)
    private var startingToRead: Job? = null

    /** This book being read aloud, while it is. */
    private val speaking: Flow<SpeechState?> =
        readAloud.speech.flatMapLatest { speech ->
            speech?.takeIf { it.publication === publication }?.state ?: flowOf(null)
        }

    init {
        openBooks.opened(book.fingerprint)
        // The look follows Settings and the Appearance sheet, whatever the reader is showing.
        viewModelScope.launch {
            settings.choices.collect { now ->
                val eink = now.einkMode.isOn(einkScreen)
                mutableState.update { it.withChoices(now, eink) }
            }
        }
        viewModelScope.launch { open() }
        viewModelScope.launch {
            state
                .mapNotNull { (it as? ReaderUiState.Reading)?.jumps }
                .distinctUntilChangedBy { it.made }
                .collect { jumps ->
                    savedState[KEPT_JUMPS] = keptJumps(jumps) { it.toJSON().toString() }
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
        // The page follows the voice only while kendai is on the screen, so the place follows the
        // sentence being read too, to be kept when the book is listened to out of sight.
        viewModelScope.launch {
            speaking
                .mapNotNull { it?.sentence }
                .distinctUntilChanged()
                .collect { sentence ->
                    // The voice reading on moves the reader on.
                    standIn = null
                    latest.value = pages?.paged(sentence, resources) ?: sentence
                }
        }
    }

    private suspend fun open() {
        // Converting the book stops if the reader is left; a book that opens meanwhile is closed.
        val opening = opener.open(book.path, failed = ::unreadableAt, progress = ::converting)
        if (!currentCoroutineContext().isActive) {
            (opening as? Opening.Ready)?.book?.close()
            return
        }
        if (opening is Opening.Failed) return fail(opening.why)
        val opened = (opening as Opening.Ready).book
        publication = opened
        // Counting the pages reads every chapter's size, which takes a while in a long book.
        val bookPages = Pages(withContext(Dispatchers.IO) { opened.positionsByReadingOrder() })
        val resources = opened.readingOrder.map { it.url().removeFragment() }
        val saved = places.of(book.fingerprint)?.let { bookPages.placeOf(it, resources) }
        // This device's own place, before the place it opens at is kept.
        val here = places.here(book.fingerprint)
        markedFinished = places.markedFinished(book.fingerprint)
        gauge.paceKept(settings.readingPace.first())
        // Another reader open at once learns into the pace kept too.
        viewModelScope.launch { settings.readingPace.collect(gauge::paceKept) }
        val start = startOf(opened, saved, resources)
        val place = startingPlace(opened, saved, start)
        standIn = place.takeIf { saved != null && it != saved }
        val choices = settings.choices.first()
        val eink = choices.einkMode.isOn(einkScreen)
        val reflowable = ReflowableWebRenditionFactory(application, opened, ReaderConfiguration)
        val fixed = FixedWebRenditionFactory(application, opened, FixedConfiguration)
        val rendition =
            when {
                // A book none of whose pages can be read never shows one.
                start == null && resources.isNotEmpty() -> null
                reflowable != null -> reflowed(reflowable, place, choices, eink)
                fixed != null -> fixed(fixed, place, opened)
                else -> return fail(OpenFailure.NotYet)
            } ?: return fail(OpenFailure.Damaged)
        pages = bookPages
        this.resources = resources
        // No page is shown until nothing on it can reach the internet.
        webViews.ready()
        val contents = contentsOf(opened.tableOfContents, opened.readingOrder, bookPages)
        mutableState.value =
            ReaderUiState.Reading(
                    title = title,
                    rendition = rendition,
                    contents = contents,
                    whereabouts = Whereabouts(pages = bookPages.total),
                    look = choices.reading,
                    eink = eink,
                    // Back still goes back after Android stopped kendai in the background.
                    jumps = jumpsKept(savedState[KEPT_JUMPS], ::locatorOf),
                    openedAt = place,
                )
                .following(choices.defaults)
        offerFurther(here, bookPages, resources)
        if (start != null) viewModelScope.launch { failOnceUnreadable(start) }
        // The wait is kept here, where turning the phone doesn't start it again.
        viewModelScope.launch {
            if (waitedOnScreen(started, LATE_AFTER_MILLIS) { located })
                reading { it.copy(late = true) }
        }
        listMarks(opened, resources, contents, bookPages)
    }

    /**
     * Offers where another device got further in the book than [here], this device's place as it
     * opened, in [bookPages], whose resources are [resources]; and again, from this device's place
     * then, each time kendai comes back into the front, which opens the book again.
     */
    private fun offerFurther(here: PlaceEntity?, bookPages: Pages, resources: List<Url>) {
        val placeOf = { json: String -> locatorOf(json)?.let { bookPages.placeOf(it, resources) } }
        val pageOf = { place: Locator -> bookPages.pageOf(place, resources) }
        val watch = { from: PlaceEntity?, shown: Locator? ->
            furtherOffer.watch(
                viewModelScope,
                from,
                elsewhere(book.fingerprint),
                placeOf,
                shown,
                pageOf,
            )
        }
        watch(here, null)
        viewModelScope.launch {
            cameBack.collect {
                moves.cameBack()
                watch(places.here(book.fingerprint), latest.value)
            }
        }
    }

    /** Keeps [url] as a file of the book that Readium couldn't find or read. */
    private fun unreadableAt(url: Url) = unreadable.update { it + url.removeFragment() }

    /**
     * The page [opened] opens at: its [saved] place's, if that can be read ([canStart]), or else
     * the nearest of its [pages] after it that can, or else before it; the first that can if
     * nothing's saved. Null if none can, or it has none.
     */
    private suspend fun startOf(opened: Publication, saved: Locator?, pages: List<Url>): Url? {
        val href = saved?.href?.removeFragment()
        val at = href?.let(pages::indexOf) ?: -1
        val tried =
            if (at < 0) listOfNotNull(href) + pages
            else pages.subList(at, pages.size) + pages.subList(0, at).asReversed()
        return tried.distinct().firstOrNull { canStart(opened, it) }
    }

    /**
     * Whether the start of the page at [url] can be read from [opened]. Readium's reader says
     * nothing of a page it couldn't load, so a book that opens at one would be getting ready for
     * ever.
     */
    private suspend fun canStart(opened: Publication, url: Url): Boolean =
        withContext(Dispatchers.IO) { opened.get(url)?.use { it.read(0L..0L).isSuccess } == true }

    /**
     * Fails the book as damaged if its page at [start] can't be read past its start, as Readium's
     * reader loads it, before the reader has said where it is ([canStart]).
     */
    private suspend fun failOnceUnreadable(start: Url) {
        unreadable.first { files -> files.any { it.isEquivalent(start) } }
        if (!located) fail(OpenFailure.Damaged)
    }

    /**
     * Lists the reader's bookmarks and highlights in [opened] as they change, while it's open, each
     * in its chapter from the book's [contents].
     */
    private suspend fun listMarks(
        opened: Publication,
        resources: List<Url>,
        contents: List<ContentsItem>,
        bookPages: Pages,
    ) = coroutineScope {
        launch {
            bookmarks.all.collect { bookmarks ->
                val chapters = MarkChapters(opened, contents, firstScreenBy(gauge.text))
                val rows = bookmarks.mapNotNull {
                    rowOf(it, opened, resources, bookPages, chapters)
                }
                reading { it.copy(bookmarks = rows.toImmutableList()) }
            }
        }
        highlights.all.collect { highlights ->
            val chapters = MarkChapters(opened, contents, firstScreenBy(gauge.text))
            val rows = highlights.mapNotNull { rowOf(it, opened, bookPages, chapters) }
            reading { it.copy(highlights = rows.toImmutableList()) }
        }
    }

    /**
     * The book's text reflowed in the look [choices] give, at [place], in pages or scrolling as
     * chosen for it, or as Settings chooses for books.
     */
    private suspend fun reflowed(
        factory: ReflowableWebRenditionFactory,
        place: Locator?,
        choices: Choices,
        eink: Boolean,
    ): Rendition? {
        val scroll =
            places.scrollOf(book.fingerprint) ?: (ReadingKind.Books in choices.defaults.scrolling)
        val preferences = preferencesOf(choices.reading, scroll, eink)
        return factory
            .createRenditionState(preferences, place?.let { ReflowableWebGoLocation(it) })
            .getOrNull()
            ?.let { Rendition.Reflowed(it, scroll, preferences) }
    }

    /**
     * The fixed-layout book [opened] at [place]'s page, laid out as chosen for it. Unless the
     * reader chose, two pages show side by side in landscape, as the screen will say, so the pages
     * aren't laid out twice as the book opens.
     */
    private suspend fun fixed(
        factory: FixedWebRenditionFactory,
        place: Locator?,
        opened: Publication,
    ): Rendition? {
        val layout = places.pageLayoutOf(book.fingerprint)
        val landscape =
            application.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val bookRightToLeft = opened.metadata.readingProgression == ReadingProgression.RTL
        val readingOrder = centringAlone(opened.readingOrder, layout.rightToLeft ?: bookRightToLeft)
        return factory
            .createRenditionState(
                fixedPreferencesOf(layout.twoPages ?: landscape, layout.rightToLeft),
                place?.let { FixedWebGoLocation(it.href.removeFragment()) },
                readingOrder,
            )
            .getOrNull()
            ?.let {
                Rendition.Fixed(
                    state = it,
                    layout = layout,
                    bookRightToLeft = bookRightToLeft,
                    pages = readingOrder.map { link -> link.url() }.toImmutableList(),
                    sides = readingOrder.map { link -> link.properties.page }.toImmutableList(),
                )
            }
    }

    /** Shows how far converting the book has got while it opens ([shownOf]). */
    private fun converting(done: Float) {
        mutableState.update {
            if (it is ReaderUiState.Opening) it.copy(progress = shownOf(done, it.eink)) else it
        }
    }

    /**
     * How far [done] a book opening shows it's got: to a hundredth, or to a tenth in [eink] mode,
     * where the line showing it redraws the screen each time it moves.
     */
    private fun shownOf(done: Float, eink: Boolean): Float {
        val steps = if (eink) TENTHS else HUNDREDTHS
        return floor(done * steps) / steps
    }

    private fun fail(why: OpenFailure) {
        publication?.close()
        publication = null
        mutableState.update { ReaderUiState.Failed(why, title, book.name, it.look, it.eink) }
    }

    /**
     * [locator] as far through the book as its place in its chapter says: Readium says as far as
     * its page's start, which can be the same for two screens with a big font.
     */
    private fun placedFinely(locator: Locator): Locator {
        val bookPages = pages ?: return locator
        val publication = publication ?: return locator
        val progression = locator.locations.progression ?: return locator
        val total = bookPages.progressionOf(publication.resourceOf(locator), progression)
        return locator.copy(locations = locator.locations.copy(totalProgression = total))
    }

    /**
     * [highlight], of words selected on the screen, which take [letters] of their chapter's text if
     * that's known, as the Highlights tab will list it, in the chapter its words are in
     * ([chapterOfSelected]); null until the book is open.
     */
    private fun draftRowOf(highlight: Highlight, letters: IntRange?): HighlightRow? {
        val reading = state.value as? ReaderUiState.Reading ?: return null
        val publication = publication ?: return null
        val bookPages = pages ?: return null
        val resource = publication.indexOf(highlight.locator) ?: return null
        val shown = latest.value?.let { publication.indexOf(it) } == resource
        val bars = reading.whereabouts.chapter.takeIf { shown }
        val chapter = chapterOfSelected(resource, reading.contents, letters, gauge.text, bars)
        return highlightRow(highlight, resource, bookPages, chapter)
    }

    /**
     * The book's highlights as text, to save or share, once it's open: as they're kept, rather than
     * as the screen has them, which may not be yet, as when Android stopped kendai while the reader
     * chose where to save them, and the book is opening again.
     */
    private suspend fun highlightsText(): String {
        val reading = state.filterIsInstance<ReaderUiState.Reading>().first()
        val opened = publication
        val bookPages = pages
        // A book that failed meanwhile has no highlights to place.
        val rows =
            if (opened == null || bookPages == null) {
                emptyList()
            } else {
                val chapters = MarkChapters(opened, reading.contents, firstScreenBy(gauge.text))
                highlights.all.first().mapNotNull { rowOf(it, opened, bookPages, chapters) }
            }
        return exportText(application.resources, reading.title, rows)
    }

    /**
     * Where the words [locator] quotes are among the letters of their page's text, read from the
     * book, as a fixed-layout page can't be asked; null if they aren't found there.
     */
    private suspend fun lettersOf(locator: Locator): IntRange? =
        publication?.withTextAt(locator) { it.lettersOf(locator.text) }

    /**
     * Where the reader is now, as the rendition reports it. A book that opens at its end offers to
     * start again, until the reader is somewhere else; so does one marked finished, anywhere but
     * its first page, until the reader moves on from there.
     */
    fun onLocation(location: Locator, shows: (Locator) -> Boolean = { false }) {
        val bookPages = pages ?: return
        val opening = !located
        located = true
        keep(location)
        screen = location to shows
        val page = bookPages.pageOf(location, resources) ?: 1
        val move = moves.on(page, location)
        // A fixed-layout book's pages aren't Readium's thousand-odd bytes, so only reflowed pages
        // teach the pace.
        (state.value as? ReaderUiState.Reading)
            ?.takeIf { it.rendition is Rendition.Reflowed }
            ?.let { gauge.on(page, move, (it.readAloud as? ReadAloudUi.On)?.speech) }
        if (move == Move.Moved) furtherOffer.readOn() else furtherOffer.laidOut()
        val finished = location.atTheEnd || markedFinished && move != Move.Moved && page > 1
        reading { reading ->
            reading.copy(
                whereabouts =
                    whereaboutsAt(location, page, reading.contents) ?: reading.whereabouts,
                jumps = reading.jumps.movedTo(page),
                startAgain = (opening || reading.startAgain) && finished,
                openedAt = reading.openedAt?.takeIf { moves.laidOut(location) },
            )
        }
    }

    /** Tells where the reader is again, as the page has said where its text is since. */
    private fun retell() {
        val location = latest.value ?: return
        val page = pages?.pageOf(location, resources) ?: 1
        reading {
            it.copy(whereabouts = whereaboutsAt(location, page, it.contents) ?: it.whereabouts)
        }
    }

    /**
     * Where [location], on [page], is: its chapter from [contents], as the text on the screen
     * places it, and the time left in it at the reader's pace; null till the book is open.
     */
    private fun whereaboutsAt(location: Locator, page: Int, contents: List<ContentsItem>) =
        pages?.let {
            gauge.of(location, page, publication?.resourceOf(location) ?: 0, contents, it)
        }

    /** The reader is about to jump somewhere else in the book, from where they are. */
    fun jumping() {
        moves.jumped()
        gauge.lost()
        val from = latest.value ?: return
        reading { it.copy(jumps = it.jumps.jumping(from, it.whereabouts.page)) }
    }

    /** Forgets the latest jump, saying where it started, for Back to go there; null if none. */
    fun back(): Locator? {
        val reading = mutableState.value as? ReaderUiState.Reading ?: return null
        val from = reading.jumps.latest?.from ?: return null
        gauge.lost()
        reading { it.copy(jumps = it.jumps.back()) }
        return from
    }

    /** A jump or a Back got where it was going. */
    fun arrived() {
        reading { it.copy(jumps = it.jumps.arrived(it.whereabouts.page)) }
    }

    /** Looks for [words] through the book, once it's open, each find as the search lists it. */
    private fun find(words: String): Flow<Searched<FoundRow<Locator>>>? {
        val opened = publication ?: return null
        val bookPages = pages ?: return null
        val contents = (state.value as? ReaderUiState.Reading)?.contents ?: return null
        val chapters = MarkChapters(opened, contents, firstScreenBy(gauge.text))
        return BookSearch(opened)
            .find(words)
            .map { searched ->
                Searched(
                    found = searched.found.map { foundRowOf(it, bookPages, chapters) },
                    done = searched.done,
                    full = searched.full,
                )
            }
            // Finding each find's chapter in a long book's contents is work for a background
            // thread.
            .flowOn(Dispatchers.Default)
    }

    /**
     * The reader came on the screen, or went off it ([shown]): as kendai goes into the background
     * or comes back, or as the phone turns.
     */
    fun onScreen(shown: Boolean) {
        started.value = shown
        // Time off the screen isn't time reading.
        if (!shown) gauge.lost()
    }

    /** Saves the place now, as when kendai goes into the background. */
    fun saveNow() {
        latest.value?.let { place -> appScope.launch { save(place) } }
    }

    /** Where a page that far through the book starts, to jump there. */
    fun locatorAt(progression: Double): Locator? = pages?.locatorAt(progression)

    /** The look of every reflowed book, as the Appearance sheet sets it. */
    val look = LookChoices(settings, viewModelScope)

    /** Reads the book aloud from [page], the page on the screen, or from the place it was left. */
    fun startReadingAloud(page: PageInView?) {
        val opened = publication ?: return
        startingToRead?.cancel()
        readAloudTrouble.value = ReadAloudUi.Starting
        startingToRead = viewModelScope.launch {
            readAloudTrouble.value =
                readAloud.start(opened, page ?: placeInView())?.let(ReadAloudUi::CantStart)
        }
    }

    /** Stops reading aloud, or starting to, or saying why it couldn't. */
    fun stopReadingAloud() {
        startingToRead?.cancel()
        readAloudTrouble.value = null
        publication?.let(readAloud::stop)
    }

    /** Holds the voice while the reader jumps somewhere else in the book, to read on from there. */
    fun holdReadingAloud() {
        speech()?.hold()
    }

    /**
     * Reads on from [page], the page the reader jumped to, or from where it was if that's unknown.
     */
    fun readAloudFrom(page: PageInView?) {
        val opened = publication ?: return
        val speech = speech() ?: return
        viewModelScope.launch { speech.readOn(page?.let { startOf(opened, it) }) }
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

    /** What's reading this book aloud, if anything is. */
    private fun speech(): Speech? =
        readAloud.speech.value?.takeIf { it.publication === publication }

    /** The place the book was left, as a page on the screen, for want of the page itself. */
    private fun placeInView(): PageInView? =
        latest.value?.let { place ->
            val progression = place.locations.progression ?: 0.0
            PageInView(place.href, progression, progression, scrolls = true)
        }

    /** Pages or scrolling, for this book. */
    fun setScroll(scroll: Boolean) {
        reading { reading ->
            val reflowed = reading.rendition as? Rendition.Reflowed ?: return@reading reading
            val preferences = preferencesOf(reading.look, scroll, reading.eink)
            reading.copy(rendition = reflowed.copy(scroll = scroll, preferences = preferences))
        }
        saveScroll(scroll)
    }

    /** Two pages side by side in a fixed-layout book, or one at a time. */
    fun setTwoPages(twoPages: Boolean) = setPageLayout { it.copy(twoPages = twoPages) }

    /** A fixed-layout book's pages turning right to left, as manga's do, or left to right. */
    fun setRightToLeft(rightToLeft: Boolean) = setPageLayout { it.copy(rightToLeft = rightToLeft) }

    private fun setPageLayout(change: (PageLayout) -> PageLayout) {
        val reading = mutableState.value as? ReaderUiState.Reading ?: return
        val fixed = reading.rendition as? Rendition.Fixed ?: return
        val layout = change(fixed.layout)
        reading { it.copy(rendition = fixed.copy(layout = layout)) }
        savePageLayout(layout)
    }

    private suspend fun save(place: Locator) {
        if (standIn != null) return
        val shows: (Locator) -> Boolean = screen?.takeIf { it.first == place }?.second ?: { false }
        places.keep(book.fingerprint, place, opening = moves.laidOut(place), shows = shows)
    }

    /**
     * Keeps [place] as where the reader is, to be saved, and, if it's anywhere but the start of the
     * page standing in for the saved place, as they've moved from it, lets places be saved again.
     */
    private fun keep(place: Locator) {
        if (standIn?.let(place::isAtStartOf) != true) standIn = null
        latest.value = place
    }

    private inline fun reading(transform: (ReaderUiState.Reading) -> ReaderUiState.Reading) {
        mutableState.update { if (it is ReaderUiState.Reading) transform(it) else it }
    }

    /** The reader as Settings has it now: in its look, and following its reading defaults. */
    private fun ReaderUiState.withChoices(choices: Choices, eink: Boolean): ReaderUiState {
        val look = choices.reading
        return when (this) {
            is ReaderUiState.Opening ->
                copy(look = look, eink = eink, progress = progress?.let { shownOf(it, eink) })
            is ReaderUiState.Failed -> copy(look = look, eink = eink)
            is ReaderUiState.Reading -> {
                val shown =
                    when (rendition) {
                        is Rendition.Reflowed ->
                            rendition.copy(
                                preferences = preferencesOf(look, rendition.scroll, eink)
                            )
                        // Fixed pages are shown as they were made, whatever the look.
                        is Rendition.Fixed -> rendition
                    }
                copy(look = look, eink = eink, rendition = shown).following(choices.defaults)
            }
        }
    }

    /**
     * Keeping the screen on, the volume keys turning pages and the taps at the sides, as [defaults]
     * has for books.
     */
    private fun ReaderUiState.Reading.following(defaults: ReadingDefaults) =
        copy(
            screenOn = ReadingKind.Books in defaults.screenOn,
            volumeTurnsPages = defaults.volumeTurnsPages,
            tapSides = defaults.tapSides,
            fullRefresh = defaults.fullRefresh,
        )

    override fun onCleared() {
        val place = latest.value
        val opened = publication
        // Read-aloud reads the book, so it stops before the book is closed.
        opened?.let(readAloud::stop)
        // The last place is saved, and only then is the book closed, whether or not that works,
        // once the search has stopped reading it.
        appScope.launch {
            try {
                if (place != null) save(place)
            } finally {
                search.stopped()
                opened?.close()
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
                ReaderViewModel(
                    application = application,
                    book = book,
                    opener = container.opener,
                    places = container.places,
                    marks = container.marks,
                    settings = container.settings,
                    einkScreen = container.einkScreen,
                    appScope = container.scope,
                    webViews = container.webViews,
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

/** Which of the book's resources, in reading order, [locator] is in; the first if none. */
private fun Publication.resourceOf(locator: Locator): Int =
    readingOrder
        .indexOfFirst { it.url().removeFragment() == locator.href.removeFragment() }
        .coerceAtLeast(0)

/**
 * [bookmark] as the Bookmarks tab shows it, with its page and its chapter, by its first words, from
 * [chapters]: where it is in this book, whose resources are [resources], as a book converted from a
 * PDF has the PDF's bookmarks as far through it. Null if that can't be told.
 */
private suspend fun rowOf(
    bookmark: Bookmark,
    publication: Publication,
    resources: List<Url>,
    pages: Pages,
    chapters: MarkChapters,
): BookmarkRow? {
    val locator = pages.placeOf(bookmark.locator, resources) ?: return null
    val locations = locator.locations
    return BookmarkRow(
        id = bookmark.id,
        locator = locator,
        name = bookmark.name,
        excerpt = bookmark.excerpt,
        page = locations.position ?: pageAt(locations.totalProgression ?: 0.0, pages.total),
        chapter =
            chapters.of(
                publication.resourceOf(locator),
                locator,
                bookmark.excerpt
                    .removeSuffix("…")
                    .takeIf { it.isNotBlank() }
                    ?.let { Locator.Text(highlight = it) },
            ),
    )
}

/**
 * [highlight] as the Highlights tab lists it, with its page and its chapter, by its words, from
 * [chapters]. Null if its words aren't in this book.
 */
private suspend fun rowOf(
    highlight: Highlight,
    publication: Publication,
    pages: Pages,
    chapters: MarkChapters,
): HighlightRow? {
    val resource = publication.indexOf(highlight.locator) ?: return null
    return highlightRow(highlight, resource, pages, chapters.of(resource, highlight.locator))
}

/** [highlight], in [resource], as the Highlights tab lists it, with its page and its [chapter]. */
private fun highlightRow(highlight: Highlight, resource: Int, pages: Pages, chapter: String?) =
    HighlightRow(
        id = highlight.id,
        locator = highlight.locator,
        colour = highlight.colour,
        note = highlight.note,
        page = pages.pageIn(resource, highlight.locator.locations.progression ?: 0.0),
        chapter = chapter,
    )

/** Which of the book's resources [locator] is in, in reading order; null if it isn't in one. */
private fun Publication.indexOf(locator: Locator): Int? {
    val href = locator.href.removeFragment()
    return readingOrder.indexOfFirst { it.url().removeFragment() == href }.takeIf { it >= 0 }
}

/**
 * [found] as the search lists it, with its page and its chapter, by where it is, from [chapters].
 */
private suspend fun foundRowOf(found: Found, pages: Pages, chapters: MarkChapters) =
    FoundRow(
        key = "${found.chapter}:${found.at}",
        at = found.locator,
        page = pages.pageIn(found.chapter, found.locator.locations.progression ?: 0.0),
        chapter =
            chapters.ofFind(found.chapter, found.locator, found.at, found.snippet.words.length),
        snippet = found.snippet,
    )

/**
 * Whether [millis] have gone by while [started], before [there]: counted a second at a time, only
 * while [started] is true, as the reader is on the screen, so time in the background doesn't count,
 * nor does a second the reader leaves in. False as soon as it's [there].
 */
private suspend fun waitedOnScreen(
    started: StateFlow<Boolean>,
    millis: Long,
    there: () -> Boolean,
): Boolean {
    var waited = 0L
    while (waited < millis && !there()) {
        started.first { it }
        if (withTimeoutOrNull(WAIT_STEP_MILLIS) { started.first { !it } } == null) {
            waited += WAIT_STEP_MILLIS
        }
    }
    return !there()
}

/**
 * Where [opened] opens: at its [saved] place, if that's on the page it [start]s at, or else at the
 * start of that page.
 */
private fun startingPlace(opened: Publication, saved: Locator?, start: Url?): Locator? =
    if (start == null || start == saved?.href?.removeFragment()) saved
    else
        opened.readingOrder
            .firstOrNull { it.url().removeFragment() == start }
            ?.let(opened::locatorFromLink)

/** Whether this place is at the start of [page]'s chapter, where a book opens at a page. */
private fun Locator.isAtStartOf(page: Locator): Boolean =
    href.removeFragment() == page.href.removeFragment() && (locations.progression ?: 0.0) <= 0.0

/** The key the jumps Back can undo are kept under. */
private const val KEPT_JUMPS = "jumps"

/**
 * How long Readium can take to make a book's page ready, while the reader is on the screen, before
 * the reader says the book may be damaged: far longer than any page takes, even on a slow device.
 */
private const val LATE_AFTER_MILLIS = 30_000L

/** How the wait for Readium's page is counted: a second at a time. */
private const val WAIT_STEP_MILLIS = 1_000L

/**
 * How finely the reader shows how far converting a book has got: to a hundredth, or a tenth in
 * e-ink mode.
 */
private const val HUNDREDTHS = 100f
private const val TENTHS = 10f
