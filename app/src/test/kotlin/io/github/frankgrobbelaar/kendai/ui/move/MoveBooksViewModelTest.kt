package io.github.frankgrobbelaar.kendai.ui.move

import androidx.lifecycle.SavedStateHandle
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.jobs.FileChange
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.FolderTree
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.folders.FolderChoice
import io.github.frankgrobbelaar.kendai.ui.folders.Holding
import io.github.frankgrobbelaar.kendai.ui.folders.ListingFailure
import io.github.frankgrobbelaar.kendai.ui.library.Place
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Move or copy: choosing a folder on the device or a server, and handing the books to a job. */
// The test scheduler's advanceUntilIdle, to list and count folders.
@OptIn(ExperimentalCoroutinesApi::class)
class MoveBooksViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val temporary = TemporaryFolder()

    private val root by lazy { temporary.root.toPath().invariantSeparatorsPathString }
    private val nas = FakeServer()
    private val server =
        Server(
            id = "nas",
            name = "NAS",
            kind = Server.Kind.Sftp,
            host = "nas",
            port = 22,
            folder = "Books",
        )
    private val onNas = Place.OnServer("nas", "NAS")

    /** What the server's asked at once, and the most it's been asked at once. */
    private var asking = 0
    private var mostAsked = 0

    /** Holds the server's answers to what's asked of the folders in its Books, until it comes. */
    private var answer: CompletableDeferred<Unit>? = null

    /** The server, as slow as [answer] makes it. */
    private val slowNas =
        object : FileSystem by nas {
            override suspend fun list(path: String): List<Entry> {
                mostAsked = maxOf(mostAsked, ++asking)
                try {
                    if (path.startsWith("/Books/")) answer?.await()
                    return nas.list(path)
                } finally {
                    asking--
                }
            }
        }
    private val servers = MutableStateFlow(listOf(server))
    private val tree = MutableStateFlow(FolderTree(emptySet()))

    /** The jobs started: their books, what they do, and the servers they reach. */
    private val started = mutableListOf<Triple<List<JobBook>, FileChange, String>>()

    /** A book on the device at [path] in its storage. */
    private fun onDevice(path: String): JobBook {
        val file = File(root, path).apply { parentFile?.mkdirs() }
        file.writeText("A book")
        val name = file.nameWithoutExtension
        return JobBook(file.toPath().invariantSeparatorsPathString, name, name, file.length())
    }

    private fun TestScope.screen(
        vararg books: JobBook,
        saved: SavedStateHandle = SavedStateHandle(),
    ): MoveBooksViewModel = screenOf(books.map(::listOf), saved)

    /** The screen for [books], each by its files, with the library knowing the [copies] of each. */
    private fun TestScope.screenOf(
        books: List<List<JobBook>>,
        saved: SavedStateHandle = SavedStateHandle(),
        copies: Map<String, List<String>> = emptyMap(),
    ): MoveBooksViewModel {
        val io = StandardTestDispatcher(testScheduler)
        return MoveBooksViewModel(
            books = { books },
            copiesOf = { copies[it].orEmpty() },
            servers = servers,
            tree = tree,
            files =
                Locations(
                    device = DeviceFileSystem(io),
                    serverOf = { id -> servers.value.find { it.id == id } },
                    connect = { slowNas },
                ),
            start = { moved, change, reached -> started += Triple(moved, change, reached) },
            saved = saved,
            root = root,
        )
    }

    @Test
    fun `opens where the first book is, each folder with the books it holds`() = runTest {
        val kokoro = onDevice("Books/Kokoro.epub")
        onDevice("Books/Classics/Emma.epub")
        onDevice("Books/Classics/Persuasion.epub")
        File(root, "Books/Empty").mkdirs()
        File(root, "Books/.hidden").mkdirs()
        File(root, "Android").mkdirs()
        val screen = screen(kokoro)
        advanceUntilIdle()

        val state = screen.state.value
        assertEquals(listOf(Crumb("", root), Crumb("Books", "$root/Books")), state.crumbs)
        assertEquals(listOf("Classics", "Empty"), state.folders?.map { it.name })
        val counted = state.folders?.map { (it.holding as Holding.Books).count.books }
        assertEquals(listOf(2, 0), counted)
        // Kokoro's in Books already: there's nothing to move or copy there.
        assertTrue(state.here)
        assertFalse(state.canStart)

        screen.open("$root/Books/Classics")
        advanceUntilIdle()
        assertTrue(screen.state.value.canStart)
        assertTrue(screen.up())
        assertTrue(screen.up())
        advanceUntilIdle()
        // Apps' own folder at the top isn't offered, and the top is as far up as it goes.
        assertEquals(listOf("Books"), screen.state.value.folders?.map { it.name })
        assertFalse(screen.up())
    }

    @Test
    fun `a server's folders are offered from where kendai starts on it`() = runTest {
        nas.put("/Books/Holmes/Hound.epub", ByteArray(100))
        nas.folder("/Books/Travel")
        nas.put("/Films/Film.epub", ByteArray(100))
        val screen = screen(onDevice("Kokoro.epub"))
        advanceUntilIdle()

        screen.showPlace(onNas)
        advanceUntilIdle()

        val state = screen.state.value
        assertEquals(listOf(Place.Device, onNas), state.places)
        assertEquals(onNas, state.place)
        assertEquals(listOf(Crumb("", "server:nas/Books")), state.crumbs)
        assertEquals(listOf("Holmes", "Travel"), state.folders?.map { it.name })
        assertTrue(state.canStart)
        assertFalse(screen.up())
    }

    @Test
    fun `a server's folder opened waits its turn among the counts, four things asked at once`() =
        runTest {
            repeat(5) { nas.put("/Books/Shelf$it/Book.epub", ByteArray(100)) }
            val screen = screen(onDevice("Kokoro.epub"))
            advanceUntilIdle()
            answer = CompletableDeferred()

            // Four of the counts are asked for, and wait for the server's answers.
            screen.showPlace(onNas)
            advanceUntilIdle()
            screen.open("server:nas/Books/Shelf0")
            advanceUntilIdle()
            assertEquals(4, mostAsked)

            checkNotNull(answer).complete(Unit)
            advanceUntilIdle()
            assertEquals(4, mostAsked)
            assertEquals(emptyList<FolderChoice>(), screen.state.value.folders)
        }

    @Test
    fun `moves or copies the books into the folder open, once, naming the servers reached`() =
        runTest {
            tree.value = FolderTree(setOf("$root/Books"), leftOut = setOf("$root/Books/Comics"))
            File(root, "Books/Comics").mkdirs()
            nas.put("/Books/Holmes/Hound.epub", ByteArray(100))
            val kokoro = onDevice("Download/Kokoro.epub")
            val hound = JobBook("server:nas/Books/Holmes/Hound.epub", "Hound", "hound", 100)
            val screen = screen(kokoro, hound)
            advanceUntilIdle()
            // Download isn't a folder the library looks in.
            assertFalse(screen.state.value.inLibrary)

            // Nor is one left out of a library folder.
            screen.open("$root/Books/Comics")
            advanceUntilIdle()
            assertFalse(screen.state.value.inLibrary)

            screen.open("$root/Books")
            advanceUntilIdle()
            assertTrue(screen.state.value.inLibrary)
            screen.start(copies = true, named = "Books")
            screen.start(copies = false, named = "Books")
            advanceUntilIdle()

            val copy = FileChange.Move("$root/Books", copies = true, named = "Books")
            assertEquals(listOf(Triple(listOf(kokoro, hound), copy, "NAS")), started)
            assertTrue(screen.state.value.started)
        }

    @Test
    fun `a book with several files moves one, on the same storage, or the device's`() = runTest {
        File(root, "Books/Classics").mkdirs()
        nas.folder("/Books/Holmes")
        val kokoro = onDevice("Download/Kokoro.epub")
        val kokoroOnNas = kokoro.copy(path = "server:nas/Books/Kokoro.epub")
        val hound = JobBook("server:nas/Books/Hound.epub", "Hound", "hound", 100)
        val houndOnBox = hound.copy(path = "server:box/Hound.epub")
        val screen = screenOf(listOf(listOf(kokoroOnNas, kokoro), listOf(houndOnBox, hound)))
        advanceUntilIdle()

        // To the device: Kokoro's own there; Hound has none, so the first. Their others stay.
        screen.open("$root/Books/Classics")
        advanceUntilIdle()
        val state = screen.state.value
        assertEquals(listOf(kokoro.path, houndOnBox.path), state.from)
        assertEquals(kokoro.size + houndOnBox.size, state.size)
        assertEquals(2, state.others)
        screen.start(copies = false, named = "Classics")
        advanceUntilIdle()
        assertEquals(listOf(kokoro, houndOnBox), started.single().first)

        // To the NAS: each one already on it, which is a rename there.
        val again = screenOf(listOf(listOf(kokoro, kokoroOnNas), listOf(houndOnBox, hound)))
        advanceUntilIdle()
        again.open("server:nas/Books/Holmes")
        advanceUntilIdle()
        again.start(copies = false, named = "Holmes")
        advanceUntilIdle()
        assertEquals(listOf(kokoroOnNas, hound), started.last().first)
    }

    @Test
    fun `a book with a copy in the folder open is there already, and nothing of it goes`() =
        runTest {
            File(root, "Books/Classics").mkdirs()
            val kokoro = onDevice("Download/Kokoro.epub")
            val kokoroOnNas = kokoro.copy(path = "server:nas/Books/Kokoro.epub")
            val emma = onDevice("Books/Emma.epub")

            // It opens where Kokoro is on the phone, with nothing to do: the NAS's copy stays.
            val alone = screenOf(listOf(listOf(kokoro, kokoroOnNas)))
            advanceUntilIdle()
            assertEquals("$root/Download", alone.state.value.crumbs.last().location)
            assertTrue(alone.state.value.here)
            assertFalse(alone.state.value.canStart)

            // With Emma too, only she goes into Download, and only what she holds counts.
            val screen = screenOf(listOf(listOf(kokoroOnNas, kokoro), listOf(emma)))
            advanceUntilIdle()
            screen.open("$root/Download")
            advanceUntilIdle()
            val state = screen.state.value
            assertFalse(state.here)
            assertEquals(listOf(emma.path), state.from)
            assertEquals(emma.size, state.size)
            assertEquals(0, state.others)
            // Into another folder, both go, and the size is worked out again.
            screen.open("$root/Books/Classics")
            advanceUntilIdle()
            assertEquals(kokoro.size + emma.size, screen.state.value.size)
            assertEquals(1, screen.state.value.others)

            screen.open("$root/Download")
            advanceUntilIdle()
            screen.start(copies = false, named = "Download")
            advanceUntilIdle()
            assertEquals(listOf(emma), started.single().first)
        }

    @Test
    fun `a file chosen in Folders is there already where another of its book's copies is`() =
        runTest {
            File(root, "Books/Classics").mkdirs()
            val kokoro = onDevice("Download/Kokoro.epub")
            val inBooks = onDevice("Books/Kokoro.epub").path
            val copies = mapOf(kokoro.fingerprint to listOf(kokoro.path, inBooks))
            val screen = screenOf(listOf(listOf(kokoro)), copies = copies)
            advanceUntilIdle()

            // Into Books, where the library has another copy: nothing goes.
            screen.open("$root/Books")
            advanceUntilIdle()
            assertTrue(screen.state.value.here)
            assertEquals(emptyList<String>(), screen.state.value.from)
            assertFalse(screen.state.value.canStart)
            screen.start(copies = false, named = "Books")
            advanceUntilIdle()
            assertEquals(emptyList<Triple<List<JobBook>, FileChange, String>>(), started)

            // Elsewhere, the file chosen goes, and the copy in Books stays where it is.
            screen.open("$root/Books/Classics")
            advanceUntilIdle()
            assertEquals(listOf(kokoro.path), screen.state.value.from)
            assertEquals(1, screen.state.value.others)
        }

    @Test
    fun `a server out of reach says so, and is listed again when asked`() = runTest {
        nas.folder("/Books/Holmes")
        val screen = screen(onDevice("Kokoro.epub"))
        advanceUntilIdle()
        nas.reachable = false

        screen.showPlace(onNas)
        advanceUntilIdle()
        assertEquals(ListingFailure.NoAnswer, screen.state.value.failure)
        assertFalse(screen.state.value.canStart)

        nas.reachable = true
        screen.retry()
        advanceUntilIdle()
        assertNull(screen.state.value.failure)
        assertEquals(listOf("Holmes"), screen.state.value.folders?.map { it.name })
    }

    @Test
    fun `the folder open outlives kendai being closed behind its back`() = runTest {
        val kokoro = onDevice("Books/Kokoro.epub")
        File(root, "Books/Classics").mkdirs()
        val saved = SavedStateHandle()
        screen(kokoro, saved = saved).open("$root/Books/Classics")
        advanceUntilIdle()

        val again = screen(kokoro, saved = saved)
        advanceUntilIdle()

        assertEquals("$root/Books/Classics", again.state.value.crumbs.last().location)
    }
}
