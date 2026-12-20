@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import android.os.SystemClock
import androidx.media3.common.Player
import io.github.frankgrobbelaar.kendai.KendaiSettings
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Language

/**
 * A book being read aloud, as the reader shows it: whether it's [playing], the [sentence] being
 * read, the [voice] and [speed], the minutes left on the sleep timer, if it's set, and the [voices]
 * for the book's [language] to choose from.
 */
data class SpeechState(
    val playing: Boolean,
    val sentence: Locator,
    val voice: VoiceChoice,
    val speed: Double,
    val minutesLeft: Int?,
    val voices: List<VoiceChoice>,
    val language: Locale,
    /** Whether the voice stopped because the speech engine failed; playing again tries again. */
    val failed: Boolean,
    /**
     * How many times the voice was skipped a sentence back or on, from the reader, the
     * notification, the lock screen or a headset: a sentence it's skipped to is followed even while
     * it's paused.
     */
    val skips: Int,
)

/**
 * One book being read aloud: Readium's speech reader in the voice and at the speed chosen, which
 * are kept for the next book in the same language, with a sleep timer and the device's other voices
 * to choose from. [ReadAloud] makes it and closes it.
 */
class Speech
internal constructor(
    /** The book being read, which must stay open while it's read. */
    internal val publication: Publication,
    private val reader: SpeechReader,
    private val voices: Voices,
    /** The book's language, whose voices are offered. */
    private val language: Locale,
    /** The device's voices for [language], as they were found as it started. */
    found: List<VoiceChoice>,
    voice: VoiceChoice,
    speed: Double,
    private val settings: KendaiSettings,
    /** Where choices are saved, as they outlive the reading. */
    private val appScope: CoroutineScope,
    private val onEnd: () -> Unit,
    /**
     * Whether the voice failed on the sentence it said last, which Readium's speech reader can't
     * say at the end.
     */
    private val lastSentence: LastSentence,
    /** The book's cover, a picture's bytes, for the notification, if it's given one. */
    cover: ByteArray?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tuning = MutableStateFlow(Tuning(voice, speed))
    private val minutesLeft = MutableStateFlow<Int?>(null)
    private val skipCount = MutableStateFlow(0)
    private val choices = MutableStateFlow(found)
    private var sleeping: Job? = null

    /**
     * How many times the voice was skipped a sentence back or on ([SpeechState.skips]), as soon as
     * it is, before [state] says so.
     */
    val skips: Int
        get() = skipCount.value

    /** Whether the voice read to the end of what it reads, rather than being stopped before it. */
    @Volatile
    var ended = false
        private set

    /** Whether the book is being read. */
    private val playingNow: Boolean
        get() = reader.playback.value.playing

    /** Whether a voice's sample paused the book, which then reads on once the samples stop. */
    private var pausedForSample = false

    /** Whether the reader jumping elsewhere in the book paused it, to read on from there. */
    private var heldForJump = false

    /**
     * Where the reader jumped to while the book was paused, sent to the speech reader as it plays
     * ([sendJump]): sent while it's paused, the speech reader starts the first sentence there twice
     * if Play comes while it's still finding it, as both start it.
     */
    private var jumpedTo: Locator? = null

    /**
     * The sentences skipped on, or back for less than none, since the reader [jumpedTo] somewhere
     * while the book was paused, skipped once it's sent there.
     */
    private var skippedAfterJump = 0

    /**
     * Where the reader jumped while the book was paused, which the book reads from once it plays
     * ([jumpedTo]); null if it didn't, or once it plays. A reader that knows the sentences there
     * finds one skipped to itself, and reads on from that instead ([readOn]).
     */
    val waitingJump: Locator?
        get() = jumpedTo?.takeIf { !playingNow }

    /**
     * The speech reader as a media player, for the media session, its notification and headsets,
     * whose Play is the reader's ([play]).
     */
    val player: Player = SentencePlayer(reader.asMedia3Player(), cover, ::previous, ::next, ::play)

    val state: StateFlow<SpeechState> =
        combine(
                reader.playback,
                reader.location,
                tuning,
                // The voice's failure on the last sentence shows until it's passed over.
                combine(minutesLeft, skipCount, lastSentence.failing, ::Triple),
                choices,
            ) { playback, location, tuning, (minutes, skipped, _), choices ->
                SpeechState(
                    playing = playback.playing,
                    sentence = location.utteranceLocator,
                    voice = tuning.voice,
                    speed = tuning.speed,
                    minutesLeft = minutes,
                    voices = choices,
                    language = language,
                    failed = playback.state is TtsNavigator.State.Failure || playback.failedAtEnd,
                    skips = skipped,
                )
            }
            .stateIn(scope, SharingStarted.Eagerly, now())

    init {
        // At the end of the book, reading aloud ends; unless the voice failed on the last sentence,
        // which is a failure. Only as the speech reader gets there: it stays there, even sent
        // elsewhere, until it plays again.
        scope.launch {
            reader.playback
                .distinctUntilChangedBy { it.state }
                .collect {
                    if (it.state is TtsNavigator.State.Ended && !lastSentence.failed) {
                        ended = true
                        onEnd()
                    }
                }
        }
    }

    /**
     * Whether the voice failed on the last sentence: Readium's speech reader is at its end then,
     * paused or still meaning to play, until it plays again, which says the sentence again
     * ([play]), or reads from where it's sent ([readOn]).
     */
    private val TtsNavigator.Playback.failedAtEnd: Boolean
        get() = state is TtsNavigator.State.Ended && lastSentence.failed

    /**
     * Whether the book is being read: Readium's speech reader still means to play after the voice
     * failed, even on the last sentence, but it's silent then, and playing again tries again.
     */
    private val TtsNavigator.Playback.playing: Boolean
        get() = playWhenReady && state !is TtsNavigator.State.Failure && !failedAtEnd

    private fun now() =
        SpeechState(
            playing = reader.playback.value.playing,
            sentence = reader.location.value.utteranceLocator,
            voice = tuning.value.voice,
            speed = tuning.value.speed,
            minutesLeft = null,
            voices = choices.value,
            language = language,
            failed = false,
            skips = skipCount.value,
        )

    fun playOrPause() {
        if (playingNow) reader.pause() else play()
    }

    /** Plays the book, from where the reader jumped to while it was paused, if it did. */
    fun play() {
        voices.stopSample()
        pausedForSample = false
        heldForJump = false
        reader.play()
        // Played before it's sent, the speech reader starts where it's sent once, rather than
        // starting there and then again as it's played.
        sendJump()
    }

    fun previous() = skip(-1)

    fun next() = skip(1)

    /**
     * Skips [sentences] on, or back for less than none: once the book plays, after a jump made
     * while it's paused, as the jump is sent then.
     */
    private fun skip(sentences: Int) {
        skipCount.update { it + 1 }
        if (waitingJump != null) {
            skippedAfterJump += sentences
            return
        }
        sendJump()
        if (sentences < 0) reader.skipToPreviousUtterance() else reader.skipToNextUtterance()
    }

    /**
     * Takes the sentences skipped since the reader jumped while the book was paused, from the
     * notification, the lock screen or a headset, for a reader that finds the sentence they skip to
     * itself, and reads on from there ([readOn]), as reading on forgets them.
     */
    fun takeSkipsAfterJump(): Int = skippedAfterJump.also { skippedAfterJump = 0 }

    /**
     * Pauses the book while the reader jumps somewhere else in it, if it's playing, so the page
     * isn't taken back to the sentences it reads meanwhile.
     */
    fun hold() {
        if (playingNow) {
            heldForJump = true
            reader.pause()
        }
    }

    /**
     * Reads on from [start], where the reader jumped to, or where it was for null: at once if it's
     * playing, or if the jump paused it, or if the voice had failed on the last sentence and still
     * means to play, as at its end the speech reader plays from where it's sent only once it's
     * played; and otherwise once it plays or skips a sentence ([jumpedTo]). A failure on the last
     * sentence stops showing then, as that's no longer the last the voice said.
     */
    fun readOn(start: Locator?) {
        val playback = reader.playback.value
        val failedAtEnd = start != null && playback.playWhenReady && playback.failedAtEnd
        if (start != null) {
            jumpedTo = start
            skippedAfterJump = 0
            lastSentence.failed = false
        }
        when {
            heldForJump || failedAtEnd -> play()
            playingNow -> sendJump()
        }
    }

    /**
     * Sends the speech reader where the reader jumped to while the book was paused, if it did, and
     * on or back the sentences skipped since.
     */
    private fun sendJump() {
        val start = jumpedTo ?: return
        jumpedTo = null
        reader.go(start)
        repeat(abs(skippedAfterJump)) {
            if (skippedAfterJump < 0) reader.skipToPreviousUtterance()
            else reader.skipToNextUtterance()
        }
        skippedAfterJump = 0
    }

    fun setSpeed(speed: Double) {
        tuning.update { it.copy(speed = speed) }
        submit()
        appScope.launch { settings.setReadAloudSpeed(speed) }
    }

    /** Reads in [voice] from now on, and in books in the same language after this one. */
    fun choose(voice: VoiceChoice) {
        tuning.update { it.copy(voice = voice) }
        submit()
        appScope.launch { settings.setVoice(language.language, voice.id) }
    }

    /** Says the sentence being read in [voice], pausing the book meanwhile, to hear it first. */
    fun sample(voice: VoiceChoice) {
        if (playingNow) {
            pausedForSample = true
            reader.pause()
        }
        voices.sample(voice, reader.location.value.utterance)
    }

    /** Stops a voice's sample, and the book reads on if a sample paused it. */
    fun stopSample() {
        if (pausedForSample) play() else voices.stopSample()
    }

    /** Looks again for the device's voices, as after more were added in Android's settings. */
    fun refreshVoices() {
        scope.launch { choices.value = voices.reading(language) }
    }

    /** Pauses the book [minutes] from now, or not at all for null. */
    fun sleepIn(minutes: Int?) {
        sleeping?.cancel()
        minutesLeft.value = minutes
        if (minutes == null) return
        val end = SystemClock.elapsedRealtime() + minutes * MINUTE_MILLIS
        sleeping = scope.launch {
            var left = end - SystemClock.elapsedRealtime()
            while (left > 0) {
                minutesLeft.value = ((left + MINUTE_MILLIS - 1) / MINUTE_MILLIS).toInt()
                // Until the next whole minute left.
                delay((left - 1) % MINUTE_MILLIS + 1)
                left = end - SystemClock.elapsedRealtime()
            }
            minutesLeft.value = null
            reader.pause()
        }
    }

    internal fun close() {
        scope.cancel()
        voices.close()
        reader.close()
    }

    private fun submit() {
        val now = tuning.value
        reader.submitPreferences(preferencesOf(now.voice, now.speed))
    }

    private data class Tuning(val voice: VoiceChoice, val speed: Double)

    private companion object {
        const val MINUTE_MILLIS = 60_000L
    }
}

/**
 * What Readium's speech reader reads in: [voice], at [speed], whatever languages the book says its
 * text is in, so it's always a voice on the phone that reads it.
 */
internal fun preferencesOf(voice: VoiceChoice, speed: Double): AndroidTtsPreferences {
    val language = Language(voice.locale)
    return AndroidTtsPreferences(
        language = language,
        speed = speed,
        voices = mapOf(language.removeRegion() to AndroidTtsEngine.Voice.Id(voice.id)),
    )
}
