package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Books downloaded to keep offline that were fetched to be read already, from the cache. */
class CachedDownloadsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val nas = FakeServer()
    /** The NAS, until it's removed. */
    private var server: Server? =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val locations =
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nas })

    /** The books fetched to be read. */
    private val cache by lazy {
        FetchedBooks(temporary.newFolder("cache"), locations, allocate = { _, _ -> })
    }

    /** The books kept offline, copied from the cache where it has them. */
    private val offline by lazy {
        FetchedBooks(
            temporary.newFolder("offline"),
            locations,
            allocate = { _, _ -> },
            cached = cache::kept,
        )
    }

    /** A file on the server of [size] made-up bytes, at [path]: its bytes. */
    private fun put(path: String, size: Int): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nas.put(path, it) }

    /** The fingerprint of a file of these [bytes]. */
    private fun fingerprintOf(bytes: ByteArray): String = Fingerprint.of(CountingSource(bytes))

    /**
     * Downloads Little Nemo to keep, as the book with [fingerprint], from [from] on, into
     * [partial], telling [progress]: as the library last found it, 3 MB and changed at 1.
     */
    private suspend fun keep(
        fingerprint: String,
        from: Long = 0,
        partial: File = File(temporary.newFolder(), "1.partial"),
        progress: (done: Long, size: Long) -> Unit = { _, _ -> },
    ) = offline.download(NEMO, partial, from, fingerprint, size = 3L * MB, modified = 1, progress)

    @Test
    fun `a download of a book fetched to be read already is copied from the cache`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        cache.fetch("server:nas/Books/Little Nemo.cbz").close()

        val copy = keep(fingerprintOf(bytes))

        copy.use { assertArrayEquals(bytes, it.file.readBytes()) }
        // Read from the NAS once, as it was fetched to be read.
        assertEquals(bytes.size.toLong(), nas.read)
    }

    @Test
    fun `a copy in the cache that fails to read is the phone's trouble, which stops the job`() =
        runTest {
            val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
            cache.fetch(NEMO).close()
            val there = checkNotNull(cache.kept(fingerprintOf(bytes))).use { it.file }

            val failed =
                assertThrows(NoRoom::class.java) {
                    runBlocking {
                        // Cut short as it's read, as a failing disk would leave it.
                        keep(fingerprintOf(bytes)) { done, _ ->
                            if (done == 0L) RandomAccessFile(there, "rw").use { it.setLength(1) }
                        }
                    }
                }

            assertEquals(FetchFailure.NoRoom, failureOf(failed))
        }

    @Test
    fun `a book whose copy in the cache has gone is downloaded from its server`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        cache.fetch(NEMO).close()
        // Gone as it's about to be copied, as Android clearing the cache would leave it.
        val keeping =
            FetchedBooks(
                temporary.newFolder(),
                locations,
                allocate = { _, _ -> },
                cached = { fingerprint -> cache.kept(fingerprint)?.also { it.file.delete() } },
            )
        val partial = File(temporary.newFolder(), "1.partial")

        val copy = keeping.download(NEMO, partial, 0, fingerprintOf(bytes), 3L * MB, modified = 1)

        copy.use { assertArrayEquals(bytes, it.file.readBytes()) }
        // Read from the NAS twice: fetched to be read, then kept.
        assertEquals(2L * bytes.size, nas.read)
    }

    @Test
    fun `a download carried on once its book is in the cache carries on from the cache`() =
        runTest {
            val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
            // Broken off a megabyte in, with that much safely on the phone.
            val partial = File(temporary.newFolder(), "1.partial")
            repeat(3) { nas.drops += MB + 1L }
            var synced = 0L
            assertThrows(ConnectionLost::class.java) {
                runBlocking {
                    offline.download(
                        NEMO,
                        partial,
                        from = 0,
                        fingerprintOf(bytes),
                        size = 3L * MB,
                        modified = 1,
                        synced = { synced = it },
                    )
                }
            }
            nas.drops.clear()
            cache.fetch(NEMO).close()
            val read = nas.read
            val told = mutableListOf<Long>()

            val copy = keep(fingerprintOf(bytes), synced, partial) { done, _ -> told += done }

            copy.use { assertArrayEquals(bytes, it.file.readBytes()) }
            assertEquals(MB.toLong(), told.first())
            assertEquals(read, nas.read)
        }

    @Test
    fun `a book changed on its server since the library looked is kept as it is now`() = runTest {
        val before = put("/Books/Little Nemo.cbz", 3 * MB)
        cache.fetch(NEMO).close()
        // Rewritten at the same size, as only its time says.
        val now = Random(1).nextBytes(3 * MB).also { nas.put("/Books/Little Nemo.cbz", it, 2) }

        val copy = keep(fingerprintOf(before))

        copy.use {
            assertArrayEquals(now, it.file.readBytes())
            assertEquals(fingerprintOf(now), it.fingerprint)
        }
    }

    @Test
    fun `a book in the cache is kept as it is while its server's out of reach`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        cache.fetch(NEMO).close()
        nas.reachable = false

        val copy = keep(fingerprintOf(bytes))

        copy.use { assertArrayEquals(bytes, it.file.readBytes()) }
    }

    @Test
    fun `a book in the cache isn't kept from a server that's gone, as no other book is`() =
        runTest {
            val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
            cache.fetch("server:nas/Books/Little Nemo.cbz").close()
            server = null

            val gone =
                assertThrows(FileSystemException.NotFound::class.java) {
                    runBlocking {
                        offline.download(
                            "server:nas/Books/Little Nemo.cbz",
                            File(temporary.newFolder("job"), "1.partial"),
                            from = 0,
                            fingerprint = fingerprintOf(bytes),
                        )
                    }
                }

            assertEquals(FetchFailure.ServerGone, failureOf(gone))
            assertEquals(emptySet<String>(), offline.fingerprints.value)
        }

    private companion object {
        const val MB = 1024 * 1024

        /** Little Nemo, on the NAS. */
        const val NEMO = "server:nas/Books/Little Nemo.cbz"
    }
}
