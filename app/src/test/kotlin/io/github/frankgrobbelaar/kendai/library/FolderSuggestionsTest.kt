package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FolderSuggestionsTest {
    @get:Rule val folder = TemporaryFolder()

    private val root
        get() = folder.root.toPath().invariantSeparatorsPathString

    private fun touch(path: String) {
        File(folder.root, path).apply { parentFile?.mkdirs() }.writeText("x")
    }

    @Test
    fun `suggests the folders at the top that hold books, the fullest first`() = runTest {
        touch("Books/Moby-Dick.epub")
        touch("Books/Classics/Kokoro.EPUB")
        touch("Comics/Nemo.cbz")
        touch("Documents/Router manual.pdf")
        touch("Documents/Taxes.xlsx")
        touch("Guides/Starfall.txt")
        touch("Guides/Hollow Crown.epub")
        touch("Music/Song.mp3")
        touch(".Hidden/Secret.epub")
        touch("Android/data/some.app/Cached.epub")
        File(folder.root, "Empty").mkdirs()

        val found = FolderSuggestions(DeviceFileSystem(), root).find()

        assertEquals(
            listOf(
                Suggestion("$root/Books", "Books", BookCount(2, BookKind.Book)),
                Suggestion("$root/Guides", "Guides", BookCount(2)),
                Suggestion("$root/Comics", "Comics", BookCount(1, BookKind.Comic)),
                Suggestion("$root/Documents", "Documents", BookCount(1, BookKind.Document)),
            ),
            found,
        )
    }

    @Test
    fun `counting stops past 999 books, saying there are more`() = runTest {
        val nas = FakeServer()
        repeat(999) { nas.put("/Full/$it.epub", byteArrayOf(1)) }
        repeat(1000) { nas.put("/Fuller/$it.epub", byteArrayOf(1)) }
        val counter = FolderSuggestions(nas, root = "", capped = true)

        assertEquals(BookCount(999, BookKind.Book), counter.count("/Full"))
        assertEquals(BookCount(999, BookKind.Book, atLeast = true), counter.count("/Fuller"))
    }

    @Test
    fun `counting stops at 200 folders listed, saying there may be more`() = runTest {
        val nas = FakeServer()
        repeat(250) { nas.put("/Books/$it/Book.epub", byteArrayOf(1)) }

        val count = FolderSuggestions(nas, root = "", capped = true).count("/Books")

        assertEquals(BookCount(199, BookKind.Book, atLeast = true), count)
        assertEquals(200, nas.listed.size)
    }

    @Test
    fun `counts a folder picked anywhere, skipping hidden ones`() = runTest {
        touch("Download/Guides/a.txt")
        touch("Download/Guides/b.txt")
        touch("Download/Guides/.old/c.txt")

        val count = FolderSuggestions(DeviceFileSystem(), root).count("$root/Download/Guides")

        assertEquals(BookCount(2, BookKind.Guide), count)
    }

    @Test
    fun `a folder's own books are counted before the folders in it, however many there are`() =
        runTest {
            val nas = FakeServer()
            repeat(250) { nas.folder("/Download/$it") }
            nas.put("/Download/Moby-Dick.epub", byteArrayOf(1))

            val count = FolderSuggestions(nas, root = "", capped = true).count("/Download")

            assertEquals(BookCount(1, BookKind.Book, atLeast = true), count)
        }

    @Test
    fun `every folder and book on the device is counted, as listing it is quick`() = runTest {
        repeat(250) { touch("Download/$it/Book.epub") }
        repeat(1000) { touch("Books/$it.epub") }

        val found = FolderSuggestions(DeviceFileSystem(), root).find()

        assertEquals(
            listOf(
                Suggestion("$root/Books", "Books", BookCount(1000, BookKind.Book)),
                Suggestion("$root/Download", "Download", BookCount(250, BookKind.Book)),
            ),
            found,
        )
    }

    @Test
    fun `a link back up to a folder being counted isn't counted round`() = runTest {
        val nas = FakeServer()
        nas.put("/Books/Moby-Dick.epub", byteArrayOf(1))
        nas.link("/Books/Sub/Up", "/Books")

        val count = FolderSuggestions(nas, root = "", capped = true).count("/Books")

        assertEquals(BookCount(1, BookKind.Book), count)
    }

    @Test
    fun `a loop the server doesn't show as a link isn't counted round`() = runTest {
        val nas = FakeServer()
        nas.put("/Books/Moby-Dick.epub", byteArrayOf(1))
        nas.put("/Books/Novels/Typee.epub", byteArrayOf(2))
        nas.junction("/Books/Novels/Back to Books", "/Books")

        val count = FolderSuggestions(nas, root = "", capped = true).count("/Books")

        assertEquals(BookCount(2, BookKind.Book), count)
    }

    @Test
    fun `a book reached two ways is counted once`() = runTest {
        val nas = FakeServer()
        nas.put("/Books/Comics/Nemo.cbz", byteArrayOf(1))
        nas.link("/Books/Linked", "/Books/Comics")
        val counter = FolderSuggestions(nas, root = "", capped = true)

        assertEquals(BookCount(1, BookKind.Comic), counter.count("/Books"))
        assertEquals(BookCount(1, BookKind.Comic), counter.count("/Books/Linked"))
    }
}
