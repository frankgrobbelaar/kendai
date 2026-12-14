package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.pageAddress
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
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
    fun `a place keeps its zoom on a page whose words stay put, and is its top on any other`() {
        val place = PagePlace(page = 2, zoom = 2f, x = 0.5f, y = 0.25f).toLocator(3, MediaType.PDF)

        val cropping = PageMoves(Cleanup(Fixes(), planned, made = made))

        val kept = PageMoves(Cleanup(plain, planned, made = made)).place(place)

        assertEquals(PagePlace(page = 0, zoom = 2f, x = 0.5f, y = 0.25f), kept?.toPagePlace())
        assertEquals(0.5, kept?.locations?.totalProgression)
        assertEquals(PagePlace(page = 0), cropping.place(place)?.toPagePlace())
        // A place on a page left out goes to the nearest page kept: the original's third page.
        val left = PagePlace(page = 1).toLocator(3, MediaType.PDF)
        assertEquals(PagePlace(page = 0), cropping.place(left)?.toPagePlace())
    }

    @Test
    fun `a highlight goes with its page, drawn only where its words stay put, and not if it went`() {
        val words =
            PagePlace(page = 2).toLocator(3, MediaType.PDF).let {
                it.copy(
                    locations =
                        it.locations.copy(
                            progression = 0.5,
                            totalProgression = 2.5 / 3,
                            otherLocations = mapOf("boxes" to listOf(0.1, 0.2, 0.3, 0.4)),
                        ),
                    text = Locator.Text(highlight = "the whale"),
                )
            }

        val kept = PageMoves(Cleanup(plain, planned, made = made)).highlight(words)
        val straightened = PageMoves(Cleanup(Fixes(), planned, made = made)).highlight(words)
        val gone = PageMoves(Cleanup(plain, planned, made = listOf(Piece(0)))).highlight(words)

        assertEquals("pages#page=1", kept?.pageAddress())
        assertEquals(0.5 to 0.25, kept?.locations?.progression to kept?.locations?.totalProgression)
        assertEquals("the whale", kept?.text?.highlight)
        assertEquals(listOf(0.1, 0.2, 0.3, 0.4), kept?.locations?.otherLocations?.get("boxes"))
        assertEquals(emptyMap<String, Any>(), straightened?.locations?.otherLocations)
        assertNull(gone)
    }
}
