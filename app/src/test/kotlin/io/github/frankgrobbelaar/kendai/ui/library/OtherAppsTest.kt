package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.io.FileDescriptor
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Share and Open with: which file of each book another app is handed, fetched first if it must. */
@OptIn(ExperimentalCoroutinesApi::class)
class OtherAppsTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val temporary = TemporaryFolder()

    private val nasFiles = FakeServer()
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private var server: Server? = nas
    private val locations =
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nasFiles })

    private lateinit var fetched: FetchedBooks
    private lateinit var offline: FetchedBooks

    private fun TestScope.otherApps(): OtherAppsViewModel {
        val io = StandardTestDispatcher(testScheduler)
        val allocate = { _: FileDescriptor, _: Long -> }
        fetched = FetchedBooks(temporary.newFolder("fetched"), locations, allocate, io = io)
        offline = FetchedBooks(temporary.newFolder("offline"), locations, allocate, io = io)
        return OtherAppsViewModel(
            fetched,
            offline,
            serverOf = { id -> server?.takeIf { it.id == id } },
        )
    }

    /** A book of made-up bytes on the NAS at [path], as the library lists it: its bytes. */
    private fun onNas(path: String, size: Int = 3 * 64 * 1024): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nasFiles.put(path, it) }

    private fun book(path: String, fingerprint: String = path) =
        BookItem(
            fingerprint = fingerprint,
            path = path,
            title = path.substringAfterLast('/').substringBefore('.'),
            author = "",
            format = BookFormat.of(path) ?: BookFormat.Epub,
            meta = "",
            cover = null,
            kind = BookKind.Book,
            excerpt = "",
            addedAt = 0,
        )

    /** Every state the screen sees, from now on. */
    private fun TestScope.seen(otherApps: OtherAppsViewModel): List<Handing> {
        val seen = mutableListOf<Handing>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            otherApps.state.toList(seen)
        }
        return seen
    }

    @Test
    fun `a book's file on the device is handed over as it is, before one on a server`() = runTest {
        val otherApps = otherApps()
        val file = temporary.newFile("Kokoro.epub")
        val onDevice = book(file.path, fingerprint = "kokoro")
        val onServer = book("server:nas/Books/Kokoro.epub", fingerprint = "kokoro")

        // Chosen on the server, but the device's file needs no fetching.
        assertEquals(onDevice, handedOf(listOf(onServer, onDevice)))
        otherApps.openWith(listOf(onServer, onDevice))
        advanceUntilIdle()

        assertEquals(
            Handing.Ready(HandOver.OpenWith, listOf(Handed(file, BookFormat.Epub))),
            otherApps.state.value,
        )
        assertEquals(emptyList<String>(), nasFiles.asked)
    }

    @Test
    fun `a book kept offline is handed over from its copy, without asking its server`() = runTest {
        val otherApps = otherApps()
        onNas("/Books/Kokoro.epub")
        val fingerprint = offline.fetch("server:nas/Books/Kokoro.epub").use { it.fingerprint }
        val asked = nasFiles.asked.size

        otherApps.share(listOf(listOf(book("server:nas/Books/Kokoro.epub", fingerprint))))
        advanceUntilIdle()

        val ready = otherApps.state.value as Handing.Ready
        val handed = ready.files.single()
        val kept = temporary.root.resolve("offline").canonicalPath
        assertTrue(handed.file.canonicalPath.startsWith(kept))
        assertEquals("application/epub+zip", handed.type)
        assertEquals(asked, nasFiles.asked.size)
    }

    @Test
    fun `a book only on a server is fetched first, saying from where and how far`() = runTest {
        val otherApps = otherApps()
        val bytes = onNas("/Books/Kokoro.epub")
        val device = temporary.newFile("Emma.pdf")
        val seen = seen(otherApps)

        otherApps.share(
            listOf(listOf(book(device.path)), listOf(book("server:nas/Books/Kokoro.epub")))
        )
        advanceUntilIdle()

        val fetching = seen.filterIsInstance<Handing.Fetching>()
        assertEquals("NAS" to "Kokoro", fetching.first().server to fetching.first().title)
        assertEquals(1 to 1, fetching.first().book to fetching.first().books)
        assertEquals(bytes.size.toLong(), fetching.last().size)
        val ready = otherApps.state.value as Handing.Ready
        assertEquals(HandOver.Share, ready.how)
        assertEquals(device, ready.files.first().file)
        assertArrayEquals(bytes, ready.files.last().file.readBytes())
        assertEquals("application/*", typeOfAll(ready.files.map { it.type }))

        otherApps.handedOver()
        assertEquals(Handing.Idle, otherApps.state.value)
        // Its copy stays in the cache, for the other app to read, until room's needed.
        val copy = fetched.kept(Fingerprint.of(ready.files.last().file))
        assertNotNull(copy)
        copy?.close()
    }

    @Test
    fun `a server out of reach is said, and Try again fetches the book once it's back`() = runTest {
        val otherApps = otherApps()
        onNas("/Books/Kokoro.epub")
        nasFiles.reachable = false

        otherApps.share(listOf(listOf(book("server:nas/Books/Kokoro.epub"))))
        advanceUntilIdle()
        assertEquals(
            Handing.Failed(FetchFailure.OutOfReach, "Kokoro.epub", nas),
            otherApps.state.value,
        )

        nasFiles.reachable = true
        otherApps.retry()
        advanceUntilIdle()
        assertTrue(otherApps.state.value is Handing.Ready)
    }

    @Test
    fun `a book on a server no longer kendai's isn't fetched`() = runTest {
        val otherApps = otherApps()
        server = null

        otherApps.openWith(listOf(book("server:nas/Books/Kokoro.epub")))
        advanceUntilIdle()

        assertEquals(
            Handing.Failed(FetchFailure.ServerGone, "Kokoro.epub", server = null),
            otherApps.state.value,
        )
    }

    @Test
    fun `cancelled, nothing is fetched or handed over`() = runTest {
        val otherApps = otherApps()
        onNas("/Books/Kokoro.epub")

        otherApps.share(listOf(listOf(book("server:nas/Books/Kokoro.epub"))))
        otherApps.cancel()
        advanceUntilIdle()

        assertEquals(Handing.Idle, otherApps.state.value)
        assertEquals(emptyList<String>(), nasFiles.asked)
    }

    @Test
    fun `files are sent as the type they share, or the kind, or any`() {
        assertEquals("application/pdf", typeOfAll(listOf("application/pdf", "application/pdf")))
        assertEquals("application/*", typeOfAll(listOf("application/pdf", "application/epub+zip")))
        assertEquals("*/*", typeOfAll(listOf("application/pdf", "text/plain")))
        assertEquals("application/octet-stream", Handed(File("Notes.xyz"), format = null).type)
    }
}
