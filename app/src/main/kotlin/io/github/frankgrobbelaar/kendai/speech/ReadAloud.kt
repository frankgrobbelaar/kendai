@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import android.app.Application
import android.util.Log
import io.github.frankgrobbelaar.kendai.KendaiSettings
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.readium.navigator.media.common.DefaultMediaMetadataProvider
import org.readium.navigator.media.common.MediaMetadataProvider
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

    /** Whether a book is being read aloud now, rather than paused or stopped, as that changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val playing: Flow<Boolean> =
        speech
            .flatMapLatest { speech -> speech?.state?.map { it.playing } ?: flowOf(false) }
            .distinctUntilChanged()

    /**
     * Reads [publication] aloud from [page], in the voice chosen for its language and at the speed
     * chosen; or says why it can't. Whatever was being read aloud before stops.
     */
    suspend fun start(publication: Publication, page: PageInView?): ReadAloudTrouble? =
        startAt(publication, page?.let { startOf(publication, it) })

    /**
     * Reads [publication] aloud [from] there, or its start, as [start] reads from a page. What was
     * being read aloud falls silent as this starts, but goes only once this reads, or can't: so if
     * it's stopped meanwhile, that's from outside, as from the notification, and this doesn't read,
     * though there's no trouble to say; [speech] says whether it reads. If this is cancelled, what
     * was being read stays, held, as a start made in place of this one, as when the reader jumps,
     * reads in its place; with none, it's left paused, as in the notification, to play or stop.
     *
     * The notification shows the book by [author], or with none, by the author it names, if any;
     * and the picture in [cover], or with none that can be read, the one [drawn] draws, as a PDF's
     * first page, or with neither, the book's own cover, if it has one.
     */
    suspend fun startAt(
        publication: Publication,
        from: Locator?,
        author: String? = null,
        cover: File? = null,
        drawn: suspend () -> ByteArray? = { null },
    ): ReadAloudTrouble? {
        val before = current.value?.apply { hold() }
        val shown = DefaultMediaMetadataProvider(author = author ?: authorOf(publication))
        val picture = cover?.let { pictureIn(it) } ?: drawn()
        val voices = Voices.open(application)
        var made: Try<Speech, ReadAloudTrouble>? = null
        try {
            made =
                if (voices == null) Try.failure(ReadAloudTrouble.NoEngine)
                else speechOf(publication, from, voices, shown, picture)
        } finally {
            // The voices are the speech's to close once there's one.
            if (made?.getOrNull() == null) voices?.close()
        }
        return checkNotNull(made)
            .fold(
                onSuccess = { speech ->
                    readInPlace(speech, before)
                    null
                },
                onFailure = { trouble ->
                    // As it would have, had this read.
                    if (current.value === before) stop()
                    trouble
                },
            )
    }

    /** Stops reading aloud: [publication], if it's the book being read, or any book for null. */
    fun stop(publication: Publication? = null) {
        val speech = current.value ?: return
        if (publication != null && speech.publication !== publication) return
        current.value = null
        speech.close()
    }

    /**
     * [speech] reads aloud in place of [before], what was being read aloud as it started, unless
     * that's been stopped meanwhile.
     */
    private fun readInPlace(speech: Speech, before: Speech?) {
        if (current.value !== before) {
            speech.close()
            return
        }
        current.value = speech
        before?.close()
        ReadAloudService.start(application)
        speech.play()
    }

    /**
     * What reads [publication] aloud [from] there in one of [voices], shown in the notification as
     * [shown] has it, with the picture [cover], if there's one, once played; or why not.
     */
    private suspend fun speechOf(
        publication: Publication,
        from: Locator?,
        voices: Voices,
        shown: MediaMetadataProvider,
        cover: ByteArray?,
    ): Try<Speech, ReadAloudTrouble> {
        val language = readingLanguage(publication.metadata.language)
        val chosen = settings.choices.first().readAloud
        val choices = voices.reading(language)
        val voice =
            choices.firstOrNull { it.id == chosen.voices[language.language] }
                ?: voices.default(choices)
                ?: return Try.failure(ReadAloudTrouble.NoVoice(language))
        val preferences = preferencesOf(voice, chosen.speed)
        val lastSentence = LastSentence()
        return navigatorFor(publication, from, preferences, lastSentence, shown).map { navigator ->
            Speech(
                publication = publication,
                reader = readerOf(navigator),
                voices = voices,
                language = language,
                found = choices,
                voice = voice,
                speed = chosen.speed,
                settings = settings,
                appScope = scope,
                onEnd = { stop(publication) },
                lastSentence = lastSentence,
                cover = cover,
            )
        }
    }

    /**
     * Readium's speech reader for [publication], starting [from] there, shown as [shown] has it; or
     * why it can't start. It's let finish starting even if reading aloud stops meanwhile, and
     * closed then: cancelled while it starts, it wouldn't let go of the speech engine. Nor does it
     * once it's started the engine but can't read, as when the text around where it starts can't be
     * read, so it's closed then.
     */
    private suspend fun navigatorFor(
        publication: Publication,
        from: Locator?,
        preferences: AndroidTtsPreferences,
        lastSentence: LastSentence,
        shown: MediaMetadataProvider,
    ): Try<AndroidTtsNavigator, ReadAloudTrouble> {
        val engines =
            WatchedEngines(
                AndroidTtsEngineProvider(
                    application,
                    voiceSelector = AndroidTtsEngine.VoiceSelector(::voiceOnThePhone),
                ),
                lastSentence,
            )
        val factory =
            TtsNavigatorFactory(
                application,
                publication,
                engines,
                tokenizerFactory = ::sentencesIn,
                metadataProvider = shown,
            ) ?: return Try.failure(ReadAloudTrouble.NothingToRead)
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
        } catch (e: IOException) {
            // Stopped meanwhile, it stops, rather than saying there's nothing to read.
            currentCoroutineContext().ensureActive()
            // As where it starts can't be read: Readium lets what's thrown through as it starts.
            Log.w(TAG, "Readium's speech reader couldn't read where it starts: ${e.javaClass.name}")
            return Try.failure(ReadAloudTrouble.NothingToRead)
        } finally {
            if (made?.getOrNull() == null) engines.started?.close()
        }
        return checkNotNull(made).mapFailure { error ->
            // Only what went wrong: what it says can hold the book's text.
            Log.w(
                TAG,
                "Readium's speech reader couldn't start: ${error.javaClass.simpleName} " +
                    "${error.cause?.javaClass?.simpleName}",
            )
            when (error) {
                is TtsNavigatorFactory.Error.EngineInitialization -> ReadAloudTrouble.NoEngine
                // No text from where it starts, as on a last page that's only a picture.
                is TtsNavigatorFactory.Error.UnsupportedPublication ->
                    ReadAloudTrouble.NothingToRead
            }
        }
    }

    /**
     * The picture in [file], a book's cover, or none if it can't be read, as when it's gone: the
     * notification goes without.
     */
    private suspend fun pictureIn(file: File): ByteArray? =
        withContext(Dispatchers.IO) {
            try {
                file.readBytes()
            } catch (e: IOException) {
                Log.w(TAG, "The cover to show couldn't be read: ${e.javaClass.name}")
                null
            }
        }

    private companion object {
        const val TAG = "ReadAloud"
    }
}

/**
 * Who [publication] says it's by, or no one: Readium leaves out an author a book doesn't name,
 * which the phone's media controls can then show as "null".
 */
private fun authorOf(publication: Publication): String =
    publication.metadata.authors.firstOrNull { it.name.isNotBlank() }?.name.orEmpty()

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
