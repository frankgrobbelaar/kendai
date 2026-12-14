package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.recognition.Language
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.recognition.Languages
import java.util.Locale
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** A language as Settings › Text recognition lists it, with where it stands. */
@Immutable data class LanguageItem(val language: Language, val state: LanguageState)

data class TextRecognitionUiState(
    /** The languages installed, in the order offered; null until the models kept are found. */
    val installed: List<LanguageItem>? = null,
    /** The rest, the device's own language first, then in the order offered. */
    val available: List<LanguageItem> = emptyList(),
    /**
     * Those listed until More languages is tapped: the first few, and any downloading or failed.
     */
    val fewer: List<LanguageItem> = emptyList(),
)

/**
 * Settings › Text recognition's [offered] languages, as these [states] say they stand, with the one
 * whose code is [first], the device's own, at the top of those available.
 */
internal fun textRecognitionStateOf(
    offered: List<Language>,
    states: Map<String, LanguageState>?,
    first: String,
): TextRecognitionUiState {
    if (states == null) return TextRecognitionUiState()
    val items = offered.map { LanguageItem(it, states[it.code] ?: LanguageState.Available) }
    val (installed, rest) = items.partition { it.state == LanguageState.Installed }
    val available = rest.sortedByDescending { it.language.code == first }
    return TextRecognitionUiState(
        installed = installed,
        available = available,
        fewer =
            available.filterIndexed { index, item ->
                index < FEWER || item.state != LanguageState.Available
            },
    )
}

/** How many languages are available before More languages. */
private const val FEWER = 3

class TextRecognitionViewModel(private val languages: Languages, first: String) : ViewModel() {
    val state: StateFlow<TextRecognitionUiState> =
        languages.states
            .map { textRecognitionStateOf(languages.offered, it, first) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS),
                textRecognitionStateOf(languages.offered, languages.states.value, first),
            )

    fun download(code: String) = languages.download(code)

    fun cancel(code: String) = languages.cancel(code)

    fun remove(code: String) = languages.remove(code)

    companion object {
        /** Kept alive this long after the screen goes, so turning the device doesn't restart it. */
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                TextRecognitionViewModel(
                    languages = container.languages,
                    first = Languages.suggestedFor(Locale.getDefault()).code,
                )
            }
        }
    }
}
