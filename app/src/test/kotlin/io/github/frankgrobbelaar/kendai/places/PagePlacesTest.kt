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
