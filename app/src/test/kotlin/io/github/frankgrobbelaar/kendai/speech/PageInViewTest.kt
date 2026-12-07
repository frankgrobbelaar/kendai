package io.github.frankgrobbelaar.kendai.speech

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner

// Readium's URLs are Android's.
@RunWith(RobolectricTestRunner::class)
class PageInViewTest {
    private val chapter =
        """
        <html><body>
          <h1 id="title">Chapter One</h1>
          <p>${"a".repeat(89)}</p>
          <div><p>${"b".repeat(100)}</p><p>${"c".repeat(100)}</p></div>
          <p>Some <em>slanted</em> words ${"d".repeat(84)}</p>
        </body></html>
        """
            .trimIndent()

    /** The text of the paragraph [selector] picks in [html]. */
    private fun textAt(html: String, selector: String?): String? = selector?.let {
        Jsoup.parse(html).selectFirst(it)?.text()?.take(4)
    }

    @Test
    fun `the paragraph holding the text that far through the chapter is picked`() {
        // Each block takes the room of its letters and 50 more: 61 for the heading, then 139, 150,
        // 150 and 151, of 651.
        assertEquals("Chap", textAt(chapter, paragraphAt(chapter, 0.0)))
        assertEquals("aaaa", textAt(chapter, paragraphAt(chapter, 0.1)))
        assertEquals("bbbb", textAt(chapter, paragraphAt(chapter, 0.4)))
        assertEquals("cccc", textAt(chapter, paragraphAt(chapter, 0.6)))
        assertEquals("Some", textAt(chapter, paragraphAt(chapter, 0.9)))
        assertEquals("Some", textAt(chapter, paragraphAt(chapter, 1.0)))
    }

    @Test
    fun `a block's own selector is used, so Readium's speech reader finds it`() {
        assertEquals("#title", paragraphAt(chapter, 0.0))
        assertEquals(
            "html > body > div > p:nth-child(2)",
            paragraphAt(chapter, 0.6),
        )
    }

    @Test
    fun `the paragraph holding the page's first letter is picked`() {
        // The heading has 10 letters, not counting the space, then come 89, 100, 100 and 100.
        assertEquals("Chap", textAt(chapter, paragraphHolding(chapter, 0)))
        assertEquals("Chap", textAt(chapter, paragraphHolding(chapter, 9)))
        assertEquals("aaaa", textAt(chapter, paragraphHolding(chapter, 10)))
        assertEquals("bbbb", textAt(chapter, paragraphHolding(chapter, 99)))
        assertEquals("cccc", textAt(chapter, paragraphHolding(chapter, 199)))
        assertEquals("Some", textAt(chapter, paragraphHolding(chapter, 299)))
        // The slanted words are in the same paragraph, and spaces don't count.
        assertEquals("Some", textAt(chapter, paragraphHolding(chapter, 310)))
        assertNull(paragraphHolding(chapter, 399))
    }

    @Test
    fun `a chapter without text has no paragraph to start at`() {
        assertNull(paragraphAt("<html><body><img src='a.jpg'/></body></html>", 0.5))
    }

    @Test
    fun `a page's place in the text allows for the last page being partly filled`() {
        val href = checkNotNull(Url("chapter.xhtml"))

        // The third of four pages: half of the last one is empty, so it starts at 2 of 3.5.
        assertEquals(2 / 3.5, PageInView(href, 0.5, 0.75, scrolls = false).textFraction, 1e-9)
        assertEquals(0.0, PageInView(href, 0.0, 0.25, scrolls = false).textFraction, 1e-9)
        // Scrolling has no pages: the screen's top is that far through the text.
        assertEquals(0.5, PageInView(href, 0.5, 0.6, scrolls = true).textFraction, 1e-9)
    }
}
