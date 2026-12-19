package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.Choices
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import io.github.frankgrobbelaar.kendai.isOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ReadingDefaultsUiState(
    val defaults: ReadingDefaults = ReadingDefaults(),
    /** The look of every reflowed book, which the Appearance sheet sets too. */
    val look: ReadingLook = ReadingLook(),
    /** Whether e-ink mode is on: every book turns pages, so there's no scrolling to choose. */
    val einkOn: Boolean = false,
)

/** Settings › Reading defaults: how books start out and are read, for each kind of book. */
class ReadingDefaultsViewModel(private val settings: KendaiSettings, einkScreen: Boolean) :
    ViewModel() {
    val state: StateFlow<ReadingDefaultsUiState> =
        settings.choices
            .map {
                ReadingDefaultsUiState(
                    it.defaults,
                    it.reading,
                    einkOn = it.einkMode.isOn(einkScreen),
                )
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS),
                // What the screen shows before the settings are read: the defaults, on this device.
                ReadingDefaultsUiState(einkOn = Choices().einkMode.isOn(einkScreen)),
            )

    fun setScrolling(kind: ReadingKind, scroll: Boolean) {
        viewModelScope.launch { settings.setScrolling(kind, scroll) }
    }

    fun setVolumeTurnsPages(on: Boolean) {
        viewModelScope.launch { settings.setVolumeTurnsPages(on) }
    }

    fun setScreenOn(kind: ReadingKind, on: Boolean) {
        viewModelScope.launch { settings.setScreenOn(kind, on) }
    }

    fun setTheme(theme: ReadingTheme) {
        viewModelScope.launch { settings.setReadingTheme(theme) }
    }

    fun setFont(font: ReadingFont) {
        viewModelScope.launch { settings.setReadingFont(font) }
    }

    fun stepSize(steps: Int) {
        viewModelScope.launch { settings.stepReadingSize(steps) }
    }

    fun setSpacing(spacing: Spacing) {
        viewModelScope.launch { settings.setReadingSpacing(spacing) }
    }

    fun setMargins(margins: Margins) {
        viewModelScope.launch { settings.setReadingMargins(margins) }
    }

    fun setJustify(justify: Boolean) {
        viewModelScope.launch { settings.setReadingJustify(justify) }
    }

    companion object {
        /** Kept alive this long after the screen goes, so turning the device doesn't restart it. */
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                ReadingDefaultsViewModel(container.settings, container.einkScreen)
            }
        }
    }
}
