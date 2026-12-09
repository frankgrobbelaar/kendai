package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric, so Android's own XML parser, which EPUB readers on Android share, does the checking.
 */
@RunWith(RobolectricTestRunner::class)
class XhtmlTest {
    @Test
    fun `markup with a namespace prefix nobody declared isn't well formed, rather than an error`() {
        assertFalse(Xhtml.isWellFormed(PageParts("", "", """<p v:shapes="a">Word</p>""")))
        assertFalse(Xhtml.isWellFormed(PageParts("", "", "<p>Word<o:p></o:p></p>")))
        assertTrue(Xhtml.isWellFormed(PageParts("", "", "<p>Word</p>")))
    }
}
