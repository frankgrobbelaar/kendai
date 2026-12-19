package io.github.frankgrobbelaar.kendai.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.recognition.Language
import io.github.frankgrobbelaar.kendai.recognition.LanguageState
import io.github.frankgrobbelaar.kendai.recognition.Languages
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
    /** The codes of languages a Clean up waiting or paused will need to recognise its text. */
    val needed: Set<String> = emptySet(),
)

/**
 * Settings › Text recognition's [offered] languages, as these [states] say they stand, with the one
 * whose code is [first], the device's own, at the top of those available. The languages [needed] by
 * jobs waiting to run are said, so removing one can be asked about first.
 */
internal fun textRecognitionStateOf(
    offered: List<Language>,
    states: Map<String, LanguageState>?,
    first: String,
    needed: Set<String> = emptySet(),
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
        needed = needed,
    )
}

/** How many languages are available before More languages. */
private const val FEWER = 3

/** The languages the Clean up jobs among [jobs] still to run need to recognise their text. */
internal fun languagesNeededBy(jobs: List<Job>): Set<String> =
    jobs
        .filter { it.status == Job.Status.Queued || it.status == Job.Status.Paused }
        .mapNotNull { it.cleanup?.takeIf { cleanup -> cleanup.fixes.recognise } }
        .flatMapTo(mutableSetOf()) { it.languages }

/**
 * Settings › Text recognition: the [languages] offered, with the device's own language, [first], at
 * the top of those available, and those the [jobs] waiting need. A language removed is forgotten as
 * left out of Clean up's ([forgetLeftOut]), even if the screen goes at once ([appScope]), so,
 * downloaded again, it's read in, as every one is at first.
 */
class TextRecognitionViewModel(
    private val languages: Languages,
    jobs: StateFlow<List<Job>>,
    first: String,
    private val appScope: CoroutineScope,
    private val forgetLeftOut: suspend (String) -> Unit,
) : ViewModel() {
    val state: StateFlow<TextRecognitionUiState> =
        combine(languages.states, jobs) { states, all ->
                textRecognitionStateOf(languages.offered, states, first, languagesNeededBy(all))
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS),
                textRecognitionStateOf(
                    languages.offered,
                    languages.states.value,
                    first,
                    languagesNeededBy(jobs.value),
                ),
            )

    fun download(code: String) = languages.download(code)

    fun cancel(code: String) = languages.cancel(code)

    fun remove(code: String) {
        languages.remove(code)
        appScope.launch { forgetLeftOut(code) }
    }

    companion object {
        /** Kept alive this long after the screen goes, so turning the device doesn't restart it. */
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                TextRecognitionViewModel(
                    languages = container.languages,
                    jobs = container.jobs.all,
                    first = Languages.suggestedFor(Locale.getDefault()).code,
                    appScope = container.scope,
                    forgetLeftOut = container.settings::forgetLeftOut,
                )
            }
        }
    }
}
