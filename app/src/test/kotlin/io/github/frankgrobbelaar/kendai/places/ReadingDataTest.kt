package io.github.frankgrobbelaar.kendai.places

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReadingDataTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    private lateinit var database: LibraryDatabase
    private val openBooks = OpenBooks()
    private var ids = 0
    private var now = 1_000L

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .setQueryCoroutineContext(StandardTestDispatcher(main.dispatcher.scheduler))
                .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun TestScope.io() = StandardTestDispatcher(testScheduler)

    private fun TestScope.marks() =
        Marks(database.marks(), io = io(), clock = { now }, newId = { "mark-${++ids}" })

    private fun TestScope.places() = Places(database.places(), io = io(), clock = { now })

    private fun TestScope.states() = BookStates(database.states(), io = io(), clock = { now })

    private fun TestScope.readingData() =
        ReadingData(database.readingData(), openBooks, io = io(), clock = { now })

    /** The [words] [through] a book, in its chapter [number]. */
    private fun words(words: String, number: Int, through: Double) =
        Locator(
            href = Url("OEBPS/ch$number.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(progression = 0.5, totalProgression = through),
            text = Locator.Text(highlight = words),
        )

    /** Moby-Dick, read a quarter through: two highlights, one with a note, and a bookmark. */
    private suspend fun TestScope.readMobyDick() {
        val marks = marks()
        marks.highlight(MOBY, words("Call me Ishmael.", 1, 0.01), HighlightColour.Ochre, "Famous")
        marks.highlight(MOBY, words("Some years ago", 1, 0.02), HighlightColour.Sage)
        marks.bookmark(MOBY, words("", 41, 0.25))
        places().keep(MOBY, words("", 41, 0.25))
    }

    @Test
    fun `what reading has left of each book is counted, highlights taken away aside`() = runTest {
        readMobyDick()
        val marks = marks()
        marks.highlight(KOKORO, words("Sensei", 2, 0.1), HighlightColour.Seal)
        marks.removeHighlight("mark-4")
        places().keep(KOKORO, words("", 2, 0.1))
        // A note of nothing but spaces, as one synced from elsewhere might be, isn't a note.
        val blank =
            HighlightEntity(
                id = "blank",
                fingerprint = MANUAL,
                locator = words("Router settings", 1, 0.5).toJSON().toString(),
                chapter = "OEBPS/ch1.xhtml",
                startsAt = null,
                endsAt = null,
                progression = 0.5,
                colour = HighlightColour.Seal,
                note = "  ",
                madeAt = now,
                changedAt = now,
                removed = false,
            )
        database.marks().addHighlights(listOf(blank))

        val tallies = readingData().tallies.first()

        assertEquals(
            ReadingTally(MOBY, highlights = 2, notes = 1, bookmarks = 1, true),
            tallies[MOBY],
        )
        assertEquals(ReadingTally(KOKORO, 0, 0, 0, placed = true), tallies[KOKORO])
        assertEquals(ReadingTally(MANUAL, 1, notes = 0, 0, placed = false), tallies[MANUAL])
        assertEquals(setOf(MOBY, KOKORO, MANUAL), tallies.keys)
    }

    @Test
    fun `clearing forgets a book's place, status, bookmarks and highlights, and nothing else`() =
        runTest {
            readMobyDick()
            states().mark(listOf(MOBY), ReadingStatus.Finished)
            states().favour(listOf(MOBY), favourite = true)
            marks().highlight(KOKORO, words("Sensei", 2, 0.1), HighlightColour.Seal)
            places().keep(KOKORO, words("", 2, 0.1))
            now = 2_000L

            readingData().clear(listOf(MOBY))

            assertNull(places().of(MOBY))
            assertEquals(emptyList<Bookmark>(), marks().bookmarks(MOBY).first())
            assertEquals(emptyList<Highlight>(), marks().highlights(MOBY).first())
            assertEquals(setOf(KOKORO), readingData().tallies.first().keys)
            // Its highlights stay as taken away, for sync to take away elsewhere, but without their
            // words or notes.
            val taken = database.marks().highlightList(MOBY)
            assertEquals(2, taken.size)
            assertTrue(taken.all { it.removed && it.changedAt == 2_000L })
            assertEquals(List(2) { "" to FORGOTTEN }, taken.map { it.note to it.locator })
            assertTrue(taken.none { "Ishmael" in it.toString() || "Famous" in it.toString() })
            // New again, as its status marked by hand goes too, but still a favourite.
            assertEquals(0, rowsOf("statuses", MOBY))
            assertEquals(1, rowsOf("favourites", MOBY))
            // Another book keeps its own.
            assertNotNull(places().of(KOKORO))
            assertEquals(1, marks().highlights(KOKORO).first().size)
        }

    @Test
    fun `a book still open is cleared once its reader has kept its last place`() = runTest {
        readMobyDick()
        openBooks.opened(MOBY)

        val clearing = async { readingData().clear(listOf(MOBY)) }
        runCurrent()
        assertFalse(clearing.isCompleted)
        places().keep(MOBY, words("", 42, 0.26))
        openBooks.closed(MOBY)
        clearing.await()

        assertNull(places().of(MOBY))
    }

    @Test
    fun `the highlights exported are each book's in reading order, with their notes and pages`() =
        runTest {
            readMobyDick()
            val marks = marks()
            // Made last, but earliest in the book.
            marks.highlight(MOBY, words("Loomings", 1, 0.0), HighlightColour.Slate)
            // On one page, the one made first further down it.
            val page5 = PagePlace(page = 4).toLocator(pages = 10, MediaType.PDF)
            val save = page5.copy(text = Locator.Text(highlight = "Save"))
            marks.highlight(MANUAL, save, HighlightColour.Sage, letters = 40..43)
            now = 1_500L
            val settings = page5.copy(text = Locator.Text(highlight = "Router settings"))
            marks.highlight(MANUAL, settings, HighlightColour.Seal, "Reset first", letters = 0..14)
            places().keep(KOKORO, words("", 2, 0.1))

            val exported = readingData().highlights(listOf(MOBY, MANUAL, KOKORO))

            assertEquals(
                listOf(
                    ExportedHighlight("Loomings", note = "", page = null, progression = 0.0),
                    ExportedHighlight("Call me Ishmael.", "Famous", page = null, 0.01),
                    ExportedHighlight("Some years ago", note = "", page = null, 0.02),
                ),
                exported[MOBY],
            )
            assertEquals(
                listOf(
                    ExportedHighlight("Router settings", "Reset first", page = 5, 0.5),
                    ExportedHighlight("Save", note = "", page = 5, 0.5),
                ),
                exported[MANUAL],
            )
            // Nothing for a book without highlights.
            assertEquals(setOf(MOBY, MANUAL), exported.keys)
        }

    /** How many rows [table] has for the book with [fingerprint]. */
    private fun rowsOf(table: String, fingerprint: String): Int =
        database
            .query("SELECT COUNT(*) FROM $table WHERE fingerprint = ?", arrayOf(fingerprint))
            .use {
                it.moveToFirst()
                it.getInt(0)
            }

    private companion object {
        const val MOBY = "moby"
        const val KOKORO = "kokoro"
        const val MANUAL = "manual"
    }
}
