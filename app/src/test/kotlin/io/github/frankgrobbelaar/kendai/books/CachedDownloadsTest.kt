package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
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

    @Test
    fun `a download of a book fetched to be read already is copied from the cache`() = runTest {
        val bytes = put("/Books/Little Nemo.cbz", 3 * MB)
        cache.fetch("server:nas/Books/Little Nemo.cbz").close()

        val copy =
            offline.download(
                "server:nas/Books/Little Nemo.cbz",
                File(temporary.newFolder("job"), "1.partial"),
                from = 0,
                fingerprint = fingerprintOf(bytes),
            )

        copy.use { assertArrayEquals(bytes, it.file.readBytes()) }
        // Read from the NAS once, as it was fetched to be read.
        assertEquals(bytes.size.toLong(), nas.read)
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
    }
}
