package io.github.frankgrobbelaar.kendai.speech

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One of the device's voices for a language: its [id], the name Android's speech engine knows it
 * by, the [locale] it speaks, and its [number] among that locale's voices. Android doesn't say
 * whether a voice is a man's or a woman's, so voices are told apart by number and heard first.
 */
data class VoiceChoice(val id: String, val locale: Locale, val number: Int)

/**
 * The device's own voices, through Android's speech engine: the ones that read a language on the
 * phone itself, and a sample of each to hear. A voice that needs the internet, or whose data isn't
 * on the phone yet, is left out, so a book's text never leaves the phone.
 */
class Voices private constructor(private val engine: TextToSpeech) {

    /**
     * The voices on the phone that read [language]: those of its own country first, then the
     * device's, then the rest, each locale's numbered in a lasting order. The engine is asked away
     * from the main thread, as it's a call to another app.
     */
    suspend fun reading(language: Locale): List<VoiceChoice> {
        val voices = withContext(Dispatchers.IO) { engine.voices.orEmpty() }
        return order(voices.filter { it.isUsable && speaks(it.locale, language) }, language)
    }

    /**
     * The voice to read [language] in when none was chosen: the engine's own default, if it's one
     * of [choices], else the first of them.
     */
    suspend fun default(choices: List<VoiceChoice>): VoiceChoice? {
        val default = withContext(Dispatchers.IO) { engine.defaultVoice?.name }
        return choices.firstOrNull { it.id == default } ?: choices.firstOrNull()
    }

    /** Says [text] in [voice], instead of whatever sample was playing. */
    fun sample(voice: VoiceChoice, text: String) {
        val found = engine.voices.orEmpty().firstOrNull { it.name == voice.id } ?: return
        engine.voice = found
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, SAMPLE)
    }

    fun stopSample() {
        engine.stop()
    }

    fun close() {
        engine.shutdown()
    }

    companion object {
        /** The device's speech engine, once it's ready; null if it can't be reached. */
        suspend fun open(context: Context): Voices? {
            val ready = CompletableDeferred<Boolean>()
            val engine = TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }
            var opened = false
            try {
                if (withTimeoutOrNull(OPEN_MILLIS) { ready.await() } != true) return null
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                opened = true
                return Voices(engine)
            } finally {
                // Else it stays bound, even when opening is cancelled.
                if (!opened) engine.shutdown()
            }
        }

        private const val SAMPLE = "sample"

        /**
         * How long the speech engine has to answer: it's another app, which can take more than 10
         * seconds to start after a while unused, as on a slow e-ink reader. A missing one fails at
         * once.
         */
        private const val OPEN_MILLIS = 30_000L
    }
}

/** Whether the voice reads without the internet, from data already on the phone. */
internal val Voice.isUsable: Boolean
    get() =
        !isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features

/** Whether a voice for [locale] reads [language], whatever their countries. */
private fun speaks(locale: Locale, language: Locale): Boolean =
    locale.language == language.language ||
        runCatching { locale.isO3Language == language.isO3Language }.getOrDefault(false)

/**
 * [voices] as choices: the locale of [language]'s country first, then the device's country's, then
 * the rest by name; within each, by the engine's names, which stay the same, numbered from 1.
 */
internal fun order(voices: List<Voice>, language: Locale): List<VoiceChoice> {
    val home = Locale.getDefault().country
    return voices
        .groupBy { it.locale }
        .entries
        .sortedWith(
            compareBy(
                { it.key.country != language.country || language.country.isEmpty() },
                { it.key.country != home },
                { it.key.displayName },
            )
        )
        .flatMap { (locale, each) ->
            each
                .sortedBy { it.name }
                .mapIndexed { i, voice -> VoiceChoice(voice.name, locale, i + 1) }
        }
}
