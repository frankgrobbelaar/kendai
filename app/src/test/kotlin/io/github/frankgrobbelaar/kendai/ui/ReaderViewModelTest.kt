@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.savedSoon
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightRow
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderUiState
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderViewModel
import io.github.frankgrobbelaar.kendai.ui.reader.Rendition
import io.github.frankgrobbelaar.kendai.ui.reader.Selected
import io.github.frankgrobbelaar.kendai.ui.reader.exportText
import io.github.frankgrobbelaar.kendai.ui.reader.page
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.round
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

// The test scheduler's runCurrent, to let the reader's main thread catch up.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReaderViewModelTest {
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

    /**
     * Runs a test whose readers are all left at its end, as the screen leaves them, so they save
     * their place and close their book before the test is over.
     */
    private fun readingTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.leave()
        }
    }

    /**
     * A reader of [file], saving in the test's own scope, which the test waits for, and keeping
     * what it keeps while Android stops kendai in [savedState].
     */
    private fun TestScope.reader(
        file: File,
        savedState: SavedStateHandle = SavedStateHandle(),
        title: String = "",
        elsewhere: Flow<Elsewhere?> = flowOf(null),
    ): ReaderViewModel {
        val factory = viewModelFactory {
            initializer {
                ReaderViewModel(
                    application = RuntimeEnvironment.getApplication(),
                    book =
                        ReadBook(
                            fingerprint = "fingerprint",
                            path = file.invariantSeparatorsPath,
                            title = title,
                        ),
                    opener = BookOpener(RuntimeEnvironment.getApplication()),
                    places = places,
                    marks = marks,
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    // Robolectric has no WebView to take offline.
                    webViews = OfflineWebViews {},
                    readAloud =
                        ReadAloud(RuntimeEnvironment.getApplication(), settings, this@reader),
                    savedState = savedState,
                    elsewhere = { elsewhere },
                )
            }
        }
        return readers.open("reader ${++opened}", factory, ReaderViewModel::class)
    }

    private suspend fun ReaderViewModel.reading() =
        state.first { it !is ReaderUiState.Opening } as ReaderUiState.Reading

    @Test
    fun `an EPUB opens in the look chosen for every book, in pages`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))

        val reading = reader.reading()

        val reflowed = reading.rendition as Rendition.Reflowed
        assertEquals(false, reflowed.scroll)
        assertEquals(ReadingTheme.Paper, reading.look.theme)
        assertEquals(ReadingTheme.Paper.page.toArgb(), reflowed.preferences.backgroundColor?.int)
    }

    @Test
    fun `the reader shows a book by the title the library gave it, opening and open`() =
        readingTest {
            val book = Samples.epub(File(folder.root, "Moby-Dick.epub"))

            val titled = reader(book, title = "Moby-Dick; or, The Whale")
            val untitled = reader(book)

            assertEquals(
                "Moby-Dick; or, The Whale",
                (titled.state.value as ReaderUiState.Opening).title,
            )
            assertEquals("Moby-Dick.epub", (untitled.state.value as ReaderUiState.Opening).title)
            // The same once it's open, whatever the book itself says.
            assertEquals("Moby-Dick; or, The Whale", titled.reading().title)
            assertEquals("Moby-Dick.epub", untitled.reading().title)
        }

    @Test
    fun `Readium is late with a page after half a minute on the screen, however the reader comes and goes`() =
        readingTest {
            val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
            reader.reading()
            fun late() = (reader.state.value as ReaderUiState.Reading).late

            reader.onScreen(true)
            delay(LATE_MILLIS / 2 + HALF_SECOND_MILLIS)
            // Turning the phone stops the screen and starts it again, but not the wait...
            reader.onScreen(false)
            reader.onScreen(true)
            delay(LATE_MILLIS / 4 + HALF_SECOND_MILLIS)
            // ...and time in the background doesn't count.
            reader.onScreen(false)
            delay(LATE_MILLIS * 2)
            reader.onScreen(true)
            delay(LATE_MILLIS / 4 - MOMENT_MILLIS - HALF_SECOND_MILLIS)
            assertFalse(late())
            delay(MOMENT_MILLIS * 3)

            assertTrue(late())
        }

    @Test
    fun `a page that's on the screen is never late`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()
        reader.onScreen(true)

        reader.onLocation(checkNotNull(reader.locatorAt(0.0)))
        delay(LATE_MILLIS * 2)

        assertFalse((reader.state.value as ReaderUiState.Reading).late)
    }

    @Test
    fun `a book whose first page can't be read says it's damaged, rather than getting ready`() =
        readingTest {
            val spoilt = spoilt(Samples.epub(File(folder.root, "Spoilt.epub")))
            val missing = withoutFirstChapter(Samples.epub(File(folder.root, "Missing.epub")))

            for (book in listOf(spoilt, missing)) {
                assertEquals(
                    ReaderUiState.Failed(OpenFailure.Damaged, book.name, book.name),
                    reader(book).state.first { it !is ReaderUiState.Opening },
                )
            }
        }

    @Test
    fun `a book saved at a page that can't be read opens at the nearest after it, or else before`() =
        readingTest {
            for ((spoiltAt, opensAt) in
                listOf(SECOND_CHAPTER to THIRD_CHAPTER, THIRD_CHAPTER to SECOND_CHAPTER)) {
                val book = spoilt(threeChapters("At ${opensAt.last()}.epub"), spoiltAt)
                places.keep("fingerprint", halfwayThrough(spoiltAt))

                val opened = reader(book).reading().openedAt

                assertEquals(Url(opensAt), opened?.href)
                assertEquals(0.0, opened?.locations?.progression)
            }
        }

    @Test
    fun `a book opened at a page standing in for its saved one keeps that place until the reader moves`() =
        readingTest {
            places.keep("fingerprint", halfwayThrough(SECOND_CHAPTER))
            val reader = reader(spoilt(threeChapters("Moby-Dick.epub"), SECOND_CHAPTER))
            val start = checkNotNull(reader.reading().openedAt)

            // Where Readium says it is once the page is on the screen, kept past the moment a move
            // is saved, and as Android stops kendai in the background.
            reader.onLocation(start)
            delay(BEFORE_SAVE_MILLIS * 3)
            reader.saveNow()
            runCurrent()
            Thread.sleep(LANDING_MILLIS)
            assertEquals(Url(SECOND_CHAPTER), runBlocking { places.of("fingerprint") }?.href)
            reader.onLocation(start.copy(locations = start.locations.copy(progression = 0.5)))

            savedSoon { places.of("fingerprint")?.href == Url(THIRD_CHAPTER) }
        }

    /** A sample EPUB called [name], of three chapters. */
    private fun threeChapters(name: String): File =
        Samples.epub(
            File(folder.root, name),
            chapters =
                listOf(
                    "<h1>Loomings</h1><p>Call me Ishmael.</p>",
                    "<h1>The Carpet-Bag</h1><p>I stuffed a shirt or two into my old carpet-bag.</p>",
                    "<h1>The Spouter-Inn</h1><p>Entering that gable-ended Spouter-Inn.</p>",
                ),
        )

    /** A place halfway through [chapter]. */
    private fun halfwayThrough(chapter: String): Locator =
        Locator(
            checkNotNull(Url(chapter)),
            MediaType.XHTML,
            locations = Locator.Locations(progression = 0.5),
        )

    @Test
    fun `in e-ink mode, how far a conversion has got goes up in tenths, so it redraws less`() =
        readingTest {
            settings.setEinkMode(EinkMode.On)
            val notes = (1..20_000).joinToString("\n\n") { "Paragraph $it." }
            val reader = reader(Samples.text(File(folder.root, "Notes.md"), notes))
            val shown = mutableListOf<Float>()
            backgroundScope.launch {
                reader.state.collect { state ->
                    (state as? ReaderUiState.Opening)?.takeIf { it.eink }?.progress?.let(shown::add)
                }
            }

            reader.reading()

            assertTrue(shown.isNotEmpty())
            assertTrue(
                shown.toString(),
                shown.all { abs(it * TENTHS - round(it * TENTHS)) < 1e-3f },
            )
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
        readers.leave()

        savedSoon { places.of("fingerprint") != null }
        assertEquals(0.5, places.of("fingerprint")?.locations?.totalProgression)
    }

    @Test
    fun `two screens within one of Readium's pages, the book opens again at the second`() =
        readingTest {
            val book = Samples.epub(File(folder.root, "Moby-Dick.epub"))
            val reader = reader(book)
            reader.reading()
            val first = checkNotNull(reader.locatorAt(0.0))
            reader.onLocation(first)
            savedSoon { places.of("fingerprint") == first }
            // A big font makes the page two screens: the second is on the same page.
            val second = first.copy(locations = first.locations.copy(progression = 0.5))

            reader.onLocation(second)
            readers.leave()

            savedSoon { places.of("fingerprint") == second }
            assertEquals(second, reader(book).reading().openedAt)
            // What sync sends is the place as it was kept, at the page's first screen.
            assertEquals(first, places.here("fingerprint")?.locator?.let(::locatorOf))
        }

    @Test
    fun `bookmarks are listed in reading order, with their chapter and page`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()
        val start = checkNotNull(reader.locatorAt(0.0))
        // Further down the same page, which a big font can make two screens.
        val later = start.copy(locations = start.locations.copy(progression = 0.9))

        reader.bookmarks.add(later)
        reader.bookmarks.describe(later, "Call me Ishmael.")
        reader.bookmarks.add(start)

        val listed =
            reader.state.first { (it as? ReaderUiState.Reading)?.bookmarks?.size == 2 }
                as ReaderUiState.Reading
        assertEquals(listOf("", "Call me Ishmael."), listed.bookmarks.map { it.excerpt })
        assertEquals(listOf(1, 1), listed.bookmarks.map { it.page })
        assertEquals("Loomings", listed.bookmarks[1].chapter)
    }

    @Test
    fun `highlights are listed in reading order, with their chapter and page`() = readingTest {
        val book =
            Samples.epub(
                File(folder.root, "Moby-Dick.epub"),
                chapters =
                    listOf(
                        "<h1>Loomings</h1><p>Call me Ishmael.</p>",
                        "<h1>The Carpet-Bag</h1><p>I stuffed a shirt or two into my old bag.</p>",
                    ),
            )
        val reader = reader(book)
        reader.reading()
        val shirt = checkNotNull(reader.locatorAt(0.99)).words("a shirt", at = 0.2)
        val ishmael = checkNotNull(reader.locatorAt(0.0)).words("Ishmael", at = 0.5)

        reader.highlights.add(Selected(shirt, letters = null), HighlightColour.Sage)
        reader.highlights.add(Selected(ishmael, letters = null), HighlightColour.Seal, "Me")

        val listed =
            checkNotNull(
                (reader.state.first { (it as? ReaderUiState.Reading)?.highlights?.size == 2 }
                        as ReaderUiState.Reading)
                    .highlights
            )
        assertEquals(listOf("Ishmael", "a shirt"), listed.map { it.words })
        assertEquals(listOf("Me", ""), listed.map { it.note })
        assertEquals(listOf(1, 2), listed.map { it.page })
        // The second chapter isn't in the book's contents, so it's in the one before.
        assertEquals(listOf("Loomings", "Loomings"), listed.map { it.chapter })
    }

    @Test
    fun `highlights are exported as they're kept, whether or not the screen has them yet`() =
        readingTest {
            val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
            val title = reader.reading().title
            val ishmael = checkNotNull(reader.locatorAt(0.0)).words("Ishmael", at = 0.5)
            marks.highlight("fingerprint", ishmael, HighlightColour.Sage, "Me")

            val exported = reader.highlights.actions.export()

            val row = HighlightRow("any", ishmael, HighlightColour.Sage, "Me", 1, "Loomings")
            val resources = RuntimeEnvironment.getApplication().resources
            assertEquals(exportText(resources, title, listOf(row)), exported)
        }

    @Test
    fun `words on a fixed-layout page are found among its letters, as the page can't be asked`() =
        readingTest {
            val book =
                Samples.epub(
                    File(folder.root, "Haruko.epub"),
                    fixed = true,
                    chapters = listOf("<p>Call me Ishmael. Some years ago</p>"),
                )
            val reader = reader(book)
            reader.reading()
            val page = checkNotNull(reader.locatorAt(0.0))
            val quote = Locator.Text(before = "Call me ", highlight = "Ishmael", after = ". Some")

            assertEquals(6..12, reader.highlights.actions.lettersOf(page.copy(text = quote)))
            assertEquals(
                null,
                reader.highlights.actions.lettersOf(
                    page.copy(text = Locator.Text(highlight = "Queequeg"))
                ),
            )
        }

    @Test
    fun `a fixed-layout page is marked with its first words, read from the book`() = readingTest {
        val book =
            Samples.epub(
                File(folder.root, "Haruko.epub"),
                fixed = true,
                chapters =
                    listOf("<p>Call me Ishmael.  Some\nyears ago</p>", "<img src=\"a.png\"/>"),
            )
        val reader = reader(book)
        reader.reading()
        val page = checkNotNull(reader.locatorAt(0.0))
        val picture = checkNotNull(reader.locatorAt(0.99))

        for (marked in listOf(page, picture)) {
            reader.bookmarks.add(marked)
            // A picture has no words, and is known by its number.
            reader.bookmarks.describePage(marked)
        }

        val listed =
            reader.state.first {
                val bookmarks = (it as? ReaderUiState.Reading)?.bookmarks.orEmpty()
                bookmarks.size == 2 && bookmarks.first().excerpt.isNotEmpty()
            } as ReaderUiState.Reading
        assertEquals(
            listOf("Call me Ishmael. Some years ago", ""),
            listed.bookmarks.map { it.excerpt },
        )
    }

    @Test
    fun `words about to be noted show where they'll be listed`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()
        val words = checkNotNull(reader.locatorAt(0.0)).words("Ishmael", at = 0.5)

        val draft = checkNotNull(reader.highlights.draft(Selected(words, letters = null)))

        assertEquals("Ishmael", draft.words)
        assertEquals(HighlightColour.Seal, draft.colour)
        assertEquals(1 to "Loomings", draft.page to draft.chapter)
    }

    @Test
    fun `Back goes to where a jump started, whatever pages it passed`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()
        val start = checkNotNull(reader.locatorAt(0.0))
        reader.onLocation(start)

        reader.jumping()
        reader.onLocation(start.onPage(80))
        reader.onLocation(start.onPage(40))
        reader.arrived()
        reader.onLocation(start.onPage(44))

        assertEquals(1, reading(reader).jumps.latest?.fromPage)
        assertEquals(start, reader.back())
        assertNull(reading(reader).jumps.latest)
    }

    @Test
    fun `Back still goes back after Android stopped kendai in the background`() = readingTest {
        val book = Samples.epub(File(folder.root, "Moby-Dick.epub"))
        val savedState = SavedStateHandle()
        val reader = reader(book, savedState)
        reader.reading()
        val start = checkNotNull(reader.locatorAt(0.0))
        reader.onLocation(start)
        reader.jumping()
        reader.onLocation(start.onPage(40))
        reader.arrived()
        // Android stops kendai between the main thread's tasks, once the reader has caught up.
        runCurrent()

        // Only what was kept comes back.
        val kept = savedState.keys().associateWith { savedState.get<Any>(it) }
        val again = reader(book, SavedStateHandle(kept))
        again.reading()

        assertEquals(start, again.back())
    }

    @Test
    fun `reading on from where a jump landed forgets it`() = readingTest {
        val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
        reader.reading()
        val start = checkNotNull(reader.locatorAt(0.0))
        reader.onLocation(start)
        reader.jumping()
        reader.onLocation(start.onPage(40))
        reader.arrived()

        reader.onLocation(start.onPage(46))

        assertNull(reading(reader).jumps.latest)
        assertNull(reader.back())
    }

    @Test
    fun `a book that opens at its end offers to start again, until the reader moves`() =
        readingTest {
            val reader = reader(twoChapters())
            reader.reading()
            val start = checkNotNull(reader.locatorAt(0.0))
            // The reader counts the book's last screen as read to the end.
            val end = checkNotNull(reader.locatorAt(1.0)).at(1.0)

            reader.onLocation(end)
            assertTrue(reading(reader).startAgain)
            // The same place again, as when the device is turned.
            reader.onLocation(end)
            assertTrue(reading(reader).startAgain)

            // Starting again is a jump, which Back undoes, and then it's not offered again.
            reader.jumping()
            reader.onLocation(start)
            reader.arrived()
            assertFalse(reading(reader).startAgain)
            assertEquals(2, reading(reader).jumps.latest?.fromPage)
            assertEquals(end, reader.back())
            reader.onLocation(end)
            assertFalse(reading(reader).startAgain)
        }

    @Test
    fun `a book read further on another device offers to go there, till it's answered`() =
        readingTest {
            val book = twoChapters()
            val left = reader(book)
            left.reading()
            val start = checkNotNull(left.locatorAt(0.0))
            val end = checkNotNull(left.locatorAt(1.0))
            left.onLocation(start)
            readers.leave()
            savedSoon { places.of("fingerprint") != null }
            val tablet = UserDevice("Galaxy Tab", DeviceKind.Tablet)
            val elsewhere = MutableStateFlow<Elsewhere?>(null)
            val reader = reader(book, elsewhere = elsewhere)
            reader.reading()
            reader.onLocation(start)

            // What the sync the opening started brings in: the tablet's place, a minute from now.
            val later = System.currentTimeMillis() + 60_000
            elsewhere.value = Elsewhere(end.toJSON().toString(), later, tablet, alike = false)
            runCurrent()

            val further = checkNotNull(reading(reader).further)
            assertEquals(tablet, further.device)
            assertEquals(2 to 1, further.there to further.here)
            assertEquals(2, further.to.locations.position)
            reader.furtherOffer.answered()
            assertNull(reading(reader).further)
        }

    @Test
    fun `the last screen counts as the last page, with nothing left of its chapter`() =
        readingTest {
            val reader = reader(twoChapters())
            reader.reading()
            val total = reading(reader).whereabouts.pages
            // A last screen starting on the first page, as a short book's can.
            val last = checkNotNull(reader.locatorAt(0.0)).onPage(1).at(1.0)

            reader.onLocation(last)

            assertTrue(total > 1)
            assertEquals(total, reading(reader).whereabouts.page)
            assertEquals(0, reading(reader).whereabouts.minutesLeft)
        }

    @Test
    fun `a book read to its end while it's open doesn't offer to start again`() = readingTest {
        val reader = reader(twoChapters())
        reader.reading()

        reader.onLocation(checkNotNull(reader.locatorAt(0.0)))
        reader.onLocation(checkNotNull(reader.locatorAt(1.0)).at(1.0))

        assertFalse(reading(reader).startAgain)
    }

    @Test
    fun `a book scrolls if Settings says books do, unless it's been set otherwise`() = readingTest {
        settings.setScrolling(ReadingKind.Books, true)
        val book = Samples.epub(File(folder.root, "Moby-Dick.epub"))
        val reader = reader(book)
        assertEquals(true, (reader.reading().rendition as Rendition.Reflowed).scroll)

        reader.setScroll(false)

        savedSoon { places.scrollOf("fingerprint") == false }
        assertEquals(false, (reader(book).reading().rendition as Rendition.Reflowed).scroll)
    }

    @Test
    fun `the screen stays on and the volume keys turn pages as Settings says, even while open`() =
        readingTest {
            settings.setScreenOn(ReadingKind.Books, true)
            val reader = reader(Samples.epub(File(folder.root, "Moby-Dick.epub")))
            val reading = reader.reading()
            assertTrue(reading.screenOn)
            assertTrue(reading.volumeTurnsPages)

            settings.setScreenOn(ReadingKind.Books, false)
            settings.setVolumeTurnsPages(false)

            reader.state.first {
                it is ReaderUiState.Reading && !it.screenOn && !it.volumeTurnsPages
            }
        }

    /** A book of two chapters, so its end isn't its start. */
    private fun twoChapters() =
        Samples.epub(
            File(folder.root, "Moby-Dick.epub"),
            chapters = listOf("<p>Call me Ishmael.</p>", "<p>And I only am escaped.</p>"),
        )

    /** The [words] in this chapter, [at] their place in it, as a page says they're selected. */
    private fun Locator.words(words: String, at: Double) =
        copy(
            locations = Locator.Locations(progression = at),
            text = Locator.Text(highlight = words),
        )

    /** This place, on page [page] of the book. */
    private fun Locator.onPage(page: Int) = copy(locations = locations.copy(position = page))

    private fun reading(reader: ReaderViewModel) = reader.state.value as ReaderUiState.Reading

    /** This place, moved to [progression] of the way through the book. */
    private fun Locator.at(progression: Double) =
        copy(locations = locations.copy(totalProgression = progression))

    @Test
    fun `a book that can't be opened says why, by the library's title, naming its file`() =
        readingTest {
            val missing = reader(File(folder.root, "Gone.epub"), title = "Gone with the Wind")
            val notes = reader(Samples.text(File(folder.root, "Notes.docx"), "Starfall Tactics"))

            assertEquals(
                ReaderUiState.Failed(OpenFailure.Missing, "Gone with the Wind", "Gone.epub"),
                missing.state.first { it is ReaderUiState.Failed },
            )
            assertEquals(
                ReaderUiState.Failed(OpenFailure.NotYet, "Notes.docx", "Notes.docx"),
                notes.state.first { it is ReaderUiState.Failed },
            )
        }

    /** [epub] with its first chapter's bytes spoilt where they're kept, so it can't be read. */
    private fun spoilt(epub: File, chapter: String = FIRST_CHAPTER): File {
        val bytes = epub.readBytes()
        val name = chapter.toByteArray()
        // The chapter's local header: its signature, 26 bytes about it, its name, a field of
        // extras, then its deflated bytes.
        val header =
            (0..bytes.size - LOCAL_HEADER - name.size).first { at ->
                bytes.copyOfRange(at, at + LOCAL_SIGNATURE.size).contentEquals(LOCAL_SIGNATURE) &&
                    bytes
                        .copyOfRange(at + LOCAL_HEADER, at + LOCAL_HEADER + name.size)
                        .contentEquals(name)
            }
        val extras =
            (bytes[header + EXTRAS_LENGTH].toInt() and BYTE) or
                ((bytes[header + EXTRAS_LENGTH + 1].toInt() and BYTE) shl Byte.SIZE_BITS)
        val data = header + LOCAL_HEADER + name.size + extras
        // A first block of a kind deflated data doesn't have.
        bytes.fill(BYTE.toByte(), data, data + LOCAL_SIGNATURE.size)
        epub.writeBytes(bytes)
        return epub
    }

    /** [epub] without its first chapter, which its contents still list. */
    private fun withoutFirstChapter(epub: File): File {
        val kept =
            ZipFile(epub).use { zip ->
                zip.entries()
                    .toList()
                    .filter { it.name != FIRST_CHAPTER }
                    .map { it.name to zip.getInputStream(it).readBytes() }
            }
        ZipOutputStream(epub.outputStream()).use { zip ->
            for ((name, bytes) in kept) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return epub
    }

    private companion object {
        /** In tenths. */
        const val TENTHS = 10f

        /** How long Readium can take to make a page ready, on the screen, before it's late. */
        const val LATE_MILLIS = 30_000L
        const val MOMENT_MILLIS = 1_000L
        const val HALF_SECOND_MILLIS = 500L

        /** Where a sample EPUB keeps its first chapter, its second and its third. */
        const val FIRST_CHAPTER = "OEBPS/text.xhtml"
        const val SECOND_CHAPTER = "OEBPS/text2.xhtml"
        const val THIRD_CHAPTER = "OEBPS/text3.xhtml"

        /**
         * A ZIP file's local header: how it starts, how long it is, and where it says how long its
         * extras are.
         */
        val LOCAL_SIGNATURE = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        const val LOCAL_HEADER = 30
        const val EXTRAS_LENGTH = 28
        const val BYTE = 0xFF

        /** Less than the moment a move waits before it's saved. */
        const val BEFORE_SAVE_MILLIS = 500L
        const val LANDING_MILLIS = 100L
    }
}
