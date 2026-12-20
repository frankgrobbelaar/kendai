@file:OptIn(ExperimentalReadiumApi::class, ExperimentalCoroutinesApi::class)

package io.github.frankgrobbelaar.kendai.speech

import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MemoryStore
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

/** A book read aloud, as the reader plays it and jumps about in it. */
@RunWith(RobolectricTestRunner::class)
class SpeechTest {
    private val reader = StandInReader()
    private val lastSentence = LastSentence()

    @Test
    fun `a jump made while paused is sent as the book plays, after Play, so it starts there once`() =
        runTest {
            reading { speech ->
                speech.readOn(JUMPED_TO)
                val held = reader.calls.toList()
                speech.play()

                assertEquals(emptyList<String>(), held)
                assertEquals(listOf("play", "go chapter-2.xhtml"), reader.calls)
            }
        }

    @Test
    fun `sentences skipped after a jump while paused, from wherever, are skipped once it plays`() =
        runTest {
            reading { speech ->
                speech.readOn(JUMPED_TO)
                speech.next()
                speech.player.seekToNext()
                speech.previous()
                val held = reader.calls.toList()
                speech.play()

                assertEquals(emptyList<String>(), held)
                assertEquals(listOf("play", "go chapter-2.xhtml", "next"), reader.calls)
                assertEquals("chapter-2.xhtml, next", reader.started.last())
                assertEquals(reader.started.distinct(), reader.started)
            }
        }

    @Test
    fun `a jump while paused forgets the sentences skipped after the jump before it`() = runTest {
        reading { speech ->
            speech.readOn(JUMPED_TO)
            speech.next()
            speech.readOn(JUMPED_TO)
            speech.play()

            assertEquals(listOf("play", "go chapter-2.xhtml"), reader.calls)
        }
    }

    @Test
    fun `a sentence skipped while paused without a jump is skipped at once`() = runTest {
        reading { speech ->
            speech.previous()

            assertEquals(listOf("previous"), reader.calls)
        }
    }

    @Test
    fun `Play from the notification reads from where the reader jumped, as its own Play does`() =
        runTest {
            reading { speech ->
                speech.readOn(JUMPED_TO)
                speech.player.play()

                assertEquals(listOf("play", "go chapter-2.xhtml"), reader.calls)
            }
        }

    @Test
    fun `a jump made while it plays is sent at once, after the voice held for it plays again`() =
        runTest {
            reading { speech ->
                reader.play()
                speech.readOn(JUMPED_TO)
                speech.hold()
                speech.readOn(JUMPED_TO)

                assertEquals(
                    listOf("play", "go chapter-2.xhtml", "pause", "play", "go chapter-2.xhtml"),
                    reader.calls,
                )
            }
        }

    @Test
    fun `the voice failing on the last sentence stops showing once the reader jumps away`() =
        runTest {
            reading { speech ->
                lastSentence.failed = true
                reader.playback.update { it.copy(state = TtsNavigator.State.Ended) }
                idle()
                val failed = speech.state.value.failed
                speech.readOn(JUMPED_TO)
                idle()

                assertEquals(true, failed)
                assertEquals(false, speech.state.value.failed)
                assertEquals(false, speech.state.value.playing)
            }
        }

    private suspend fun TestScope.reading(test: (Speech) -> Unit) {
        val opening = async { Voices.open(RuntimeEnvironment.getApplication()) }
        runCurrent()
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
            .onInitListener
            .onInit(TextToSpeech.SUCCESS)
        val speech =
            Speech(
                publication = BOOK,
                reader = reader,
                voices = checkNotNull(opening.await()),
                language = Locale.UK,
                found = emptyList(),
                voice = VoiceChoice("en-gb-x-rjs-local", Locale.UK, 1),
                speed = 1.0,
                settings = KendaiSettings(MemoryStore()),
                appScope = backgroundScope,
                onEnd = {},
                lastSentence = lastSentence,
                cover = null,
            )
        try {
            test(speech)
        } finally {
            speech.close()
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Readium's speech reader, saying what it's asked to do, and starting sentences as it does: one
     * each time it's played, or sent somewhere or skipped while it plays; sent somewhere while
     * paused, it's still finding the place if it's played soon after, and starts the sentence there
     * twice, once as it finds it and again as it's played.
     */
    private class StandInReader : SpeechReader {
        val calls = mutableListOf<String>()

        /** The sentences it started, by where they are. */
        val started = mutableListOf<String>()
        private var at = SAID.href.toString()
        private var finding = false

        override val playback =
            MutableStateFlow(
                TtsNavigator.Playback(
                    state = TtsNavigator.State.Ready,
                    playWhenReady = false,
                    index = 0,
                    utterance = SAID.text.highlight.orEmpty(),
                    range = null,
                )
            )

        override val location =
            MutableStateFlow(
                TtsNavigator.Location(
                    href = SAID.href,
                    utterance = SAID.text.highlight.orEmpty(),
                    range = null,
                    textBefore = null,
                    textAfter = null,
                    utteranceLocator = SAID,
                    tokenLocator = null,
                )
            )

        override fun play() {
            calls += "play"
            playback.update { it.copy(state = TtsNavigator.State.Ready, playWhenReady = true) }
            if (finding) started += at
            finding = false
            started += at
        }

        override fun pause() {
            calls += "pause"
            playback.update { it.copy(playWhenReady = false) }
        }

        override fun go(locator: Locator) {
            calls += "go ${locator.href}"
            at = locator.href.toString()
            if (playback.value.playWhenReady) started += at else finding = true
        }

        override fun skipToPreviousUtterance() {
            calls += "previous"
            moved("previous")
        }

        override fun skipToNextUtterance() {
            calls += "next"
            moved("next")
        }

        /** Skipped a sentence [which] way, starting it if it plays. */
        private fun moved(which: String) {
            at = "$at, $which"
            if (playback.value.playWhenReady) started += at
        }

        override fun submitPreferences(preferences: AndroidTtsPreferences) = Unit

        override fun asMedia3Player(): Player = StillPlayer()

        override fun close() = Unit
    }

    /** A media player that never plays, for the media session's player to stand on. */
    @androidx.annotation.OptIn(UnstableApi::class)
    private class StillPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState(): State = State.Builder().build()
    }

    private companion object {
        val BOOK =
            Publication(
                manifest = Manifest(metadata = Metadata(localizedTitle = LocalizedString("A book")))
            )

        val SAID =
            Locator(
                href = checkNotNull(Url("chapter-1.xhtml")),
                mediaType = MediaType.XHTML,
                text = Locator.Text(highlight = "It was late."),
            )

        val JUMPED_TO =
            Locator(
                href = checkNotNull(Url("chapter-2.xhtml")),
                mediaType = MediaType.XHTML,
                locations = Locator.Locations(progression = 0.5),
            )
    }
}
