package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.ui.reader.LatestSave
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * How a book of pages is laid out, as its page bar chooses, shown at once in the reader's [state]
 * and saved in [appScope]: fit to width, two pages, right to left and a PDF's scrolling for the
 * book alone, kept in [places] beside its place; a wide page's halves for every comic and PDF, in
 * [settings].
 */
class PageChoices(
    private val state: MutableStateFlow<PagesUiState>,
    fingerprint: String,
    places: Places,
    settings: KendaiSettings,
    appScope: CoroutineScope,
) {
    private val saveLayout =
        LatestSave<PageLayout>(appScope) { places.setPageLayout(fingerprint, it) }
    private val saveScroll = LatestSave<Boolean>(appScope) { places.setScroll(fingerprint, it) }
    private val saveSplitWide = LatestSave<Boolean>(appScope) { settings.setSplitWide(it) }

    fun setFit(fit: Fit) = setLayout { it.copy(fit = fit) }

    /** A PDF scrolls down the screen from now on, or turns pages, whatever Settings says. */
    fun setScroll(scroll: Boolean) {
        if (state.value !is PagesUiState.Reading) return
        reading { it.copy(scroll = scroll) }
        saveScroll(scroll)
    }

    fun setTwoPages(twoPages: Boolean) = setLayout { it.copy(twoPages = twoPages) }

    /** A wide page shows a half at a time where pages turn one by one, in every comic and PDF. */
    fun setSplitWide(on: Boolean) {
        if (state.value !is PagesUiState.Reading) return
        reading { it.copy(splitWide = on) }
        saveSplitWide(on)
    }

    fun setRightToLeft(rightToLeft: Boolean) = setLayout { it.copy(rightToLeft = rightToLeft) }

    private fun setLayout(change: (PageLayout) -> PageLayout) {
        val reading = state.value as? PagesUiState.Reading ?: return
        val layout = change(reading.layout)
        reading { it.copy(layout = layout) }
        saveLayout(layout)
    }

    private inline fun reading(transform: (PagesUiState.Reading) -> PagesUiState.Reading) {
        state.update { if (it is PagesUiState.Reading) transform(it) else it }
    }
}
