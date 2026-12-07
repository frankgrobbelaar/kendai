@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.speech.PageInView
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.Speech
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.speech.startOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.readium.navigator.web.reflowable.ReflowableWebGoLocation
import org.readium.navigator.web.reflowable.ReflowableWebRenditionFactory
import org.readium.navigator.web.reflowable.ReflowableWebRenditionState
import org.readium.navigator.web.reflowable.preferences.ReflowableWebPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.util.getOrElse

/**
 * The reader's screen: opening, a book that couldn't be opened, or a book being read, each in the
 * reading look, so a dark page doesn't flash light while a book opens.
 */
sealed interface ReaderUiState {
    val look: ReadingLook
    val eink: Boolean

    data class Opening(
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : ReaderUiState

    data class Failed(
        val why: OpenFailure,
        val name: String,
        override val look: ReadingLook = ReadingLook(),
        override val eink: Boolean = false,
    ) : ReaderUiState

    data class Reading(
        val title: String,
        /** Readium's rendition of the book, which the screen composes. */
        val rendition: ReflowableWebRenditionState,
        val contents: List<ContentsItem>,
        val whereabouts: Whereabouts,
        override val look: ReadingLook,
        /** Pages or scrolling, as chosen for this book. */
        val scroll: Boolean,
        override val eink: Boolean,
        /** What Readium shows the book with, from the look, the layout and e-ink mode. */
        val preferences: ReflowableWebPreferences,
        /** Reading the book aloud, if it's being read or about to be. */
        val readAloud: ReadAloudUi? = null,
    ) : ReaderUiState {
        /** Whether the book scrolls now: e-ink turns pages, whatever was chosen. */
        val scrolling: Boolean
            get() = scroll && !eink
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
    private val settings: KendaiSettings,
    private val einkScreen: Boolean,
    /** Where a place still being saved as the reader closes finishes saving. */
    private val appScope: CoroutineScope,
    private val webViews: OfflineWebViews,
    private val readAloud: ReadAloud,
) : ViewModel() {
    private val mutableState = MutableStateFlow<ReaderUiState>(ReaderUiState.Opening())
    val state: StateFlow<ReaderUiState> = mutableState.asStateFlow()

    private var publication: Publication? = null
    private var pages: Pages? = null
    private val latest = MutableStateFlow<Locator?>(null)

    /** Read-aloud starting, or why it couldn't, until it's reading the book. */
    private val readAloudTrouble = MutableStateFlow<ReadAloudUi?>(null)
    private var startingToRead: Job? = null

    /** This book being read aloud, while it is. */
    private val speaking: Flow<SpeechState?> =
        readAloud.speech.flatMapLatest { speech ->
            speech?.takeIf { it.publication === publication }?.state ?: flowOf(null)
        }

    init {
        // The look follows Settings and the Appearance sheet, whatever the reader is showing.
        viewModelScope.launch {
            settings.choices.collect { now ->
                val eink = now.einkMode.isOn(einkScreen)
                mutableState.update { it.withLook(now.reading, eink) }
            }
        }
        viewModelScope.launch { open() }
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
                .collect { latest.value = it }
        }
    }

    private suspend fun open() {
        // Converting the book stops if the reader is left; a book that opens meanwhile is closed.
        val opening = opener.open(book.path)
        if (!currentCoroutineContext().isActive) {
            (opening as? Opening.Ready)?.book?.close()
            return
        }
        if (opening is Opening.Failed) return fail(opening.why)
        val opened = (opening as Opening.Ready).book
        publication = opened
        val factory =
            ReflowableWebRenditionFactory(application, opened, ReaderConfiguration)
                ?: return fail(OpenFailure.NotYet)
        val bookPages = Pages(opened.positionsByReadingOrder())
        val resources = opened.readingOrder.map { it.url().removeFragment() }
        val place = places.of(book.fingerprint)?.let { bookPages.placeOf(it, resources) }
        val scroll = places.scrollOf(book.fingerprint) ?: false
        val choices = settings.choices.first()
        val eink = choices.einkMode.isOn(einkScreen)
        val preferences = preferencesOf(choices.reading, scroll, eink)
        val rendition =
            factory
                .createRenditionState(preferences, place?.let { ReflowableWebGoLocation(it) })
                .getOrElse {
                    return fail(OpenFailure.Damaged)
                }
        pages = bookPages
        // No page is shown until nothing on it can reach the internet.
        webViews.ready()
        mutableState.value =
            ReaderUiState.Reading(
                title = opened.metadata.title?.takeIf { it.isNotBlank() } ?: book.name,
                rendition = rendition,
                contents = contentsOf(opened.tableOfContents, opened.readingOrder, bookPages),
                whereabouts = Whereabouts(pages = bookPages.total),
                look = choices.reading,
                scroll = scroll,
                eink = eink,
                preferences = preferences,
            )
    }

    private fun fail(why: OpenFailure) {
        publication?.close()
        publication = null
        mutableState.update { ReaderUiState.Failed(why, book.name, it.look, it.eink) }
    }

    /** Where the reader is now, as the rendition reports it. */
    fun onLocation(location: Locator) {
        val bookPages = pages ?: return
        val publication = publication ?: return
        latest.value = location
        val resource =
            publication.readingOrder.indexOfFirst {
                it.url().removeFragment() == location.href.removeFragment()
            }
        reading { reading ->
            reading.copy(
                whereabouts =
                    whereaboutsOf(
                        page = location.locations.position ?: 1,
                        resource = resource.coerceAtLeast(0),
                        progression = location.locations.totalProgression ?: 0.0,
                        contents = reading.contents,
                        pages = bookPages,
                    )
            )
        }
    }

    /** Saves the place now, as when kendai goes into the background. */
    fun saveNow() {
        latest.value?.let { place -> appScope.launch { save(place) } }
    }

    /** Where a page that far through the book starts, to jump there. */
    fun locatorAt(progression: Double): Locator? = pages?.locatorAt(progression)

    fun setTheme(theme: ReadingTheme) = change { settings.setReadingTheme(theme) }

    fun toggleNight() = change { settings.toggleNight() }

    fun setFont(font: ReadingFont) = change { settings.setReadingFont(font) }

    /** The text a size larger, or smaller for a negative [steps]. */
    fun stepSize(steps: Int) = change { settings.stepReadingSize(steps) }

    fun setSpacing(spacing: Spacing) = change { settings.setReadingSpacing(spacing) }

    fun setMargins(margins: Margins) = change { settings.setReadingMargins(margins) }

    fun setJustify(justify: Boolean) = change { settings.setReadingJustify(justify) }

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
        reading { it.copy(scroll = scroll, preferences = preferencesOf(it.look, scroll, it.eink)) }
        appScope.launch { places.setScroll(book.fingerprint, scroll) }
    }

    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private suspend fun save(place: Locator) {
        places.keep(book.fingerprint, place)
    }

    private inline fun reading(transform: (ReaderUiState.Reading) -> ReaderUiState.Reading) {
        mutableState.update { if (it is ReaderUiState.Reading) transform(it) else it }
    }

    private fun ReaderUiState.withLook(look: ReadingLook, eink: Boolean): ReaderUiState =
        when (this) {
            is ReaderUiState.Opening -> copy(look = look, eink = eink)
            is ReaderUiState.Failed -> copy(look = look, eink = eink)
            is ReaderUiState.Reading ->
                copy(look = look, eink = eink, preferences = preferencesOf(look, scroll, eink))
        }

    override fun onCleared() {
        val place = latest.value
        val opened = publication
        // Read-aloud reads the book, so it stops before the book is closed.
        opened?.let(readAloud::stop)
        // The last place is saved, and only then is the book closed, whether or not that works.
        appScope.launch {
            try {
                if (place != null) save(place)
            } finally {
                opened?.close()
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
                    settings = container.settings,
                    einkScreen = container.einkScreen,
                    appScope = container.scope,
                    webViews = container.webViews,
                    readAloud = container.readAloud,
                )
            }
        }
    }
}
