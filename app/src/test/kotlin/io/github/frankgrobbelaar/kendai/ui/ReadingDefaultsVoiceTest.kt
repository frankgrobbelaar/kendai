package io.github.frankgrobbelaar.kendai.ui

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.Voices
import io.github.frankgrobbelaar.kendai.ui.settings.ReadingDefaultsViewModel
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

/** Settings › Reading defaults' read-aloud voice, from Robolectric's speech engine's voices. */
@RunWith(RobolectricTestRunner::class)
class ReadingDefaultsVoiceTest {
    @get:Rule val main = MainDispatcherRule()

    private val settings = KendaiSettings(MemoryStore())

    @Test
    fun `the voice chosen here is the one books in the phone's language are read in`() = runTest {
        listOf("en-x-one-local", "en-x-two-local").forEach { name ->
            ShadowTextToSpeech.addVoice(
                Voice(
                    name,
                    Locale.getDefault(),
                    Voice.QUALITY_HIGH,
                    Voice.LATENCY_NORMAL,
                    false,
                    setOf(),
                )
            )
        }
        val page =
            ReadingDefaultsViewModel(
                settings,
                einkScreen = false,
                openVoices = { Voices.open(RuntimeEnvironment.getApplication()) },
                sample = "A sample.",
            )
        backgroundScope.launch { page.state.collect {} }
        val engine = checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadowOf(engine).onInitListener.onInit(TextToSpeech.SUCCESS)

        val voices = page.state.first { it.voice.found }.voice.voices
        page.voiceActions.sample(voices[1])
        page.voiceActions.choose(voices[1])

        assertEquals(listOf("Voice 1", "Voice 2"), voices.map { "Voice ${it.number}" })
        assertEquals("A sample.", shadowOf(engine).lastSpokenText)
        assertEquals(
            "en-x-two-local",
            settings.choices.first().readAloud.voices[Locale.getDefault().language],
        )
        assertEquals(voices[1], page.state.first { it.voice.chosen == voices[1] }.voice.chosen)
    }

    @Test
    fun `a speech engine installed while the page was away is found as it comes back`() = runTest {
        var installed = false
        val page =
            ReadingDefaultsViewModel(
                settings,
                einkScreen = false,
                openVoices = {
                    if (installed) Voices.open(RuntimeEnvironment.getApplication()) else null
                },
                sample = "A sample.",
            )
        backgroundScope.launch { page.state.collect {} }
        assertEquals(ReadAloudTrouble.NoEngine, page.state.first { it.voice.found }.voice.trouble)

        // One is installed, with a voice, in Android's settings, and the page comes back.
        ShadowTextToSpeech.addVoice(
            Voice(
                "en-x-one-local",
                Locale.getDefault(),
                Voice.QUALITY_HIGH,
                Voice.LATENCY_NORMAL,
                false,
                setOf(),
            )
        )
        installed = true
        page.checkVoices()
        val engine = checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadowOf(engine).onInitListener.onInit(TextToSpeech.SUCCESS)

        val found = page.state.first { it.voice.voices.isNotEmpty() }.voice
        assertEquals(null, found.trouble)
        assertEquals(listOf("en-x-one-local"), found.voices.map { it.id })
    }
}
