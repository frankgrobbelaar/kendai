package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FetchedBooksTest {
    @get:Rule val temporary = TemporaryFolder()

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val locations =
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nas })

    /** Where the copies are kept. */
    private val folder by lazy { temporary.newFolder("fetched") }

    /** The time, in milliseconds, as the copies are told it. */
    private var now = 1L

    private fun fetched(
        cap: Long = 1L shl 30,
        allocate: (FileDescriptor, Long) -> Unit = { _, _ -> },
    ) = FetchedBooks(folder, locations, allocate, cap = cap, clock = { now })

    /** A file on the server of [size] made-up bytes, at [path]: its bytes. */
    private fun put(path: String, size: Int): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nas.put(path, it) }

    /** What's left in the copies' folder besides the copies themselves. */
    private fun leftovers(): List<String> =
        folder.listFiles().orEmpty().filter { it.isFile }.map { it.name }

    /** Fetches [path] on the server and lets go of the copy, ticking the clock: its fingerprint. */
    private suspend fun FetchedBooks.fetchAndClose(path: String): String {
        now++
        return fetch("server:nas$path").use { it.fingerprint }
    }

    @Test
    fun `fetches a book into a copy of its own, saying how far it's got`() = runTest {
        val bytes = put("/Books/Router manual.pdf", 2 * MB + 5)
        val told = mutableListOf<Pair<Long, Long>>()

        val copy =
            fetched().fetch("server:nas/Books/Router manual.pdf") { done, size ->
                told += done to size
            }

        copy.use {
            assertArrayEquals(bytes, it.file.readBytes())
            assertEquals("Router manual.pdf", it.file.name)
            assertEquals(Fingerprint.of(it.file), it.fingerprint)
            assertTrue(it.file.canonicalPath.startsWith(folder.canonicalPath))
        }
        val size = bytes.size.toLong()
        assertEquals(0L to size, told.first())
        assertEquals(size to size, told.last())
        assertEquals(told.sortedBy { it.first }, told)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `a book is fetched a megabyte at a time, so a server keeps reads in flight`() = runTest {
        put("/Books/Router manual.pdf", 9 * MB)

        fetched().fetchAndClose("/Books/Router manual.pdf")

        assertEquals(9, nas.opened.single().second.reads)
    }

    @Test
    fun `a partial file never opens, and a kept copy opens without fetching`() = runTest {
        val bytes = put("/Books/Router manual.pdf", 3 * MB)
        val fingerprint = Fingerprint.of(nas.open("/Books/Router manual.pdf"))
        val fetched = fetched()
        var keptMidway: FetchedCopy? = null

        fetched
            .fetch("server:nas/Books/Router manual.pdf") { done, _ ->
                if (done == MB.toLong()) keptMidway = runBlocking { fetched.kept(fingerprint) }
            }
            .close()
        val asked = nas.asked.size
        val kept = fetched.kept(fingerprint)

        assertNull(keptMidway)
        kept.use { assertArrayEquals(bytes, it?.file?.readBytes()) }
        assertEquals(asked, nas.asked.size)
        assertNull(fetched.kept("0123456789abcdef0123456789abcdef"))
    }

    @Test
    fun `a fetch called off part-way leaves nothing behind`() = runTest {
        put("/Books/Little Nemo.cbz", 4 * MB)
        lateinit var fetching: Job

        fetching = launch {
            fetched().fetch("server:nas/Books/Little Nemo.cbz") { done, _ ->
                if (done >= MB) fetching.cancel()
            }
        }
        fetching.join()

        assertTrue(fetching.isCancelled)
        assertTrue(nas.read < 4 * MB)
        assertEquals(emptyList<String>(), leftovers())
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
    }

    @Test
    fun `a fetch that fails leaves nothing behind`() = runTest {
        put("/Books/Little Nemo.cbz", 4 * MB)
        nas.unreadable["/Books/Little Nemo.cbz"] = IOException("The disk couldn't be read")

        assertThrows(IOException::class.java) {
            runBlocking { fetched().fetch("server:nas/Books/Little Nemo.cbz") }
        }

        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
    }

    @Test
    fun `a file the server can't open fails with the server's own reason`() = runTest {
        nas.reachable = false

        assertThrows(FileSystemException.Unreachable::class.java) {
            runBlocking { fetched().fetch("server:nas/Books/Moby-Dick.epub") }
        }
        nas.reachable = true
        assertThrows(FileSystemException.NotFound::class.java) {
            runBlocking { fetched().fetch("server:nas/Books/Moby-Dick.epub") }
        }
    }

    @Test
    fun `a dropped connection is made again, and the fetch carries on where it got to`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        nas.drops += MB + 1L
        nas.drops += 2L * MB + 1

        fetched().fetch("server:nas/Books/Little Nemo.cbz").use {
            assertArrayEquals(bytes, it.file.readBytes())
        }

        assertEquals(3, nas.opened.size)
        // Nothing was read twice.
        assertEquals(bytes.size.toLong(), nas.read)
    }

    @Test
    fun `a connection that drops twice in a row without getting anywhere gives up`() = runTest {
        put("/Books/Little Nemo.cbz", 3 * MB)
        repeat(4) { nas.drops += MB + 1L }

        assertThrows(ConnectionLost::class.java) {
            runBlocking { fetched().fetch("server:nas/Books/Little Nemo.cbz") }
        }

        assertEquals(3, nas.opened.size)
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
    }

    @Test
    fun `copies stay within the cap, the least recently opened going first`() = runTest {
        for (name in listOf("A", "B", "C")) put("/Books/$name.pdf", MB)
        val fetched = fetched(cap = 2L * MB + MB / 2)

        val a = fetched.fetchAndClose("/Books/A.pdf")
        val b = fetched.fetchAndClose("/Books/B.pdf")
        now++
        fetched.kept(a)?.close()
        val c = fetched.fetchAndClose("/Books/C.pdf")

        assertNull(fetched.kept(b))
        fetched.kept(a).use { assertNotNull(it) }
        fetched.kept(c).use { assertNotNull(it) }
    }

    @Test
    fun `a copy that's open is never dropped to make room`() = runTest {
        for (name in listOf("A", "B", "C", "D")) put("/Books/$name.pdf", MB)
        val fetched = fetched(cap = 2L * MB + MB / 2)

        val open = fetched.fetch("server:nas/Books/A.pdf")
        fetched.fetchAndClose("/Books/B.pdf")
        fetched.fetchAndClose("/Books/C.pdf")
        fetched.fetchAndClose("/Books/D.pdf")

        assertTrue(open.file.isFile)
        open.close()
        val e = put("/Books/E.pdf", MB)
        fetched.fetchAndClose("/Books/E.pdf")
        assertNull(fetched.kept(open.fingerprint))
        fetched.kept(Fingerprint.of(nas.open("/Books/E.pdf"))).use {
            assertArrayEquals(e, it?.file?.readBytes())
        }
    }

    @Test
    fun `a book there's no room for on the phone isn't fetched`() = runTest {
        put("/Books/Little Nemo.cbz", 3 * MB)
        val asked = mutableListOf<Long>()
        val full = { _: FileDescriptor, size: Long ->
            asked += size
            throw IOException("No space left on device")
        }

        val failure =
            assertThrows(NoRoom::class.java) {
                runBlocking { fetched(allocate = full).fetch("server:nas/Books/Little Nemo.cbz") }
            }

        assertEquals(listOf(3L * MB), asked)
        assertEquals(3L * MB, failure.size)
        assertEquals(0L, nas.read)
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
    }

    @Test
    fun `an empty file is fetched without setting room aside, which Android can't do`() = runTest {
        put("/Books/Empty.txt", 0)
        // As Android's fallocate, which nothing can be allocated with.
        val allocate = { _: FileDescriptor, size: Long ->
            if (size <= 0) throw IOException("Invalid argument")
        }

        fetched(allocate = allocate).fetch("server:nas/Books/Empty.txt").use {
            assertEquals(0L, it.file.length())
        }
    }

    @Test
    fun `what a run stopped part-way left is cleared at the next start, and nothing else`() =
        runTest {
            put("/Books/A.pdf", MB)
            put("/Books/B.pdf", 3 * MB)
            val a = fetched().fetchAndClose("/Books/A.pdf")
            // As a run of kendai stopped while it was fetching leaves it.
            File(folder, "an-earlier-run-1.partial").writeBytes(ByteArray(MB))
            File(folder, "an-emptied-copy").mkdir()

            val next = fetched()
            next.clearLeftovers()
            // Clearing while this run fetches leaves what it's fetching alone.
            next
                .fetch("server:nas/Books/B.pdf") { done, _ ->
                    if (done == MB.toLong()) runBlocking { next.clearLeftovers() }
                }
                .close()

            assertEquals(emptyList<String>(), leftovers())
            assertFalse(File(folder, "an-emptied-copy").exists())
            next.kept(a).use { assertNotNull(it) }
        }

    private companion object {
        const val MB = 1024 * 1024
    }
}
