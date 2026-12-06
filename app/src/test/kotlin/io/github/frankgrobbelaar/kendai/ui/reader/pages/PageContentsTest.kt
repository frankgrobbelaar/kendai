package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class PageContentsTest {
    private val outline =
        listOf(
            OutlineEntry("1. Getting started", depth = 0, page = 0),
            OutlineEntry("1.1 Part 1", depth = 1, page = 0),
            OutlineEntry("1.2 Part 2", depth = 1, page = 1),
            OutlineEntry("2. Soil", depth = 0, page = 3),
        )

    @Test
    fun `on a page where lines start, you're in the first of them`() {
        assertEquals(0, outlineLineAt(outline, current = 0))
        assertEquals(3, outlineLineAt(outline, current = 3))
    }

    @Test
    fun `on a page where none start, you're in the last line before it`() {
        assertEquals(2, outlineLineAt(outline, current = 2))
        assertEquals(3, outlineLineAt(outline, current = 9))
    }

    @Test
    fun `before the first line, you're in none`() {
        assertEquals(-1, outlineLineAt(outline.drop(2), current = 0))
    }
}
