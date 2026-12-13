package io.github.frankgrobbelaar.kendai.speech

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

@RunWith(RobolectricTestRunner::class)
class VoicesTest {
    private val deviceLocale = Locale.getDefault()

    @Before
    fun southAfrica() {
        Locale.setDefault(Locale.forLanguageTag("en-ZA"))
    }

    @After
    fun putBack() {
        Locale.setDefault(deviceLocale)
    }

    private fun voice(name: String, tag: String) =
        Voice(
            name,
            Locale.forLanguageTag(tag),
            Voice.QUALITY_HIGH,
            Voice.LATENCY_NORMAL,
            false,
            setOf(),
        )

    private val voices =
        listOf(
            voice("en-us-x-tpf-local", "en-US"),
            voice("en-gb-x-rjs-local", "en-GB"),
            voice("en-za-x-abc-local", "en-ZA"),
            voice("en-us-x-iob-local", "en-US"),
            voice("en-au-x-aub-local", "en-AU"),
        )

    /** The choices as "locale number", in order. */
    private fun shown(choices: List<VoiceChoice>) = choices.map {
        "${it.locale.toLanguageTag()} ${it.number}"
    }

    @Test
    fun `the book's country comes first, then the device's, then the rest by name`() {
        assertEquals(
            listOf("en-GB 1", "en-ZA 1", "en-AU 1", "en-US 1", "en-US 2"),
            shown(order(voices, Locale.forLanguageTag("en-GB"))),
        )
    }

    @Test
    fun `without a country, the device's comes first`() {
        assertEquals(
            listOf("en-ZA 1", "en-AU 1", "en-GB 1", "en-US 1", "en-US 2"),
            shown(order(voices, Locale.ENGLISH)),
        )
    }

    @Test
    fun `each locale's voices are numbered in the engine's order of names`() {
        val us = order(voices, Locale.US).filter { it.locale == Locale.US }

        assertEquals(listOf("en-us-x-iob-local", "en-us-x-tpf-local"), us.map { it.id })
        assertEquals(listOf(1, 2), us.map { it.number })
    }

    @Test
    fun `a voice that needs the internet, or whose data isn't on the phone, isn't offered`() {
        val online =
            Voice(
                "en-us-x-iom-network",
                Locale.US,
                Voice.QUALITY_VERY_HIGH,
                Voice.LATENCY_NORMAL,
                true,
                setOf(),
            )
        val missing =
            Voice(
                "en-in-x-ena-local",
                Locale.forLanguageTag("en-IN"),
                Voice.QUALITY_HIGH,
                Voice.LATENCY_NORMAL,
                false,
                setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED),
            )

        assertEquals(false, online.isUsable)
        assertEquals(false, missing.isUsable)
        assertEquals(true, voices.first().isUsable)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a speech engine starting slowly is waited for, half a minute at most`() = runTest {
        // It's another app, which can take that long to start after a while unused.
        val slow = async { Voices.open(RuntimeEnvironment.getApplication()) }
        runCurrent()
        advanceTimeBy(29_000)
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
            .onInitListener
            .onInit(TextToSpeech.SUCCESS)
        val silent = async { Voices.open(RuntimeEnvironment.getApplication()) }
        runCurrent()
        advanceTimeBy(29_999)
        val waited = !silent.isCompleted
        advanceTimeBy(2)

        assertNotNull(slow.await()?.also { it.close() })
        assertTrue(waited)
        assertTrue(silent.isCompleted)
        assertNull(silent.await())
    }
}
