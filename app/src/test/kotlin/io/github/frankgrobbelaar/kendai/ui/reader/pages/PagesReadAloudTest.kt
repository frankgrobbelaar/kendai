package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.SHORT
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.savedSoon
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.html.cssSelector
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

// The test scheduler's runCurrent, to let the reader's main thread catch up.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PagesReadAloudTest {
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
    private val places = Places(database.places())
    private val settings = KendaiSettings(MemoryStore())
    private val readers = ViewModelStore()

    @After
    fun closeDatabase() {
        database.close()
    }

    /** Runs a test whose reader is left at its end, so it saves and closes first. */
    private fun readingTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.clear()
        }
    }

    /**
     * A reader of [pdf], which PDFium can't open in a test, saving in the test's own scope, which
     * the test waits for, and reading aloud with [readAloud].
     */
    private fun TestScope.reader(
        pdf: FakePdf,
        readAloud: ReadAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this),
    ): PagesViewModel {
        val factory = viewModelFactory {
            initializer {
                PagesViewModel(
                    book = ReadBook(fingerprint = "fingerprint", path = "Book.pdf"),
                    openPages = { _, _ -> Opening.Ready(pdf) },
                    places = places,
                    marks = Marks(database.marks()),
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    readAloud = readAloud,
                    savedState = SavedStateHandle(),
                )
            }
        }
        return ViewModelProvider.create(readers, factory)[PagesViewModel::class]
    }

    private suspend fun PagesViewModel.reading() =
        state.first { it !is PagesUiState.Opening } as PagesUiState.Reading

    private val PagesViewModel.now
        get() = state.value as PagesUiState.Reading

    @Test
    fun `a scanned PDF says which pages have no text to read aloud, until that's put away`() =
        readingTest {
            // A voice for the phone's language, so it's the text that's missing.
            aVoice()
            val scan = FakePdf(List(25) { emptyList() })
            val reader = reader(scan)
            reader.reading()
            val engine = ShadowTextToSpeech.getLastTextToSpeechInstance()

            reader.startReadingAloud()

            val trouble =
                reader.state.first {
                    (it as? PagesUiState.Reading)?.readAloud is ReadAloudUi.CantStart
                }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NoTextOn(0..19)),
                (trouble as PagesUiState.Reading).readAloud,
            )
            // That's known without starting a speech engine.
            assertSame(engine, ShadowTextToSpeech.getLastTextToSpeechInstance())

            reader.stopReadingAloud()
            runCurrent()
            assertNull(reader.now.readAloud)
        }

    @Test
    fun `a PDF is read aloud from the top of the page being read, the place following it`() =
        readingTest {
            aVoice()
            val reader = reader(garden())
            reader.reading()
            reader.onMove(PagePlace(page = 1, zoom = 2f, x = 0.25f, y = 0.5f), showing = 1..1)

            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }

            // The first sentence is marked, and the pages follow it, as they do each after it.
            val first = checkNotNull(reader.now.voice)
            assertEquals(1 to 0, first.sentence.page to first.sentence.index)
            assertEquals(1, first.move)
            assertEquals(first.sentence, reader.now.marked)
            // The volume keys set the voice's volume.
            assertFalse(reader.now.volumeKeysTurnPages)
            // The last sentence is found on its page as reading ends, or soon after.
            readAloudUntil { reader.now.readAloud == null && reader.now.voice?.sentence?.page == 5 }
            assertEquals(
                listOf(
                    "The second page tells of the sage, which grew by the wall.",
                    "The sage grew tall.",
                    "The third page is about the gate and the path to it from the house.",
                    "The painter came at noon and set his easel by the gate.",
                    "He painted until the sun went down.",
                    "Then he went home to his supper.",
                    "The gate closes at six.",
                ),
                said(),
            )
            // Once it's read to the end, the pages show where it ended, which is kept, unmarked, at
            // the top of its page, zoomed in as the reader had it.
            assertEquals(5 to 0, reader.now.voice?.sentence?.let { it.page to it.index })
            assertTrue(checkNotNull(reader.now.voice).move > first.move)
            assertNull(reader.now.marked)
            savedSoon {
                places.of("fingerprint")?.toPagePlace() == PagePlace(page = 5, zoom = 2f, x = 0.25f)
            }
        }

    @Test
    fun `a jump while reading aloud reads on from the top of the page, marked at once`() =
        readingTest {
            aVoice()
            val reader = reader(garden())
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            val move = checkNotNull(reader.now.voice).move

            reader.jumped(3, null)

            // The mark goes from where the voice was at once, and comes on the page jumped to as
            // soon as its first sentence is found. The pages are there already, so they don't
            // follow it.
            assertNull(reader.now.marked)
            readAloudUntil { reader.now.voice != null }
            assertEquals(3 to 0, reader.now.voice?.sentence?.let { it.page to it.index })
            assertEquals(move, reader.now.voice?.move)
            // The voice reads the page, and on to the end, where its last sentence is found.
            readAloudUntil { reader.now.readAloud == null && reader.now.voice?.sentence?.page == 5 }
            assertEquals(
                listOf(
                    "The painter came at noon and set his easel by the gate.",
                    "He painted until the sun went down.",
                    "Then he went home to his supper.",
                    "The gate closes at six.",
                ),
                said().takeLast(4),
            )
        }

    @Test
    fun `a search's find picked while reading aloud reads on from its paragraph`() = readingTest {
        aVoice()
        val pdf = garden()
        val reader = reader(pdf)
        reader.reading()
        reader.onMove(PagePlace(page = 1), showing = 1..1)
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        val found = PdfSearch(pdf).find("supper").toList().flatMap { it.found }.single()

        reader.jumped(found.page, found)

        readAloudUntil { reader.now.voice != null }
        assertEquals(3 to 1, reader.now.voice?.sentence?.let { it.page to it.index })
        readAloudUntil { reader.now.readAloud == null }
        assertEquals(
            listOf(
                "He painted until the sun went down.",
                "Then he went home to his supper.",
                "The gate closes at six.",
            ),
            said().takeLast(3),
        )
    }

    @Test
    fun `Back reads on from the sentence the voice was reading where the jump started`() =
        readingTest {
            aVoice()
            val pdf = garden()
            val reader = reader(pdf)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            // Paused, the voice stays where it's taken.
            reader.playOrPause()
            readAloudUntil { (reader.now.readAloud as? ReadAloudUi.On)?.speech?.playing == false }
            val found = PdfSearch(pdf).find("supper").toList().flatMap { it.found }.single()
            reader.jumped(found.page, found)
            readAloudUntil { reader.now.voice != null }
            reader.onMove(PagePlace(page = 3), showing = 3..3)
            reader.jumped(0, null)
            readAloudUntil { reader.now.voice?.sentence?.page == 0 }

            assertEquals(PagePlace(page = 3), reader.back())

            // Not the top of the page, but the paragraph the find was in, where the voice was.
            readAloudUntil { reader.now.voice != null }
            assertEquals(3 to 1, reader.now.voice?.sentence?.let { it.page to it.index })
            reader.playOrPause()
            readAloudUntil { "He painted until the sun went down." in said() }
        }

    @Test
    fun `a sentence found for where the voice was before a jump is passed over`() = readingTest {
        aVoice()
        val pdf = garden()
        val reader = reader(pdf)
        reader.reading()
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        // Finding where a sentence of the second page is drawn waits, once the page's text has
        // been read for the voice.
        val held = CompletableDeferred<Unit>()
        var waiting = false
        pdf.beforeRead = { page ->
            if (page == 1 && pdf.reads.count { it == 1 } > 1) {
                waiting = true
                held.await()
                waiting = false
            }
        }
        readAloudUntil { waiting }

        reader.jumped(3, null)
        held.complete(Unit)

        readAloudUntil { reader.now.voice != null }
        assertEquals(3, reader.now.voice?.sentence?.page)
    }

    @Test
    fun `a sentence the voice went to before a jump isn't marked once the jump is made`() =
        readingTest {
            aVoice()
            val pdf = longPage()
            val reader = reader(pdf)
            reader.reading()
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            val move = checkNotNull(reader.now.voice).move
            val said = (reader.now.readAloud as ReadAloudUi.On).speech.sentence
            val readsOfTheSecond = pdf.reads.count { it == 1 }

            // Readium's speech reader says where a skip took it only after the jump is made, and
            // that's looked for on its page, the second.
            reader.nextSentence()
            reader.jumped(0, null)
            readAloudUntil {
                (reader.now.readAloud as? ReadAloudUi.On)?.speech?.sentence != said &&
                    reader.now.voice != null &&
                    pdf.reads.count { it == 1 } > readsOfTheSecond
            }

            // The voice reads on from the page jumped to, where the pages are already.
            assertEquals(0 to 0, reader.now.voice?.sentence?.let { it.page to it.index })
            assertEquals(move, reader.now.voice?.move)
        }

    @Test
    fun `a jump made while reading aloud is starting starts it where the reader jumped`() =
        readingTest {
            aVoice()
            val reader = reader(garden())
            reader.reading()
            val marked = voices(reader)

            // Reading aloud is asked to start, and is opening its voice, when the reader jumps.
            reader.startReadingAloud()
            runCurrent()
            assertEquals(ReadAloudUi.Starting, reader.now.readAloud)
            reader.jumped(3, null)

            // It starts on the page jumped to, the pages following it there, and only that page on
            // is read.
            readAloudUntil { reader.now.readAloud == null }
            val first = marked.first()
            assertEquals(
                Triple(3, 0, 1),
                Triple(first.sentence.page, first.sentence.index, first.move),
            )
            assertTrue(marked.all { it.sentence.page >= 3 })
            assertEquals(
                listOf(
                    "The painter came at noon and set his easel by the gate.",
                    "He painted until the sun went down.",
                    "Then he went home to his supper.",
                    "The gate closes at six.",
                ),
                said(),
            )
        }

    @Test
    fun `after a jump to the page the voice is on, each sentence it's skipped to is followed`() =
        readingTest {
            aVoice()
            val reader = reader(longPage())
            reader.reading()
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            // The voice reads the page again from its top, and is skipped on to its second
            // sentence.
            reader.jumped(1, null)
            readAloudUntil { reader.now.voice?.sentence?.index == 0 }
            reader.nextSentence()
            readAloudUntil { reader.now.voice?.sentence?.index == 1 }
            val move = checkNotNull(reader.now.voice).move

            // Again, from the sentence it was skipped to.
            reader.jumped(1, null)
            readAloudUntil { reader.now.voice?.sentence?.index == 0 }
            reader.nextSentence()
            readAloudUntil { reader.now.voice?.sentence?.index == 1 }

            assertEquals(move + 1, reader.now.voice?.move)
        }

    @Test
    fun `a sentence skipped to from the notification is followed while paused`() = readingTest {
        aVoice()
        val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
        val reader = reader(longPage(), readAloud)
        reader.reading()
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        pause(reader)
        val voice = checkNotNull(reader.now.voice)

        // As the notification's next does, or the lock screen's, or a headset's.
        checkNotNull(readAloud.speech.value).player.seekToNext()

        readAloudUntil { reader.now.voice?.sentence != voice.sentence }
        assertEquals(voice.move + 1, reader.now.voice?.move)
    }

    @Test
    fun `sentences skipped to as the reader jumps aren't marked or followed`() = readingTest {
        aVoice()
        val reader = reader(shortPages())
        reader.reading()
        val marked = voices(reader)
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        pause(reader)
        val move = checkNotNull(reader.now.voice).move
        val before = marked.size

        // Two skips, each to a page Readium's speech reader hasn't read yet, then a jump, all made
        // before the speech reader makes the skips; then a skip from where it jumped.
        reader.nextSentence()
        reader.nextSentence()
        reader.jumped(6, null)
        readAloudUntil { reader.now.voice?.sentence?.page == 6 }
        reader.nextSentence()
        readAloudUntil { reader.now.voice?.sentence?.page == 7 }

        assertEquals(listOf(6, 7), marked.drop(before).map { it.sentence.page }.distinct())
        assertEquals(move + 1, reader.now.voice?.move)
    }

    @Test
    fun `reading aloud on into 20 pages without text stops, saying after which page`() =
        readingTest {
            aVoice()
            val photos =
                FakePdf(
                    listOf(listOf(line("The photographs follow.", 0, right = SHORT))) +
                        List(25) { emptyList() } +
                        listOf(listOf(line("The end.", 0, right = SHORT)))
                )
            val reader = reader(photos)
            reader.reading()

            reader.startReadingAloud()

            readAloudUntil { reader.now.readAloud is ReadAloudUi.CantStart }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NoTextAfter(page = 0)),
                reader.now.readAloud,
            )
            assertEquals(listOf("The photographs follow."), said())
        }

    @Test
    fun `reading aloud stopped from outside kendai before pages without text says nothing`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val photos =
                FakePdf(
                    listOf(fiveSentences()) +
                        List(25) { emptyList() } +
                        listOf(listOf(line("The end.", 0, right = SHORT)))
                )
            val reader = reader(photos, readAloud)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            // To the last sentence before the pages without text, by when Readium's speech reader
            // has read on to them, and given up.
            repeat(4 - checkNotNull(reader.now.voice).sentence.index) { reader.nextSentence() }
            readAloudUntil { reader.now.voice?.sentence?.index == 4 }

            // As a stop from the notification, the lock screen or a headset does.
            readAloud.stop()
            runCurrent()

            assertNull(reader.now.readAloud)
        }

    /** A PDF of six pages to read aloud, the fifth a picture's, without text. */
    private fun garden() =
        FakePdf(
            listOf(
                listOf(
                    line("The first page begins the story of the garden and", 0),
                    line("its keeper. It is a long story.", 1, right = SHORT),
                ),
                listOf(
                    line("The second page tells of the sage, which grew by the", 0),
                    line("wall. The sage grew tall.", 1, right = SHORT),
                ),
                listOf(
                    line("The third page is about the gate and the path to it", 0),
                    line("from the house.", 1, right = SHORT),
                ),
                listOf(
                    line("The painter came at noon and set his easel by the", 0),
                    line("gate.", 1, right = SHORT),
                    line("He painted until the sun went down. Then he went home to", 2),
                    line("his supper.", 3, right = SHORT),
                ),
                emptyList(),
                listOf(line("The gate closes at six.", 0, right = SHORT)),
            )
        )

    /**
     * A PDF of two pages to read aloud, the second of five short sentences, so the voice can skip
     * through it without reading another page.
     */
    private fun longPage() =
        FakePdf(
            listOf(
                listOf(
                    line("The first page begins the story of the garden and", 0),
                    line("its keeper. It is a long story.", 1, right = SHORT),
                ),
                listOf(
                    line("The sage grew tall. The gate was shut. The path was", 0),
                    line("long. The house was quiet. The painter came.", 1, right = SHORT),
                ),
            )
        )

    /**
     * A PDF of eight pages of a sentence each, down the page, so each sentence the voice goes on to
     * is on the next page.
     */
    private fun shortPages() =
        FakePdf(
            listOf(
                    "The garden was quiet.",
                    "The gate was shut.",
                    "The path was long.",
                    "The house was dark.",
                    "The painter came at noon.",
                    "He set up his easel.",
                    "He painted the lilies.",
                    "Then he went home.",
                )
                .mapIndexed { page, words -> listOf(line(words, row = 10 + page, right = SHORT)) }
        )

    /**
     * Each voice the reader marks from now on, in order, as the screen is told of it, which the
     * test scheduler lets it be told of before the next.
     */
    private fun TestScope.voices(reader: PagesViewModel): List<VoiceAt> {
        val marked = mutableListOf<VoiceAt>()
        backgroundScope.launch {
            reader.state.collect { state ->
                (state as? PagesUiState.Reading)?.voice?.let(marked::add)
            }
        }
        return marked
    }

    /** The speech engines read-aloud started, each told it's ready. */
    private val engines = mutableSetOf<TextToSpeech>()

    /** What the speech engines said, in order. */
    @Test
    fun `reading a PDF aloud stopped from outside kendai stops reading its pages ahead`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            // Ten pages to a part: the second part's are read ahead as the voice reads the first's,
            // and wait at its 16th page, as the speech reader does if it gets there first.
            val pdf = FakePdf(listOf(fiveSentences()) + List(999) { emptyList() })
            val held = CompletableDeferred<Unit>()
            pdf.beforeRead = { if (it == 15) held.await() }
            val reader = reader(pdf, readAloud)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && 15 in pdf.reads }

            readAloud.stop()
            runCurrent()
            held.complete(Unit)

            settle()
            assertEquals(15, pdf.reads.max())
        }

    @Test
    fun `reading aloud on into pages without text to the end of a PDF ends there quietly`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val photos =
                FakePdf(
                    listOf(listOf(line("The photographs follow.", 0, right = SHORT))) +
                        List(25) { emptyList() }
                )
            val reader = reader(photos, readAloud)
            reader.reading()

            reader.startReadingAloud()
            readAloudUntil { said().isNotEmpty() && readAloud.speech.value == null }
            runCurrent()

            assertNull(reader.now.readAloud)
        }

    @Test
    fun `a voice failing on the last sentence says so, and reads it again on Play`() = readingTest {
        aVoice()
        val reader = reader(FakePdf(listOf(fiveSentences())))
        reader.reading()
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        pause(reader)
        failOnce("The photographs follow.")

        reader.playOrPause()
        readAloudUntil {
            val speech = (reader.now.readAloud as? ReadAloudUi.On)?.speech
            speech?.failed == true || reader.now.readAloud == null
        }
        val failed = (reader.now.readAloud as? ReadAloudUi.On)?.speech
        assertEquals(true, failed?.failed)
        assertEquals(false, failed?.playing)

        reader.playOrPause()
        readAloudUntil { reader.now.readAloud == null }
        assertEquals(2, said().count { "The photographs follow." in it })
    }

    private fun said(): List<String> = engines.flatMap { shadowOf(it).spokenTextList }

    /**
     * Lets read-aloud go on a while, the main thread too, as reading pages would if it hadn't
     * stopped: nothing it does then can be waited for.
     */
    private fun TestScope.settle() {
        var steps = 0
        readAloudUntil { ++steps == SETTLE_STEPS }
    }

    /** A page of five sentences, the last "The photographs follow.". */
    private fun fiveSentences() =
        listOf(
            line("The sage grew tall. The gate was shut. The path was", 0),
            line("long. The house was quiet. The photographs follow.", 1, SHORT),
        )

    /** Makes the speech engine fail, once, as it says [sentence]. */
    private fun failOnce(sentence: String) {
        val engine = checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        val readium = shadowOf(engine).utteranceProgressListener
        var failing = true
        engine.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = readium.onStart(utteranceId)

                override fun onDone(utteranceId: String?) {
                    if (failing && sentence in shadowOf(engine).spokenTextList.last()) {
                        failing = false
                        readium.onError(utteranceId, TextToSpeech.ERROR_SYNTHESIS)
                    } else {
                        readium.onDone(utteranceId)
                    }
                }

                @Deprecated("As Android's")
                override fun onError(utteranceId: String?) =
                    readium.onError(utteranceId, TextToSpeech.ERROR)
            }
        )
    }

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
     * Pauses the voice, and waits for the pages to mark the sentence Readium's speech reader paused
     * on, which kendai finds on its page a moment after the speech reader says it's there.
     */
    private fun TestScope.pause(reader: PagesViewModel) {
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
     * when it's said a sentence, and the threads the PDF is read on, until [done]. Robolectric's
     * speech engine waits to be told it's ready, so each one started is.
     */
    private fun TestScope.readAloudUntil(done: () -> Boolean) {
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

    private companion object {
        const val READ_TRIES = 400
        const val READ_PAUSE_MILLIS = 5L

        /** As many of read-aloud's steps as reading pages ahead would go on for ([settle]). */
        const val SETTLE_STEPS = 60
    }
}
