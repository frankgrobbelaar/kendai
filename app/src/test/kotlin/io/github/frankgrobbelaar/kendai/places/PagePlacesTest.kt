package io.github.frankgrobbelaar.kendai.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class PagePlacesTest {
    @Test
    fun `a page place is kept as a locator and read back the same`() {
        val place = PagePlace(page = 4, zoom = 2f, x = 0.25f, y = 0.5f)

        val locator = place.toLocator(pages = 10, MediaType.PDF)

        assertEquals(5, locator.locations.position)
        assertEquals(listOf("page=5"), locator.locations.fragments)
        assertEquals(0.5, locator.locations.totalProgression)
        assertEquals(place, locator.toPagePlace())
    }

    @Test
    fun `a page's place starts where the screen's top is on its page, and another where it says`() {
        val page = PagePlace(page = 4).toLocator(pages = 10, MediaType.PDF)
        val halfWay = PagePlace(page = 4, y = 0.5f).toLocator(pages = 10, MediaType.PDF)
        val chapter = Url("ch1.xhtml")!!

        assertEquals(0.4, page.startProgression())
        assertEquals(0.45, halfWay.startProgression())
        assertEquals(
            0.3,
            Locator(chapter, MediaType.XHTML, locations = Locator.Locations(totalProgression = 0.3))
                .startProgression(),
        )
        assertNull(Locator(chapter, MediaType.XHTML).startProgression())
    }

    @Test
    fun `a place on a page is at its page's address, and one in a book at none`() {
        val zoomedIn = PagePlace(page = 2, zoom = 2f, x = 0.5f, y = 0.5f)
        val chapter =
            Locator(
                Url("ch1.xhtml")!!,
                MediaType.XHTML,
                locations = Locator.Locations(position = 3),
            )

        assertEquals("pages#page=3", zoomedIn.toLocator(pages = 10, MediaType.PDF).pageAddress())
        assertNull(chapter.pageAddress())
    }

    @Test
    fun `a locator with only Readium's page fragment opens at that page`() {
        val locator =
            Locator(
                href = Url("book.pdf")!!,
                mediaType = MediaType.PDF,
                locations = Locator.Locations(fragments = listOf("page=3")),
            )

        assertEquals(PagePlace(page = 2), locator.toPagePlace())
    }

    @Test
    fun `a zoom or spot out of bounds is brought back within them`() {
        val locator =
            PagePlace(page = 0).toLocator(pages = 1, MediaType.CBZ).let {
                it.copy(
                    locations =
                        it.locations.copy(
                            otherLocations = mapOf("zoom" to 50.0, "x" to -1.0, "y" to Double.NaN)
                        )
                )
            }

        assertEquals(PagePlace(page = 0, zoom = MAX_ZOOM, x = 0f, y = 0f), locator.toPagePlace())
    }

    @Test
    fun `a locator without a page holds no page place`() {
        val locator = Locator(href = Url("OEBPS/ch41.xhtml")!!, mediaType = MediaType.XHTML)

        assertNull(locator.toPagePlace())
    }
}
