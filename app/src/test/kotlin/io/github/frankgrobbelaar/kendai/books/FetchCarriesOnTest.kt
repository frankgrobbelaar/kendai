package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A fetch Android ended, with kendai, carried on by the next run. */
class FetchCarriesOnTest {
    @get:Rule val temporary = TemporaryFolder()

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** The files the server's been asked about, as for their size and time. */
    private val found = CopyOnWriteArrayList<String>()
    private val asking =
        object : FileSystem by nas {
            override suspend fun find(path: String): Entry? = nas.find(path).also { found += path }
        }

    private fun fetched(folder: File, cap: Long = 1L shl 30, files: FileSystem = asking) =
        FetchedBooks(
            folder,
            Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { files }),
            allocate = { _, _ -> },
            cap = cap,
        )

    /** The server, whose files' reads answer [most] bytes at a time at most, as SFTP's can. */
    private fun answeringAtMost(most: Int): FileSystem =
        object : FileSystem by asking {
            override suspend fun open(path: String): Source {
                val source = asking.open(path)
                // Not by delegation, which would pass its stream on to the source's.
                return object : Source {
                    override val size = source.size

                    override fun read(position: Long, into: ByteArray, at: Int, length: Int) =
                        source.read(position, into, at, minOf(length, most))

                    override fun close() = source.close()
                }
            }
        }

    /** A file on the server of [size] made-up bytes, at [path]: its bytes. */
    private fun put(path: String, size: Int): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nas.put(path, it) }

    /**
     * The copies' folder as a run of kendai Android ended while it fetched [path] left it, once
     * [after] bytes had come: nothing's cleared away as it's ended.
     */
    private suspend fun TestScope.endedWhileFetching(path: String, after: Long): File {
        val ending = temporary.newFolder()
        val left = temporary.newFolder()
        lateinit var fetching: Job
        fetching = launch {
            fetched(ending).fetch("server:nas$path") { done, _ ->
                if (done >= after && fetching.isActive) {
                    ending.copyRecursively(left, overwrite = true)
                    fetching.cancel()
                }
            }
        }
        fetching.join()
        return left
    }

    /** The fingerprint of a file of these [bytes]. */
    private fun fingerprintOf(bytes: ByteArray): String = Fingerprint.of(CountingSource(bytes))

    /** The files left in [folder], besides the copies' folders. */
    private fun leftIn(folder: File): List<String> =
        folder.listFiles().orEmpty().filter { it.isFile }.map { it.name }

    @Test
    fun `a fetch Android ended carries on from what it had safely written, at the next open`() =
        runTest {
            val bytes = put("/Comics/Big.cbz", 20 * MB)
            // Its first 16 MB are synced.
            val left = endedWhileFetching("/Comics/Big.cbz", after = 17L * MB)
            val read = nas.read

            val next = fetched(left).apply { clearLeftovers() }
            next.fetch("server:nas/Comics/Big.cbz").use {
                assertArrayEquals(bytes, it.file.readBytes())
            }

            // The rest, and the 64 KB before it, read again to check they're still the file's.
            assertEquals(4L * MB + OVERLAP, nas.read - read)
            assertEquals(emptyList<String>(), leftIn(left))
        }

    @Test
    fun `a fetch Android ended starts again if the server's file changed since`() = runTest {
        put("/Comics/Big.cbz", 20 * MB)
        val left = endedWhileFetching("/Comics/Big.cbz", after = 17L * MB)
        // Written again, as long as it was.
        val bytes = Random(1).nextBytes(20 * MB).also { nas.put("/Comics/Big.cbz", it, 2) }
        val read = nas.read

        val next = fetched(left).apply { clearLeftovers() }
        next.fetch("server:nas/Comics/Big.cbz").use {
            assertArrayEquals(bytes, it.file.readBytes())
        }

        assertEquals(20L * MB, nas.read - read)
        assertEquals(emptyList<String>(), leftIn(left))
    }

    @Test
    fun `a fetch carried on into a file changed since, at the same size and time, starts again`() =
        runTest {
            val old = put("/Comics/Big.cbz", 20 * MB)
            val left = endedWhileFetching("/Comics/Big.cbz", after = 17L * MB)
            // Its first bytes written again, its size and time kept, as some tools keep them.
            val bytes = old.copyOf().also { Random(1).nextBytes(KB).copyInto(it) }
            nas.put("/Comics/Big.cbz", bytes)
            val read = nas.read

            val next = fetched(left).apply { clearLeftovers() }
            next.fetch("server:nas/Comics/Big.cbz", known = fingerprintOf(bytes)).use {
                assertArrayEquals(bytes, it.file.readBytes())
            }

            // What it checked, the rest, then the whole of it again.
            assertEquals(OVERLAP + 24L * MB, nas.read - read)
            assertEquals(emptyList<String>(), leftIn(left))
        }

    @Test
    fun `a fetch carried on into a file rewritten at the same size and time starts again at once`() =
        runTest {
            val old = put("/Comics/Big.cbz", 20 * MB)
            val left = endedWhileFetching("/Comics/Big.cbz", after = 17L * MB)
            // Written again, as long as it was, and its time kept, but for what its fingerprint
            // reads: only the bytes before where it stopped tell.
            val bytes = Random(1).nextBytes(20 * MB)
            for (sample in Fingerprint.offsetsOf(bytes.size.toLong()).map(Long::toInt)) {
                old.copyInto(bytes, sample, sample, sample + SAMPLE)
            }
            nas.put("/Comics/Big.cbz", bytes)
            assertEquals(fingerprintOf(old), fingerprintOf(bytes))
            val read = nas.read

            val next = fetched(left).apply { clearLeftovers() }
            next.fetch("server:nas/Comics/Big.cbz", known = fingerprintOf(old)).use {
                assertArrayEquals(bytes, it.file.readBytes())
            }

            // What it checked, then the whole of it.
            assertEquals(OVERLAP + 20L * MB, nas.read - read)
            assertEquals(emptyList<String>(), leftIn(left))
        }

    @Test
    fun `the server's asked for a file's size and time once 16 MB has come, or to carry on`() =
        runTest {
            put("/Books/Small.epub", MB)
            put("/Comics/Big.cbz", 20 * MB)
            val books = fetched(temporary.newFolder())

            books.fetch("server:nas/Books/Small.epub").close()
            assertEquals(emptyList<String>(), found)
            books.fetch("server:nas/Comics/Big.cbz").close()
            assertEquals(listOf("/Comics/Big.cbz"), found)
        }

    @Test
    fun `a fetch that fails keeps what it had safely written, for Try again to carry on from`() =
        runTest {
            val bytes = put("/Comics/Big.cbz", 20 * MB)
            // The connection drops 17 MB in, and again each time it's made again.
            repeat(3) { nas.drops += 17L * MB }
            val books = fetched(temporary.newFolder())

            assertThrows(ConnectionLost::class.java) {
                runBlocking { books.fetch("server:nas/Comics/Big.cbz") }
            }
            val read = nas.read
            books.fetch("server:nas/Comics/Big.cbz").use {
                assertArrayEquals(bytes, it.file.readBytes())
            }

            // The rest, and the 64 KB before it, read again to check they're still the file's.
            assertEquals(3L * MB + OVERLAP, nas.read - read)
        }

    @Test
    fun `a download carried on from under 64 KB in connects again if it drops as that's read back`() =
        runTest {
            val bytes = put("/Books/Small.epub", MB)
            val books = fetched(temporary.newFolder(), files = answeringAtMost(16 * KB))
            val partial = File(temporary.newFolder("job"), "1.partial")
            var synced = 0L
            val downloading = { from: Long ->
                runBlocking {
                    books.download(
                        "server:nas/Books/Small.epub",
                        partial,
                        from,
                        fingerprintOf(bytes),
                        synced = { synced = it },
                    )
                }
            }
            // Read 16 KB at a time, the connection dropping 40 KB in, and each time it's made
            // again, so the download fails with 32 KB to carry on from.
            repeat(3) { nas.drops += 40L * KB }
            assertThrows(ConnectionLost::class.java) { downloading(0).close() }
            assertEquals(32L * KB, synced)
            // Then as those 32 KB are read back.
            nas.drops += 16L * KB
            val read = nas.read

            downloading(synced).use { assertArrayEquals(bytes, it.file.readBytes()) }

            // 16 KB of them, all of them again on a new connection, then the rest.
            assertEquals(MB + 16L * KB, nas.read - read)
        }

    @Test
    fun `what a fetch Android ended left goes first when room's needed`() = runTest {
        put("/Comics/Big.cbz", 20 * MB)
        put("/Books/A.epub", MB)
        put("/Books/B.epub", MB)
        val left = endedWhileFetching("/Comics/Big.cbz", after = 17L * MB)
        val next = fetched(left, cap = 21L * MB + MB / 2).apply { clearLeftovers() }

        val a = next.fetch("server:nas/Books/A.epub").use { it.fingerprint }
        next.fetch("server:nas/Books/B.epub").close()

        next.kept(a).use { assertNotNull(it) }
        assertEquals(emptyList<String>(), leftIn(left))
    }

    private companion object {
        const val KB = 1024
        const val MB = 1024 * KB

        /** How much a fetch carried on reads again of what it had. */
        const val OVERLAP = 64L * KB

        /** How much of a file each of its fingerprint's samples reads. */
        const val SAMPLE = 64 * KB
    }
}
