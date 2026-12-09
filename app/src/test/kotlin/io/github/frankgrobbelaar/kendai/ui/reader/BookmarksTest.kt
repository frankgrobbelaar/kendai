package io.github.frankgrobbelaar.kendai.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class BookmarksTest {
    @Test
    fun `a page's first words are kept as they read, without the spaces between lines`() {
        assertEquals("Call me Ishmael.", excerptOf("  Call me\n   Ishmael.  "))
    }

    @Test
    fun `a long page keeps whole words, as many as fit`() {
        val page = "Some years ago, never mind how long precisely, having little or no money"

        assertEquals("Some years ago, never mind how…", excerptOf(page, most = 30))
        assertEquals("Some years ago…", excerptOf(page, most = 15))
    }

    @Test
    fun `words without spaces between them are cut where they must be`() {
        assertEquals("吾輩は猫…", excerptOf("吾輩は猫である。名前はまだ無い。", most = 4))
    }
}
