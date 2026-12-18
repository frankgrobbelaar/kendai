package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineChoiceTest {
    private fun book(fingerprint: String, path: String) =
        BookItem(
            fingerprint = fingerprint,
            path = path,
            title = fingerprint,
            author = "",
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    @Test
    fun `the room of a book kept offline is freed though its server's away and the device lists it`() {
        val listedByServer = book("a", "server:nas/Books/A.epub")
        val listedByDevice = book("b", "/storage/emulated/0/Books/B.epub")
        val plain = book("c", "/storage/emulated/0/Books/C.epub")

        val choosing =
            LibraryUiState(chosen = listOf(listedByServer, listedByDevice, plain))
                .withOffline(kept = setOf("a", "b"), coming = emptySet())

        assertEquals(listOf(listedByServer, listedByDevice), choosing.offline.free)
    }
}
