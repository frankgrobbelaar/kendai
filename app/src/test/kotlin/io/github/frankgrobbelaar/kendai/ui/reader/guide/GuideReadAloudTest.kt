package io.github.frankgrobbelaar.kendai.ui.reader.guide

import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.books.Snippet
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.toGuidePlace
import io.github.frankgrobbelaar.kendai.speech.GuideSentence
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import java.io.File
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

// The test scheduler's runCurrent, to let the reader's main thread catch up.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class GuideReadAloudTest {
    // The reader's coroutines take turns on the test's thread, as they do on a device's main
    // thread, which the speech engine tells when it's said a sentence.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var places: Places
    private val settings = KendaiSettings(MemoryStore())
    private val guides by lazy { Guides(File(folder.root, "guides")) }
    private val readers = ViewModelStore()
    private var opened = 0

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        places = Places(database.places())
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    /** Runs a test whose readers are all left at its end, so they save and close first. */
    private fun readingTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.clear()
        }
    }

    private fun gardenFile() =
        SampleGuides.write(File(folder.root, "The garden.txt"), GARDEN.joinToString("\n"))

    /**
     * A reader of [file], saving in the test's own scope, which the test waits for, reading aloud
     * with [readAloud], and keeping what it keeps while Android stops kendai in [savedState].
     */
    private fun TestScope.reader(
        file: File = gardenFile(),
        readAloud: ReadAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this),
        savedState: SavedStateHandle = SavedStateHandle(),
    ): GuideViewModel {
        val factory = viewModelFactory {
            initializer {
                GuideViewModel(
                    book =
                        ReadBook(fingerprint = "fingerprint", path = file.invariantSeparatorsPath),
                    guides = guides,
                    places = places,
                    marks = Marks(database.marks()),
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    readAloud = readAloud,
                    savedState = savedState,
                )
            }
        }
        return ViewModelProvider.create(readers, factory)[
                "reader ${++opened}", GuideViewModel::class]
    }

    private suspend fun GuideViewModel.reading() =
        state.first { it !is GuideUiState.Opening } as GuideUiState.Reading

    private val GuideViewModel.now
        get() = state.value as GuideUiState.Reading

    /** Starts reading aloud, and waits for the voice to start saying its first sentence. */
    private fun TestScope.startReading(reader: GuideViewModel) {
        reader.startReadingAloud()
        readAloudUntil(readsOn = false) {
            reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null
        }
    }

    @Test
    fun `a guide is read aloud from the line at the top of the screen, the place following it`() =
        readingTest {
            aVoice()
            val reader = reader()
            reader.reading()
            reader.onMove(GuidePlace(line = 3, size = 14f, across = 3f), shown = 3..4)

            startReading(reader)

            // The first sentence is marked, and the guide follows it, as it does each after it.
            val first = checkNotNull(reader.now.voice)
            assertEquals(GARDEN_SENTENCES[1], first.sentence)
            assertEquals(1, first.move)
            assertEquals(first.sentence, reader.now.marked)
            // The volume keys set the voice's volume, and turn screens again once it's done.
            assertFalse(reader.now.volumeKeysTurnPages)
            readAloudUntil { reader.now.readAloud == null && reader.now.voice?.move == 4 }
            assertTrue(reader.now.volumeKeysTurnPages)
            assertEquals(GARDEN_SAID.drop(1), said())
            // Once it's read to the end, the guide shows where it ended, unmarked, which is kept
            // at the top of the screen, zoomed in and across as the reader had it.
            assertEquals(GARDEN_SENTENCES[4], reader.now.voice?.sentence)
            assertNull(reader.now.marked)
            savedSoon {
                places.of("fingerprint")?.toGuidePlace() ==
                    GuidePlace(line = 7, size = 14f, across = 3f)
            }
        }

    @Test
    fun `the volume keys set the voice's volume from when reading aloud starts`() = readingTest {
        aVoice()
        val reader = reader()
        reader.reading()

        reader.startReadingAloud()
        runCurrent()

        assertEquals(ReadAloudUi.Starting, reader.now.readAloud)
        assertFalse(reader.now.volumeKeysTurnPages)
    }

    @Test
    fun `a guide is read in the phone's language, as it doesn't say its own`() = readingTest {
        aVoice()
        val reader = reader()
        reader.reading()

        startReading(reader)

        val speech = (reader.now.readAloud as ReadAloudUi.On).speech
        assertEquals(Locale.getDefault(), speech.language)
    }

    @Test
    fun `a guide with nothing to read from the top of the screen says so, until that's put away`() =
        readingTest {
            aVoice()
            val reader = reader()
            reader.reading()
            reader.onMove(GuidePlace(line = 9), shown = 9..11)
            val engine = ShadowTextToSpeech.getLastTextToSpeechInstance()

            reader.startReadingAloud()

            val trouble =
                reader.state.first {
                    (it as? GuideUiState.Reading)?.readAloud is ReadAloudUi.CantStart
                }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NothingToRead),
                (trouble as GuideUiState.Reading).readAloud,
            )
            // That's known without starting a speech engine.
            assertSame(engine, ShadowTextToSpeech.getLastTextToSpeechInstance())
            reader.stopReadingAloud()
            runCurrent()
            assertNull(reader.now.readAloud)
        }

    @Test
    fun `a jump while reading aloud reads on from where it lands, marked at once`() = readingTest {
        aVoice()
        val reader = reader()
        reader.reading()
        startReading(reader)
        val move = checkNotNull(reader.now.voice).move

        reader.jumped(GuidePlace(line = 6), null)

        // The mark goes from where the voice was at once, and comes where it reads on as soon
        // as that's found. The guide is there already, so it doesn't follow it.
        assertNull(reader.now.marked)
        readAloudUntil(readsOn = false) { reader.now.voice != null }
        assertEquals(GARDEN_SENTENCES[3], reader.now.voice?.sentence)
        assertEquals(move, reader.now.voice?.move)
        readAloudUntil { reader.now.readAloud == null }
        assertEquals(GARDEN_SAID.takeLast(2), said().takeLast(2))
    }

    @Test
    fun `a search's find picked while reading aloud reads on from its sentence`() = readingTest {
        aVoice()
        val reader = reader()
        reader.reading()
        startReading(reader)

        // The find comes a third of the way down the screen, under the line at its top.
        reader.jumped(GuidePlace(line = 4), lilies)

        readAloudUntil(readsOn = false) { reader.now.voice != null }
        assertEquals(GARDEN_SENTENCES[3], reader.now.voice?.sentence)
        readAloudUntil { reader.now.readAloud == null }
        assertEquals(GARDEN_SAID.takeLast(2), said().takeLast(2))
    }

    @Test
    fun `Back reads on from the sentence the voice was reading where the jump started`() =
        readingTest {
            aVoice()
            val reader = reader()
            reader.reading()
            startReading(reader)
            // Paused, the voice stays where it's taken.
            reader.playOrPause()
            readAloudUntil { (reader.now.readAloud as? ReadAloudUi.On)?.speech?.playing == false }
            reader.jumped(GuidePlace(line = 4), lilies)
            readAloudUntil { reader.now.voice?.sentence == GARDEN_SENTENCES[3] }
            reader.onMove(GuidePlace(line = 5), shown = 5..7)
            reader.jumped(GuidePlace(line = 0), null)
            readAloudUntil { reader.now.voice?.sentence == GARDEN_SENTENCES[0] }

            assertEquals(GuidePlace(line = 5), reader.back())

            // Not the top of the screen, but the sentence the find was in, where the voice was.
            readAloudUntil { reader.now.voice?.sentence == GARDEN_SENTENCES[3] }
            reader.playOrPause()
            readAloudUntil { GARDEN_SAID[4] in said() }
        }

    @Test
    fun `a jump made while reading aloud is starting starts it where the reader jumped`() =
        readingTest {
            aVoice()
            val reader = reader()
            reader.reading()
            reader.startReadingAloud()

            reader.jumped(GuidePlace(line = 6), null)

            readAloudUntil(readsOn = false) {
                reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null
            }
            assertEquals(GARDEN_SENTENCES[3], reader.now.voice?.sentence)
            readAloudUntil { reader.now.readAloud == null }
            assertEquals(GARDEN_SAID.takeLast(2), said())
        }

    @Test
    fun `a jump to where there's nothing more to read stops reading aloud, saying so`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val reader = reader(readAloud = readAloud)
            reader.reading()
            startReading(reader)

            reader.jumped(GuidePlace(line = 9), null)

            readAloudUntil { reader.now.readAloud is ReadAloudUi.CantStart }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NothingToRead),
                reader.now.readAloud,
            )
            assertNull(readAloud.speech.value)
        }

    @Test
    fun `reading aloud stopped from the notification as the reader jumps stays stopped`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val reader = reader(readAloud = readAloud)
            reader.reading()
            startReading(reader)

            // Stopped while the jump finds where to read on from.
            reader.jumped(GuidePlace(line = 6), null)
            readAloud.stop()
            settle()

            // The voice isn't sent on from there.
            assertNull(reader.now.voice)
            assertNull(reader.now.readAloud)
        }

    @Test
    fun `reading aloud stopped as the reader jumps past the last words says nothing more`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val reader = reader(readAloud = readAloud)
            reader.reading()
            startReading(reader)

            reader.jumped(GuidePlace(line = 9), null)
            readAloud.stop()
            settle()

            // Not that there's nothing to read from there, as it's stopped already.
            assertNull(reader.now.readAloud)
        }

    @Test
    fun `a sentence skipped to while paused is followed`() = readingTest {
        aVoice()
        val reader = reader()
        reader.reading()
        startReading(reader)
        reader.playOrPause()
        readAloudUntil { (reader.now.readAloud as? ReadAloudUi.On)?.speech?.playing == false }
        val voice = checkNotNull(reader.now.voice)

        reader.nextSentence()

        readAloudUntil { reader.now.voice?.sentence != voice.sentence }
        assertEquals(voice.move + 1, reader.now.voice?.move)
    }

    @Test
    fun `the voice's moves are counted on after Android stops kendai in the background`() =
        readingTest {
            aVoice()
            val savedState = SavedStateHandle()
            val first = reader(savedState = savedState)
            first.reading()
            startReading(first)
            readAloudUntil { first.now.readAloud == null }
            val moves = checkNotNull(first.now.voice).move

            // Android stops kendai, and makes the reader anew where it was.
            val again = reader(savedState = savedState)
            again.reading()
            startReading(again)

            assertEquals(moves + 1, again.now.voice?.move)
        }

    @Test
    fun `leaving the guide stops reading it aloud`() = readingTest {
        aVoice()
        val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
        val reader = reader(readAloud = readAloud)
        reader.reading()
        startReading(reader)

        readers.clear()

        assertNull(readAloud.speech.value)
    }

    /** The speech engines read-aloud started, each told it's ready. */
    private val engines = mutableSetOf<TextToSpeech>()

    /** What the speech engines said, in order. */
    private fun said(): List<String> = engines.flatMap { shadowOf(it).spokenTextList }

    /** A voice for the phone's language, which Robolectric's speech engine has. */
    private fun aVoice() {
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
     * Lets read-aloud read, on the test's thread, the main thread, which the speech engine tells
     * when it's said a sentence, and the threads the guide is read on, until [done]; unless the
     * voice [readsOn], only until it's started saying a sentence, as the main thread isn't let hear
     * it's said it. Robolectric's speech engine waits to be told it's ready, so each one started
     * is.
     */
    private fun TestScope.readAloudUntil(readsOn: Boolean = true, done: () -> Boolean) {
        repeat(READ_TRIES) {
            ShadowTextToSpeech.getLastTextToSpeechInstance()?.let { engine ->
                if (engines.add(engine)) {
                    shadowOf(engine).onInitListener.onInit(TextToSpeech.SUCCESS)
                }
            }
            testScheduler.runCurrent()
            if (readsOn) shadowOf(Looper.getMainLooper()).idle()
            testScheduler.runCurrent()
            if (done()) return
            Thread.sleep(READ_PAUSE_MILLIS)
        }
        throw AssertionError("Read-aloud never got there")
    }

    /** Lets the reader's main thread catch up with what it's been told, the speech engine too. */
    private fun TestScope.settle() {
        testScheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        testScheduler.runCurrent()
    }

    /** Waits for a save the app's scope makes on the database's own threads. */
    private suspend fun TestScope.savedSoon(saved: suspend () -> Boolean) {
        repeat(SAVE_TRIES) {
            if (saved()) return
            testScheduler.advanceUntilIdle()
            Thread.sleep(SAVE_PAUSE_MILLIS)
        }
        throw AssertionError("It was never saved")
    }

    private companion object {
        /** A guide of a title, two paragraphs of two sentences each, and a picture. */
        val GARDEN =
            listOf(
                "THE GARDEN",
                "==========",
                "",
                "The garden was quiet in the morning, and the gate at the end of the long path",
                "was shut. The painter came at noon.",
                "",
                "He set up his easel by the pond, and he painted the lilies there until the",
                "light went. Then he went home to his supper.",
                "",
                "   +-----+",
                "   |     |",
                "   +-----+",
            )

        /** What's read aloud of [GARDEN], in order. */
        val GARDEN_SAID =
            listOf(
                "THE GARDEN",
                "The garden was quiet in the morning, and the gate at the end of the long path " +
                    "was shut.",
                "The painter came at noon.",
                "He set up his easel by the pond, and he painted the lilies there until the " +
                    "light went.",
                "Then he went home to his supper.",
            )

        /** Where each of [GARDEN_SAID] is in [GARDEN]. */
        val GARDEN_SENTENCES =
            listOf(
                GuideSentence(0, 0, 0, 10),
                GuideSentence(3, 0, 4, 9),
                GuideSentence(4, 10, 4, 35),
                GuideSentence(6, 0, 7, 11),
                GuideSentence(7, 12, 7, 44),
            )

        /** The word "lilies", found on line 7 of [GARDEN]. */
        val lilies =
            GuideFound(
                line = 6,
                column = 52,
                endLine = 6,
                endColumn = 58,
                section = null,
                snippet = Snippet(before = "painted the ", words = "lilies", after = " there"),
            )

        const val READ_TRIES = 400
        const val READ_PAUSE_MILLIS = 5L
        const val SAVE_TRIES = 100
        const val SAVE_PAUSE_MILLIS = 10L
    }
}
