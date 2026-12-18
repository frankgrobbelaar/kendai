package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.isOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Whether the reader shows where to tap to turn pages: once, the first time a book is read in
 * e-ink, as on the E-ink reader board, until it's [seen].
 */
class TapZonesViewModel(private val settings: KendaiSettings, einkScreen: Boolean) : ViewModel() {
    val shown: StateFlow<Boolean> =
        settings.choices
            .map { it.einkMode.isOn(einkScreen) && !it.tapZonesSeen }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), false)

    fun seen() {
        viewModelScope.launch { settings.sawTapZones() }
    }

    companion object {
        /** Kept alive this long after the reader goes, so turning the device doesn't restart it. */
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                TapZonesViewModel(container.settings, container.einkScreen)
            }
        }
    }
}
