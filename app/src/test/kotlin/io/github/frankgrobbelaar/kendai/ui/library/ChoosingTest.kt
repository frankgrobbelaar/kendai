package io.github.frankgrobbelaar.kendai.ui.library

import androidx.lifecycle.SavedStateHandle
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The books chosen, kept in the saved state only as far as Android takes them. */
class ChoosingTest {
    private val listed = (1..5_000).map { "/storage/emulated/0/Books/$it.epub" }

    /** What kendai would choose again, closed behind its back with [saved] as it is. */
    private fun again(saved: SavedStateHandle) =
        Choosing(SavedStateHandle(saved.keys().associateWith { saved[it] })).books.value

    @Test
    fun `every book listed is kept as a mark, however many there are, not their keys`() {
        val saved = SavedStateHandle()
        val choosing = Choosing(saved)

        choosing.choose(listed, listed)

        assertEquals(Chosen.Books(listed.toSet()), choosing.books.value)
        assertEquals(true, saved.get<Boolean>(Choosing.ALL))
        assertNull(saved.get<List<String>>(Choosing.KEYS))
        assertEquals(Chosen.AllListed, again(saved))
    }

    @Test
    fun `a few books are kept by their keys, and more than that aren't kept at all`() {
        val saved = SavedStateHandle()
        val choosing = Choosing(saved)
        val few = listed.take(Choosing.MOST_KEPT)
        choosing.choose(listed, listed)

        choosing.choose(few, listed)
        assertNull(saved.get<Boolean>(Choosing.ALL))
        assertEquals(Chosen.Books(few.toSet()), again(saved))

        // Chosen all the same, until kendai's closed behind its back.
        val more = listed.take(Choosing.MOST_KEPT + 1)
        choosing.choose(more, listed)
        assertEquals(Chosen.Books(more.toSet()), choosing.books.value)
        assertEquals(Chosen.Books(emptySet()), again(saved))
    }

    @Test
    fun `a mark chooses whatever's listed`() {
        val books =
            listOf("Botchan", "Kokoro").map {
                BookItem(
                    fingerprint = it,
                    path = "/storage/emulated/0/Books/$it.epub",
                    title = it,
                    author = "",
                    format = BookFormat.Epub,
                    meta = "",
                    cover = null,
                    kind = BookKind.Book,
                    excerpt = "",
                    addedAt = 0,
                )
            }

        assertEquals(setOf("Botchan", "Kokoro"), Chosen.AllListed.keysIn(books) { it.fingerprint })
        assertEquals(setOf("x"), Chosen.Books(setOf("x")).keysIn(books) { it.fingerprint })
    }
}
