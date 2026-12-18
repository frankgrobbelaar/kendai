package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A book on its way to be opened, called off from its notification. */
class FetchCalledOffTest {
    @get:Rule val temporary = TemporaryFolder()

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val locations =
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nas })

    /** Where the copies are kept. */
    private val folder by lazy { temporary.newFolder("fetched") }

    private fun fetched() = FetchedBooks(folder, locations, allocate = { _, _ -> })

    /** A file on the server of [size] made-up bytes, at [path]. */
    private fun put(path: String, size: Int) {
        nas.put(path, Random(path.hashCode()).nextBytes(size))
    }

    @Test
    fun `a fetch called off from its notification stops, saying so, and leaves nothing behind`() =
        runTest {
            put("/Books/Little Nemo.cbz", 4 * MB)
            val books = fetched()

            assertThrows(FetchedBooks.CalledOff::class.java) {
                runBlocking {
                    books.fetch("server:nas/Books/Little Nemo.cbz") { done, _ ->
                        if (done >= MB) books.cancel(books.opening.value.single().id)
                    }
                }
            }

            assertTrue(nas.read < 4 * MB)
            assertEquals(emptyList<FetchedBooks.Opening>(), books.opening.value)
            assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
        }

    @Test
    fun `a fetch called off just as it's come says so all the same, its copy kept but closed`() =
        runTest {
            put("/Books/Kokoro.epub", 2 * MB)
            val books = fetched()

            assertThrows(FetchedBooks.CalledOff::class.java) {
                runBlocking {
                    books.fetch("server:nas/Books/Kokoro.epub") { done, size ->
                        if (done == size) books.cancel(books.opening.value.single().id)
                    }
                }
            }

            // Kept, as it's whole, for the next time it's wanted; and closed, so it goes at once.
            val kept = books.fingerprints.value.single()
            books.remove(kept)
            assertFalse(File(folder, kept).exists())
        }

    private companion object {
        const val MB = 1024 * 1024
    }
}
