package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.FetchedCopy
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.HostKey
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.Readers
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Opening a book on a server: fetched, or kept from before, then read from its copy. */
class ServerBookViewModelTest {
    // Queued, as the main thread is on a device.
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val folder = TemporaryFolder()

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas.lan", port = 22)
    private var servers = listOf(server)

    /** What connecting to the server gets: its files, unless a test has it otherwise. */
    private var connect: () -> FileSystem = { nas }
    private val locations =
        Locations(
            device = DeviceFileSystem(),
            serverOf = { id -> servers.find { it.id == id } },
            connect = { connect() },
        )
    private var cap = 1L shl 30
    private val fetched by lazy {
        FetchedBooks(File(folder.root, "fetched"), locations, allocate = { _, _ -> }, cap = cap)
    }
    private val offline by lazy {
        FetchedBooks(File(folder.root, "offline"), locations, allocate = { _, _ -> })
    }
    private val settings = KendaiSettings(MemoryStore())
    private val readers = Readers()
    private var opened = 0

    /** The servers the library was told to look through again: a file changed, or out of reach. */
    private val changed = mutableListOf<String>()

    private fun bookTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            readers.leave()
        }
    }

    /** Puts a file of [size] bytes on the NAS at [path]: its bytes. */
    private fun put(path: String, size: Int = 3 * MB): ByteArray =
        Random(path.hashCode()).nextBytes(size).also { nas.put(path, it) }

    private fun fingerprintOf(bytes: ByteArray) = Fingerprint.of(CountingSource(bytes))

    private fun opening(
        book: ReadBook,
        rewritten: suspend () -> Unit = {},
        complete: suspend (FetchedCopy) -> Unit = {},
    ): ServerBookViewModel {
        val factory = viewModelFactory {
            initializer {
                ServerBookViewModel(
                    book = book,
                    fetched = fetched,
                    offline = offline,
                    serverOf = { id -> servers.find { it.id == id } },
                    settings = settings,
                    einkScreen = false,
                    onChanged = { changed += it },
                    complete = complete,
                    onRewritten = rewritten,
                )
            }
        }
        return readers.open("book ${++opened}", factory, ServerBookViewModel::class)
    }

    private suspend fun ServerBookViewModel.ready() =
        state.first { it !is ServerBookUiState.Fetching } as ServerBookUiState.Ready

    private suspend fun ServerBookViewModel.failed() =
        state.first { it !is ServerBookUiState.Fetching } as ServerBookUiState.Failed

    /** What's left in the copies' folder: files only. */
    private fun leftovers(): List<String> =
        File(folder.root, "fetched").walk().filter { it.isFile }.map { it.name }.toList()

    @Test
    fun `a server's book is fetched, saying how far it's got, then read from its copy`() =
        bookTest {
            val bytes = put("/Comics/Little Nemo.cbz")
            val fingerprint = fingerprintOf(bytes)
            val gate = CountDownLatch(1)
            connect = { Held(nas, gate, from = MB.toLong()) }
            val opening =
                opening(ReadBook(fingerprint, "server:nas/Comics/Little Nemo.cbz", "Little Nemo"))

            val fetching =
                opening.state.first { it is ServerBookUiState.Fetching && it.done >= MB }
                    as ServerBookUiState.Fetching
            gate.countDown()
            val ready = opening.ready()

            assertEquals("Little Nemo", fetching.title)
            assertEquals("NAS", fetching.server)
            assertEquals(MB.toLong() to 3L * MB, fetching.done to fetching.size)
            assertEquals(fingerprint, ready.book.fingerprint)
            assertEquals("Little Nemo", ready.book.title)
            assertEquals("Little Nemo.cbz", ready.book.name)
            assertArrayEquals(bytes, File(ready.book.path).readBytes())
            assertEquals(emptyList<String>(), changed)
        }

    @Test
    fun `a copy completes its book first, as the library may know it only in part`() = bookTest {
        val bytes = put("/Books/Kokoro.epub")
        val book = ReadBook(fingerprintOf(bytes), "server:nas/Books/Kokoro.epub", "Kokoro")
        val completed = mutableListOf<ByteArray>()
        val states = mutableListOf<ServerBookUiState>()
        lateinit var opening: ServerBookViewModel
        opening =
            opening(book) { copy ->
                states += opening.state.value
                completed += copy.file.readBytes()
            }

        opening.ready()

        assertArrayEquals(bytes, completed.single())
        assertTrue(states.single() is ServerBookUiState.Fetching)
    }

    @Test
    fun `a copy kept from before opens at once, without asking its server, reached or not`() =
        bookTest {
            val fingerprint = fingerprintOf(put("/Books/Kokoro.epub"))
            val book = ReadBook(fingerprint, "server:nas/Books/Kokoro.epub", "Kokoro")
            opening(book).ready()
            nas.reachable = false
            nas.asked.clear()
            nas.listed.clear()

            val ready = opening(book).ready()

            assertEquals(fingerprint, ready.book.fingerprint)
            assertEquals(emptyList<String>(), nas.asked + nas.listed)
        }

    @Test
    fun `a book kept offline opens from its copy, without asking its server`() = bookTest {
        val bytes = put("/Comics/Little Nemo.cbz")
        val kept = offline.fetch("server:nas/Comics/Little Nemo.cbz").use { it.file }
        nas.reachable = false
        val asked = nas.asked.size

        val ready =
            opening(ReadBook(fingerprintOf(bytes), "server:nas/Comics/Little Nemo.cbz")).ready()

        assertEquals(kept.invariantSeparatorsPath, ready.book.path)
        assertEquals(asked, nas.asked.size)
    }

    @Test
    fun `a server out of reach says so, and Try again fetches the book once it's back`() =
        bookTest {
            val fingerprint = fingerprintOf(put("/Books/Kokoro.epub"))
            nas.reachable = false
            val opening = opening(ReadBook(fingerprint, "server:nas/Books/Kokoro.epub", "Kokoro"))

            val failed = opening.failed()
            assertEquals(FetchFailure.OutOfReach, failed.why)
            assertEquals(server, failed.server)
            assertEquals("Kokoro", failed.title)
            // The library looks again, which finds the server out of reach and lists its books by
            // their copies on the device.
            assertEquals(listOf("nas"), changed)

            nas.reachable = true
            opening.retry()
            assertEquals(fingerprint, opening.ready().book.fingerprint)
        }

    @Test
    fun `a dropped connection is made again, and the book opens`() = bookTest {
        val fingerprint = fingerprintOf(put("/Books/Kokoro.epub"))
        nas.drops += MB.toLong()

        val ready = opening(ReadBook(fingerprint, "server:nas/Books/Kokoro.epub")).ready()

        assertEquals(fingerprint, ready.book.fingerprint)
        assertEquals(2, nas.asked.size)
    }

    @Test
    fun `a connection that keeps dropping is out of reach, and leaves nothing behind`() = bookTest {
        val fingerprint = fingerprintOf(put("/Books/Kokoro.epub"))
        repeat(3) { nas.drops += MB.toLong() }

        val opening = opening(ReadBook(fingerprint, "server:nas/Books/Kokoro.epub"))

        assertEquals(FetchFailure.OutOfReach, opening.failed().why)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `leaving while the book's on its way stops it, leaving nothing behind`() = bookTest {
        val fingerprint = fingerprintOf(put("/Comics/Little Nemo.cbz", 4 * MB))
        val gate = CountDownLatch(1)
        connect = { Held(nas, gate, from = MB.toLong()) }
        val opening = opening(ReadBook(fingerprint, "server:nas/Comics/Little Nemo.cbz"))
        opening.state.first { it is ServerBookUiState.Fetching && it.done >= MB }

        val leaving = launch { readers.leave() }
        // Left before the server answers again.
        yield()
        gate.countDown()
        leaving.join()

        assertTrue(nas.read < 4 * MB)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `a book called off from its notification goes back, as Cancel does`() = bookTest {
        val fingerprint = fingerprintOf(put("/Comics/Little Nemo.cbz", 4 * MB))
        val gate = CountDownLatch(1)
        connect = { Held(nas, gate, from = MB.toLong()) }
        val opening = opening(ReadBook(fingerprint, "server:nas/Comics/Little Nemo.cbz"))
        opening.state.first { it is ServerBookUiState.Fetching && it.done >= MB }

        fetched.cancel(fetched.opening.value.single().id)
        gate.countDown()

        opening.state.first { it is ServerBookUiState.Fetching && it.calledOff }
        assertTrue(nas.read < 4 * MB)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `a server that turns kendai away says why, with the server to edit`() = bookTest {
        val fingerprint = fingerprintOf(put("/Books/Kokoro.epub"))
        val refusals =
            listOf(
                FileSystemException.AuthFailed("nas.lan") to FetchFailure.LoginRefused,
                FileSystemException.GuestRefused("nas.lan") to FetchFailure.GuestRefused,
                FileSystemException.BadKey() to FetchFailure.BadKey,
                FileSystemException.SecurityKeyNeeded() to FetchFailure.SecurityKey,
                FileSystemException.Incompatible("nas.lan") to FetchFailure.Incompatible,
                FileSystemException.ShareMissing("Books") to FetchFailure.ShareMissing,
                FileSystemException.HostKeyUnknown(KEY) to FetchFailure.KeyUnknown,
                FileSystemException.HostKeyChanged(KEY, KEY) to FetchFailure.KeyChanged,
                FileSystemException.AccessDenied("/Books/Kokoro.epub") to FetchFailure.Locked,
            )
        for ((refusal, why) in refusals) {
            connect = { Refusing(refusal) }
            locations.keepOnly(emptyList())

            val failed = opening(ReadBook(fingerprint, "server:nas/Books/Kokoro.epub")).failed()

            assertEquals(why, failed.why)
            assertEquals(server, failed.server)
        }
    }

    @Test
    fun `a book the server says is gone is gone from it`() = bookTest {
        val failed = opening(ReadBook("gone", "server:nas/Books/Gone.epub", "Gone")).failed()

        assertEquals(FetchFailure.Gone, failed.why)
        assertEquals("Gone.epub", failed.name)
        assertEquals(server, failed.server)
    }

    @Test
    fun `a book on a server that's no longer kendai's says so`() = bookTest {
        servers = emptyList()

        val failed = opening(ReadBook("any", "server:nas/Books/Kokoro.epub")).failed()

        assertEquals(FetchFailure.ServerGone, failed.why)
        assertNull(failed.server)
    }

    @Test
    fun `a server removed while its book's on its way says it's no longer kendai's`() = bookTest {
        val fingerprint = fingerprintOf(put("/Comics/Little Nemo.cbz", 4 * MB))
        val gate = CountDownLatch(1)
        connect = { Held(nas, gate, from = MB.toLong()) }
        val opening = opening(ReadBook(fingerprint, "server:nas/Comics/Little Nemo.cbz"))
        opening.state.first { it is ServerBookUiState.Fetching && it.done >= MB }

        servers = emptyList()
        nas.opened.single().second.failing = true
        gate.countDown()
        val failed = opening.failed()

        assertEquals(FetchFailure.ServerGone, failed.why)
        assertNull(failed.server)
    }

    @Test
    fun `a book changed since the library looked opens as the book it is now, and it looks again`() =
        bookTest {
            val now = fingerprintOf(put("/Books/Kokoro.epub"))

            val ready = opening(ReadBook("before", "server:nas/Books/Kokoro.epub")).ready()

            assertEquals(now, ready.book.fingerprint)
            assertEquals(listOf("nas"), changed)
        }

    @Test
    fun `a copy of a file written again at the same size and date opens, and it's read again`() =
        bookTest {
            val bytes = put("/Books/Kokoro.epub")
            val book = ReadBook(fingerprintOf(bytes), "server:nas/Books/Kokoro.epub", "Kokoro")
            opening(book).ready()
            readers.leave()
            // As a tool that keeps a file's date may write it.
            nas.put("/Books/Kokoro.epub", Random(7).nextBytes(bytes.size))
            val told = CompletableDeferred<Unit>()

            val ready = opening(book, rewritten = { told.complete(Unit) }).ready()
            told.await()

            assertEquals(book.fingerprint, ready.book.fingerprint)
            assertEquals(listOf("nas"), changed)
        }

    @Test
    fun `leaving a server's book lets go of its copy, so it can make room`() = bookTest {
        cap = 4L * MB
        val first = fingerprintOf(put("/Comics/One.cbz"))
        val second = fingerprintOf(put("/Comics/Two.cbz"))
        opening(ReadBook(first, "server:nas/Comics/One.cbz")).ready()
        readers.leave()

        fetched.fetch("server:nas/Comics/Two.cbz").close()

        assertNull(fetched.kept(first))
        fetched.kept(second).use { assertEquals(second, it?.fingerprint) }
    }

    /** A server that turns kendai away with [refusal], whatever's asked of it. */
    private class Refusing(private val refusal: FileSystemException) : FileSystem {
        override suspend fun list(path: String): List<Entry> = throw refusal

        override suspend fun open(path: String): Source = throw refusal

        override suspend fun find(path: String): Entry = throw refusal

        override suspend fun create(path: String): Sink = throw refusal

        override suspend fun makeFolder(path: String) = throw refusal

        override suspend fun rename(from: String, to: String): Boolean = throw refusal

        override suspend fun delete(path: String) = throw refusal
    }

    /** [server], whose files hold back reads [from] a byte on until [gate] opens. */
    private class Held(
        private val server: FileSystem,
        private val gate: CountDownLatch,
        private val from: Long,
    ) : FileSystem by server {
        override suspend fun open(path: String): Source {
            val source = server.open(path)
            // Not by delegation, which would pass its stream on to the source's, past the hold.
            return object : Source {
                override val size = source.size

                override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
                    if (position >= from) gate.await(WAIT_SECONDS, TimeUnit.SECONDS)
                    return source.read(position, into, at, length)
                }

                override fun close() = source.close()
            }
        }
    }

    private companion object {
        const val MB = 1024 * 1024
        const val WAIT_SECONDS = 10L
        val KEY = HostKey("ssh-ed25519", "SHA256:test-key")
    }
}
