package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
        val counter = FolderSuggestions(nas, root = "", onServer = true)

        assertEquals(BookCount(999, BookKind.Book), counter.count("/Full"))
        assertEquals(BookCount(999, BookKind.Book, atLeast = true), counter.count("/Fuller"))
    }

    @Test
    fun `counting stops at 200 folders listed, saying there may be more`() = runTest {
        val nas = FakeServer()
        repeat(250) { nas.put("/Books/$it/Book.epub", byteArrayOf(1)) }

        val count = FolderSuggestions(nas, root = "", onServer = true).count("/Books")

        assertEquals(BookCount(199, BookKind.Book, atLeast = true), count)
        assertEquals(200, nas.listed.size)
    }

    @Test
    fun `the folders listed ahead are counted, though counting stopped short before them`() =
        runTest {
            val nas = FakeServer()
            repeat(250) { nas.folder("/Media/Archive/$it") }
            nas.put("/Media/Books/Moby-Dick.epub", byteArrayOf(1))

            val count = FolderSuggestions(nas, root = "", onServer = true).count("/Media")

            assertEquals(BookCount(1, BookKind.Book, atLeast = true), count)
            assertEquals(200, nas.listed.size)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `on a server, the next folders are listed while one's counted, four at once`() = runTest {
        val nas = FakeServer()
        repeat(12) { nas.put("/Books/$it/Book.epub", byteArrayOf(1)) }
        val far = FarAway(nas)

        val count = FolderSuggestions(far, root = "", onServer = true).count("/Books")

        assertEquals(BookCount(12, BookKind.Book), count)
        // One after another, the thirteen folders would take thirteen seconds.
        assertEquals(4_000, testScheduler.currentTime)
        assertEquals(4, far.most)
    }

    @Test
    fun `however deep the folders, no more than four are listed at once`() = runTest {
        val nas = FakeServer()
        for (author in 1..6) repeat(4) { nas.put("/Books/$author/$it/Book.epub", byteArrayOf(1)) }
        val far = FarAway(nas)

        val count = FolderSuggestions(far, root = "", onServer = true).count("/Books")

        // The fifth author's listed ahead as the second's four folders are.
        assertEquals(BookCount(24, BookKind.Book), count)
        assertEquals(4, far.most)
    }

    @Test
    fun `on a server, a folder listed once isn't asked for again`() = runTest {
        val nas = FakeServer()
        nas.put("/Books/Moby-Dick.epub", byteArrayOf(1))
        nas.put("/Books/Novels/Typee.epub", byteArrayOf(2))
        val counter = FolderSuggestions(nas, root = "", onServer = true)

        assertEquals(BookCount(2, BookKind.Book), counter.count("/Books"))
        assertEquals(BookCount(1, BookKind.Book), counter.count("/Books/Novels"))
        assertEquals(BookCount(2, BookKind.Book), counter.count("/Books"))

        assertEquals(listOf("/Books", "/Books/Novels"), nas.listed)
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

            val count = FolderSuggestions(nas, root = "", onServer = true).count("/Download")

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

        val count = FolderSuggestions(nas, root = "", onServer = true).count("/Books")

        assertEquals(BookCount(1, BookKind.Book), count)
        // Known by what identifies it: the link isn't even listed.
        assertEquals(listOf("/Books", "/Books/Sub"), nas.listed)
    }

    @Test
    fun `nested folders on a server that only look alike are all counted`() = runTest {
        val nas = FakeServer()
        nas.put("/Comics/Batman/Thumbs.db", byteArrayOf(1), modified = 5L)
        nas.put("/Comics/Batman/Batman/Thumbs.db", byteArrayOf(1), modified = 5L)
        nas.put("/Comics/Batman/Batman/Batman/Year One.cbz", byteArrayOf(2))

        val count = FolderSuggestions(nas, root = "", onServer = true).count("/Comics")

        assertEquals(BookCount(1, BookKind.Comic), count)
    }

    @Test
    fun `nested folders on the device that look alike are all counted, as nothing loops`() =
        runTest {
            touch("Comics/Batman/Batman/Batman/Year One.cbz")
            for (outer in listOf("Comics/Batman", "Comics/Batman/Batman")) {
                File(folder.root, "$outer/Thumbs.db")
                    .apply { writeBytes(byteArrayOf(1)) }
                    .setLastModified(5_000)
            }
            for (inner in listOf("Comics/Batman/Batman", "Comics/Batman/Batman/Batman")) {
                File(folder.root, inner).setLastModified(5_000)
            }

            val found = FolderSuggestions(DeviceFileSystem(), root).find()

            val comics = Suggestion("$root/Comics", "Comics", BookCount(1, BookKind.Comic))
            assertEquals(listOf(comics), found)
        }

    @Test
    fun `a loop the server doesn't show as a link isn't counted round`() = runTest {
        val nas = FakeServer()
        nas.put("/Books/Moby-Dick.epub", byteArrayOf(1))
        nas.put("/Books/Novels/Typee.epub", byteArrayOf(2))
        nas.junction("/Books/Novels/Back to Books", "/Books")

        val count = FolderSuggestions(nas, root = "", onServer = true).count("/Books")

        assertEquals(BookCount(2, BookKind.Book), count)
    }

    @Test
    fun `a book reached two ways is counted once`() = runTest {
        val nas = FakeServer()
        nas.put("/Books/Comics/Nemo.cbz", byteArrayOf(1))
        nas.link("/Books/Linked", "/Books/Comics")
        val counter = FolderSuggestions(nas, root = "", onServer = true)

        assertEquals(BookCount(1, BookKind.Comic), counter.count("/Books"))
        assertEquals(BookCount(1, BookKind.Comic), counter.count("/Books/Linked"))
    }

    @Test
    fun `a folder left out isn't counted, nor looked in, but for the library's folders in it`() =
        runTest {
            val nas = FakeServer()
            nas.put("/Books/Moby-Dick.epub", byteArrayOf(1))
            nas.put("/Books/Comics/Nemo.cbz", byteArrayOf(2))
            nas.put("/Books/Comics/Older/Krazy Kat.cbz", byteArrayOf(3))
            nas.put("/Books/Comics/Newer/Saga.cbz", byteArrayOf(4))
            nas.put("/Books/Films/Jaws.epub", byteArrayOf(5))
            val tree =
                FolderTree(
                    folders = setOf("/Books", "/Books/Comics/Older"),
                    leftOut = setOf("/Books/Comics", "/Books/Films"),
                )
            val counter = FolderSuggestions(nas, root = "", onServer = true)

            assertEquals(BookCount(2), counter.count("/Books", tree = tree))
            assertEquals(listOf("/Books", "/Books/Comics", "/Books/Comics/Older"), nas.listed)

            // A folder left out itself is counted as if it weren't, with what's left out in it.
            assertEquals(BookCount(1, BookKind.Book), counter.count("/Books/Films", tree = tree))
        }
}

/** [nas] far away: each folder takes a second to list, and the most listed at once is watched. */
private class FarAway(private val nas: FakeServer) : FileSystem by nas {
    private var listing = 0
    var most = 0
        private set

    override suspend fun list(path: String): List<Entry> {
        most = maxOf(most, ++listing)
        try {
            delay(1_000)
            return nas.list(path)
        } finally {
            listing--
        }
    }
}
