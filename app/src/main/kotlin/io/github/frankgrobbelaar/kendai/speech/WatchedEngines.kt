@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.readium.navigator.media.tts.TtsEngine
import org.readium.navigator.media.tts.TtsEngineProvider
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsEngineProvider
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.navigator.media.tts.android.AndroidTtsPreferencesEditor
import org.readium.navigator.media.tts.android.AndroidTtsSettings
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Error
import org.readium.r2.shared.util.Try

/**
 * Whether the speech engine failed on the sentence it said last. Readium's speech reader says so,
 * but when it's the last sentence of what it reads, it says at once after that it ended, which is
 * all its playback shows then ([WatchedEngines]). Sent elsewhere, the speech reader has said none
 * since ([Speech.readOn]).
 */
internal class LastSentence {
    private val failedNow = MutableStateFlow(false)

    /** Whether it failed, as that changes. */
    val failing: StateFlow<Boolean> = failedNow.asStateFlow()

    var failed: Boolean
        get() = failedNow.value
        set(value) {
            failedNow.value = value
        }
}

/**
 * The phone's speech engines as Readium's speech reader uses them, saying in [lastSentence] when
 * one fails, and keeping the one it [started]: Readium leaves it open if the speech reader can't
 * start once it's made it.
 */
internal class WatchedEngines(
    private val engines: AndroidTtsEngineProvider,
    private val lastSentence: LastSentence,
) :
    TtsEngineProvider<
        AndroidTtsSettings,
        AndroidTtsPreferences,
        AndroidTtsPreferencesEditor,
        AndroidTtsEngine.Error,
        AndroidTtsEngine.Voice,
    > by engines {
    var started: PhoneEngine? = null
        private set

    override suspend fun createEngine(
        publication: Publication,
        initialPreferences: AndroidTtsPreferences,
    ): Try<PhoneEngine, Error> =
        engines
            .createEngine(publication, initialPreferences)
            .map { WatchedEngine(it, lastSentence) }
            .onSuccess { started = it }
}

private typealias PhoneEngine =
    TtsEngine<
        AndroidTtsSettings,
        AndroidTtsPreferences,
        AndroidTtsEngine.Error,
        AndroidTtsEngine.Voice,
    >

/** A speech engine that says in [lastSentence] whether the sentence it said last failed. */
private class WatchedEngine(
    private val engine: PhoneEngine,
    private val lastSentence: LastSentence,
) : PhoneEngine by engine {
    override fun setListener(listener: TtsEngine.Listener<AndroidTtsEngine.Error>?) {
        engine.setListener(listener?.let(::Watched))
    }

    /** Readium's speech reader, told what the engine does, as [lastSentence] is. */
    private inner class Watched(private val listener: TtsEngine.Listener<AndroidTtsEngine.Error>) :
        TtsEngine.Listener<AndroidTtsEngine.Error> by listener {
        override fun onStart(requestId: TtsEngine.RequestId) {
            lastSentence.failed = false
            listener.onStart(requestId)
        }

        override fun onError(requestId: TtsEngine.RequestId, error: AndroidTtsEngine.Error) {
            lastSentence.failed = true
            listener.onError(requestId, error)
        }
    }
}
