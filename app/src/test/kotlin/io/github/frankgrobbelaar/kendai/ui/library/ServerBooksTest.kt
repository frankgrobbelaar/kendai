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
    fun `a server's books are offered for converting with the device's`() {
        val onDevice = book("/storage/emulated/0/Books/Moby-Dick.epub")
        val onServer = book("server:nas/Books/Moby-Dick.epub")
        val state = LibraryUiState(recent = listOf(onDevice, onServer))

        val chosen = state.choosing(setOf(onDevice.path, onServer.path)) { listOf(BookFormat.Azw3) }

        assertEquals(listOf(onDevice, onServer), chosen.conversions.single().books)
        assertEquals(2, chosen.chosen.size)
    }

    @Test
    fun `Clean up is offered for one PDF or comic, on the device or a server`() {
        val scan = book("/storage/emulated/0/Scans/Manual.pdf").copy(format = BookFormat.Pdf)
        val comic = book("server:nas/Comics/Nemo.cbz").copy(format = BookFormat.Cbz)
        val rar = book("/storage/emulated/0/Comics/Nemo.cbr").copy(format = BookFormat.Cbr)
        val novel = book("/storage/emulated/0/Books/Moby-Dick.epub")
        val state = LibraryUiState(recent = listOf(scan, comic, rar, novel))

        assertEquals(scan, state.choosing(setOf(scan.path)) { emptyList() }.cleanUp)
        assertEquals(rar, state.choosing(setOf(rar.path)) { emptyList() }.cleanUp)
        assertEquals(comic, state.choosing(setOf(comic.path)) { emptyList() }.cleanUp)
        assertNull(state.choosing(setOf(novel.path)) { emptyList() }.cleanUp)
        assertNull(state.choosing(setOf(scan.path, rar.path)) { emptyList() }.cleanUp)
    }

    @Test
    fun `Fix the details is offered for one EPUB, FB2, PDF or CBZ`() {
        val scan = book("/storage/emulated/0/Scans/Manual.pdf").copy(format = BookFormat.Pdf)
        val comic = book("/storage/emulated/0/Comics/Nemo.cbz").copy(format = BookFormat.Cbz)
        val novel = book("/storage/emulated/0/Books/Moby-Dick.epub")
        val story = book("/storage/emulated/0/Books/Valley.fb2").copy(format = BookFormat.Fb2)
        val rar = book("/storage/emulated/0/Comics/Nemo.cbr").copy(format = BookFormat.Cbr)
        val kindle = book("/storage/emulated/0/Books/Emma.azw3").copy(format = BookFormat.Azw3)
        val served = book("server:nas/Books/Moby-Dick.epub")
        val state = LibraryUiState(recent = listOf(scan, comic, novel, story, rar, kindle, served))

        for (fixed in listOf(scan, comic, novel, story, served)) {
            assertEquals(fixed, state.choosing(setOf(fixed.path)) { emptyList() }.fixDetails)
        }
        for (unfixed in listOf(rar, kindle)) {
            assertNull(state.choosing(setOf(unfixed.path)) { emptyList() }.fixDetails)
        }
        assertNull(state.choosing(setOf(scan.path, novel.path)) { emptyList() }.fixDetails)
    }

    @Test
    fun `Convert to UTF-8 is offered for one guide, on the device or a server`() {
        val guide = book("/storage/emulated/0/Guides/Walkthrough.txt").copy(format = BookFormat.Txt)
        val other = book("/storage/emulated/0/Guides/Maps.txt").copy(format = BookFormat.Txt)
        val served = book("server:nas/Guides/Walkthrough.txt").copy(format = BookFormat.Txt)
        val novel = book("/storage/emulated/0/Books/Moby-Dick.epub")
        val state = LibraryUiState(recent = listOf(guide, other, served, novel))

        assertEquals(guide, state.choosing(setOf(guide.path)) { emptyList() }.convertGuide)
        assertEquals(served, state.choosing(setOf(served.path)) { emptyList() }.convertGuide)
        assertNull(state.choosing(setOf(novel.path)) { emptyList() }.convertGuide)
        assertNull(state.choosing(setOf(guide.path, other.path)) { emptyList() }.convertGuide)
    }
}
