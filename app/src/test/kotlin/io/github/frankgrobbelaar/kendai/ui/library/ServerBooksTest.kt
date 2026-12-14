package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.servers.Server
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun `Clean up is offered for one PDF, comic, EPUB or FB2 on the device, not a server's`() {
        val scan = book("/storage/emulated/0/Scans/Manual.pdf").copy(format = BookFormat.Pdf)
        val comic = book("server:nas/Comics/Nemo.cbz").copy(format = BookFormat.Cbz)
        val novel = book("/storage/emulated/0/Books/Moby-Dick.epub")
        val story = book("/storage/emulated/0/Books/Valley.fb2").copy(format = BookFormat.Fb2)
        val kindle = book("/storage/emulated/0/Books/Emma.azw3").copy(format = BookFormat.Azw3)
        val state = LibraryUiState(recent = listOf(scan, comic, novel, story, kindle))

        assertEquals(scan, state.choosing(setOf(scan.path)) { null }.cleanUp)
        assertNull(state.choosing(setOf(comic.path)) { null }.cleanUp)
        assertEquals(novel, state.choosing(setOf(novel.path)) { null }.cleanUp)
        assertEquals(story, state.choosing(setOf(story.path)) { null }.cleanUp)
        assertNull(state.choosing(setOf(kindle.path)) { null }.cleanUp)
        assertNull(state.choosing(setOf(scan.path, novel.path)) { null }.cleanUp)
    }
}
