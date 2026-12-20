@file:OptIn(ExperimentalReadiumApi::class, ExperimentalCoroutinesApi::class)

package io.github.frankgrobbelaar.kendai.ui

import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.savedSoon
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderUiState
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderViewModel
import io.github.frankgrobbelaar.kendai.ui.reader.Selected
import io.github.frankgrobbelaar.kendai.ui.reader.TextOnScreen
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner

/** Where the reader is in a book, as the bars and the footer say it. */
@RunWith(RobolectricTestRunner::class)
class ReaderWhereaboutsTest : ReaderTests() {
    /** A book whose one file holds two chapters, each where the contents point inside it. */
    private fun twoChapters(): File =
        Samples.epub(
            File(folder.root, "Moby-Dick.epub"),
            chapters =
                listOf(
                    "<h1 id='one'>Loomings</h1><p>Call me Ishmael.</p>" +
                        "<h1 id='two'>The Carpet-Bag</h1><p>I stuffed a shirt or two.</p>"
                ),
            contents = listOf("text.xhtml#one" to "Loomings", "text.xhtml#two" to "The Carpet-Bag"),
        )

    @Test
    fun `the chapter in the bars is the one the page says the screen has reached`() = readingTest {
        val reader = reader(twoChapters())
        reader.reading()
        reader.onLocation(checkNotNull(reader.locatorAt(0.0)))
        assertEquals("Loomings", reading(reader).whereabouts.chapter)

        // The page counts the letters: the second heading starts 22 in, of 55.
        reader.gauge.shown(
            TextOnScreen(0, first = 30, letters = 55, mapOf("one" to 0, "two" to 22))
        )

        assertEquals("The Carpet-Bag", reading(reader).whereabouts.chapter)
        assertEquals(1, reading(reader).whereabouts.contentsIndex)
    }

    /**
     * A book of one long chapter. Readium counts a chapter's pages from its size squeezed in the
     * book, so its words can't repeat.
     */
    private fun longChapter(): File {
        val words =
            Random(1).let { random ->
                List(2_000) { List(6) { 'a' + random.nextInt(26) }.joinToString("") }
            }
        return Samples.epub(
            File(folder.root, "Moby-Dick.epub"),
            chapters = listOf("<p>${words.joinToString(" ")}</p>"),
        )
    }

    /** Lays [reader]'s book out at its first page and the next, and times its third. */
    private fun ReaderViewModel.openedAt(start: Locator) {
        onLocation(start.onPage(1))
        onLocation(start.onPage(2))
        onLocation(start.onPage(3))
    }

    @Test
    fun `bookmarks, highlights and finds are listed in the chapter their words are in`() =
        readingTest {
            val reader = reader(twoChapters())
            reader.reading()
            val start = checkNotNull(reader.locatorAt(0.0))
            val shirt =
                Locator.Text(before = "I stuffed a ", highlight = "shirt", after = " or two.")

            // A bookmark where Readium's place is in the first chapter, but whose words, which it
            // starts with, are the second's.
            reader.bookmarks.add(start.at(progression = 0.1), "I stuffed a shirt or two.")
            marks.highlight("fingerprint", start.copy(text = shirt), HighlightColour.Sage, "")
            reader.search.start("stuffed")

            val listed =
                reader.state.first { state ->
                    val reading = state as? ReaderUiState.Reading
                    reading != null &&
                        reading.bookmarks.size == 1 &&
                        reading.highlights.orEmpty().size == 1 &&
                        reading.search.found.size == 1
                } as ReaderUiState.Reading
            assertEquals("The Carpet-Bag", listed.bookmarks.single().chapter)
            assertEquals("The Carpet-Bag", listed.highlights.orEmpty().single().chapter)
            assertEquals("The Carpet-Bag", listed.search.found.single().chapter)
        }

    /**
     * A book whose second file has what [opens] it, a chapter's number, before the place its line
     * in the contents points to.
     */
    private fun numbered(opens: String = "<p>Chapter 2</p>"): File =
        Samples.epub(
            File(folder.root, "Storm.epub"),
            chapters =
                listOf(
                    "<h1>The Calm</h1><p>All was still.</p>",
                    "$opens<h2 id='c2'>The Storm</h2><p>It was a dark night.</p>",
                ),
            contents = listOf("text.xhtml" to "The Calm", "text2.xhtml#c2" to "The Storm"),
        )

    /**
     * The chapters [reader]'s bookmark, highlight and find of "Chapter", at its second file's
     * start, are listed in, once the page has said the [screen] it shows, if it's given one.
     */
    private suspend fun ReaderViewModel.markedAtTheStart(
        screen: TextOnScreen? = null
    ): List<String?> {
        reading()
        screen?.let(gauge::shown)
        val start = checkNotNull(locatorAt(0.0))
        // The second file, next to the first.
        val second = checkNotNull(Url(start.href.toString().replace("text.xhtml", "text2.xhtml")))
        val opening = start.copy(href = second, locations = Locator.Locations(progression = 0.0))
        bookmarks.add(opening, "Chapter 2 The Storm It was a dark night.")
        this@ReaderWhereaboutsTest.marks.highlight(
            "fingerprint",
            opening.copy(text = Locator.Text(highlight = "Chapter 2", after = "The Storm")),
            HighlightColour.Sage,
            "",
        )
        search.start("Chapter")
        val listed =
            state.first { state ->
                val reading = state as? ReaderUiState.Reading
                reading != null &&
                    reading.bookmarks.size == 1 &&
                    reading.highlights.orEmpty().size == 1 &&
                    reading.search.found.size == 1
            } as ReaderUiState.Reading
        return listOf(
            listed.bookmarks.single().chapter,
            listed.highlights.orEmpty().single().chapter,
            listed.search.found.single().chapter,
        )
    }

    @Test
    fun `marks before a chapter's heading, on its file's first screen, are in that chapter`() =
        readingTest {
            assertEquals(List(3) { "The Storm" }, reader(numbered()).markedAtTheStart())
        }

    @Test
    fun `marks further before a chapter's heading than a screen are in the chapter before`() =
        readingTest {
            // The end of the chapter before, split from it by size, more than a screen long.
            val tail = List(200) { "Still" }.joinToString(" ")
            val reader = reader(numbered(opens = "<p>Chapter 2 $tail</p>"))

            assertEquals(List(3) { "The Calm" }, reader.markedAtTheStart())
        }

    @Test
    fun `a find before a chapter's heading is in the same chapter as a mark, counted in letters`() =
        readingTest {
            // Fewer letters before the heading than a phone's screen shows, though more than that
            // with the spaces between them.
            val tail = List(450) { "a" }.joinToString(" ")
            val reader = reader(numbered(opens = "<p>Chapter 2 $tail</p>"))

            assertEquals(List(3) { "The Storm" }, reader.markedAtTheStart())
        }

    @Test
    fun `on a screen that holds more, as a tablet's, marks further before a heading are in it`() =
        readingTest {
            val tail = List(200) { "Still" }.joinToString(" ")
            val reader = reader(numbered(opens = "<p>Chapter 2 $tail</p>"))
            // The page says a file's first screen shows 3,000 letters.
            val tablet = TextOnScreen(0, first = 0, letters = 5_000, emptyMap(), end = 3_000)

            assertEquals(List(3) { "The Storm" }, reader.markedAtTheStart(screen = tablet))
        }

    @Test
    fun `words just highlighted are in the chapter they're in at once, not the screen's`() =
        readingTest {
            val reader = reader(twoChapters())
            reader.reading()
            val start = checkNotNull(reader.locatorAt(0.0))
            reader.onLocation(start)
            // The screen starts in the first chapter and shows the start of the second, where the
            // page counts the letters "shirt" takes.
            reader.gauge.shown(
                TextOnScreen(0, first = 0, letters = 55, mapOf("one" to 0, "two" to 22), end = 55)
            )
            val shirt =
                Locator.Text(before = "I stuffed a ", highlight = "shirt", after = " or two.")

            val draft = reader.highlights.draft(Selected(start.copy(text = shirt), 44..48))

            assertEquals("Loomings", reading(reader).whereabouts.chapter)
            assertEquals("The Carpet-Bag", draft?.chapter)
        }

    @Test
    fun `the time left in a chapter comes at the reader's own pace, learned as they read`() =
        readingTest {
            var time = 0L
            val reader = reader(longChapter(), now = { time })
            val pages = reader.reading().whereabouts.pages
            val start = checkNotNull(reader.locatorAt(0.0))
            // At an average reader's 96 s a page, the rest of the chapter after its first page.
            reader.onLocation(start.onPage(1))
            assertTrue(pages > 8)
            assertEquals(ceil((pages - 1) * 1.6).toInt(), reading(reader).whereabouts.minutesLeft)

            // The page next to where the book opened, said at once, is where it's laid out, and
            // the next is where timing starts; the five after it are read at 120 s each.
            reader.onLocation(start.onPage(2))
            reader.onLocation(start.onPage(3))
            for (page in 4..8) {
                time += 120_000L
                reader.onLocation(start.onPage(page))
            }

            val learned = 96.0 + 24.0 * (1 - 0.9.pow(5))
            assertEquals(
                ceil((pages - 8) * learned / 60).toInt(),
                reading(reader).whereabouts.minutesLeft,
            )
            // Kept for the next book.
            savedSoon { settings.readingPace.first()?.let { abs(it - learned) < 1e-9 } == true }
        }

    @Test
    fun `time out of sight, a jump and going back from it don't teach the pace`() = readingTest {
        var time = 0L
        val reader = reader(longChapter(), now = { time })
        val pages = reader.reading().whereabouts.pages
        val start = checkNotNull(reader.locatorAt(0.0))
        fun left(page: Int, pace: Double) = ceil((pages - page) * pace / 60).toInt()
        reader.openedAt(start)

        time += 120_000L
        reader.onScreen(false)
        reader.onScreen(true)
        reader.onLocation(start.onPage(4))
        assertEquals(left(4, 96.0), reading(reader).whereabouts.minutesLeft)
        // A jump back a page, then Back to where it started, a page on.
        time += 120_000L
        reader.jumping()
        reader.onLocation(start.onPage(3))
        reader.arrived()
        time += 120_000L
        reader.onLocation(checkNotNull(reader.back()).onPage(4))
        assertEquals(left(4, 96.0), reading(reader).whereabouts.minutesLeft)

        // Reading on from there is timed.
        time += 120_000L
        reader.onLocation(start.onPage(5))
        assertEquals(left(5, 98.4), reading(reader).whereabouts.minutesLeft)
    }

    @Test
    fun `a fixed-layout book's pages don't teach the pace`() = readingTest {
        var time = 0L
        val book =
            Samples.epub(
                File(folder.root, "Haruko.epub"),
                fixed = true,
                chapters = List(8) { "<p>Page ${it + 1}</p>" },
            )
        val reader = reader(book, now = { time })
        reader.reading()
        val start = checkNotNull(reader.locatorAt(0.0))
        reader.openedAt(start)
        for (page in 4..8) {
            time += 120_000L
            reader.onLocation(start.onPage(page))
        }

        testScheduler.advanceUntilIdle()
        assertNull(settings.readingPace.first())
    }

    @Test
    fun `a page is learned into the pace kept, which another book open at once teaches too`() =
        readingTest {
            var time = 0L
            val reader = reader(longChapter(), now = { time })
            val pages = reader.reading().whereabouts.pages
            val start = checkNotNull(reader.locatorAt(0.0))
            reader.openedAt(start)

            // Another book, open at once, has taught the pace meanwhile.
            settings.updateReadingPace { 60.0 }
            time += 50_000L
            reader.onLocation(start.onPage(4))

            savedSoon { settings.readingPace.first()?.let { abs(it - 59.0) < 1e-9 } == true }
            // And the pace here follows it.
            reader.onLocation(start.onPage(4))
            assertEquals(
                ceil((pages - 4) * 59.0 / 60).toInt(),
                reading(reader).whereabouts.minutesLeft,
            )
        }
}
