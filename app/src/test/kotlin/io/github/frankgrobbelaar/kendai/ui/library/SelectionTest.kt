package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which books are shown chosen, which the search's rows are given without the whole state. */
class SelectionTest {
    private fun book(path: String) =
        BookItem(
            fingerprint = path,
            path = path,
            title = path,
            author = "",
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    @Test
    fun `no book is chosen or not while none are being chosen`() {
        assertNull(selectionOf(emptySet(), book("/Books/Kokoro.epub")))
    }

    @Test
    fun `a book is chosen if its file is among those chosen, else not`() {
        val chosen = setOf("/Books/Kokoro.epub")

        assertEquals(true, selectionOf(chosen, book("/Books/Kokoro.epub")))
        assertEquals(false, selectionOf(chosen, book("/Books/Moby-Dick.epub")))
    }

    @Test
    fun `the state says the same of its own choice`() {
        val state = LibraryUiState(selected = setOf("/Books/Kokoro.epub"))

        assertEquals(true, state.selectionOf(book("/Books/Kokoro.epub")))
        assertNull(LibraryUiState().selectionOf(book("/Books/Kokoro.epub")))
    }
}
