package io.github.frankgrobbelaar.kendai.places

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.sync.isFingerprint
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a guide read as a book keeps its reading by. */
class AsBookTest {
    @Test
    fun `a guide's key as a book is its own, the same each time, and synced as a fingerprint is`() {
        val key = asBookKeyOf(GUIDE)

        assertEquals(key, asBookKeyOf(GUIDE))
        assertNotEquals(GUIDE, key)
        assertNotEquals(key, asBookKeyOf(OTHER))
        assertTrue(key, isFingerprint(key))
    }

    @Test
    fun `a guide's reading is kept by its fingerprint and its key as a book, a book's by one`() {
        assertEquals(listOf(GUIDE, asBookKeyOf(GUIDE)), readingKeysOf(GUIDE, BookFormat.Txt))
        assertEquals(listOf(OTHER), readingKeysOf(OTHER, BookFormat.Epub))
    }

    @Test
    fun `a guide read as a book is read in Readium's reader, by its key as a book`() {
        val guide = ReadBook(GUIDE, "/storage/emulated/0/Guides/Starfall.txt")
        val asBook = guide.copy(asBook = true)

        assertTrue(guide.isGuide)
        assertEquals(GUIDE, guide.readingKey)
        assertFalse(asBook.isGuide)
        assertEquals(asBookKeyOf(GUIDE), asBook.readingKey)
    }

    private companion object {
        const val GUIDE = "0123456789abcdef0123456789abcdef"
        const val OTHER = "fedcba9876543210fedcba9876543210"
    }
}
