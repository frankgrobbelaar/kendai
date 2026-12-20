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
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.speech.Voices
import io.github.frankgrobbelaar.kendai.ui.reader.LookChoices
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ReadingDefaultsUiState(
    val defaults: ReadingDefaults = ReadingDefaults(),
    /** The look of every reflowed book, which the Appearance sheet sets too. */
    val look: ReadingLook = ReadingLook(),
    /** Whether e-ink mode is on: every book turns pages, so there's no scrolling to choose. */
    val einkOn: Boolean = false,
    /** The voice books in the device's language are read aloud in. */
    val voice: DefaultVoice = DefaultVoice(),
)

/**
 * The voice books in the device's [language] are read aloud in: the [chosen] one of the device's
 * [voices] for it, or else the one read-aloud would read in; none while they're being [found], or
 * if there's [trouble] finding any.
 */
@Immutable
data class DefaultVoice(
    val language: Locale = Locale.getDefault(),
    val voices: List<VoiceChoice> = emptyList(),
    val chosen: VoiceChoice? = null,
    val found: Boolean = false,
    /** No speech engine, or none of its voices on the phone reads the language. */
    val trouble: ReadAloudTrouble? = null,
)

/** What the read-aloud voice's sheet asks for: a voice chosen, a sample of one, or the voices. */
@Immutable
class VoiceActions(
    val choose: (VoiceChoice) -> Unit,
    val sample: (VoiceChoice) -> Unit,
    val stopSample: () -> Unit,
    val refresh: () -> Unit,
)

/**
 * Settings › Reading defaults: how books start out and are read, for each kind of book, and the
 * voice books in the device's language are read aloud in, from the device's voices, which are open
 * while the page is ([openVoices]), each saying [sample] to be heard first.
 */
class ReadingDefaultsViewModel(
    private val settings: KendaiSettings,
    einkScreen: Boolean,
    private val openVoices: suspend () -> Voices?,
    private val sample: String,
) : ViewModel() {
    private val language = Locale.getDefault()
    private var voices: Voices? = null

    /** Opening the device's speech engine, while it's under way. */
    private var opening: Job? = null

    /** The device's voices for its language, once they're found. */
    private val found = MutableStateFlow<Found?>(null)

    init {
        checkVoices()
    }

    val state: StateFlow<ReadingDefaultsUiState> =
        combine(settings.choices, found) { choices, found ->
                ReadingDefaultsUiState(
                    choices.defaults,
                    choices.reading,
                    einkOn = choices.einkMode.isOn(einkScreen),
                    voice = voiceOf(choices.readAloud.voices[language.language], found),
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

    fun setTapSides(sides: TapSides) {
        viewModelScope.launch { settings.setTapSides(sides) }
    }

    fun setScreenOn(kind: ReadingKind, on: Boolean) {
        viewModelScope.launch { settings.setScreenOn(kind, on) }
    }

    /** The look of every reflowed book, which the Appearance sheet sets too. */
    val look = LookChoices(settings, viewModelScope)

    /** The voice chosen for the device's language, as read-aloud keeps it, its own choice too. */
    val voiceActions =
        VoiceActions(
            choose = { voice ->
                viewModelScope.launch { settings.setVoice(language.language, voice.id) }
            },
            sample = { voice -> voices?.sample(voice, sample) },
            stopSample = { voices?.stopSample() },
            refresh = ::checkVoices,
        )

    /**
     * Finds the device's voices again, as their sheet opens and as the page comes back, as some may
     * have been added in Android's settings meanwhile; or opens its speech engine, if there was
     * none, as one may have been installed, and finds its voices once it's open.
     */
    fun checkVoices() {
        when {
            opening?.isActive == true -> Unit
            voices != null -> refreshVoices()
            else -> opening = viewModelScope.launch {
                    voices = openVoices()
                    refreshVoices()
                }
        }
    }

    /** Finds the device's voices again, as some may have been added in Android's settings. */
    private fun refreshVoices() {
        val engine = voices
        val choices = engine?.reading(language).orEmpty()
        found.value = Found(choices, engine?.default(choices), engine != null)
    }

    private fun voiceOf(chosen: String?, found: Found?): DefaultVoice =
        when {
            found == null -> DefaultVoice(language)
            !found.engine ->
                DefaultVoice(language, found = true, trouble = ReadAloudTrouble.NoEngine)
            found.voices.isEmpty() ->
                DefaultVoice(language, found = true, trouble = ReadAloudTrouble.NoVoice(language))
            else ->
                DefaultVoice(
                    language,
                    found.voices,
                    found.voices.firstOrNull { it.id == chosen } ?: found.default,
                    found = true,
                )
        }

    override fun onCleared() {
        voices?.close()
    }

    /**
     * The device's [voices] for its language, and the one it reads in by [default], if it has a
     * speech [engine].
     */
    private class Found(
        val voices: List<VoiceChoice>,
        val default: VoiceChoice?,
        val engine: Boolean,
    )

    companion object {
        /** Kept alive this long after the screen goes, so turning the device doesn't restart it. */
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as KendaiApplication
                val container = application.container
                ReadingDefaultsViewModel(
                    container.settings,
                    container.einkScreen,
                    openVoices = { Voices.open(application) },
                    sample = application.getString(R.string.defaults_voice_sample),
                )
            }
        }
    }
}
