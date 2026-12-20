package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Downloads to keep that stopped part-way, carried on from what they'd safely written, or started
 * again if their files changed meanwhile.
 */
class DownloadsCarriedOnTest {
    @get:Rule val temporary = TemporaryFolder()

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val locations =
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nas })

    /**
     * The copies kept, on the test's scheduler, so one's stopped by the time whatever asked has.
     */
    private fun TestScope.fetched() =
        FetchedBooks(
            temporary.newFolder("fetched"),
            locations,
            allocate = { _, _ -> },
            io = StandardTestDispatcher(testScheduler),
        )

    /** A file on the server of [size] made-up bytes, at [path]: its bytes. */
    private fun put(path: String, size: Int): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nas.put(path, it) }

    /** The fingerprint of a file of these [bytes]. */
    private fun fingerprintOf(bytes: ByteArray): String = Fingerprint.of(CountingSource(bytes))

    /**
     * Downloads the book of [bytes] at [path] into [partial] with [fetched] until a megabyte of it
     * has come, and stops it there: how much of it is safely on the phone.
     */
    private suspend fun TestScope.stopped(
        fetched: FetchedBooks,
        path: String,
        bytes: ByteArray,
        partial: File,
    ): Long {
        var synced = 0L
        lateinit var downloading: Job
        downloading = launch {
            fetched.download(
                "server:nas$path",
                partial,
                from = 0,
                fingerprint = fingerprintOf(bytes),
                progress = { done, _ -> if (done >= MB) downloading.cancel() },
                synced = { synced = it },
            )
        }
        downloading.join()
        return synced
    }

    @Test
    fun `a download carries on from what it had safely written when it stopped`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        val partial = File(temporary.newFolder("job"), "1.partial")
        val fetched = fetched()
        val synced = stopped(fetched, "/Books/Little Nemo.cbz", bytes, partial)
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
        // Nothing read twice, but the 64 KB before where it carried on, to check they're the same.
        assertEquals(bytes.size + OVERLAP, nas.read)
        assertFalse(partial.exists())
        assertEquals(setOf(copy.fingerprint), fetched.fingerprints.value)
    }

    @Test
    fun `a download of a file that's changed size since starts again`() = runTest {
        val before = put("/Books/Little Nemo.cbz", 3 * MB)
        val partial = File(temporary.newFolder("job"), "1.partial")
        val fetched = fetched()
        val synced = stopped(fetched, "/Books/Little Nemo.cbz", before, partial)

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
    fun `a download carried on into a file rewritten since, where no fingerprint looks, starts again`() =
        runTest {
            val before = put("/Books/Little Nemo.cbz", 3 * MB)
            val partial = File(temporary.newFolder("job"), "1.partial")
            val fetched = fetched()
            val synced = stopped(fetched, "/Books/Little Nemo.cbz", before, partial)
            // Rewritten at the same size, but for a byte it had already, between its samples.
            val after = before.copyOf().apply { this[UNSAMPLED] = (this[UNSAMPLED] + 1).toByte() }
            nas.put("/Books/Little Nemo.cbz", after, modified = 2)
            assertEquals(fingerprintOf(before), fingerprintOf(after))
            assertTrue(synced > UNSAMPLED)

            fetched
                .download(
                    "server:nas/Books/Little Nemo.cbz",
                    partial,
                    from = synced,
                    fingerprint = fingerprintOf(before),
                )
                .use { assertArrayEquals(after, it.file.readBytes()) }
        }

    @Test
    fun `a download carried on into a file changed since, at the same size and time, starts again`() =
        runTest {
            val old = put("/Books/Kokoro.epub", 2 * MB)
            val partial = File(temporary.newFolder("job"), "1.partial")
            val fetched = fetched()
            val synced = stopped(fetched, "/Books/Kokoro.epub", old, partial)
            // As some tools write files, keeping their dates.
            val new = Random(1).nextBytes(2 * MB).also { nas.put("/Books/Kokoro.epub", it) }

            val copy =
                fetched.download(
                    "server:nas/Books/Kokoro.epub",
                    partial,
                    from = synced,
                    fingerprint = fingerprintOf(old),
                )

            copy.use { assertArrayEquals(new, it.file.readBytes()) }
            // What it carried on into is gone.
            assertEquals(setOf(copy.fingerprint), fetched.fingerprints.value)
        }

    @Test
    fun `a download carried on into a file rewritten at the same size and time starts again`() =
        runTest {
            val before = put("/Books/Little Nemo.cbz", 3 * MB)
            val partial = File(temporary.newFolder("job"), "1.partial")
            val fetched = fetched()
            val synced = stopped(fetched, "/Books/Little Nemo.cbz", before, partial)
            // Written again, as cp -p leaves a file, its size and time kept, but for what its
            // fingerprint reads: only the bytes before where it stopped tell.
            val after = Random(2).nextBytes(before.size)
            for (sample in Fingerprint.offsetsOf(after.size.toLong()).map(Long::toInt)) {
                before.copyInto(after, sample, sample, sample + SAMPLE)
            }
            nas.put("/Books/Little Nemo.cbz", after)
            assertEquals(fingerprintOf(before), fingerprintOf(after))

            fetched
                .download(
                    "server:nas/Books/Little Nemo.cbz",
                    partial,
                    from = synced,
                    fingerprint = fingerprintOf(before),
                )
                .use { assertArrayEquals(after, it.file.readBytes()) }
        }

    private companion object {
        const val MB = 1024 * 1024

        /** How much a download carried on reads again of what it had. */
        const val OVERLAP = 64L * 1024

        /** How much of a file each of its fingerprint's samples reads. */
        const val SAMPLE = 64 * 1024

        /** A byte of a 3 MB file that none of its fingerprint's samples reads. */
        const val UNSAMPLED = 500_000
    }
}
