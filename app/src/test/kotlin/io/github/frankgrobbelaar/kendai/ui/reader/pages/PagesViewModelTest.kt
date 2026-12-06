package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PagesViewModelTest {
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

    /** Runs a test whose readers are all left at its end, so they save and close first. */
    private fun readingTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.clear()
        }
    }

    /** A reader of [file], saving in the test's own scope, which the test waits for. */
    private fun TestScope.reader(file: File): PagesViewModel {
        val factory = viewModelFactory {
            initializer {
                PagesViewModel(
                    book =
                        ReadBook(fingerprint = "fingerprint", path = file.invariantSeparatorsPath),
                    opener =
                        BookOpener(
                            RuntimeEnvironment.getApplication(),
                            pagesCache = File(folder.root, "pages"),
                        ),
                    places = places,
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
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
    fun `a comic opens at its first page, turning a page at a time, named by its ComicInfo`() =
        readingTest {
            val reading = reader(Samples.cbz(File(folder.root, "Nemo.cbz"))).reading()

            assertEquals("Little Nemo 1", reading.title)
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

        reader.onMove(place, showing = 1)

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
    fun `a book that can't be opened says why`() = readingTest {
        val fake = reader(Samples.text(File(folder.root, "Taxes.pdf"), "not really a PDF"))
        val gone = reader(File(folder.root, "Gone.cbz"))

        assertEquals(
            PagesUiState.Failed(OpenFailure.Damaged, "Taxes.pdf", PagesKind.Pdf),
            fake.state.first { it is PagesUiState.Failed },
        )
        assertEquals(
            PagesUiState.Failed(OpenFailure.Missing, "Gone.cbz", PagesKind.Comic),
            gone.state.first { it is PagesUiState.Failed },
        )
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
    }
}
