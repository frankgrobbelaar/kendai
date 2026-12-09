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

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        marks = Marks(database.marks(), clock = { 1_000L }, newId = { "bookmark-${++ids}" })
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
                Bookmark("bookmark-2", chapter(2, through = 0.02), excerpt = "", name = ""),
                Bookmark("bookmark-1", chapter(41, through = 0.35), "Call me Ishmael.", ""),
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
                listOf(Bookmark("bookmark-1", place, "Call me Ishmael.", name = "")),
                marks.bookmarks("fingerprint").first(),
            )
        }

    @Test
    fun `words read after the bookmark was taken away don't bring it back`() = runTest {
        val place = chapter(41, through = 0.35)
        marks.bookmark("fingerprint", place)
        marks.remove(listOf("bookmark-1"))

        marks.describe("fingerprint", place, "Call me Ishmael.")

        assertEquals(emptyList<Bookmark>(), marks.bookmarks("fingerprint").first())
    }

    @Test
    fun `a bookmark can be named, its name taken away, and removed`() = runTest {
        marks.bookmark("fingerprint", chapter(41, through = 0.35), "")

        marks.name("bookmark-1", "  The whale  ")
        assertEquals("The whale", marks.bookmarks("fingerprint").first().single().name)
        marks.name("bookmark-1", " ")
        assertEquals("", marks.bookmarks("fingerprint").first().single().name)
        marks.remove(listOf("bookmark-1"))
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
