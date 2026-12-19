package io.github.frankgrobbelaar.kendai.places

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            marks.highlight("fingerprint", ishmael, HighlightColour.Seal, "Me", letters = 6..12)

            // Selected again, Readium quotes less of the text before them, and the page says
            // they're a little further on.
            val again =
                words(1, "Ishmael", 0.0101)
                    .copy(text = Locator.Text(before = "me ", highlight = "Ishmael"))
            marks.highlight("fingerprint", again, HighlightColour.Ochre, letters = 6..12)
            assertEquals(
                listOf(Highlight("mark-1", ishmael, HighlightColour.Ochre, "Me", 6..12)),
                marks.highlights("fingerprint").first(),
            )
            marks.highlight("fingerprint", again, HighlightColour.Ochre, "Him", letters = 6..12)
            assertEquals("Him", marks.highlights("fingerprint").first().single().note)
        }

    @Test
    fun `words within a highlight are that highlight`() = runTest {
        val sentence = words(1, "Call me Ishmael.", 0.01)
        marks.highlight("fingerprint", sentence, HighlightColour.Seal, "Me", letters = 0..13)

        marks.highlight(
            "fingerprint",
            words(1, "Ishmael", 0.012),
            HighlightColour.Sage,
            letters = 6..12,
        )

        assertEquals(
            listOf(Highlight("mark-1", sentence, HighlightColour.Sage, "Me", 0..13)),
            marks.highlights("fingerprint").first(),
        )
    }

    @Test
    fun `words overlapping a highlight, taking one in, or in another chapter, are their own`() =
        runTest {
            marks.highlight(
                "fingerprint",
                words(1, "Call me Ishmael", 0.01),
                HighlightColour.Seal,
                letters = 0..12,
            )

            marks.highlight(
                "fingerprint",
                words(1, "Ishmael. Some", 0.012),
                HighlightColour.Sage,
                letters = 6..17,
            )
            marks.highlight(
                "fingerprint",
                words(1, "Call me Ishmael. Some", 0.01),
                HighlightColour.Slate,
                letters = 0..17,
            )
            marks.highlight(
                "fingerprint",
                words(2, "Call me Ishmael", 0.5),
                HighlightColour.Ochre,
                letters = 0..12,
            )

            assertEquals(
                HighlightColour.entries.toSet(),
                marks.highlights("fingerprint").first().map { it.colour }.toSet(),
            )
        }

    @Test
    fun `the highlight around words is the one that fits them closest`() = runTest {
        // Words in the first chapter, found by their letters wherever they're quoted.
        val there = words(1, "me", 0.011)
        // Words in a highlight are that highlight, so the one taking in others comes after them.
        marks.highlight(
            "fingerprint",
            words(1, "Ishmael", 0.012),
            HighlightColour.Sage,
            letters = 6..12,
        )
        marks.highlight(
            "fingerprint",
            words(1, "Some years", 0.02),
            HighlightColour.Slate,
            letters = 14..22,
        )
        marks.highlight(
            "fingerprint",
            words(1, "Call me Ishmael. Some years ago", 0.01),
            HighlightColour.Seal,
            letters = 0..25,
        )
        marks.removeHighlight("mark-2")

        assertEquals("mark-1", marks.highlightAround("fingerprint", there, 8..10)?.id)
        assertEquals("mark-1", marks.highlightAround("fingerprint", there, 6..12)?.id)
        assertEquals("mark-3", marks.highlightAround("fingerprint", there, 15..20)?.id)
        assertEquals("mark-3", marks.highlightAround("fingerprint", there, 6..17)?.id)
        assertEquals(null, marks.highlightAround("fingerprint", there, 20..30))
        assertEquals(null, marks.highlightAround("another", there, 8..10))
    }

    /** The [words] on [page] of a PDF of ten pages, counting from 0. */
    private fun onPage(page: Int, words: String) =
        PagePlace(page)
            .toLocator(pages = 10, MediaType.PDF)
            .copy(text = Locator.Text(highlight = words))

    @Test
    fun `each of a PDF's pages is a chapter of its own, its letters counted from its top`() =
        runTest {
            marks.highlight(
                "fingerprint",
                onPage(2, "Ishmael"),
                HighlightColour.Seal,
                letters = 8..14,
            )
            // The same letters of the next page are other words.
            marks.highlight(
                "fingerprint",
                onPage(3, "garden"),
                HighlightColour.Sage,
                letters = 8..14,
            )
            // Words within a highlight on its page are that highlight.
            marks.highlight(
                "fingerprint",
                onPage(2, "shmae"),
                HighlightColour.Ochre,
                letters = 9..13,
            )

            assertEquals(
                listOf(HighlightColour.Ochre, HighlightColour.Sage),
                marks.highlights("fingerprint").first().map { it.colour },
            )
            assertEquals(
                "mark-2",
                marks.highlightAround("fingerprint", onPage(3, "ard"), 9..11)?.id,
            )
        }

    @Test
    fun `words whose letters aren't known are the same highlight only at the very same place`() =
        runTest {
            val ishmael = words(1, "Ishmael", 0.01)
            marks.highlight("fingerprint", ishmael, HighlightColour.Seal)

            marks.highlight("fingerprint", ishmael, HighlightColour.Ochre)
            marks.highlight("fingerprint", words(1, "Ishmael", 0.02), HighlightColour.Sage)

            assertEquals(
                listOf(HighlightColour.Ochre, HighlightColour.Sage),
                marks.highlights("fingerprint").first().map { it.colour },
            )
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
        marks.highlight("fingerprint", ishmael, HighlightColour.Seal, "The narrator")
        now = 2_000L
        marks.removeHighlight("mark-1")
        now = 3_000L

        marks.changeHighlight("mark-1", HighlightColour.Sage, "Too late")
        marks.removeHighlight("mark-1")

        val kept = database.marks().highlightList("fingerprint").single()
        assertEquals(true, kept.removed)
        assertEquals(1_000L to 2_000L, kept.madeAt to kept.changedAt)
        assertEquals(HighlightColour.Seal, kept.colour)
        // Without its words or note, which sync doesn't need.
        assertEquals("" to FORGOTTEN, kept.note to kept.locator)
        assertFalse(listOf("Call me", "Ishmael", "narrator").any { it in kept.toString() })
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
    fun `a cleaned-up book's marks go where their pages went, unless their pages went`() = runTest {
        fun page(number: Int, pages: Int = 3) = PagePlace(number).toLocator(pages, MediaType.PDF)
        marks.bookmark("original", page(0))
        marks.bookmark("original", page(2))
        val whale = page(2).copy(text = Locator.Text(highlight = "the whale"))
        marks.highlight("original", whale, HighlightColour.Sage)
        marks.highlight(
            "original",
            page(0).copy(text = Locator.Text(highlight = "Ishmael")),
            HighlightColour.Seal,
        )
        // The third page became the first of two, and the first was left out.
        val move =
            object : PlaceMove {
                override fun place(locator: Locator) =
                    if (locator.toPagePlace()?.page == 2) page(0, pages = 2) else null

                override fun highlight(locator: Locator) = place(locator)?.copy(text = locator.text)
            }

        marks.carryOver(from = "original", to = "cleaned", move = move)

        val bookmarks = marks.bookmarks("cleaned").first().map { it.locator }
        assertEquals(
            listOf(PagePlace(0) to 0.5),
            bookmarks.map { it.toPagePlace() to it.locations.totalProgression },
        )
        val highlight = database.marks().highlightList("cleaned").single()
        assertEquals("pages#page=1" to 0.5, highlight.chapter to highlight.progression)
        assertEquals(HighlightColour.Sage, highlight.colour)
    }

    @Test
    fun `a highlight moved into a chapter is kept by that chapter, with its letters there`() =
        runTest {
            val page = PagePlace(1).toLocator(3, MediaType.PDF)
            val words = Locator.Text(highlight = "the whale")
            marks.highlight("pdf", page.copy(text = words), HighlightColour.Sage, letters = 4..12)
            val move =
                object : PlaceMove {
                    override fun place(locator: Locator) = locator

                    override fun highlight(locator: Locator) = chapter(2, 0.4).copy(text = words)

                    override fun letters(locator: Locator, were: IntRange?) = 30..37
                }

            marks.carryOver(from = "pdf", to = "epub", move = move)

            val highlight = database.marks().highlightList("epub").single()
            assertEquals("OEBPS/ch2.xhtml", highlight.chapter)
            assertEquals(30 to 38, highlight.startsAt to highlight.endsAt)
            assertEquals(0.4, highlight.progression, 1e-9)
        }

    @Test
    fun `bookmarks that land on one place are one, keeping a name`() = runTest {
        fun page(number: Int) = PagePlace(number).toLocator(3, MediaType.PDF)
        marks.bookmark("original", page(1))
        marks.bookmark("original", page(2))
        val second =
            marks.bookmarks("original").first().single { it.locator.toPagePlace()?.page == 2 }
        marks.name(second.id, "Chapter Two")
        // Both pages became the cleaned-up book's first.
        val move =
            object : PlaceMove {
                override fun place(locator: Locator) = PagePlace(0).toLocator(2, MediaType.PDF)

                override fun highlight(locator: Locator) = place(locator)
            }

        marks.carryOver(from = "original", to = "cleaned", move = move)

        assertEquals(listOf("Chapter Two"), marks.bookmarks("cleaned").first().map { it.name })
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
                        chapter = "OEBPS/ch1.xhtml",
                        startsAt = null,
                        endsAt = null,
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
