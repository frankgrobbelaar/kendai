package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.servers.Server
import org.junit.Assert.assertEquals
import org.junit.Test

/** A server's books, as the library's lists show them and what can be done with them. */
class ServerBooksTest {
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)

    private fun book(path: String) =
        BookItem(
            fingerprint = path,
            path = path,
            title = "Moby-Dick",
            author = "Herman Melville",
            format = BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    @Test
    fun `a server's book is said to be on the server, and one on the device in its folder`() {
        assertEquals("NAS", placeOf("server:nas/Books/Moby-Dick.epub", listOf(nas)))
        assertEquals("Books", placeOf("/storage/emulated/0/Books/Moby-Dick.epub", listOf(nas)))
    }

    @Test
    fun `a server's books aren't offered for converting`() {
        val onDevice = book("/storage/emulated/0/Books/Moby-Dick.epub")
        val onServer = book("server:nas/Books/Moby-Dick.epub")
        val state = LibraryUiState(recent = listOf(onDevice, onServer))

        val chosen = state.choosing(setOf(onDevice.path, onServer.path)) { BookFormat.Azw3 }

        assertEquals(listOf(onDevice), chosen.conversions.single().books)
        assertEquals(2, chosen.chosen.size)
    }
}
