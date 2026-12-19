package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.servers.Server
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Which copy of a server's file opens, and whether it's still the file as it is on the server. */
class CopyOfTheFileTest {
    @get:Rule val temporary = TemporaryFolder()

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val locations =
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nas })

    /** The time, in milliseconds, as the copies are told it. */
    private var now = 1L

    private fun fetched() =
        FetchedBooks(
            temporary.newFolder("fetched"),
            locations,
            allocate = { _, _ -> },
            clock = { now },
        )

    /** A file on the server of [size] made-up bytes, at [path]: its bytes. */
    private fun put(path: String, size: Int): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nas.put(path, it) }

    /** Fetches [path] on the server and lets go of the copy, ticking the clock: its fingerprint. */
    private suspend fun FetchedBooks.fetchAndClose(path: String): String {
        now++
        return fetch("server:nas$path").use { it.fingerprint }
    }

    @Test
    fun `twins byte for byte under other extensions each open as the file they're of`() = runTest {
        val bytes = put("/Comics/Nemo.cbz", MB)
        nas.put("/Comics/Nemo.zip", bytes)
        val fetched = fetched()
        val fingerprint = fetched.fetchAndClose("/Comics/Nemo.cbz")
        // Only the CBZ is on the phone: the ZIP's fetched as itself.
        assertNull(fetched.kept(fingerprint, "Nemo.zip"))

        fetched.fetchAndClose("/Comics/Nemo.zip")

        fetched.kept(fingerprint).use { assertEquals("Nemo.zip", it?.file?.name) }
        fetched.kept(fingerprint, "NEMO.CBZ").use { assertEquals("Nemo.cbz", it?.file?.name) }
        fetched.kept(fingerprint, "Nemo.zip").use { assertEquals("Nemo.zip", it?.file?.name) }
    }

    @Test
    fun `a file written again at the same size and date is told from its copy by its samples`() =
        runTest {
            val bytes = put("/Books/Kokoro.epub", 3 * MB)
            val fetched = fetched()

            fetched.fetch("server:nas/Books/Kokoro.epub").use { copy ->
                assertFalse(fetched.rewritten("server:nas/Books/Kokoro.epub", copy))
                nas.put("/Books/Kokoro.epub", Random(7).nextBytes(bytes.size))
                assertTrue(fetched.rewritten("server:nas/Books/Kokoro.epub", copy))
                // One out of reach can't be told; one of another size is the library's to find.
                nas.reachable = false
                assertFalse(fetched.rewritten("server:nas/Books/Kokoro.epub", copy))
                nas.reachable = true
                nas.put("/Books/Kokoro.epub", Random(7).nextBytes(MB))
                assertFalse(fetched.rewritten("server:nas/Books/Kokoro.epub", copy))
            }
        }

    private companion object {
        const val MB = 1024 * 1024
    }
}
