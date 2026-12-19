package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.ShownBook
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.ui.Readers
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.readium.r2.shared.publication.html.cssSelector
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

/**
 * What the tests of reading a PDF aloud share: readers of PDFs that read aloud with Robolectric's
 * speech engine, and the means to let them read, the test scheduler's runCurrent letting the
 * reader's main thread catch up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class PagesReadAloudHarness {
    // The reader's coroutines take turns on the test's thread, as they do on a device's main
    // thread, which the speech engine tells when it's said a sentence.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    private val database =
        Room.inMemoryDatabaseBuilder(
                RuntimeEnvironment.getApplication(),
                LibraryDatabase::class.java,
            )
            .allowMainThreadQueries()
            .build()
    protected val places = Places(database.places())
    protected val settings = KendaiSettings(MemoryStore())
    private val readers = Readers()

    /** The speech engines read-aloud started, each told it's ready. */
    private val engines = mutableSetOf<TextToSpeech>()

    @After
    fun closeDatabase() {
        database.close()
    }

    /** Runs a test whose reader is left at its end, so it saves and closes first. */
    protected fun readingTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.leave()
        }
    }

    /**
     * A reader of [pdf], which PDFium can't open in a test, saving in the test's own scope, which
     * the test waits for, and reading aloud with [readAloud], the library showing it as [shown]. It
     * works through the PDF's text on the test's thread too, so the voice can't overtake it.
     */
    internal fun TestScope.reader(
        pdf: FakePdf,
        readAloud: ReadAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this),
        shown: ShownBook? = null,
    ): PagesViewModel {
        val factory = viewModelFactory {
            initializer {
                PagesViewModel(
                    book = ReadBook(fingerprint = "fingerprint", path = "Book.pdf"),
                    application = RuntimeEnvironment.getApplication(),
                    openPages = { _, _, _, _ -> Opening.Ready(pdf) },
                    places = places,
                    marks = Marks(database.marks()),
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    readAloud = readAloud,
                    savedState = SavedStateHandle(),
                    compute = StandardTestDispatcher(testScheduler),
                    shownOf = { shown },
                )
            }
        }
        return readers.open("reader", factory, PagesViewModel::class)
    }

    protected suspend fun PagesViewModel.reading() =
        state.first { it !is PagesUiState.Opening } as PagesUiState.Reading

    protected val PagesViewModel.now
        get() = state.value as PagesUiState.Reading

    /** What the speech engines said, in order. */
    protected fun said(): List<String> = engines.flatMap { shadowOf(it).spokenTextList }

    /** A voice for the phone's language, which Robolectric's speech engine has. */
    protected fun aVoice() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.getDefault())
        ShadowTextToSpeech.addVoice(
            Voice(
                "en-x-test-local",
                Locale.getDefault(),
                Voice.QUALITY_HIGH,
                Voice.LATENCY_NORMAL,
                false,
                setOf(),
            )
        )
    }

    /**
     * Pauses the voice, and waits for the pages to mark the sentence Readium's speech reader paused
     * on, which kendai finds on its page a moment after the speech reader says it's there.
     */
    protected fun TestScope.pause(reader: PagesViewModel) {
        reader.playOrPause()
        readAloudUntil {
            val speech = (reader.now.readAloud as? ReadAloudUi.On)?.speech
            val voice = reader.now.voice?.sentence
            speech?.playing == false &&
                voice != null &&
                speech.sentence.locations.cssSelector?.endsWith("p${voice.page}s${voice.index}") ==
                    true
        }
    }

    /**
     * Lets read-aloud read, on the test's thread, the main thread, which the speech engine tells
     * when it's said a sentence, and the threads Readium reads the PDF's parts on, until [done].
     * Robolectric's speech engine waits to be told it's ready, so each one started is.
     */
    protected fun TestScope.readAloudUntil(done: () -> Boolean) {
        repeat(READ_TRIES) {
            ShadowTextToSpeech.getLastTextToSpeechInstance()?.let { engine ->
                if (engines.add(engine)) {
                    shadowOf(engine).onInitListener.onInit(TextToSpeech.SUCCESS)
                }
            }
            testScheduler.runCurrent()
            shadowOf(Looper.getMainLooper()).idle()
            testScheduler.runCurrent()
            if (done()) return
            Thread.sleep(READ_PAUSE_MILLIS)
        }
        throw AssertionError("Read-aloud never got there")
    }

    /**
     * Lets read-aloud start as [readAloudUntil] does, until a speech engine started once [ready]
     * others are waits to be told it's ready, which it isn't: so a test can step in as Readium's
     * speech reader starts, which starts its own engine once kendai's has listed the voices.
     */
    protected fun TestScope.readAloudUntilAnEngineWaits(ready: Int) {
        repeat(READ_TRIES) {
            ShadowTextToSpeech.getLastTextToSpeechInstance()?.let { engine ->
                if (engine !in engines) {
                    if (engines.size == ready) return
                    engines += engine
                    shadowOf(engine).onInitListener.onInit(TextToSpeech.SUCCESS)
                }
            }
            testScheduler.runCurrent()
            shadowOf(Looper.getMainLooper()).idle()
            testScheduler.runCurrent()
            Thread.sleep(READ_PAUSE_MILLIS)
        }
        throw AssertionError("No speech engine waited to start")
    }

    private companion object {
        const val READ_TRIES = 400
        const val READ_PAUSE_MILLIS = 5L
    }
}
