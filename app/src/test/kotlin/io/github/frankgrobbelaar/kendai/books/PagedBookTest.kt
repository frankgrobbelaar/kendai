package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PagedBookTest {
    @Test
    fun `a page as big as a screen is drawn at its own size`() {
        assertEquals(1080 to 1527, drawnSize(1080, 1527))
        assertEquals(2560 to 1810, drawnSize(2560, 1810))
    }

    @Test
    fun `a very tall page is drawn smaller, keeping its shape`() {
        val (width, height) = drawnSize(1080, 21_600)

        assertEquals(MAX_SIDE, height)
        assertEquals(410, width)
    }

    @Test
    fun `a huge page is drawn with no more than its share of pixels`() {
        val (width, height) = drawnSize(4000, 5000)

        assertEquals(0.8f, width.toFloat() / height, 0.01f)
        assertEquals(8.0 * 1024 * 1024, width.toDouble() * height, 8.0 * 1024 * 1024 * 0.01)
    }

    @Test
    fun `reading up to a limit grows past a size that was wrong, and stops at the limit`() {
        val bytes = ByteArray(200_000) { it.toByte() }

        assertArrayEquals(bytes, ByteArrayInputStream(bytes).readUpTo(300_000, expected = 10))
        assertArrayEquals(bytes, ByteArrayInputStream(bytes).readUpTo(300_000, expected = 200_000))
        assertArrayEquals(bytes, ByteArrayInputStream(bytes).readUpTo(300_000))
        assertEquals(1_000, ByteArrayInputStream(bytes).readUpTo(1_000, expected = 999_999).size)
        assertEquals(0, ByteArrayInputStream(ByteArray(0)).readUpTo(10, expected = 0).size)
    }
}
