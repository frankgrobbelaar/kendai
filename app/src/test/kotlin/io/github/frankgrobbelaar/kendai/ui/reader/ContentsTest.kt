package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Href
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContentsTest {
    private fun url(href: String) = Url(href)!!

    private fun link(href: String, title: String? = null, children: List<Link> = emptyList()) =
        Link(href = Href(url(href)), title = title, children = children)

    private fun pagesOf(href: String, count: Int) =
        List(count) { Locator(href = url(href), mediaType = MediaType.XHTML) }

    // Three resources: a cover page, then two chapters of 3 and 4 pages.
    private val readingOrder = listOf(link("cover.xhtml"), link("ch1.xhtml"), link("ch2.xhtml"))
    private val pages =
        Pages(listOf(pagesOf("cover.xhtml", 1), pagesOf("ch1.xhtml", 3), pagesOf("ch2.xhtml", 4)))

    @Test
    fun `pages are counted from 1, across the book's resources`() {
        assertEquals(8, pages.total)
        assertEquals(1, pages.startOf(0))
        assertEquals(2, pages.startOf(1))
        assertEquals(5, pages.startOf(2))
        assertEquals(9, pages.endOf(2))
    }

    @Test
    fun `a place in a resource is on the page that far through it`() {
        assertEquals(2, pages.pageIn(1, 0.0))
        assertEquals(3, pages.pageIn(1, 0.5))
        assertEquals(4, pages.pageIn(1, 1.0))
        // No sum through the book on the way: 4 of 8 pages is exactly the fifth's start.
        assertEquals(5, pages.pageIn(2, 0.0))
        assertEquals(8, pages.pageIn(2, 0.99))
    }

    @Test
    fun `a sentence read aloud, which doesn't say its page, is on the page that far through`() {
        val resources = readingOrder.map { it.url() }
        fun at(href: String, progression: Double?, position: Int? = null, through: Double? = null) =
            Locator(
                href = url(href),
                mediaType = MediaType.XHTML,
                locations =
                    Locator.Locations(
                        progression = progression,
                        position = position,
                        totalProgression = through,
                    ),
            )

        val sentence = at("ch1.xhtml#s12", progression = 0.5)
        assertEquals(3, pages.pageOf(sentence, resources))
        assertEquals(3, pages.paged(sentence, resources).locations.position)
        assertEquals("ch1.xhtml#s12", pages.paged(sentence, resources).href.toString())
        // The page a place says, and the last screen, are as the reader shows them.
        assertEquals(6, pages.pageOf(at("ch2.xhtml", 0.5, position = 6), resources))
        assertEquals(8, pages.pageOf(at("ch2.xhtml", 0.5, position = 6, through = 1.0), resources))
        // A fixed-layout page is a resource of one page.
        assertEquals(1, pages.pageOf(at("cover.xhtml", 0.7), resources))
        // Nor in the book, nor anywhere in a resource, no page can be told.
        assertNull(pages.pageOf(at("notes.xhtml", 0.5), resources))
        assertNull(pages.pageOf(at("ch1.xhtml", null), resources))
        assertNull(pages.paged(at("ch1.xhtml", null), resources).locations.position)
    }

    @Test
    fun `a place in a resource is as far through the book as it is through the resource's pages`() {
        // Halfway through the first chapter's 3 pages is 1.5 pages after the cover's 1: 2.5 of 8.
        assertEquals(2.5 / 8, pages.progressionOf(1, 0.5), 0.0)
        assertEquals(0.0, pages.progressionOf(0, 0.0), 0.0)
        assertEquals(1.0, pages.progressionOf(2, 1.0), 0.0)
    }

    @Test
    fun `a spot in the book is the page that starts there`() {
        assertEquals(url("cover.xhtml"), pages.locatorAt(0.0)?.href)
        assertEquals(url("ch1.xhtml"), pages.locatorAt(0.3)?.href)
        assertEquals(url("ch2.xhtml"), pages.locatorAt(1.0)?.href)
        assertNull(Pages(emptyList()).locatorAt(0.5))
    }

    @Test
    fun `a place in the book stays, and one kept in another opens as far through this one`() {
        val resources = readingOrder.map { it.url() }
        val inBook = Locator(href = url("ch2.xhtml"), mediaType = MediaType.XHTML)
        // The place a PDF was left at, on the 5th of its 10 pages, which starts 0.4 of the way in.
        val pdf = PagePlace(page = 4).toLocator(pages = 10, MediaType.PDF)

        assertEquals(inBook, pages.placeOf(inBook, resources))
        // 0.4 of 8 pages is 3.2 pages in: on page 4, the first chapter's last.
        assertEquals(url("ch1.xhtml"), pages.placeOf(pdf, resources)?.href)
        assertNull(pages.placeOf(Locator(url("gone.xhtml"), MediaType.XHTML), resources))
    }

    @Test
    fun `dragging through the book names the page it would go to`() {
        assertEquals(1, pageAt(0.0, 8))
        // 0.3 of 8 pages is 2.4 pages in: on page 3, where locatorAt goes.
        assertEquals(3, pageAt(0.3, 8))
        assertEquals(8, pageAt(1.0, 8))
        assertEquals(1, pageAt(0.5, 1))
    }

    @Test
    fun `the contents keep their depth, and lines without a title or a resource are left out`() {
        val toc =
            listOf(
                link("cover.xhtml"),
                link(
                    "ch1.xhtml",
                    "Chapter 1",
                    children = listOf(link("ch1.xhtml#scene-2", "A second scene")),
                ),
                link("missing.xhtml", "Not in the book"),
                link("ch2.xhtml", "Chapter 2"),
            )

        val contents = contentsOf(toc, readingOrder, pages)

        assertEquals(
            listOf(
                ContentsItem("Chapter 1", 0, 2, url("ch1.xhtml"), 1),
                ContentsItem("A second scene", 1, 2, url("ch1.xhtml#scene-2"), 1),
                ContentsItem("Chapter 2", 0, 5, url("ch2.xhtml"), 2),
            ),
            contents,
        )
    }

    @Test
    fun `where you are says the chapter and about how long it has left`() {
        val contents =
            contentsOf(
                listOf(link("ch1.xhtml", "Chapter 1"), link("ch2.xhtml", "Chapter 2")),
                readingOrder,
                pages,
            )

        val inChapter2 = whereaboutsOf(6, resource = 2, progression = 0.7, contents, pages)

        assertEquals("Chapter 2", inChapter2.chapter)
        assertEquals(1, inChapter2.contentsIndex)
        assertEquals(8, inChapter2.pages)
        assertEquals(70, inChapter2.percent)
        // Pages 7 and 8 are left after page 6, at an average reader's 1.6 minutes a page.
        assertEquals(4, inChapter2.minutesLeft)
    }

    @Test
    fun `a file with a chapter and its scenes is in the chapter, and so is the file after it`() {
        val contents =
            contentsOf(
                listOf(
                    link("ch1.xhtml", "Part One"),
                    link("ch1.xhtml", "Chapter 1"),
                    link("ch1.xhtml#scene-2", "A second scene"),
                ),
                readingOrder,
                pages,
            )

        // Where the scene starts isn't known, so all of the file is in the chapter at its start.
        assertEquals("Chapter 1", whereaboutsOf(4, resource = 1, 0.4, contents, pages).chapter)
        // The next file has no lines, so it's after the scene, wherever that started.
        assertEquals(
            "A second scene",
            whereaboutsOf(6, resource = 2, 0.6, contents, pages).chapter,
        )
    }

    @Test
    fun `a file whose lines all have fragments is in its first one`() {
        val contents =
            contentsOf(
                listOf(link("ch1.xhtml#one", "Chapter 1"), link("ch1.xhtml#two", "Chapter 2")),
                readingOrder,
                pages,
            )

        assertEquals("Chapter 1", whereaboutsOf(3, resource = 1, 0.3, contents, pages).chapter)
    }

    @Test
    fun `before the first chapter there's no chapter, and the last page has none left`() {
        val contents = contentsOf(listOf(link("ch1.xhtml", "Chapter 1")), readingOrder, pages)

        assertNull(whereaboutsOf(1, resource = 0, progression = 0.0, contents, pages).chapter)
        assertEquals(
            0,
            whereaboutsOf(4, resource = 1, progression = 0.4, contents, pages).minutesLeft,
        )
    }

    // A file of 20 pages and 20,000 letters holding two chapters, then a file of 10 pages.
    private val long = Pages(listOf(pagesOf("ch1.xhtml", 20), pagesOf("ch2.xhtml", 10)))
    private val twoInOne =
        contentsOf(
            listOf(
                link("ch1.xhtml#one", "Chapter 1"),
                link("ch1.xhtml#two", "Chapter 2"),
                link("ch2.xhtml", "Chapter 3"),
            ),
            listOf(link("ch1.xhtml"), link("ch2.xhtml")),
            long,
        )

    /** The screen [first] letters into the long file, whose chapters start where [places] say. */
    private fun screenAt(
        first: Int,
        places: Map<String, Int> = mapOf("one" to 0, "two" to 10_000),
    ) = TextOnScreen(resource = 0, first = first, letters = 20_000, places = places)

    @Test
    fun `a file holding several chapters is in the one the screen has reached`() {
        val atStart = whereaboutsOf(1, 0, 0.0, twoInOne, long, text = screenAt(first = 0))
        val further = whereaboutsOf(13, 0, 0.4, twoInOne, long, text = screenAt(first = 12_000))
        val turnedTo = whereaboutsOf(11, 0, 0.3, twoInOne, long, text = screenAt(first = 10_000))

        assertEquals("Chapter 1", atStart.chapter)
        // Its time left runs to where Chapter 2 starts, ten pages in: nine pages after this one.
        assertEquals(15, atStart.minutesLeft)
        assertEquals("Chapter 2", further.chapter)
        assertEquals(1, further.contentsIndex)
        // 12,000 letters in is the start of page 13: seven pages are left after it, to the end.
        assertEquals(12, further.minutesLeft)
        // A chapter starting at the top of the screen is the one it's in.
        assertEquals("Chapter 2", turnedTo.chapter)
    }

    @Test
    fun `until the page says where, a file holding several chapters is in its first, to its end`() {
        val unknown = whereaboutsOf(13, 0, 0.4, twoInOne, long)
        // Another file's text says nothing of this one's, nor does text without its places.
        val elsewhere =
            whereaboutsOf(13, 0, 0.4, twoInOne, long, text = screenAt(12_000).copy(resource = 1))
        val placeless = whereaboutsOf(13, 0, 0.4, twoInOne, long, text = screenAt(12_000, mapOf()))

        assertEquals("Chapter 1", unknown.chapter)
        assertEquals(12, unknown.minutesLeft)
        assertEquals(unknown, elsewhere)
        assertEquals(unknown, placeless)
    }

    @Test
    fun `before its first chapter a file is in the one before, and a place not found is skipped`() {
        // Chapter 1 starts on the file's second screen, as a chapter split across files by size
        // goes on from the one before.
        val before =
            whereaboutsOf(1, 0, 0.0, twoInOne, long, text = screenAt(0, mapOf("one" to 1_500)))
        val missing =
            whereaboutsOf(13, 0, 0.4, twoInOne, long, text = screenAt(12_000, mapOf("one" to 0)))

        // No file comes before this one, so it's in no chapter.
        assertNull(before.chapter)
        assertEquals("Chapter 1", missing.chapter)
        // Where Chapter 2 starts isn't known, so the time left runs to the file's end.
        assertEquals(12, missing.minutesLeft)
    }

    private val voice = VoiceChoice("en-x-test-local", Locale.US, number = 1)

    /** The voice reading the book aloud, [playing] or paused, skipped [skips] times. */
    private fun speech(playing: Boolean, skips: Int = 0) =
        SpeechState(
            playing = playing,
            sentence = Locator(href = url("ch1.xhtml"), mediaType = MediaType.XHTML),
            voice = voice,
            speed = 1.0,
            minutesLeft = null,
            voices = listOf(voice),
            language = Locale.US,
            failed = false,
            skips = skips,
        )

    @Test
    fun `pages the voice turns aren't timed, but those the reader turns while it's paused are`() {
        var time = 0L
        var kept: Double? = null
        val gauge =
            WhereaboutsGauge(now = { time }, keep = { learning -> kept = learning(kept) }) {}
        gauge.on(10, Move.Moved, speech(playing = true))
        time += 120_000L
        gauge.on(11, Move.Moved, speech(playing = true))
        assertNull(kept)

        // Paused, the reader reads on by themselves, timed from the page they turn to.
        gauge.on(12, Move.Moved, speech(playing = false))
        time += 120_000L
        gauge.on(13, Move.Moved, speech(playing = false))
        val learned = Pace.learnedFrom(kept = null, seconds = 120.0)
        assertEquals(learned, kept)

        // Skipped while it's paused, the voice turns the page, and the next is timed afresh.
        time += 120_000L
        gauge.on(14, Move.Moved, speech(playing = false, skips = 1))
        time += 120_000L
        gauge.on(15, Move.Moved, speech(playing = false, skips = 1))
        assertEquals(learned, kept)
        time += 120_000L
        gauge.on(16, Move.Moved, speech(playing = false, skips = 1))
        assertEquals(Pace.learnedFrom(learned, seconds = 120.0), kept)
    }

    @Test
    fun `a file's first screen is in its first chapter, if that starts on it after its number`() {
        val contents =
            contentsOf(
                listOf(
                    link("ch1.xhtml", "Chapter 10"),
                    link("ch2.xhtml#t", "The Storm"),
                    link("ch2.xhtml#s", "A Scene"),
                ),
                readingOrder,
                pages,
            )
        // "11", then the heading The Storm starts, two letters in, on the screen.
        val first =
            TextOnScreen(2, first = 0, letters = 4_000, mapOf("t" to 2, "s" to 3_000), end = 900)

        assertEquals("The Storm", whereaboutsOf(5, 2, 0.5, contents, pages, text = first).chapter)
        // The same text, with the heading past the screen, goes on from the file before.
        assertEquals(
            "Chapter 10",
            whereaboutsOf(5, 2, 0.5, contents, pages, text = first.copy(end = 2)).chapter,
        )
        // Further in, the screen has reached no line, but it's past the first: the one before.
        val further = first.copy(first = 400, places = mapOf("t" to 900, "s" to 3_000))
        assertEquals(
            "Chapter 10",
            whereaboutsOf(5, 2, 0.5, contents, pages, text = further).chapter,
        )
    }

    @Test
    fun `a file's first screen reaches as far as the last screen did that didn't reach its file's end`() {
        val gauge = WhereaboutsGauge(now = { 0L }, keep = {}) {}
        val short = TextOnScreen(2, first = 0, letters = 40, emptyMap(), end = 40)

        // Before the page has said, about as far as a phone's.
        assertEquals(800, gauge.firstScreen)
        // A file's first screen, to its end, and another, as far as it holds.
        gauge.shown(TextOnScreen(0, first = 0, letters = 5_000, emptyMap(), end = 3_000))
        assertEquals(3_000, gauge.firstScreen)
        gauge.shown(TextOnScreen(1, first = 1_000, letters = 5_000, emptyMap(), end = 2_500))
        assertEquals(1_500, gauge.firstScreen)
        // A chapter's short last screen, and a file shorter than a screen, say nothing of it.
        gauge.shown(TextOnScreen(1, first = 4_900, letters = 5_000, emptyMap(), end = 5_000))
        gauge.shown(short)
        assertEquals(1_500, gauge.firstScreen)
        assertNull(firstScreenBy(short))
    }

    @Test
    fun `until the page says where a screen it moved to is, it's that far through the file's text`() {
        val gauge = WhereaboutsGauge(now = { 0L }, keep = {}) {}
        fun at(progression: Double) =
            Locator(href = url("ch1.xhtml"), mediaType = MediaType.XHTML)
                .copyWithLocations(progression = progression)
        gauge.shown(screenAt(first = 0).copy(at = 0.0))

        assertEquals("Chapter 1", gauge.of(at(0.0), 1, 0, twoInOne, long).chapter)
        // A jump to 60% of the file, and a screen with no text, as a picture's, are 12,000 letters
        // in, past where Chapter 2 starts.
        assertEquals("Chapter 2", gauge.of(at(0.6), 13, 0, twoInOne, long).chapter)
        // Said of the screen, the page's word stands.
        gauge.shown(screenAt(first = 9_000).copy(at = 0.6))
        assertEquals("Chapter 1", gauge.of(at(0.6), 13, 0, twoInOne, long).chapter)
    }

    @Test
    fun `the places the page is asked for are the lines inside each file`() {
        val contents =
            contentsOf(
                listOf(
                    link("ch1.xhtml", "Chapter 1"),
                    link("ch1.xhtml#scene-2", "A second scene"),
                    link("ch1.xhtml#scene-2", "Its first part"),
                    link("ch2.xhtml#start", "Chapter 2"),
                ),
                readingOrder,
                pages,
            )

        assertEquals(
            mapOf(
                url("ch1.xhtml") to (1 to listOf("scene-2")),
                url("ch2.xhtml") to (2 to listOf("start")),
            ),
            placesInside(contents),
        )
    }

    @Test
    fun `a fixed-layout page counts as read, and the last one is the end of the book`() {
        val third = Locator(href = url("page3.xhtml"), mediaType = MediaType.XHTML)
        val atThird =
            third.copy(locations = Locator.Locations(position = 3, totalProgression = 0.2))

        assertEquals(0.3, atThird.readThrough(pages = 10, last = false).locations.totalProgression)
        // Two pages shown side by side at the end: Readium counts 0.8 there, the spread before.
        val atNinth =
            atThird.copy(locations = Locator.Locations(position = 9, totalProgression = 0.8))
        assertEquals(1.0, atNinth.readThrough(pages = 10, last = true).locations.totalProgression)
        assertEquals("page3.xhtml", atThird.readThrough(pages = 10, last = false).href.toString())
    }

    @Test
    fun `a place without a page is kept as it is`() {
        val place = Locator(href = url("page3.xhtml"), mediaType = MediaType.XHTML)

        assertEquals(place, place.readThrough(pages = 10, last = true))
    }

    @Test
    fun `a reflowed book's last screen is read to the end, which isn't its start`() {
        val lastPage =
            Locator(
                href = url("ch2.xhtml"),
                mediaType = MediaType.XHTML,
                locations =
                    Locator.Locations(progression = 0.9, position = 8, totalProgression = 0.9),
            )

        // Readium counts as far as the screen's start.
        assertEquals(lastPage, lastPage.readToTheEnd(last = false))
        assertFalse(lastPage.atTheEnd)
        val end = lastPage.readToTheEnd(last = true)
        assertEquals(1.0, end.locations.totalProgression)
        assertEquals(0.9, end.locations.progression)
        assertTrue(end.atTheEnd)
        // A book of one page ends where it starts.
        val onlyPage = end.copy(locations = end.locations.copy(position = 1))
        assertFalse(onlyPage.atTheEnd)
    }

    @Test
    fun `a knob at the middle of the page, let go where it is, stays on that page`() {
        for (total in 1..400) {
            for (page in 1..total) {
                val knob = Whereabouts(page = page, pages = total).pageMiddle

                assertEquals("page $page of $total", page, pageAt(knob, total))
            }
        }
    }
}
