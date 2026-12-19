package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.books.SectionsFrom
import io.github.frankgrobbelaar.kendai.books.hasWords
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.toGuidePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.ui.Readers
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchProgress
import io.github.frankgrobbelaar.kendai.ui.reader.excerptOf
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

// The test scheduler's runCurrent, to let the reader's main thread catch up.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class GuideViewModelTest {
    // The reader's coroutines take turns on the test's thread, as they do on a device's main
    // thread, while the guide is read on other threads.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var places: Places
    private lateinit var marks: Marks
    private val settings = KendaiSettings(MemoryStore())
    private val guides by lazy { Guides(File(folder.root, "guides")) }
    private val readers = Readers()
    private var opened = 0

    private val starfall = SampleGuides.starfall()
    private val lines = starfall.lines()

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

    private fun starfallFile() =
        SampleGuides.write(File(folder.root, "Starfall Tactics walkthrough.txt"), starfall)

    /** A guide of over 32,000 lines. */
    private fun longFile() =
        SampleGuides.write(
            File(folder.root, "Long walkthrough.txt"),
            SampleGuides.starfall(LONG_TURNS),
        )

    /** A guide of 200,000 lines, which takes a while to read through. */
    private fun hugeFile() =
        SampleGuides.write(
            File(folder.root, "Huge walkthrough.txt"),
            SampleGuides.starfall(100_000),
        )

    /**
     * A reader of [file], saving in the test's own scope, which the test waits for, keeping what it
     * keeps while Android stops kendai in [savedState], and telling [open] while it's open.
     */
    private fun TestScope.reader(
        file: File,
        savedState: SavedStateHandle = SavedStateHandle(),
        open: OpenBooks = OpenBooks(),
    ): GuideViewModel {
        val factory = viewModelFactory {
            initializer {
                GuideViewModel(
                    book =
                        ReadBook(fingerprint = "fingerprint", path = file.invariantSeparatorsPath),
                    guides = guides,
                    places = places,
                    marks = marks,
                    settings = settings,
                    einkScreen = false,
                    appScope = this@reader,
                    readAloud =
                        ReadAloud(RuntimeEnvironment.getApplication(), settings, this@reader),
                    savedState = savedState,
                    openBooks = open,
                )
            }
        }
        return readers.open("reader ${++opened}", factory, GuideViewModel::class)
    }

    private suspend fun GuideViewModel.reading() =
        state.first { it !is GuideUiState.Opening } as GuideUiState.Reading

    private val GuideViewModel.now
        get() = state.value as GuideUiState.Reading

    /** Whether a line is bookmarked, with its words, which follow once it's marked. */
    private fun GuideUiState.bookmarkedWithWords(): Boolean =
        (this as? GuideUiState.Reading)?.bookmarks?.singleOrNull()?.excerpt?.isNotEmpty() == true

    @Test
    fun `a guide opens at its first line, with its sections, keeping the screen on`() =
        readingTest {
            val reading = reader(starfallFile()).reading()

            assertEquals("Starfall Tactics walkthrough", reading.title)
            assertEquals(lines.size, reading.total)
            assertEquals(GuidePlace(line = 0), reading.start)
            assertEquals(0..0, reading.shown)
            assertEquals(SectionsFrom.Codes, reading.sectionsFrom)
            assertEquals(7, reading.sections.size)
            assertNull(reading.section)
            assertEquals(lines.first(), reading.lines.kept(0))
            assertTrue(reading.screenOn)
            assertTrue(reading.volumeTurnsPages)
        }

    @Test
    fun `the header follows the section and line at the top of the screen`() = readingTest {
        val reader = reader(starfallFile())
        reader.reading()
        val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")

        reader.onMove(GuidePlace(line = archive + 2), shown = archive + 2..archive + 31)

        assertEquals("WLK03", reader.now.section?.code)
        assertEquals(archive + 2, reader.now.line)
    }

    @Test
    fun `how far through the guide counts from the top line, all of it once the end shows`() =
        readingTest {
            val reader = reader(longFile())
            val total = reader.reading().total
            // The first screen is none of it, as on the boards line 1,482 of 9,610 is 15%.
            reader.onMove(GuidePlace(line = 0), shown = 0..40)
            assertEquals(0, reader.now.percent)
            val line = total * 1_481 / 9_610
            reader.onMove(GuidePlace(line), shown = line..line + 40)
            assertEquals(15, reader.now.percent)
            reader.onMove(GuidePlace(total - 41), shown = total - 41..total - 1)
            assertEquals(100, reader.now.percent)
        }

    @Test
    fun `a guide that opens at its end offers to start again, until the screen moves`() =
        readingTest {
            val reader = reader(longFile())
            val total = reader.reading().total
            val end = GuidePlace(total - 41)

            reader.onMove(end, shown = total - 41..total - 1)
            assertTrue(reader.now.startAgain)

            // Starting again is a jump, which Back undoes, and then it's not offered again.
            reader.jumped(GuidePlace(line = 0))
            reader.onMove(GuidePlace(line = 0), shown = 0..40)
            assertFalse(reader.now.startAgain)
            assertEquals(end, reader.back())
            reader.onMove(end, shown = total - 41..total - 1)
            assertFalse(reader.now.startAgain)
        }

    @Test
    fun `a guide marked finished offers to start again wherever it was left, until it's read on`() =
        readingTest {
            database.states().mark(listOf("fingerprint"), ReadingStatus.Finished, now = 1L)
            // On its first screen, there's nothing to start again.
            val atStart = reader(longFile())
            atStart.reading()
            atStart.onMove(GuidePlace(line = 0), shown = 0..40)
            assertFalse(atStart.now.startAgain)

            val reader = reader(longFile())
            reader.reading()
            reader.onMove(GuidePlace(line = 100), shown = 100..140)
            assertTrue(reader.now.startAgain)
            // Zoomed in, on the line it was on, it's still there.
            reader.onMove(GuidePlace(line = 100, size = 20f), shown = 100..120)
            assertTrue(reader.now.startAgain)

            // Screens on, the reader has read on, and it isn't offered again.
            reader.onMove(GuidePlace(line = 141), shown = 141..161)
            assertFalse(reader.now.startAgain)
            reader.onMove(GuidePlace(line = 100), shown = 100..140)
            assertFalse(reader.now.startAgain)
        }

    @Test
    fun `a status marked by hand holds while lines wrapped anew still show the place kept`() =
        readingTest {
            val reader = reader(longFile())
            reader.reading()
            reader.onMove(GuidePlace(line = 0), shown = 0..40)
            reader.onMove(GuidePlace(line = 100), shown = 100..140)
            savedSoon { places.of("fingerprint")?.toGuidePlace()?.line == 100 }
            database.states().mark(listOf("fingerprint"), ReadingStatus.Finished, now = 1L)

            // Zoomed out, the lines wrap anew, and the screen starts a line before, showing it.
            reader.onMove(GuidePlace(line = 99, size = 10f), shown = 99..160)
            savedSoon { places.of("fingerprint")?.toGuidePlace()?.line == 99 }
            assertEquals(ReadingStatus.Finished, database.places().marked("fingerprint"))

            reader.onMove(GuidePlace(line = 161, size = 10f), shown = 161..220)
            savedSoon { database.places().marked("fingerprint") == null }
        }

    @Test
    fun `leaving the guide saves where it was, and it opens there next time`() = readingTest {
        val file = starfallFile()
        val reader = reader(file)
        reader.reading()
        // Zoomed in, too: it opens as it was left.
        val place = GuidePlace(line = 120, down = 0.25f, size = 14f)

        reader.onMove(place, shown = 120..150)

        readers.leave()
        savedSoon { places.of("fingerprint") != null }
        val again = reader(file).reading()
        assertEquals(place, again.start)
        assertEquals(120..120, again.shown)
    }

    @Test
    fun `the guide is open, to Clear reading data and jobs, until its last place is saved`() =
        readingTest {
            val open = OpenBooks()
            val reader = reader(starfallFile(), open = open)
            reader.reading()
            reader.onMove(GuidePlace(line = 120), shown = 120..150)

            assertEquals(mapOf("fingerprint" to 1), open.open.value)
            readers.leave()
            savedSoon { open.open.value.isEmpty() }
            // Closed only once its last place was saved.
            assertEquals(120, places.of("fingerprint")?.toGuidePlace()?.line)
        }

    @Test
    fun `a guide that's got shorter since opens at its last line, not past its end`() =
        readingTest {
            places.keep("fingerprint", GuidePlace(line = 5_000).toLocator(lines = 9_000))
            val letter = SampleGuides.write(File(folder.root, "Letter.txt"), SampleGuides.letter)

            val reading = reader(letter).reading()

            assertEquals(GuidePlace(line = reading.total - 1), reading.start)
        }

    @Test
    fun `the line at the top of the screen can be bookmarked, known by its words`() = readingTest {
        val reader = reader(starfallFile())
        reader.reading()
        val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")
        reader.onMove(GuidePlace(line = archive), shown = archive..archive + 3)

        reader.bookmark()

        val marked = reader.state.first { it.bookmarkedWithWords() }
        val bookmark = (marked as GuideUiState.Reading).bookmarks.single()
        assertEquals(archive + 1, bookmark.page)
        assertEquals("The Sunken Archive", bookmark.chapter)
        assertTrue(bookmark.countsLines)
        // The rule under the heading isn't words.
        assertEquals(
            "[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE From the docks, head north past the " +
                "lantern posts. The archive door opens",
            bookmark.excerpt,
        )
        assertEquals(listOf(bookmark.id), marked.here)
    }

    @Test
    fun `a line bookmarked as the guide is left at once is still marked`() = readingTest {
        val reader = reader(starfallFile())
        reader.reading()
        val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")
        reader.onMove(GuidePlace(line = archive), shown = archive..archive + 3)

        reader.bookmark()
        readers.leave()

        val marked = marks.bookmarks("fingerprint").first { it.isNotEmpty() }
        assertEquals(archive, marked.single().locator.toGuidePlace()?.line)
    }

    @Test
    fun `a line bookmarked where its lines have been let go is still known by its words`() =
        readingTest {
            val reader = reader(longFile())
            reader.reading()
            // Far from the lines read as the guide opened, so they aren't kept.
            val long = SampleGuides.starfall(LONG_TURNS).lines()
            val far = (FAR_LINE until long.size).first { hasWords(long[it]) }
            reader.onMove(GuidePlace(line = far), shown = far..far + 3)

            reader.bookmark()

            val marked = reader.state.first { it.bookmarkedWithWords() }
            assertEquals(
                excerptOf(long.subList(far, far + 4).filter(::hasWords).joinToString(" ")),
                (marked as GuideUiState.Reading).bookmarks.single().excerpt,
            )
        }

    @Test
    fun `a find on the line at the top can be gone back from, as it goes down or across that line`() =
        readingTest {
            val reader = reader(starfallFile())
            reader.reading()
            val from = GuidePlace(line = 10, size = 20f)
            reader.onMove(from, shown = 10..19)

            // Across the line, zoomed in.
            reader.jumped(GuidePlace(line = 10, across = 30f))
            assertEquals(from, reader.now.jumps.latest?.from)
            assertEquals(from, reader.back())

            // Down a line that wraps onto many rows.
            reader.onMove(from, shown = 10..19)
            reader.jumped(GuidePlace(line = 10, down = 12f))
            assertEquals(from, reader.now.jumps.latest?.from)
        }

    @Test
    fun `Back goes to where a jump started, until the reader reads on from where it landed`() =
        readingTest {
            val reader = reader(starfallFile())
            reader.reading()
            val from = GuidePlace(line = 10, down = 0.5f)
            reader.onMove(from, shown = 10..19)

            // A jump to the line at the top of the screen goes nowhere.
            reader.jumped(GuidePlace(line = 10))
            assertNull(reader.now.jumps.latest)

            reader.jumped(GuidePlace(line = 150))
            reader.onMove(GuidePlace(line = 150), shown = 150..159)
            assertEquals(from, reader.now.jumps.latest?.from)
            assertEquals(from, reader.back())
            assertNull(reader.back())

            reader.onMove(from, shown = 10..19)
            reader.jumped(GuidePlace(line = 150))
            reader.onMove(GuidePlace(line = 150), shown = 150..159)
            reader.onMove(GuidePlace(line = 80), shown = 80..89)
            assertNull(reader.now.jumps.latest)
        }

    @Test
    fun `Back is still there when the screen shows a line more after a jump`() = readingTest {
        val reader = reader(longFile())
        reader.reading()
        val from = GuidePlace(line = 100)
        reader.onMove(from, shown = 100 until 159)
        reader.jumped(GuidePlace(line = 30_000))

        // The bar hides, and the screen shows 60 lines instead of 59.
        reader.onMove(GuidePlace(line = 30_000), shown = 30_000 until 30_060)

        assertEquals(from, reader.now.jumps.latest?.from)
    }

    @Test
    fun `Back is still there as the phone turns or the window is split after a jump`() =
        readingTest {
            val reader = reader(longFile())
            reader.reading()
            val from = GuidePlace(line = 10)
            for ((to, after) in listOf(120 to 10, 300 to 24)) {
                reader.onMove(from, shown = 10 until 70)
                reader.jumped(GuidePlace(line = to))

                reader.onMove(GuidePlace(line = to), shown = to until to + after)

                assertEquals(from, reader.now.jumps.latest?.from)
                reader.back()
            }
        }

    @Test
    fun `Back is forgotten five screens on from a jump, as long as the screens were then`() =
        readingTest {
            val reader = reader(longFile())
            reader.reading()
            val from = GuidePlace(line = 10)
            reader.onMove(from, shown = 10 until 70)
            reader.jumped(GuidePlace(line = 1_000))

            // The phone turns: the screens are shorter, but the jump still counts 60 lines a
            // screen.
            reader.onMove(GuidePlace(line = 1_300), shown = 1_300 until 1_310)
            assertEquals(from, reader.now.jumps.latest?.from)
            reader.onMove(GuidePlace(line = 1_301), shown = 1_301 until 1_311)
            assertNull(reader.now.jumps.latest)
        }

    @Test
    fun `Back still goes back after Android stopped kendai in the background`() = readingTest {
        val file = starfallFile()
        val savedState = SavedStateHandle()
        val reader = reader(file, savedState)
        reader.reading()
        val from = GuidePlace(line = 10, down = 0.5f)
        reader.onMove(from, shown = 10..19)
        reader.jumped(GuidePlace(line = 150))
        // Android stops kendai between the main thread's tasks, once the reader has caught up.
        runCurrent()

        // Only what was kept comes back.
        val kept = savedState.keys().associateWith { savedState.get<Any>(it) }
        val again = reader(file, SavedStateHandle(kept))
        again.reading()

        assertEquals(from, again.back())
    }

    @Test
    fun `a search lists each find with its section and line, as it's found`() = readingTest {
        val reader = reader(starfallFile())
        reader.reading()

        reader.search.start("tide key")

        val done =
            reader.state.first {
                (it as? GuideUiState.Reading)?.search?.progress == SearchProgress.Done
            } as GuideUiState.Reading
        val found = done.search.found
        assertEquals(
            listOf("The Sunken Archive", "The Sunken Archive", "Glass Marshes", "Items"),
            found.map { it.chapter },
        )
        assertEquals(lines.indexOf(" last. Inside, take the Tide Key from the") + 1, found[0].page)
        assertEquals(found.size, found.map { it.key }.toSet().size)
    }

    @Test
    fun `while a guide is first read through, it has its title and says how far it's got`() =
        readingTest {
            val reader = reader(hugeFile())

            assertEquals("Huge walkthrough", (reader.state.value as GuideUiState.Opening).title)
            val opening = reader.state.first { it !is GuideUiState.Opening || (it.done ?: 0f) > 0f }
            assertTrue(checkNotNull((opening as GuideUiState.Opening).done) < 1f)
            // What it reads is kept, so it's only this once.
            assertTrue(opening.keeping)
        }

    @Test
    fun `a guide whose index can't be kept isn't said to be read through only this once`() =
        readingTest {
            // Where indexes are kept can't be written to.
            File(folder.root, "guides").writeText("Not a folder")
            val reader = reader(hugeFile())

            val opening = reader.state.first { it !is GuideUiState.Opening || it.done != null }

            assertFalse((opening as GuideUiState.Opening).keeping)
        }

    @Test
    fun `once an index can't be kept, none is said to be read through only this once until one is`() =
        readingTest {
            val starfall = starfallFile()
            val huge = hugeFile()
            // Where an index is written first is taken, as it can't be with no room left.
            val taken = File(folder.root, "guides/fingerprint.index.part").apply { mkdirs() }
            File(taken, "in the way").writeText("")
            reader(starfall).reading()

            assertFalse(keepingOf(huge))

            taken.deleteRecursively()
            reader(starfall).reading()
            assertTrue(keepingOf(huge))
        }

    /** Whether [file] is said to be read through only this once as it is, once it's open. */
    private suspend fun TestScope.keepingOf(file: File): Boolean {
        val reader = reader(file)
        val opening = reader.state.first { it !is GuideUiState.Opening || it.done != null }
        reader.reading()
        return (opening as GuideUiState.Opening).keeping
    }

    @Test
    fun `leaving a guide while it's first read through stops the reading, which keeps nothing`() =
        readingTest {
            val reader = reader(hugeFile())
            reader.state.first { it !is GuideUiState.Opening || (it.done ?: 0f) > 0f }

            readers.leave()

            assertFalse(File(folder.root, "guides/fingerprint.index").exists())
        }

    @Test
    fun `a search through a long guide says how far it's got as it goes`() = readingTest {
        val reader = reader(longFile())
        reader.reading()
        val progress = mutableListOf<SearchProgress>()
        val watching = backgroundScope.launch {
            reader.state.collect {
                (it as? GuideUiState.Reading)?.search?.progress?.let(progress::add)
            }
        }

        reader.search.start("tide key")
        reader.state.first {
            (it as? GuideUiState.Reading)?.search?.progress == SearchProgress.Done
        }
        watching.cancel()

        val along = progress.filterIsInstance<SearchProgress.Searching>().map { it.done }
        assertTrue(along.count { it > 0f && it < 1f } >= 3)
    }

    @Test
    fun `the screen stays on for guides, and the volume keys turn a screen, as Settings says`() =
        readingTest {
            val reader = reader(starfallFile())
            reader.reading()

            settings.setScreenOn(ReadingKind.Guides, false)
            settings.setVolumeTurnsPages(false)

            val changed =
                reader.state.first { it is GuideUiState.Reading && !it.volumeTurnsPages }
                    as GuideUiState.Reading
            assertFalse(changed.screenOn)
        }

    @Test
    fun `a guide that can't be opened says why, under its title`() = readingTest {
        val binary =
            File(folder.root, "Binary.txt").apply {
                writeBytes(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0))
            }

        assertEquals(
            GuideUiState.Failed(OpenFailure.Missing, "Gone"),
            reader(File(folder.root, "Gone.txt")).state.first { it is GuideUiState.Failed },
        )
        assertEquals(
            GuideUiState.Failed(OpenFailure.Damaged, "Binary"),
            reader(binary).state.first { it is GuideUiState.Failed },
        )
    }

    @Test
    fun `a guide whose index can't be kept, as with no room left for it, opens all the same`() =
        readingTest {
            // Where indexes are kept can't be written to.
            File(folder.root, "guides").writeText("Not a folder")

            val reading = reader(starfallFile()).reading()

            assertEquals(lines.size, reading.total)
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

        /** How many times [longFile] goes round Starfall, and a line far into it. */
        const val LONG_TURNS = 16_000
        const val FAR_LINE = 1_000
    }
}
