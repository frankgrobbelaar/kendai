@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderUiState
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderViewModel
import io.github.frankgrobbelaar.kendai.ui.reader.Rendition
import io.github.frankgrobbelaar.kendai.ui.reader.page
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ReaderViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var places: Places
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
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    /**
     * Runs a test whose readers are all left at its end, as the screen leaves them, so they save
     * their place and close their book before the test is over.
     */
    private fun readingTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.clear()
        }
    }

    /** A reader of [file], saving in the test's own scope, which the test waits for. */
    private fun TestScope.reader(file: File): ReaderViewModel {
        val factory = viewModelFactory {
            initializer {
                ReaderViewModel(
                    application = RuntimeEnvironment.getApplication(),
                    book =
                        ReadBook(fingerprint = "fingerprint", path = file.invariantSeparatorsPath),
                    opener = BookOpener(RuntimeEnvironment.getApplication()),
                    places = places,
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    // Robolectric has no WebView to take offline.
                    webViews = OfflineWebViews {},
                    readAloud =
                        ReadAloud(RuntimeEnvironment.getApplication(), settings, this@reader),
                )
            }
        }
        return ViewModelProvider.create(readers, factory)[
                "reader ${++opened}", ReaderViewModel::class]
    }

    private suspend fun ReaderViewModel.reading() =
        state.first { it !is ReaderUiState.Opening } as ReaderUiState.Reading

    @Test
    fun `an EPUB opens in the look chosen for every book, in pages`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))

        val reading = reader.reading()

        assertEquals("Moby-Dick", reading.title)
        val reflowed = reading.rendition as Rendition.Reflowed
        assertEquals(false, reflowed.scroll)
        assertEquals(ReadingTheme.Paper, reading.look.theme)
        assertEquals(ReadingTheme.Paper.page.toArgb(), reflowed.preferences.backgroundColor?.int)
    }

    @Test
    fun `a fixed-layout EPUB opens in its pages, as the book says it's read`() = readingTest {
        val book = Samples.epub(File(folder.root, "Haruko.epub"), fixed = true, rightToLeft = true)

        val fixed = reader(book).reading().rendition as Rendition.Fixed

        assertEquals(PageLayout(), fixed.layout)
        assertEquals(true, fixed.rightToLeft)
    }

    @Test
    fun `a fixed-layout book keeps its layout, and opens that way next time`() = readingTest {
        val book = Samples.epub(File(folder.root, "Haruko.epub"), fixed = true)
        val reader = reader(book)
        reader.reading()

        reader.setTwoPages(true)
        reader.setRightToLeft(true)

        val fixed = (reader.state.value as ReaderUiState.Reading).rendition as Rendition.Fixed
        assertEquals(PageLayout(twoPages = true, rightToLeft = true), fixed.layout)
        // The choices are saved in the app's scope, so they outlive the reader.
        savedSoon { places.pageLayoutOf("fingerprint").rightToLeft == true }
        val again = reader(book).reading().rendition as Rendition.Fixed
        assertEquals(PageLayout(twoPages = true, rightToLeft = true), again.layout)
    }

    @Test
    fun `the look follows Settings while the book is open`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()

        settings.setReadingTheme(ReadingTheme.Night)

        val night =
            reader.state.first { (it as? ReaderUiState.Reading)?.look?.theme == ReadingTheme.Night }
        val reflowed = (night as ReaderUiState.Reading).rendition as Rendition.Reflowed
        assertEquals(ReadingTheme.Night.page.toArgb(), reflowed.preferences.backgroundColor?.int)
    }

    @Test
    fun `scrolling is kept for this book, and it opens that way next time`() = readingTest {
        val book = Samples.epub(File(folder.root, "Moby-Dick.epub"))
        val reader = reader(book)
        reader.reading()

        reader.setScroll(true)

        val reflowed = (reader.state.value as ReaderUiState.Reading).rendition as Rendition.Reflowed
        assertEquals(true, reflowed.preferences.scroll)
        // The choice is saved in the app's scope, so it outlives the reader.
        savedSoon { places.scrollOf("fingerprint") == true }
        assertEquals(true, (reader(book).reading().rendition as Rendition.Reflowed).scroll)
    }

    @Test
    fun `a move is saved a moment later, and the footer follows it`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()
        val halfway = checkNotNull(reader.locatorAt(0.0)).at(0.5)

        reader.onLocation(halfway)

        assertEquals(50, (reader.state.value as ReaderUiState.Reading).whereabouts.percent)
        delay(BEFORE_SAVE_MILLIS)
        // Time enough for a save already under way on the database's threads to land. It's looked
        // for on this thread, so the test's clock can't move on to the moment it's due meanwhile.
        Thread.sleep(LANDING_MILLIS)
        assertNull(runBlocking { places.of("fingerprint") })
        savedSoon { places.of("fingerprint") != null }
        assertEquals(halfway.href, places.of("fingerprint")?.href)
        assertEquals(0.5, places.of("fingerprint")?.locations?.totalProgression)
    }

    @Test
    fun `leaving the book saves where it was at once`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()
        val start = checkNotNull(reader.locatorAt(0.0))
        reader.onLocation(start.at(0.25))
        reader.onLocation(start.at(0.5))

        // Before the moment a move waits to be saved.
        readers.clear()

        savedSoon { places.of("fingerprint") != null }
        assertEquals(0.5, places.of("fingerprint")?.locations?.totalProgression)
    }

    /** This place, moved to [progression] of the way through the book. */
    private fun Locator.at(progression: Double) =
        copy(locations = locations.copy(totalProgression = progression))

    /** Waits for a save the app's scope makes on the database's own threads. */
    private suspend fun TestScope.savedSoon(saved: suspend () -> Boolean) {
        repeat(SAVE_TRIES) {
            if (saved()) return
            testScheduler.advanceUntilIdle()
            Thread.sleep(SAVE_PAUSE_MILLIS)
        }
        throw AssertionError("It was never saved")
    }

    @Test
    fun `a book that can't be opened says why`() = readingTest {
        val missing = reader(File(folder.root, "Gone.epub"))
        val guide = reader(Samples.text(File(folder.root, "Starfall.txt"), "STARFALL TACTICS"))

        assertEquals(
            ReaderUiState.Failed(OpenFailure.Missing, "Gone.epub"),
            missing.state.first { it is ReaderUiState.Failed },
        )
        assertEquals(
            ReaderUiState.Failed(OpenFailure.NotYet, "Starfall.txt"),
            guide.state.first { it is ReaderUiState.Failed },
        )
    }

    private companion object {
        const val SAVE_TRIES = 100
        const val SAVE_PAUSE_MILLIS = 10L

        /** Less than the moment a move waits before it's saved. */
        const val BEFORE_SAVE_MILLIS = 500L
        const val LANDING_MILLIS = 100L
    }
}
