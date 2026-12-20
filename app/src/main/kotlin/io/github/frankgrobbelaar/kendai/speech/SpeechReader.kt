@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import androidx.media3.common.Player
import kotlinx.coroutines.flow.StateFlow
import org.readium.navigator.media.tts.AndroidTtsNavigator
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/** Readium's speech reader as [Speech] reads a book with it, so a test can stand in for it. */
internal interface SpeechReader {
    /** Whether it's playing, or means to, and whether it's ended or failed. */
    val playback: StateFlow<TtsNavigator.Playback>

    /** The sentence it's reading, as it says. */
    val location: StateFlow<TtsNavigator.Location>

    fun play()

    fun pause()

    /** Reads on from [locator]. */
    fun go(locator: Locator)

    fun skipToPreviousUtterance()

    fun skipToNextUtterance()

    fun submitPreferences(preferences: AndroidTtsPreferences)

    /** It as a media player, for the media session. */
    fun asMedia3Player(): Player

    fun close()
}

/** Readium's speech reader [navigator], as [Speech] reads with it. */
internal fun readerOf(navigator: AndroidTtsNavigator): SpeechReader =
    object : SpeechReader {
        override val playback = navigator.playback
        override val location = navigator.location

        override fun play() = navigator.play()

        override fun pause() = navigator.pause()

        override fun go(locator: Locator) = navigator.go(locator)

        override fun skipToPreviousUtterance() = navigator.skipToPreviousUtterance()

        override fun skipToNextUtterance() = navigator.skipToNextUtterance()

        override fun submitPreferences(preferences: AndroidTtsPreferences) =
            navigator.submitPreferences(preferences)

        override fun asMedia3Player(): Player = navigator.asMedia3Player()

        override fun close() = navigator.close()
    }
