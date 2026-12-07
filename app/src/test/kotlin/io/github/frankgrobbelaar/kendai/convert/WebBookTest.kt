package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Samples
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebBookTest {
    private val cover = Resource("images/cover.png", "image/png", Samples.PNG)
    private val chapters = listOf(Chapter("chapter-1.xhtml", "One", "<p>A page.</p>"))

    private fun book(fixedLayout: Boolean) =
        WebBook(
            details = WebDetails("A Book", "urn:uuid:1", "en", fixedLayout = fixedLayout),
            chapters = chapters,
            resources = listOf(cover),
            cover = cover,
        )

    @Test
    fun `a cover the chapters don't show gets a page of its own`() {
        assertTrue(book(fixedLayout = false).coverPage)
    }

    @Test
    fun `a fixed-layout book's pages stay as it made them, without a cover page of kendai's`() {
        assertFalse(book(fixedLayout = true).coverPage)
    }
}
