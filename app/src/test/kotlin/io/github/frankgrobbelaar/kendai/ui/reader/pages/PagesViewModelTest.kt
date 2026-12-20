package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.HighlightColour.Sage
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.savedSoon
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import io.github.frankgrobbelaar.kendai.ui.Readers
import io.github.frankgrobbelaar.kendai.ui.reader.Further
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchProgress
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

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
    private val readers = Readers()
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
            readers.leave()
        }
    }

    private val opener by lazy {
        BookOpener(RuntimeEnvironment.getApplication(), pagesCache = File(folder.root, "pages"))
    }

    /**
     * A reader of [file], which the library calls [title], opened by [openPages], saving in the
     * test's own scope, which the test waits for, and keeping what it keeps while Android stops
     * kendai in [savedState]; kendai comes back into the front each time [cameBack] says.
     */
    private fun TestScope.reader(
        file: File,
        savedState: SavedStateHandle = SavedStateHandle(),
        title: String = "",
        openPages: suspend (String, () -> Boolean, String?, (Float) -> Unit) -> Opening<PagedBook> =
            opener::openPages,
        elsewhere: Flow<Elsewhere?> = flowOf(null),
        cameBack: Flow<Unit> = emptyFlow(),
    ): PagesViewModel {
        val factory = viewModelFactory {
            initializer {
                PagesViewModel(
                    book =
                        ReadBook(
                            fingerprint = "fingerprint",
                            path = file.invariantSeparatorsPath,
                            title = title,
                        ),
                    application = RuntimeEnvironment.getApplication(),
                    openPages = openPages,
                    places = places,
                    marks = marks,
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    readAloud =
                        ReadAloud(RuntimeEnvironment.getApplication(), settings, this@reader),
                    savedState = savedState,
                    elsewhere = { elsewhere },
                    cameBack = cameBack,
                )
            }
        }
        return readers.open("reader ${++opened}", factory, PagesViewModel::class)
    }

    private suspend fun PagesViewModel.reading() =
        state.first { it !is PagesUiState.Opening } as PagesUiState.Reading

    private val PagesViewModel.now
        get() = state.value as PagesUiState.Reading

    /** The search for [words], once it has looked through the whole PDF. */
    private suspend fun PagesViewModel.searched(words: String) =
        state
            .mapNotNull { (it as? PagesUiState.Reading)?.search }
            .first { it.words == words && it.progress == SearchProgress.Done }

    /** The PDF, once a password has opened it. */
    private suspend fun PagesViewModel.unlocked() =
        state.first { it is PagesUiState.Reading } as PagesUiState.Reading

    @Test
    fun `a comic opens at its first page, turning a page at a time`() = readingTest {
        val reading = reader(Samples.cbz(File(folder.root, "Nemo.cbz"))).reading()

        assertEquals(PagesKind.Comic, reading.kind)
        assertEquals(2, reading.pages)
        assertEquals(0, reading.page)
        assertFalse(reading.scrolling)
        assertFalse(reading.rightToLeft)
        // Each page's shape is read as it opens.
        assertEquals(2, reading.aspects?.size)
    }

    @Test
    fun `manga reads right to left unless that's changed for the book`() = readingTest {
        val reader = reader(Samples.cbz(File(folder.root, "Nemo.cbz"), manga = true))

        assertEquals(true, reader.reading().rightToLeft)
        reader.layout.setRightToLeft(false)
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
        readers.leave()
        savedSoon { places.of("fingerprint") != null }
        val again = reader(book).reading()
        assertEquals(place, again.start)
        assertEquals(1, again.page)
    }

    @Test
    fun `a comic read further on another device offers its page as it opens, till it's answered`() =
        readingTest {
            val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
            val left = reader(book)
            left.reading()
            left.onMove(PagePlace(page = 0), showing = 0..0)
            readers.leave()
            savedSoon { places.of("fingerprint") != null }
            val tablet = UserDevice("Galaxy Tab", DeviceKind.Tablet)
            val second = PagePlace(page = 1).toLocator(pages = 2, MediaType.CBZ)
            val there =
                Elsewhere(
                    second.toJSON().toString(),
                    System.currentTimeMillis() + 60_000,
                    tablet,
                    alike = false,
                )

            val reader = reader(book, elsewhere = flowOf(there))
            reader.reading()
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            val further = reader.state.mapNotNull { (it as? PagesUiState.Reading)?.further }.first()

            assertEquals(Further(tablet, false, there = 2, here = 1, to = PagePlace(1)), further)
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            assertEquals(further, reader.now.further)
            reader.furtherOffer.answered()
            assertNull(reader.now.further)
        }

    @Test
    fun `a PDF scrolled to its end is read through, though it opens again at the page on top`() =
        readingTest {
            val pdf = FakePdf(List(3) { listOf(line("A page.", row = 0)) })
            val reader = reader(File(folder.root, "Moby-Dick.pdf"), openPages = openAt(pdf))
            reader.reading()
            // The last page has come up under the second, which is still at the top.
            val place = PagePlace(page = 1, y = 0.5f)

            reader.onMove(place, showing = 1..2)
            readers.leave()

            savedSoon { places.of("fingerprint") != null }
            val saved = checkNotNull(places.of("fingerprint"))
            assertEquals(1.0, saved.locations.totalProgression)
            assertEquals(place, saved.toPagePlace())
        }

    @Test
    fun `further down a tall page, the PDF opens again there, though its place stays at the top`() =
        readingTest {
            fun pdf() = openAt(FakePdf(List(3) { listOf(line("A page.", row = 0)) }))
            val file = File(folder.root, "Moby-Dick.pdf")
            val reader = reader(file, openPages = pdf())
            reader.reading()
            val top = PagePlace(page = 1)
            reader.onMove(top, showing = 1..1)
            savedSoon { places.of("fingerprint")?.toPagePlace() == top }
            val further = PagePlace(page = 1, y = 0.6f)

            reader.onMove(further, showing = 1..1)
            readers.leave()

            savedSoon { places.of("fingerprint")?.toPagePlace() == further }
            assertEquals(further, reader(file, openPages = pdf()).reading().start)
            // The place sync sends, and offers on the other devices, is still the page's top.
            assertEquals(top, places.here("fingerprint")?.locator?.let(::locatorOf)?.toPagePlace())
        }

    @Test
    fun `the last two pages side by side are the end, though it opens again at the first`() =
        readingTest {
            val pdf = FakePdf(List(4) { listOf(line("A page.", row = 0)) })
            val reader = reader(File(folder.root, "Moby-Dick.pdf"), openPages = openAt(pdf))
            reader.reading()
            reader.layout.setTwoPages(true)

            reader.onMove(PagePlace(page = 2), showing = 2..3)
            readers.leave()

            savedSoon { places.of("fingerprint") != null }
            val saved = checkNotNull(places.of("fingerprint"))
            assertEquals(1.0, saved.locations.totalProgression)
            assertEquals(PagePlace(page = 2), saved.toPagePlace())
        }

    @Test
    fun `the layout chosen is kept for the book`() = readingTest {
        val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
        val reader = reader(book)
        reader.reading()

        reader.layout.setTwoPages(true)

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
    fun `a PDF's bookmark is known by the first words on its page`() = readingTest {
        val pdf =
            FakePdf(
                listOf(
                    listOf(line("A garden.", row = 0)),
                    listOf(line("Call me Ishmael. Some", row = 0), line("years ago.", row = 1)),
                )
            )
        val reader = reader(File(folder.root, "Moby-Dick.pdf"), openPages = openAt(pdf))
        reader.reading()
        reader.onMove(PagePlace(page = 1), showing = 1..1)

        reader.bookmark()

        val described =
            reader.state.first {
                (it as? PagesUiState.Reading)?.bookmarks?.singleOrNull()?.excerpt?.isNotEmpty() ==
                    true
            }
        val bookmark = (described as PagesUiState.Reading).bookmarks.single()
        assertEquals("Call me Ishmael. Some years ago." to 2, bookmark.excerpt to bookmark.page)
    }

    @Test
    fun `words highlighted in a PDF are listed with their page, drawn there, and exported`() =
        readingTest {
            val pdf =
                FakePdf(
                    listOf(listOf(line("A garden.", row = 0)), listOf(line("Call me Ishmael.", 0)))
                )
            val reader =
                reader(
                    File(folder.root, "Moby-Dick.pdf"),
                    title = "Moby-Dick",
                    openPages = openAt(pdf),
                )
            assertEquals(null, reader.reading().highlights)
            val text = checkNotNull(pdf.readText(1) { it.drawnText })

            reader.highlights.add(selectedOn(page = 1, pages = 2, text, 8..14), Sage, "Me")

            val listed =
                reader.state.first { (it as? PagesUiState.Reading)?.highlights?.size == 1 }
                    as PagesUiState.Reading
            val row = checkNotNull(listed.highlights).single()
            assertEquals(Triple("Ishmael", 2, "Me"), Triple(row.words, row.page, row.note))
            assertEquals(
                listOf(PageHighlight(row.id, text.boxesOf(8..14), Sage, noted = true)),
                listed.pageHighlights[1],
            )
            assertEquals(
                listOf("Moby-Dick", "", "Page 2", "“Ishmael”", "Note: Me", ""),
                reader.highlights.actions.export().split("\n"),
            )
        }

    @Test
    fun `a second search in a PDF finds its words without reading its pages again`() = readingTest {
        val pdf = FakePdf(listOf(listOf(line("Call me Ishmael.", 0)), listOf(line("Ahab.", 0))))
        val reader = reader(File(folder.root, "Moby-Dick.pdf"), openPages = openAt(pdf))
        reader.reading()
        reader.search.start("ishmael")
        reader.searched("ishmael")
        pdf.reads.clear()

        reader.search.start("ahab")

        assertEquals(listOf(1), reader.searched("ahab").found.map { it.at.page })
        assertEquals(emptyList<Int>(), pdf.reads)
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
    fun `a comic left open offers anew as kendai comes back, from where it's left here then`() =
        readingTest {
            val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
            val left = reader(book)
            left.reading()
            left.onMove(PagePlace(page = 0), showing = 0..0)
            readers.leave()
            savedSoon { places.of("fingerprint") != null }
            val elsewhere = MutableStateFlow<Elsewhere?>(null)
            val cameBack = MutableSharedFlow<Unit>()
            val reader = reader(book, elsewhere = elsewhere, cameBack = cameBack)
            reader.reading()
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            reader.furtherOffer.answered()
            // Read on the tablet while this one's in the background, as the screen went off.
            val second = PagePlace(page = 1).toLocator(pages = 2, MediaType.CBZ)
            val tablet = UserDevice("Galaxy Tab", DeviceKind.Tablet)
            val later = System.currentTimeMillis() + 60_000
            elsewhere.value = Elsewhere(second.toJSON().toString(), later, tablet, alike = false)
            runCurrent()

            assertNull(reader.now.further)

            cameBack.emit(Unit)
            val further = reader.state.mapNotNull { (it as? PagesUiState.Reading)?.further }.first()

            assertEquals(2 to 1, further.there to further.here)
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
    fun `split, a last double page is the end only at its second half, and opens at its first`() =
        readingTest {
            val book = Samples.cbz(File(folder.root, "Nemo.cbz"))
            val reader = reader(book)
            reader.reading()
            val last = PagePlace(page = 1)

            // Left at its first half, it isn't read through: the page counts as half read.
            reader.onMove(last, showing = 1..1, firstHalf = true)
            assertFalse(reader.now.startAgain)
            savedSoon { places.of("fingerprint") != null }
            assertEquals(0.75, checkNotNull(places.of("fingerprint")).locations.totalProgression)

            // Its second half is the end.
            reader.onMove(last, showing = 1..1)
            savedSoon { places.of("fingerprint")?.locations?.totalProgression == 1.0 }
            readers.leave()

            // Read through, it opens again at the page's first half, as only the page is kept,
            // and offers to start again there.
            val again = reader(book)
            again.reading()
            again.onMove(last, showing = 1..1, firstHalf = true)
            assertTrue(again.now.startAgain)
        }

    @Test
    fun `a PDF marked finished offers to start again wherever it was left, until it's read on`() =
        readingTest {
            database.states().mark(listOf("fingerprint"), ReadingStatus.Finished, now = 1L)
            val pdf = FakePdf(List(5) { listOf(line("A page.", row = 0)) })
            val file = File(folder.root, "Moby-Dick.pdf")
            // At its start, there's nothing to start again.
            val atStart = reader(file, openPages = openAt(pdf))
            atStart.reading()
            atStart.onMove(PagePlace(page = 0), showing = 0..0)
            assertFalse(atStart.now.startAgain)

            val reader = reader(file, openPages = openAt(pdf))
            reader.reading()
            reader.onMove(PagePlace(page = 2), showing = 2..2)
            assertTrue(reader.now.startAgain)
            // Further down the page, it still is.
            reader.onMove(PagePlace(page = 2, y = 0.5f), showing = 2..2)
            assertTrue(reader.now.startAgain)

            // Pages back, the reader has moved on, and it isn't offered again.
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            assertFalse(reader.now.startAgain)
            reader.onMove(PagePlace(page = 2), showing = 2..2)
            assertFalse(reader.now.startAgain)
        }

    @Test
    fun `a status marked by hand holds while pages laid out anew still show the place kept`() =
        readingTest {
            val pdf = FakePdf(List(6) { listOf(line("A page.", row = 0)) })
            val reader = reader(File(folder.root, "Moby-Dick.pdf"), openPages = openAt(pdf))
            reader.reading()
            reader.onMove(PagePlace(page = 0), showing = 0..0)
            reader.onMove(PagePlace(page = 3), showing = 3..3)
            savedSoon { places.of("fingerprint")?.toPagePlace() == PagePlace(page = 3) }
            database.states().mark(listOf("fingerprint"), ReadingStatus.Finished, now = 1L)

            // Two side by side, the spread starts a page before, and shows it still.
            reader.onMove(PagePlace(page = 2), showing = 2..3)
            savedSoon { places.of("fingerprint")?.toPagePlace() == PagePlace(page = 2) }
            assertEquals(ReadingStatus.Finished, database.places().marked("fingerprint"))

            reader.onMove(PagePlace(page = 4), showing = 4..5)
            savedSoon { database.places().marked("fingerprint") == null }
        }

    @Test
    fun `a PDF set to turn pages turns them from then on, whatever Settings says for PDFs`() =
        readingTest {
            val file = File(folder.root, "Moby-Dick.pdf")
            fun pdf() = openAt(FakePdf(List(3) { listOf(line("A page.", row = 0)) }))
            val reader = reader(file, openPages = pdf())
            assertTrue(reader.reading().scroll)

            reader.layout.setScroll(false)
            assertFalse(reader.now.scroll)
            readers.leave()

            savedSoon { places.scrollOf("fingerprint") == false }
            assertFalse(reader(file, openPages = pdf()).reading().scroll)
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
    fun `a PDF locked with a password asks for it, says when it's wrong, and opens with it`() =
        readingTest {
            val reader = reader(File(folder.root, "Taxes.pdf"), openPages = ::lockedPdf)

            assertEquals(
                PagesUiState.Password("Taxes.pdf", PagesKind.Pdf),
                reader.state.first { it !is PagesUiState.Opening },
            )
            reader.unlock("letmein")
            assertEquals(
                PagesUiState.Password("Taxes.pdf", PagesKind.Pdf, wrong = true),
                reader.state.first { it is PagesUiState.Password && it.wrong },
            )
            reader.unlock(PASSWORD)
            assertEquals(2, reader.unlocked().pages)
        }

    @Test
    fun `a wrong password's message goes as the next is tried, and comes back if it's wrong too`() =
        readingTest {
            val reader = reader(File(folder.root, "Taxes.pdf"), openPages = ::lockedPdf)
            reader.state.first { it is PagesUiState.Password }
            reader.unlock("letmein")
            reader.state.first { it is PagesUiState.Password && it.wrong }

            reader.unlock("opensesame")

            assertEquals(
                PagesUiState.Password("Taxes.pdf", PagesKind.Pdf, trying = true),
                reader.state.value,
            )
            assertEquals(
                PagesUiState.Password("Taxes.pdf", PagesKind.Pdf, wrong = true),
                reader.state.first { it is PagesUiState.Password && !it.trying },
            )
        }

    @Test
    fun `a PDF's password is kept nowhere, and it's asked for each time the PDF opens`() =
        readingTest {
            val book = File(folder.root, "Taxes.pdf")
            val savedState = SavedStateHandle()
            val reader = reader(book, savedState, openPages = ::lockedPdf)
            reader.state.first { it is PagesUiState.Password }
            reader.unlock(PASSWORD)
            reader.unlocked()
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.jumped(0, null)
            runCurrent()

            // Not where Android keeps the reader while it stops kendai in the background.
            val kept = savedState.keys().associateWith { savedState.get<Any>(it) }
            assertFalse(kept.values.any { PASSWORD in it.toString() })
            readers.leave()
            savedSoon { places.of("fingerprint") != null }
            val again = reader(book, SavedStateHandle(kept), openPages = ::lockedPdf)
            assertEquals(
                PagesUiState.Password("Taxes.pdf", PagesKind.Pdf),
                again.state.first { it !is PagesUiState.Opening },
            )
        }

    @Test
    fun `a comic says how far its first read through its archive has got as it opens`() =
        readingTest {
            val listing = CompletableDeferred<Unit>()
            val reader =
                reader(
                    File(folder.root, "Nemo.cbr"),
                    title = "Little Nemo",
                    openPages = { _, _, _, listed ->
                        listed(0.4f)
                        listing.await()
                        Opening.Failed(OpenFailure.Damaged)
                    },
                )

            val opening =
                reader.state.first { (it as? PagesUiState.Opening)?.listed != null }
                    as PagesUiState.Opening
            assertEquals(0.4f, opening.listed)
            assertEquals("Little Nemo", opening.title)
            listing.complete(Unit)
            reader.state.first { it is PagesUiState.Failed }
        }

    /** Opens [pdf], as PDFium would. */
    private fun openAt(
        pdf: FakePdf
    ): suspend (String, () -> Boolean, String?, (Float) -> Unit) -> Opening<PagedBook> =
        { _, _, _, _ ->
            Opening.Ready(pdf)
        }

    /** Opens a PDF of two pages, locked with [PASSWORD], as PDFium would. */
    @Suppress("RedundantSuspendModifier", "UnusedParameter")
    private suspend fun lockedPdf(
        path: String,
        wanted: () -> Boolean,
        password: String?,
        listed: (Float) -> Unit,
    ): Opening<PagedBook> =
        if (password == PASSWORD) {
            Opening.Ready(FakePdf(listOf(listOf(line("Income", 0)), listOf(line("Tax", 0)))))
        } else {
            Opening.Failed(OpenFailure.Password)
        }

    private companion object {
        const val PASSWORD = "open sesame"
    }
}
