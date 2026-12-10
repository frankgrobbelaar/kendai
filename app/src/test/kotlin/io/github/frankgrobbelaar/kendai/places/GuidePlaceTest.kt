package io.github.frankgrobbelaar.kendai.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

// Readium's URLs and JSON are Android's.
@RunWith(RobolectricTestRunner::class)
class GuidePlaceTest {
    @Test
    fun `a guide's place is kept as a locator, line and all, and read back the same`() {
        val place = GuidePlace(line = 1_481, down = 0.5f, size = 13.5f, across = 12.25f)

        val locator = place.toLocator(lines = 9_610)

        assertEquals(1_482, locator.locations.position)
        assertEquals(listOf("line=1482"), locator.locations.fragments)
        assertEquals(1_482.0 / 9_610, checkNotNull(locator.locations.totalProgression), 1e-9)
        assertEquals(MediaType.TEXT, locator.mediaType)
        assertEquals(place, locator.toGuidePlace())
        assertEquals(place, locatorOf(locator.toJSON().toString())?.toGuidePlace())
    }

    @Test
    fun `the place says how far through the guide the screen has read`() {
        val end = GuidePlace(line = 9_570).toLocator(lines = 9_610, through = 1.0)

        assertEquals(1.0, end.locations.totalProgression)
        assertEquals(GuidePlace(line = 9_570), locatorOf(end.toJSON().toString())?.toGuidePlace())
    }

    @Test
    fun `a place says how far the guide was zoomed in and panned, if it was`() {
        val fitted = GuidePlace(line = 3).toLocator(lines = 10)
        val nonsense =
            fitted.copy(
                locations =
                    fitted.locations.copy(otherLocations = mapOf("size" to -2.0, "across" to -3.0))
            )

        assertNull(fitted.toGuidePlace()?.size)
        assertEquals(GuidePlace(line = 3), nonsense.toGuidePlace())
    }

    @Test
    fun `a book's page isn't a guide's place`() {
        assertNull(PagePlace(page = 3).toLocator(pages = 10, MediaType.PDF).toGuidePlace())
    }
}
