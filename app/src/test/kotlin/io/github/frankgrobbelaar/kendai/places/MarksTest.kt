package io.github.frankgrobbelaar.kendai.places

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MarksTest {
    private lateinit var database: LibraryDatabase
    private lateinit var marks: Marks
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
                .build()
        marks = Marks(database.marks(), clock = { now }, newId = { "mark-${++ids}" })
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun chapter(number: Int, through: Double) =
        Locator(
            href = Url("OEBPS/ch$number.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(progression = 0.5, totalProgression = through),
        )

    @Test
    fun `a book's bookmarks are listed in reading order, wherever its file is`() = runTest {
        marks.bookmark("fingerprint", chapter(41, through = 0.35), "Call me Ishmael.")
        marks.bookmark("fingerprint", chapter(2, through = 0.02), "")
        marks.bookmark("another", chapter(1, through = 0.0), "")

        val bookmarks = marks.bookmarks("fingerprint").first()

        assertEquals(
            listOf(
                Bookmark("mark-2", chapter(2, through = 0.02), excerpt = "", name = ""),
                Bookmark("mark-1", chapter(41, through = 0.35), "Call me Ishmael.", ""),
            ),
            bookmarks,
        )
    }

    @Test
    fun `a place marked twice has one bookmark, given its first words once they're read`() =
        runTest {
            val place = chapter(41, through = 0.35)

            marks.bookmark("fingerprint", place)
            marks.bookmark("fingerprint", place)
            marks.describe("fingerprint", place, "Call me Ishmael.")
            marks.describe("fingerprint", place, "Some years ago")

            assertEquals(
                listOf(Bookmark("mark-1", place, "Call me Ishmael.", name = "")),
                marks.bookmarks("fingerprint").first(),
            )
        }

    @Test
    fun `words read after the bookmark was taken away don't bring it back`() = runTest {
        val place = chapter(41, through = 0.35)
        marks.bookmark("fingerprint", place)
        marks.remove(listOf("mark-1"))

        marks.describe("fingerprint", place, "Call me Ishmael.")

        assertEquals(emptyList<Bookmark>(), marks.bookmarks("fingerprint").first())
    }

    @Test
    fun `a bookmark can be named, its name taken away, and removed`() = runTest {
        marks.bookmark("fingerprint", chapter(41, through = 0.35), "")

        marks.name("mark-1", "  The whale  ")
        assertEquals("The whale", marks.bookmarks("fingerprint").first().single().name)
        marks.name("mark-1", " ")
        assertEquals("", marks.bookmarks("fingerprint").first().single().name)
        marks.remove(listOf("mark-1"))
        assertEquals(emptyList<Bookmark>(), marks.bookmarks("fingerprint").first())
    }

    @Test
    fun `a converted book is given its original's bookmarks, unless it has its own`() = runTest {
        marks.bookmark("original", chapter(41, through = 0.35), "")
        marks.bookmark("its own", chapter(2, through = 0.02), "")

        marks.carryOver(from = "original", to = "converted")
        marks.carryOver(from = "original", to = "its own")

        assertEquals(
            listOf(chapter(41, through = 0.35)),
            marks.bookmarks("converted").first().map { it.locator },
        )
        assertEquals(
            listOf(chapter(2, through = 0.02)),
            marks.bookmarks("its own").first().map { it.locator },
        )
        // The original keeps its own.
        assertEquals(1, marks.bookmarks("original").first().size)
    }

    /** The [words] in chapter [chapter], [through] the book. */
    private fun words(chapter: Int, words: String, through: Double) =
        chapter(chapter, through)
            .copy(text = Locator.Text(before = "Call me ", highlight = words, after = "."))

    @Test
    fun `a book's highlights are listed in reading order, each with its colour and note`() =
        runTest {
            marks.highlight("fingerprint", words(41, "the whale", 0.35), HighlightColour.Sage)
            marks.highlight("fingerprint", words(1, "Ishmael", 0.01), HighlightColour.Seal, " Me ")
            marks.highlight("another", words(1, "Ishmael", 0.01), HighlightColour.Slate)

            assertEquals(
                listOf(
                    Highlight("mark-2", words(1, "Ishmael", 0.01), HighlightColour.Seal, "Me"),
                    Highlight("mark-1", words(41, "the whale", 0.35), HighlightColour.Sage, ""),
                ),
                marks.highlights("fingerprint").first(),
            )
        }

    @Test
    fun `words highlighted again take the new colour, and keep their note unless given one`() =
        runTest {
            val ishmael = words(1, "Ishmael", 0.01)
            marks.highlight("fingerprint", ishmael, HighlightColour.Seal, "Me")

            marks.highlight("fingerprint", ishmael, HighlightColour.Ochre)
            assertEquals(
                listOf(Highlight("mark-1", ishmael, HighlightColour.Ochre, "Me")),
                marks.highlights("fingerprint").first(),
            )
            marks.highlight("fingerprint", ishmael, HighlightColour.Ochre, "Him")
            assertEquals("Him", marks.highlights("fingerprint").first().single().note)
        }

    @Test
    fun `a highlight can be recoloured, noted, its note taken away, and removed`() = runTest {
        marks.highlight("fingerprint", words(1, "Ishmael", 0.01), HighlightColour.Seal)

        marks.changeHighlight("mark-1", HighlightColour.Slate, "  The narrator  ")
        val changed = marks.highlights("fingerprint").first().single()
        assertEquals(HighlightColour.Slate to "The narrator", changed.colour to changed.note)
        marks.changeHighlight("mark-1", HighlightColour.Slate, " ")
        assertEquals("", marks.highlights("fingerprint").first().single().note)
        marks.removeHighlight("mark-1")
        assertEquals(emptyList<Highlight>(), marks.highlights("fingerprint").first())
    }

    @Test
    fun `a highlight taken away is remembered, with when, for sync, and stays away`() = runTest {
        val ishmael = words(1, "Ishmael", 0.01)
        marks.highlight("fingerprint", ishmael, HighlightColour.Seal)
        now = 2_000L
        marks.removeHighlight("mark-1")
        now = 3_000L

        marks.changeHighlight("mark-1", HighlightColour.Sage, "Too late")
        marks.removeHighlight("mark-1")

        val kept = database.marks().highlightList("fingerprint").single()
        assertEquals(true, kept.removed)
        assertEquals(1_000L to 2_000L, kept.madeAt to kept.changedAt)
        assertEquals(HighlightColour.Seal, kept.colour)
        // The same words highlighted again are a new highlight.
        marks.highlight("fingerprint", ishmael, HighlightColour.Sage)
        assertEquals(
            listOf(Highlight("mark-2", ishmael, HighlightColour.Sage, "")),
            marks.highlights("fingerprint").first(),
        )
    }

    @Test
    fun `a converted book is given its original's highlights, unless it has its own`() = runTest {
        marks.highlight("original", words(41, "the whale", 0.35), HighlightColour.Sage)
        marks.highlight("original", words(1, "Ishmael", 0.01), HighlightColour.Seal)
        marks.removeHighlight("mark-2")
        marks.highlight("its own", words(2, "Queequeg", 0.02), HighlightColour.Slate)

        marks.carryOver(from = "original", to = "converted")
        marks.carryOver(from = "original", to = "its own")

        // Those taken away stay behind.
        assertEquals(
            listOf(words(41, "the whale", 0.35)),
            marks.highlights("converted").first().map { it.locator },
        )
        assertEquals(
            listOf(words(2, "Queequeg", 0.02)),
            marks.highlights("its own").first().map { it.locator },
        )
    }

    @Test
    fun `a highlight whose place can't be read back isn't listed`() = runTest {
        database
            .marks()
            .addHighlights(
                listOf(
                    HighlightEntity(
                        id = "broken",
                        fingerprint = "fingerprint",
                        locator = "{not json",
                        progression = 0.0,
                        colour = HighlightColour.Seal,
                        note = "",
                        madeAt = 0,
                        changedAt = 0,
                        removed = false,
                    )
                )
            )

        assertEquals(emptyList<Highlight>(), marks.highlights("fingerprint").first())
    }

    @Test
    fun `a bookmark whose place can't be read back isn't listed`() = runTest {
        database
            .marks()
            .addBookmarks(
                listOf(BookmarkEntity("broken", "fingerprint", "{not json", 0.0, "", "", 0))
            )

        assertEquals(emptyList<Bookmark>(), marks.bookmarks("fingerprint").first())
    }
}
