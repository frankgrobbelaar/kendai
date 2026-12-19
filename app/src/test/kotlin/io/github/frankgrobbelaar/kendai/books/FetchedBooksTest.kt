package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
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
        files: FileSystem = locations,
        io: CoroutineDispatcher = Dispatchers.IO,
        onBusy: () -> Unit = {},
    ) = FetchedBooks(folder, files, allocate, cap = cap, clock = { now }, io = io, onBusy = onBusy)

    /** A file on the server of [size] made-up bytes, at [path]: its bytes. */
    private fun put(path: String, size: Int): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nas.put(path, it) }

    /** The fingerprint of a file of these [bytes]. */
    private fun fingerprintOf(bytes: ByteArray): String = Fingerprint.of(CountingSource(bytes))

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
    fun `a book on its way to be opened is said to be, with how far it's got, until it's come`() =
        runTest {
            put("/Books/Kokoro.epub", 2 * MB)
            var busy = 0
            val books = fetched(onBusy = { busy++ })
            val seen = mutableListOf<List<FetchedBooks.Opening>>()

            books
                .fetch("server:nas/Books/Kokoro.epub") { _, _ -> seen += books.opening.value }
                .close()

            assertEquals(1, busy)
            val size = 2L * MB
            assertEquals(listOf(FetchedBooks.Opening(1, "Kokoro.epub", size, size)), seen.last())
            assertEquals(emptyList<FetchedBooks.Opening>(), books.opening.value)
            // Nor once one fails.
            assertThrows(FileSystemException.NotFound::class.java) {
                runBlocking { books.fetch("server:nas/Books/Gone.epub") }
            }
            assertEquals(emptyList<FetchedBooks.Opening>(), books.opening.value)
        }

    @Test
    fun `a book is read a megabyte at a time, as much as an SMB server is asked for at once`() =
        runTest {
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
    fun `only a fingerprint finds a copy, never the partial file of one on its way`() = runTest {
        put("/Books/Router manual.pdf", 3 * MB)
        val fetched = fetched()
        var midway: Result<FetchedCopy?>? = null

        fetched
            .fetch("server:nas/Books/Router manual.pdf") { done, _ ->
                // Nothing names the copies' own folder, where the partial file is being written.
                if (done == MB.toLong()) midway = runCatching { runBlocking { fetched.kept("") } }
            }
            .close()

        assertTrue(midway?.exceptionOrNull() is IllegalArgumentException)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { fetched.handedOver("") }
        }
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
    fun `a fetch called off as its file opens drops nothing to make room, and sets none aside`() =
        runTest {
            put("/Books/A.pdf", MB)
            put("/Books/B.pdf", 2 * MB)
            val allocated = mutableListOf<Long>()
            var fetching: Job? = null
            val callingOff =
                object : FileSystem by locations {
                    override suspend fun open(path: String): Source =
                        locations.open(path).also { fetching?.cancel() }
                }
            val fetched =
                fetched(
                    cap = 2L * MB + MB / 2,
                    allocate = { _, size -> allocated += size },
                    files = callingOff,
                )
            val a = fetched.fetchAndClose("/Books/A.pdf")

            fetching =
                launch(start = CoroutineStart.LAZY) { fetched.fetch("server:nas/Books/B.pdf") }
            fetching.join()

            assertTrue(fetching.isCancelled)
            assertEquals(listOf(MB.toLong()), allocated)
            fetched.kept(a).use { assertNotNull(it) }
        }

    @Test
    fun `a fetch called off as its connection drops doesn't connect again`() = runTest {
        put("/Books/Little Nemo.cbz", 3 * MB)
        nas.drops += MB + 1L
        var fetching: Job? = null
        val fetched = fetched(files = droppingCallsOff { fetching })

        fetching =
            launch(start = CoroutineStart.LAZY) {
                fetched.fetch("server:nas/Books/Little Nemo.cbz")
            }
        fetching.join()

        assertTrue(fetching.isCancelled)
        assertEquals(1, nas.asked.size)
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
    }

    @Test
    fun `a copy's name is cut to the 255 bytes a name can take, keeping its extension`() = runTest {
        val name = "Kokoro " + "心".repeat(100) + ".epub"
        val bytes = put("/Books/$name", 1000)

        fetched().fetch("server:nas/Books/$name").use {
            assertArrayEquals(bytes, it.file.readBytes())
            assertEquals("Kokoro " + "心".repeat(81) + ".epub", it.file.name)
        }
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
    fun `a copy handed to another app stays a day, over the cap if it must`() = runTest {
        for (name in listOf("A", "B", "C", "D", "E")) put("/Books/$name.pdf", MB)
        val fetched = fetched(cap = 2L * MB + MB / 2)

        val a = fetched.fetchAndClose("/Books/A.pdf")
        fetched.handedOver(a)
        val b = fetched.fetchAndClose("/Books/B.pdf")
        val c = fetched.fetchAndClose("/Books/C.pdf")
        // B goes to make room, though A was opened before it.
        assertEquals(setOf(a, c), fetched.fingerprints.value)

        fetched.handedOver(c)
        val d = fetched.fetchAndClose("/Books/D.pdf")
        // Every other copy handed over lately, they go over the cap rather than one going.
        assertEquals(setOf(a, c, d), fetched.fingerprints.value)

        now += DAY
        val e = fetched.fetchAndClose("/Books/E.pdf")
        // A day on, they go as any copy does, the least recently opened first, with their stamps.
        assertEquals(setOf(d, e), fetched.fingerprints.value)
        assertEquals(setOf(d, e), folder.list().orEmpty().toSet())
    }

    @Test
    fun `a copy handed over opens as before, and its stamp is cleared with its folder`() = runTest {
        put("/Books/A.pdf", MB)
        val fetched = fetched()
        val a = fetched.fetchAndClose("/Books/A.pdf")
        // Stamped after the copy was last opened.
        now++
        fetched.handedOver(a)

        fetched.kept(a).use { assertEquals("A.pdf", it?.file?.name) }
        // As a run stopped just as the copy was dropped leaves its folder.
        File(File(folder, a), "A.pdf").delete()
        fetched().clearLeftovers()

        assertFalse(File(folder, a).exists())
    }

    @Test
    fun `a copy on its way counts toward the cap as another makes room`() = runTest {
        for (name in listOf("A", "B", "C")) put("/Books/$name.pdf", MB)
        val fetched = fetched(cap = 2L * MB + MB / 2)
        val a = fetched.fetchAndClose("/Books/A.pdf")
        now++

        fetched
            .fetch("server:nas/Books/B.pdf") { done, _ ->
                if (done == 0L) runBlocking { fetched.fetchAndClose("/Books/C.pdf") }
            }
            .close()

        assertNull(fetched.kept(a))
    }

    @Test
    fun `a download carries on from what it had safely written when it stopped`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        val partial = File(temporary.newFolder("job"), "1.partial")
        // On the test's scheduler, so it's stopped by the time whatever asked has.
        val fetched = fetched(io = StandardTestDispatcher(testScheduler))
        var synced = 0L
        lateinit var downloading: Job

        downloading = launch {
            fetched.download(
                "server:nas/Books/Little Nemo.cbz",
                partial,
                from = 0,
                fingerprint = fingerprintOf(bytes),
                progress = { done, _ -> if (done >= MB) downloading.cancel() },
                synced = { synced = it },
            )
        }
        downloading.join()
        val firstRead = nas.read
        val copy =
            fetched.download(
                "server:nas/Books/Little Nemo.cbz",
                partial,
                from = synced,
                fingerprint = fingerprintOf(bytes),
            )

        assertEquals(firstRead, synced)
        copy.use { assertArrayEquals(bytes, it.file.readBytes()) }
        assertEquals(bytes.size.toLong(), nas.read)
        assertFalse(partial.exists())
        assertEquals(setOf(copy.fingerprint), fetched.fingerprints.value)
    }

    @Test
    fun `a download of a file that's changed size since starts again`() = runTest {
        val before = put("/Books/Little Nemo.cbz", 3 * MB)
        val partial = File(temporary.newFolder("job"), "1.partial")
        val fetched = fetched(io = StandardTestDispatcher(testScheduler))
        var synced = 0L
        lateinit var downloading: Job
        downloading = launch {
            fetched.download(
                "server:nas/Books/Little Nemo.cbz",
                partial,
                from = 0,
                fingerprint = fingerprintOf(before),
                progress = { done, _ -> if (done >= MB) downloading.cancel() },
                synced = { synced = it },
            )
        }
        downloading.join()

        val bytes = put("/Books/Little Nemo.cbz", 4 * MB)
        fetched
            .download(
                "server:nas/Books/Little Nemo.cbz",
                partial,
                from = synced,
                fingerprint = fingerprintOf(before),
            )
            .use { assertArrayEquals(bytes, it.file.readBytes()) }
    }

    @Test
    fun `a download let go of as its server stops answering stops waiting at once`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 2 * MB)
        val partial = File(temporary.newFolder("job"), "1.partial")
        val answer = CompletableDeferred<Unit>()
        val fetched =
            fetched(files = slowToOpen(answer), io = StandardTestDispatcher(testScheduler))
        val nemo = "server:nas/Books/Little Nemo.cbz"

        val first = launch {
            fetched.download(nemo, partial, from = 0, fingerprint = fingerprintOf(bytes))
        }
        testScheduler.advanceUntilIdle()
        first.cancel()
        testScheduler.advanceUntilIdle()
        assertTrue(first.isCompleted)

        // Carried on, it waits for the first to stop, as both would write the one file.
        val second = async {
            fetched.download(nemo, partial, from = 0, fingerprint = fingerprintOf(bytes))
        }
        testScheduler.advanceUntilIdle()
        assertFalse(second.isCompleted)
        answer.complete(Unit)

        second.await().use { assertArrayEquals(bytes, it.file.readBytes()) }
        // The first stopped as its file opened, and closed it, reading none of it.
        val firstOpened = nas.opened.first().second
        assertEquals(0L, firstOpened.read)
        assertEquals(1, firstOpened.closes)
        assertEquals(2, nas.opened.size)
    }

    @Test
    fun `a download let go of as its last bytes come leaves them to carry on from, not kept`() =
        runTest {
            val kokoro = put("/Books/Kokoro.epub", 2 * MB)
            val partial = File(temporary.newFolder("job"), "1.partial")
            val fetched = fetched(io = StandardTestDispatcher(testScheduler))
            var synced = 0L
            lateinit var downloading: Job

            downloading = launch {
                fetched.download(
                    "server:nas/Books/Kokoro.epub",
                    partial,
                    from = 0,
                    fingerprint = fingerprintOf(kokoro),
                    progress = { done, size -> if (done == size) downloading.cancel() },
                    synced = { synced = it },
                )
            }
            downloading.join()
            testScheduler.advanceUntilIdle()

            // Not kept, as a job cancelled then keeps nothing more, but all there for one paused.
            assertEquals(emptySet<String>(), fetched.fingerprints.value)
            assertEquals(2L * MB, synced)
            fetched
                .download(
                    "server:nas/Books/Kokoro.epub",
                    partial,
                    from = synced,
                    fingerprint = fingerprintOf(kokoro),
                )
                .use { assertArrayEquals(kokoro, it.file.readBytes()) }
            // Kept as it carried on, reading none of it again.
            assertEquals(2L * MB, nas.read)
        }

    @Test
    fun `a download that fails keeps what it had for later`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        repeat(3) { nas.drops += MB + 1L }
        val partial = File(temporary.newFolder("job"), "1.partial")
        var synced = 0L

        assertThrows(ConnectionLost::class.java) {
            runBlocking {
                fetched()
                    .download(
                        "server:nas/Books/Little Nemo.cbz",
                        partial,
                        from = 0,
                        fingerprint = fingerprintOf(bytes),
                        synced = { synced = it },
                    )
            }
        }

        assertEquals(MB.toLong(), synced)
        assertEquals(3L * MB, partial.length())
    }

    @Test
    fun `a download carried on into a file changed since, at the same size, starts again`() =
        runTest {
            val old = put("/Books/Kokoro.epub", 2 * MB)
            val partial = File(temporary.newFolder("job"), "1.partial").apply { writeBytes(old) }
            val new = Random(1).nextBytes(2 * MB).also { nas.put("/Books/Kokoro.epub", it) }
            val fetched = fetched()

            val copy =
                fetched.download(
                    "server:nas/Books/Kokoro.epub",
                    partial,
                    from = MB.toLong(),
                    fingerprint = fingerprintOf(old),
                )

            copy.use { assertArrayEquals(new, it.file.readBytes()) }
            // What it carried on into is gone.
            assertEquals(setOf(copy.fingerprint), fetched.fingerprints.value)
        }

    @Test
    fun `a long download says every 16 MB how much of it is safely on the phone`() = runTest {
        val bytes = put("/Books/Big.cbz", 17 * MB)
        val synced = mutableListOf<Long>()

        fetched()
            .download(
                "server:nas/Books/Big.cbz",
                File(temporary.newFolder("job"), "1.partial"),
                from = 0,
                fingerprint = fingerprintOf(bytes),
                synced = { synced += it },
            )
            .close()

        assertEquals(16L * MB, synced.first())
    }

    @Test
    fun `a fetch called off just as its copy is kept hands the copy over, to be closed`() =
        runTest {
            put("/Books/Kokoro.epub", 2 * MB)
            put("/Books/Little Nemo.cbz", 2 * MB)
            val fetched = fetched(cap = 3L * MB)
            var copy: FetchedCopy? = null

            launch {
                copy =
                    fetched.fetch("server:nas/Books/Kokoro.epub") { done, size ->
                        if (done == size) cancel()
                    }
            }
                .join()

            val kokoro = checkNotNull(copy) { "The copy was kept, but not handed over" }
            kokoro.close()
            // Closed, it makes room, as it couldn't while it was open.
            fetched.fetchAndClose("/Books/Little Nemo.cbz")
            assertNull(fetched.kept(kokoro.fingerprint))
        }

    @Test
    fun `a copy kept can be removed, and what's kept is known from the start`() = runTest {
        put("/Books/A.pdf", MB)
        put("/Books/B.pdf", MB)
        val fetched = fetched()
        val a = fetched.fetchAndClose("/Books/A.pdf")
        val b = fetched.fetchAndClose("/Books/B.pdf")
        assertEquals(setOf(a, b), fetched.fingerprints.value)

        fetched.remove(a)
        val next = fetched().apply { clearLeftovers() }

        assertNull(fetched.kept(a))
        assertEquals(setOf(b), fetched.fingerprints.value)
        assertEquals(setOf(b), next.fingerprints.value)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { fetched.remove("../fetched") }
        }
    }

    @Test
    fun `a copy removed while it's open goes once it's closed, and isn't opened meanwhile`() =
        runTest {
            put("/Books/Kokoro.epub", MB)
            val fetched = fetched(io = StandardTestDispatcher(testScheduler))
            val kokoro = fetched.fetch("server:nas/Books/Kokoro.epub")

            fetched.remove(kokoro.fingerprint)

            // What has it open, as a share, reads on, though it isn't kept.
            assertTrue(kokoro.file.isFile)
            assertEquals(emptySet<String>(), fetched.fingerprints.value)
            assertNull(fetched.kept(kokoro.fingerprint))
            kokoro.close()
            // Not deleted on the thread it's closed on, which may be the main one, but soon after.
            assertTrue(kokoro.file.isFile)
            testScheduler.runCurrent()
            assertFalse(File(folder, kokoro.fingerprint).exists())
        }

    @Test
    fun `a copy removed while it's open goes as kendai next starts, if it's ended first`() =
        runTest {
            put("/Books/Kokoro.epub", MB)
            val fetched = fetched()
            val kokoro = fetched.fetch("server:nas/Books/Kokoro.epub")

            fetched.remove(kokoro.fingerprint)
            // Android ends kendai before the copy's closed, and it starts again.
            val next = fetched().apply { clearLeftovers() }

            assertEquals(emptySet<String>(), next.fingerprints.value)
            assertNull(next.kept(kokoro.fingerprint))
            assertFalse(File(folder, kokoro.fingerprint).exists())
        }

    @Test
    fun `a copy being removed opens no more, even in the next run, and stays while it's open`() =
        runTest {
            put("/Books/Kokoro.epub", MB)
            val fetched = fetched()
            val kokoro = fetched.fetch("server:nas/Books/Kokoro.epub")
            fetched.remove(kokoro.fingerprint)

            // Clearing what's left meanwhile, as kendai starts, leaves the copy that's open.
            fetched.clearLeftovers()
            assertTrue(kokoro.file.exists())
            assertEquals(emptySet<String>(), fetched.fingerprints.value)
            // A run Android starts before it's closed, and before it's cleared, doesn't open it.
            assertNull(fetched().kept(kokoro.fingerprint))
            kokoro.close()
        }

    @Test
    fun `a copy kept again before the one being removed is closed stays`() = runTest {
        put("/Books/Kokoro.epub", MB)
        val fetched = fetched()
        val old = fetched.fetch("server:nas/Books/Kokoro.epub")
        fetched.remove(old.fingerprint)

        fetched.fetchAndClose("/Books/Kokoro.epub")
        old.close()

        assertEquals(setOf(old.fingerprint), fetched.fingerprints.value)
        val again = fetched.kept(old.fingerprint)
        assertTrue(again?.file?.isFile == true)
        again?.close()
        // And as kendai next starts.
        assertEquals(
            setOf(old.fingerprint),
            fetched().apply { clearLeftovers() }.fingerprints.value,
        )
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

    /** The NAS, whose first file opens only once [answer] comes, as on a link that's gone bad. */
    private fun slowToOpen(answer: CompletableDeferred<Unit>): FileSystem =
        object : FileSystem by locations {
            private var opens = 0

            override suspend fun open(path: String): Source {
                if (opens++ == 0) answer.await()
                return locations.open(path)
            }
        }

    /** The NAS, whose files call off what [fetching] gives as their connection drops. */
    private fun droppingCallsOff(fetching: () -> Job?): FileSystem =
        object : FileSystem by locations {
            override suspend fun open(path: String): Source {
                val source = locations.open(path)
                // Not by delegation, which would pass its stream on to the source's.
                return object : Source {
                    override val size = source.size

                    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int =
                        try {
                            source.read(position, into, at, length)
                        } catch (e: ConnectionLost) {
                            fetching()?.cancel()
                            throw e
                        }

                    override fun close() = source.close()
                }
            }
        }

    private companion object {
        const val MB = 1024 * 1024

        const val DAY = 24L * 60 * 60 * 1000
    }
}
