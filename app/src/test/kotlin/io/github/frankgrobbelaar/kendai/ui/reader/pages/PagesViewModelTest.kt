package io.github.frankgrobbelaar.kendai.ui.reader.pages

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
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.SHORT
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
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
class PagesViewModelTest {
    // The reader's coroutines take turns on the test's thread, as they do on a device's main
    // thread. Unconfined, they'd carry on in whichever thread woke them, the database's or the
    // book's, and what they keep could be kept after the test had looked.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var places: Places
    private lateinit var marks: Marks
    private val settings = KendaiSettings(MemoryStore())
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
        marks = Marks(database.marks())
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

    /**
     * A reader of [file], which the library calls [title], saving in the test's own scope, which
     * the test waits for, and keeping what it keeps while Android stops kendai in [savedState]. A
     * [pdf] is opened in place of the file, as PDFium can't open one in a test.
     */
    private fun TestScope.reader(
        file: File,
        savedState: SavedStateHandle = SavedStateHandle(),
        title: String = "",
        pdf: PagedBook? = null,
    ): PagesViewModel {
        val opener =
            BookOpener(RuntimeEnvironment.getApplication(), pagesCache = File(folder.root, "pages"))
        val factory = viewModelFactory {
            initializer {
                PagesViewModel(
                    book =
                        ReadBook(
                            fingerprint = "fingerprint",
                            path = file.invariantSeparatorsPath,
                            title = title,
                        ),
                    openPages = { path, wanted ->
                        if (pdf != null) Opening.Ready(pdf) else opener.openPages(path, wanted)
                    },
                    places = places,
                    marks = marks,
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    readAloud =
                        ReadAloud(RuntimeEnvironment.getApplication(), settings, this@reader),
                    savedState = savedState,
                )
            }
        }
        return ViewModelProvider.create(readers, factory)[
                "reader ${++opened}", PagesViewModel::class]
    }

    private suspend fun PagesViewModel.reading() =
        state.first { it !is PagesUiState.Opening } as PagesUiState.Reading

    private val PagesViewModel.now
        get() = state.value as PagesUiState.Reading

    @Test
    fun `a comic opens at its first page, turning a page at a time`() = readingTest {
        val reading = reader(Samples.cbz(File(folder.root, "Nemo.cbz"))).reading()

        assertEquals(PagesKind.Comic, reading.kind)
        assertEquals(2, reading.pages)
        assertEquals(0, reading.page)
        assertFalse(reading.scrolling)
        assertFalse(reading.rightToLeft)
        assertNull(reading.aspects)
    }

    @Test
    fun `manga reads right to left unless that's changed for the book`() = readingTest {
        val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz"), manga = true))

        assertEquals(true, reader.reading().rightToLeft)
        reader.setRightToLeft(false)
        assertFalse(reader.now.rightToLeft)
    }

    @Test
    fun `leaving the comic saves where it was, and it opens there next time`() = readingTest {
        val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
        val reader = reader(book)
        reader.reading()
        val place = PagePlace(page = 1, zoom = 2f, x = 0.5f, y = 0.25f)

        reader.onMove(place, showing = 1..1)

        assertEquals(1, reader.now.page)
        assertEquals(100, reader.now.percent)
        readers.clear()
        savedSoon { places.of("fingerprint") != null }
        val again = reader(book).reading()
        assertEquals(place, again.start)
        assertEquals(1, again.page)
    }

    @Test
    fun `the layout chosen is kept for the book`() = readingTest {
        val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
        val reader = reader(book)
        reader.reading()

        reader.setTwoPages(true)

        val layout = PageLayout(twoPages = true)
        assertEquals(layout, reader.now.layout)
        savedSoon { places.pageLayoutOf("fingerprint") == layout }
        assertEquals(layout, reader(book).reading().layout)
    }

    @Test
    fun `the page being read can be bookmarked, and the bookmark taken away`() = readingTest {
        val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz")))
        reader.reading()
        reader.onMove(PagePlace(page = 1), showing = 1..1)

        reader.bookmark()

        val marked = reader.state.first { (it as? PagesUiState.Reading)?.bookmarks?.size == 1 }
        val bookmark = (marked as PagesUiState.Reading).bookmarks.single()
        assertEquals(2, bookmark.page)
        reader.bookmarks.remove(listOf(bookmark.id))
        reader.state.first { (it as? PagesUiState.Reading)?.bookmarks?.isEmpty() == true }
    }

    @Test
    fun `the ribbon shows and takes away a bookmark on either of two pages side by side`() =
        readingTest {
            val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz")))
            reader.reading()
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.bookmark()
            val marked = reader.state.first { (it as? PagesUiState.Reading)?.here?.size == 1 }

            reader.onMove(PagePlace(page = 0), showing = 0..1)
            assertEquals((marked as PagesUiState.Reading).here, reader.now.here)
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            assertEquals(emptyList<String>(), reader.now.here)
        }

    @Test
    fun `Back goes to the place a jump started, zoomed in as it was`() = readingTest {
        val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz")))
        reader.reading()
        val zoomed = PagePlace(page = 0, zoom = 2f, x = 0.5f, y = 0.25f)
        reader.onMove(zoomed, showing = 0..0)

        // A jump to the page being read goes nowhere, and there's nothing to go back to.
        reader.jumped(0, null)
        assertNull(reader.now.jumps.latest)
        reader.jumped(1, null)
        reader.onMove(PagePlace(page = 1), showing = 1..1)

        assertEquals(1, reader.now.jumps.latest?.fromPage)
        assertEquals(zoomed, reader.back())
        assertNull(reader.now.jumps.latest)
        assertNull(reader.back())
    }

    @Test
    fun `Back still goes back after Android stopped kendai in the background`() = readingTest {
        val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
        val savedState = SavedStateHandle()
        val reader = reader(book, savedState)
        reader.reading()
        val zoomed = PagePlace(page = 0, zoom = 2f, x = 0.5f, y = 0.25f)
        reader.onMove(zoomed, showing = 0..0)
        reader.jumped(1, null)
        // Android stops kendai between the main thread's tasks, once the reader has caught up.
        runCurrent()

        // Only what was kept comes back.
        val kept = savedState.keys().associateWith { savedState.get<Any>(it) }
        val again = reader(book, SavedStateHandle(kept))
        again.reading()

        assertEquals(zoomed, again.back())
    }

    @Test
    fun `a comic that opens at its last page offers to start again, until another page shows`() =
        readingTest {
            val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz")))
            reader.reading()
            val last = PagePlace(page = 1)

            reader.onMove(last, showing = 1..1)
            assertTrue(reader.now.startAgain)

            // Starting again is a jump, which Back undoes, and then it's not offered again.
            reader.jumped(0, null)
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            assertFalse(reader.now.startAgain)
            assertEquals(last, reader.back())
            reader.onMove(last, showing = 1..1)
            assertFalse(reader.now.startAgain)
        }

    @Test
    fun `a comic read to its end, or open at its start too, doesn't offer to start again`() =
        readingTest {
            val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
            val reader = reader(book)
            reader.reading()
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            assertFalse(reader.now.startAgain)

            // Two pages side by side, the first and the last, are the start as much as the end.
            val spread = reader(book)
            spread.reading()
            spread.onMove(PagePlace(page = 0), showing = 0..1)
            assertFalse(spread.now.startAgain)
        }

    @Test
    fun `the screen stays on and the volume keys turn pages as Settings says for the kind`() =
        readingTest {
            settings.setScreenOn(ReadingKind.Pdfs, true)
            val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz")))
            val reading = reader.reading()
            assertFalse(reading.screenOn)
            assertTrue(reading.volumeTurnsPages)

            settings.setScreenOn(ReadingKind.Comics, true)
            settings.setVolumeTurnsPages(false)

            reader.state.first { it is PagesUiState.Reading && it.screenOn && !it.volumeTurnsPages }
        }

    @Test
    fun `a comic turns a page at a time, whatever Settings says scrolls`() = readingTest {
        settings.setScrolling(ReadingKind.Comics, true)

        assertFalse(reader(Samples.cbz(File(folder.root, "Nemo.cbz"))).reading().scrolling)
    }

    @Test
    fun `the reader shows a book by the title the library gave it, whatever the book says`() =
        readingTest {
            val comic = Samples.cbz(File(folder.root, "Nemo.cbz"))

            // Its ComicInfo calls it Little Nemo, number 1.
            val titled = reader(comic, title = "Little Nemo in Slumberland")
            val untitled = reader(comic)

            assertEquals("Little Nemo in Slumberland", titled.reading().title)
            assertEquals("Nemo.cbz", untitled.reading().title)
        }

    @Test
    fun `a book that can't be opened says why, by the library's title, naming its file`() =
        readingTest {
            val fake =
                reader(
                    Samples.text(File(folder.root, "Taxes.pdf"), "not really a PDF"),
                    title = "Taxes 2026",
                )
            val gone = reader(File(folder.root, "Gone.cbz"))

            assertEquals(
                PagesUiState.Failed(OpenFailure.Damaged, "Taxes 2026", "Taxes.pdf", PagesKind.Pdf),
                fake.state.first { it is PagesUiState.Failed },
            )
            assertEquals(
                PagesUiState.Failed(OpenFailure.Missing, "Gone.cbz", "Gone.cbz", PagesKind.Comic),
                gone.state.first { it is PagesUiState.Failed },
            )
        }

    @Test
    fun `a comic isn't read aloud`() = readingTest {
        val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz")))
        reader.reading()

        reader.startReadingAloud()
        runCurrent()

        assertNull(reader.now.readAloud)
    }

    @Test
    fun `a PDF without text says there's nothing to read aloud, until that's put away`() =
        readingTest {
            // A voice for the phone's language, so it's the text that's missing.
            aVoice()
            val scan = FakePdf(listOf(emptyList(), emptyList()))
            val reader = reader(File(folder.root, "Scan.pdf"), pdf = scan)
            reader.reading()
            val engine = ShadowTextToSpeech.getLastTextToSpeechInstance()

            reader.startReadingAloud()

            val trouble =
                reader.state.first {
                    (it as? PagesUiState.Reading)?.readAloud is ReadAloudUi.CantStart
                }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NothingToRead),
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
            val reader = reader(File(folder.root, "Garden.pdf"), pdf = garden())
            reader.reading()
            reader.onMove(PagePlace(page = 1), showing = 1..1)

            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }

            // The first sentence is marked, and the pages follow it, as they do each after it.
            val first = checkNotNull(reader.now.voice)
            assertEquals(1 to 0, first.sentence.page to first.sentence.index)
            assertEquals(1, first.move)
            assertEquals(first.sentence, reader.now.marked)
            // The volume keys set the voice's volume.
            assertFalse(reader.now.volumeKeysTurnPages)
            readAloudUntil { reader.now.readAloud == null }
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
            // Once it's read to the end, the pages show where it ended, which is kept, unmarked.
            assertEquals(5 to 0, reader.now.voice?.sentence?.let { it.page to it.index })
            assertTrue(checkNotNull(reader.now.voice).move > first.move)
            assertNull(reader.now.marked)
            savedSoon { places.of("fingerprint")?.toPagePlace()?.page == 5 }
        }

    @Test
    fun `a jump while reading aloud reads on from the top of the page, marked at once`() =
        readingTest {
            aVoice()
            val reader = reader(File(folder.root, "Garden.pdf"), pdf = garden())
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
            // The voice reads the page, and on to the end.
            readAloudUntil { reader.now.readAloud == null }
            assertEquals(
                listOf(
                    "The painter came at noon and set his easel by the gate.",
                    "He painted until the sun went down.",
                    "Then he went home to his supper.",
                    "The gate closes at six.",
                ),
                said().takeLast(4),
            )
            assertEquals(5, reader.now.voice?.sentence?.page)
        }

    @Test
    fun `a search's find picked while reading aloud reads on from its paragraph`() = readingTest {
        aVoice()
        val pdf = garden()
        val reader = reader(File(folder.root, "Garden.pdf"), pdf = pdf)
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
            val reader = reader(File(folder.root, "Garden.pdf"), pdf = pdf)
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
        val reader = reader(File(folder.root, "Garden.pdf"), pdf = pdf)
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
            val reader = reader(File(folder.root, "Sage.pdf"), pdf = longPage())
            reader.reading()
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            reader.playOrPause()
            readAloudUntil { (reader.now.readAloud as? ReadAloudUi.On)?.speech?.playing == false }
            val move = checkNotNull(reader.now.voice).move
            val said = (reader.now.readAloud as ReadAloudUi.On).speech.sentence

            // Readium's speech reader says where a skip took it only after the jump is made.
            reader.nextSentence()
            reader.jumped(0, null)
            readAloudUntil { (reader.now.readAloud as? ReadAloudUi.On)?.speech?.sentence != said }

            // The voice reads on from the page jumped to, where the pages are already.
            assertEquals(0 to 0, reader.now.voice?.sentence?.let { it.page to it.index })
            assertEquals(move, reader.now.voice?.move)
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
        const val SAVE_TRIES = 100
        const val SAVE_PAUSE_MILLIS = 10L
        const val READ_TRIES = 400
        const val READ_PAUSE_MILLIS = 5L
    }
}
