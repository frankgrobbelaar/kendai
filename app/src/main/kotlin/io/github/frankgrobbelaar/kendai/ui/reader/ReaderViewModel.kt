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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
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
    ) : ReaderUiState {
        /** Whether the book scrolls now: e-ink turns pages, whatever was chosen. */
        val scrolling: Boolean
            get() = scroll && !eink
    }
}

/**
 * Opens a book and keeps its place: it opens where it was left, and the place is saved a moment
 * after each move, as kendai goes into the background, and as the book is left.
 */
@OptIn(FlowPreview::class)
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
) : ViewModel() {
    private val mutableState = MutableStateFlow<ReaderUiState>(ReaderUiState.Opening())
    val state: StateFlow<ReaderUiState> = mutableState.asStateFlow()

    private var publication: Publication? = null
    private var pages: Pages? = null
    private val latest = MutableStateFlow<Locator?>(null)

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
                )
            }
        }
    }
}
