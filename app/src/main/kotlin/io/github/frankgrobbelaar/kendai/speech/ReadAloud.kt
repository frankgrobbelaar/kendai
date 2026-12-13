@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import android.app.Application
import android.util.Log
import io.github.frankgrobbelaar.kendai.KendaiSettings
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.readium.navigator.media.tts.AndroidTtsNavigator
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.TtsNavigatorFactory
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsEngineProvider
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.Try

/** Why a book couldn't be read aloud. */
sealed interface ReadAloudTrouble {
    /** No voice on the phone reads the book's [language]. */
    data class NoVoice(val language: Locale) : ReadAloudTrouble

    /** Android's speech engine didn't answer. */
    data object NoEngine : ReadAloudTrouble

    /** There's no text to read from the page to the end of the book. */
    data object NothingToRead : ReadAloudTrouble

    /**
     * A PDF has no text on [pages], counting from 0: as many as read-aloud looks through for text
     * from where it starts, as in a scanned PDF or a section of photographs.
     */
    data class NoTextOn(val pages: IntRange) : ReadAloudTrouble

    /**
     * Reading a PDF aloud stopped after [page], counting from 0: the pages after it that read-aloud
     * looks through for text have none, as in a section of photographs, and the PDF has text after
     * them.
     */
    data class NoTextAfter(val page: Int) : ReadAloudTrouble
}

/**
 * Reading books aloud in the device's own voices, one book at a time for all of kendai: the reader
 * starts and stops it, and [ReadAloudService] shows it in a notification and keeps it going while
 * kendai is out of sight. No voice that needs the internet is used, so a book's text stays on the
 * phone.
 */
class ReadAloud(
    private val application: Application,
    private val settings: KendaiSettings,
    /** Where choices are saved, as they outlive any one book's reading. */
    private val scope: CoroutineScope,
) {
    private val current = MutableStateFlow<Speech?>(null)

    /** The book being read aloud, if any. */
    val speech: StateFlow<Speech?> = current.asStateFlow()

    /**
     * Reads [publication] aloud from [page], in the voice chosen for its language and at the speed
     * chosen; or says why it can't. Whatever was being read aloud before stops.
     */
    suspend fun start(publication: Publication, page: PageInView?): ReadAloudTrouble? =
        startAt(publication, page?.let { startOf(publication, it) })

    /** Reads [publication] aloud [from] there, or its start, as [start] reads from a page. */
    suspend fun startAt(publication: Publication, from: Locator?): ReadAloudTrouble? {
        val voices = Voices.open(application) ?: return ReadAloudTrouble.NoEngine
        stop()
        var trouble: ReadAloudTrouble? = ReadAloudTrouble.NoEngine
        try {
            trouble = read(publication, from, voices)
        } finally {
            // The voices are the speech's to close once it reads.
            if (trouble != null) voices.close()
        }
        return trouble
    }

    /** Stops reading aloud: [publication], if it's the book being read, or any book for null. */
    fun stop(publication: Publication? = null) {
        val speech = current.value ?: return
        if (publication != null && speech.publication !== publication) return
        current.value = null
        speech.close()
    }

    /** Reads [publication] aloud [from] there in one of [voices]; or says why it can't. */
    private suspend fun read(
        publication: Publication,
        from: Locator?,
        voices: Voices,
    ): ReadAloudTrouble? {
        val language = readingLanguage(publication.metadata.language)
        val chosen = settings.choices.first().readAloud
        val choices = voices.reading(language)
        val voice =
            choices.firstOrNull { it.id == chosen.voices[language.language] }
                ?: voices.default(choices)
                ?: return ReadAloudTrouble.NoVoice(language)
        val lastSentence = LastSentence()
        return navigatorFor(publication, from, preferencesOf(voice, chosen.speed), lastSentence)
            .fold(
                onSuccess = { navigator ->
                    current.value =
                        Speech(
                            publication = publication,
                            navigator = navigator,
                            voices = voices,
                            language = language,
                            voice = voice,
                            speed = chosen.speed,
                            settings = settings,
                            appScope = scope,
                            onEnd = { stop(publication) },
                            lastSentence = lastSentence,
                        )
                    ReadAloudService.start(application)
                    navigator.play()
                    null
                },
                onFailure = { it },
            )
    }

    /**
     * Readium's speech reader for [publication], starting [from] there; or why it can't start. It's
     * let finish starting even if reading aloud stops meanwhile, and closed then: cancelled while
     * it starts, it wouldn't let go of the speech engine.
     */
    private suspend fun navigatorFor(
        publication: Publication,
        from: Locator?,
        preferences: AndroidTtsPreferences,
        lastSentence: LastSentence,
    ): Try<AndroidTtsNavigator, ReadAloudTrouble> {
        val engines =
            AndroidTtsEngineProvider(
                application,
                voiceSelector = AndroidTtsEngine.VoiceSelector(::voiceOnThePhone),
            )
        val factory =
            TtsNavigatorFactory(application, publication, WatchedEngines(engines, lastSentence))
                ?: return Try.failure(ReadAloudTrouble.NothingToRead)
        val listener =
            object : TtsNavigator.Listener {
                // As when a controller outside kendai, such as Android's media controls, stops it.
                override fun onStopRequested() {
                    stop(publication)
                }
            }
        var made: Try<AndroidTtsNavigator, TtsNavigatorFactory.Error>? = null
        try {
            withContext(NonCancellable) {
                made = factory.createNavigator(listener, from, preferences)
            }
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            made?.getOrNull()?.close()
            throw e
        }
        return checkNotNull(made).mapFailure { error ->
            Log.w(
                TAG,
                "Readium's speech reader couldn't start: ${error.message} ${error.cause?.message}",
            )
            when (error) {
                is TtsNavigatorFactory.Error.EngineInitialization -> ReadAloudTrouble.NoEngine
                // No text from where it starts, as on a last page that's only a picture.
                is TtsNavigatorFactory.Error.UnsupportedPublication ->
                    ReadAloudTrouble.NothingToRead
            }
        }
    }

    private companion object {
        const val TAG = "ReadAloud"
    }
}

/**
 * The language a book is read aloud in: the [book]'s own, or the [phone]'s for a book that doesn't
 * say, as one saying "und", for undetermined, doesn't.
 */
internal fun readingLanguage(book: Language?, phone: Locale = Locale.getDefault()): Locale =
    book?.locale?.takeIf { it.language.isNotEmpty() } ?: phone

/**
 * The voice Readium's speech reader falls back on for [language], should the one chosen go: the
 * best that reads on the phone, never one that needs the internet.
 */
private fun voiceOnThePhone(
    language: Language?,
    voices: Set<AndroidTtsEngine.Voice>,
): AndroidTtsEngine.Voice? =
    voices
        .filter { !it.requiresNetwork && it.language.removeRegion() == language?.removeRegion() }
        .maxByOrNull { it.quality }
