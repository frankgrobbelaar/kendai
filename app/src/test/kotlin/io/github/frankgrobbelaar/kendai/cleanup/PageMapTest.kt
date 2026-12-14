package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.boxes
import io.github.frankgrobbelaar.kendai.places.pageAddress
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.places.withBoxes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class PageMapTest {
    private val plain = Fixes(straighten = false, crop = false, whiten = false, sharpen = false)
    private val planned = listOf(PlannedPage(2), PlannedPage(0), PlannedPage(1))
    private val made = listOf(Piece(2), Piece(0))

    @Test
    fun `each page becomes the first page made from it, or else the nearest kept, the later of two`() {
        val map =
            PageMap(listOf(Piece(3), Piece(0), Piece(1, Half.Left), Piece(1, Half.Right), Piece(5)))

        assertEquals(listOf(1, 2, 0, 0, 4, 4), listOf(0, 1, 2, 3, 4, 9).map(map::pageOf))
        assertNull(PageMap(emptyList()).pageOf(0))
    }

    @Test
    fun `a place keeps its zoom on a page kept whole, and is its top on any other`() {
        val place = PagePlace(page = 2, zoom = 2f, x = 0.5f, y = 0.25f).toLocator(3, MediaType.PDF)
        val cropped = listOf(Piece(2, cut = Cut(keeps = Share(0.1f, 0.1f, 0.9f, 0.9f))), Piece(0))

        val kept = PageMoves(Cleanup(plain, planned, made = made)).place(place)
        val cropping = PageMoves(Cleanup(Fixes(), planned, made = cropped))

        assertEquals(PagePlace(page = 0, zoom = 2f, x = 0.5f, y = 0.25f), kept?.toPagePlace())
        assertEquals(0.5, kept?.locations?.totalProgression)
        assertEquals(PagePlace(page = 0), cropping.place(place)?.toPagePlace())
        // A place on a page left out goes to the top of the nearest page kept, the original's
        // third, though that's kept whole.
        val left = PagePlace(page = 1, zoom = 2f).toLocator(3, MediaType.PDF)
        assertEquals(
            PagePlace(page = 0),
            PageMoves(Cleanup(plain, planned, made = made)).place(left)?.toPagePlace(),
        )
    }

    @Test
    fun `a highlight goes with its words, drawn where they went, and not if its page went`() {
        val words = highlight(page = 2, box = Share(0.6f, 0.2f, 0.7f, 0.3f))
        val left = Cut(part = Share(0f, 0f, 0.5f, 1f))
        val right = Cut(part = Share(0.5f, 0f, 1f, 1f), keeps = Share(0.1f, 0.1f, 0.9f, 0.9f))
        val split = listOf(Piece(2, Half.Left, left), Piece(2, Half.Right, right), Piece(0))

        val kept = PageMoves(Cleanup(plain, planned, made = made)).highlight(words)
        val halved = PageMoves(Cleanup(Fixes(split = true), planned, made = split)).highlight(words)
        val turned =
            PageMoves(Cleanup(Fixes(), planned, made = listOf(Piece(2, cut = Cut(turns = 1)))))
        val gone = PageMoves(Cleanup(plain, planned, made = listOf(Piece(0)))).highlight(words)

        assertEquals("pages#page=1", kept?.pageAddress())
        assertEquals(0.5 to 0.25, kept?.locations?.progression to kept?.locations?.totalProgression)
        assertEquals("the whale", kept?.text?.highlight)
        assertEquals(words.locations.otherLocations, kept?.locations?.otherLocations)
        // On the half its words are on, cropped: the right, the second page made.
        assertEquals("pages#page=2", halved?.pageAddress())
        assertBoxes(listOf(PageBox(0.125f, 0.125f, 0.375f, 0.25f)), halved?.boxes())
        assertBoxes(listOf(PageBox(0.7f, 0.6f, 0.8f, 0.7f)), turned.highlight(words)?.boxes())
        assertNull(gone)
    }

    @Test
    fun `a highlight whose words the crop cut away is kept, but not drawn`() {
        val words = highlight(page = 2, box = Share(0.1f, 0.2f, 0.3f, 0.4f))
        val cropped = listOf(Piece(2, cut = Cut(keeps = Share(0.5f, 0.5f, 1f, 1f))), Piece(0))

        val kept = PageMoves(Cleanup(Fixes(), planned, made = cropped)).highlight(words)

        assertEquals("pages#page=1", kept?.pageAddress())
        assertEquals("the whale", kept?.text?.highlight)
        assertEquals(emptyList<PageBox>(), kept?.boxes())
    }

    @Test
    fun `a box on a page levelled goes where levelling takes what's under it`() {
        val page = Plane(400, 300).apply { levels.fill(WHITE.toByte()) }
        Pages.fill(page, 290, 50, 310, 70, 0)
        val levelled = page.levelled(5f, WHITE)
        val dark =
            (0 until 300)
                .flatMap { y -> (0 until 400).map { x -> x to y } }
                .filter { (x, y) -> levelled[x, y] < 128 }

        val placed =
            Cut(skew = 5f, aspect = 400f / 300f)
                .place(Share(290f / 400, 50f / 300, 310f / 400, 70f / 300))

        assertEquals(dark.minOf { it.first } / 400f, placed!!.left, 0.006f)
        assertEquals((dark.maxOf { it.first } + 1) / 400f, placed.right, 0.006f)
        assertEquals(dark.minOf { it.second } / 300f, placed.top, 0.008f)
        assertEquals((dark.maxOf { it.second } + 1) / 300f, placed.bottom, 0.008f)
    }

    /** A highlight's place on [page] of three, its words drawn in [box]. */
    private fun highlight(page: Int, box: Share): Locator {
        val place = PagePlace(page).toLocator(3, MediaType.PDF)
        return place.copy(
            locations =
                place.locations
                    .copy(progression = 0.5, totalProgression = (page + 0.5) / 3)
                    .withBoxes(listOf(PageBox(box.left, box.top, box.right, box.bottom))),
            text = Locator.Text(highlight = "the whale"),
        )
    }

    private fun assertBoxes(expected: List<PageBox>, actual: List<PageBox>?) {
        assertEquals(expected.size, actual?.size)
        expected.zip(actual.orEmpty()).forEach { (box, placed) ->
            assertEquals(box.left, placed.left, 0.0001f)
            assertEquals(box.top, placed.top, 0.0001f)
            assertEquals(box.right, placed.right, 0.0001f)
            assertEquals(box.bottom, placed.bottom, 0.0001f)
        }
    }
}
