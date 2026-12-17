package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Jobs that delete, rename, move and copy books' files, on the device and a server. */
// Under Robolectric, as a job that stops in a way nobody foresaw is noted down in Android's log.
@RunWith(RobolectricTestRunner::class)
// The test scheduler's advanceUntilIdle, to run jobs to where they wait.
@OptIn(ExperimentalCoroutinesApi::class)
class FileChangeJobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { path(temporary.newFolder("Books")) }
    private val shelf by lazy { path(temporary.newFolder("Shelf")) }
    private val kept by lazy { temporary.newFolder("jobs") }
    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val openBooks = OpenBooks()

    /** What connecting to the NAS gets: its files, unless a test has it otherwise. */
    private var nasFiles: FileSystem = nas

    /** What the jobs told the library, in order. */
    private val told = mutableListOf<String>()

    private val filed =
        object : FileShelf {
            override suspend fun deleted(book: JobBook) {
                told += "deleted ${book.path}"
            }

            override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) {
                told += (if (copied) "copied " else "placed ") + "${book.path} at ${to.path}"
            }
        }

    private fun path(folder: File) = folder.toPath().invariantSeparatorsPathString

    /** A book on the device, in [folder], holding [text]. */
    private fun onDevice(name: String, text: String = name, folder: String = books): JobBook {
        File(folder, name).writeText(text)
        return JobBook("$folder/$name", name.substringBeforeLast('.'), name, text.length.toLong())
    }

    /** A book on the NAS of [size] made-up bytes. */
    private fun onNas(name: String, size: Int = 1000): JobBook {
        nas.put("/Books/$name", Random(name.hashCode()).nextBytes(size))
        return JobBook("server:nas/Books/$name", name.substringBeforeLast('.'), name, size.toLong())
    }

    /** Jobs on the test's scheduler, in a scope of their own, as kendai would start them. */
    private fun TestScope.jobs(): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        val locations =
            Locations(device = DeviceFileSystem(io), serverOf = { server }, connect = { nasFiles })
        return Jobs(
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            folder = kept,
            converter = FakeConverter(),
            shelf = { _, _, _, _ -> },
            offline =
                FetchedBooks(
                    temporary.newFolder(),
                    locations,
                    allocate = { _, _ -> },
                    io = io,
                ),
            openBooks = openBooks,
            io = io,
            clock = { 1_000_000L },
            changer = FileChanger(locations, io),
            filed = filed,
        )
    }

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

    @Test
    fun `deletes books for good, on the device and a server`() = runTest {
        val kokoro = onDevice("Kokoro.epub")
        val omoo = onNas("Omoo.epub")
        val jobs = jobs()

        val id = jobs.changeFiles(listOf(kokoro, omoo), FileChange.Delete, servers = "NAS")
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertFalse(File(kokoro.path).exists())
        assertNull(nas.bytesOf("/Books/Omoo.epub"))
        assertEquals(listOf("deleted ${kokoro.path}", "deleted ${omoo.path}"), told)
    }

    @Test
    fun `a book open in the reader is changed only once it's closed, but copied at once`() =
        runTest {
            val kokoro = onDevice("Kokoro.epub")
            val jobs = jobs()
            openBooks.opened(kokoro.fingerprint)

            val copy = jobs.changeFiles(listOf(kokoro), FileChange.Move(shelf, copies = true))
            val delete = jobs.changeFiles(listOf(kokoro), FileChange.Delete)
            advanceUntilIdle()

            assertEquals(Job.Status.Saved, jobs.job(copy).status)
            assertTrue(File(shelf, "Kokoro.epub").exists())
            assertTrue(jobs.job(delete).progress.waiting)
            assertTrue(File(kokoro.path).exists())

            openBooks.closed(kokoro.fingerprint)
            advanceUntilIdle()

            assertEquals(Job.Status.Saved, jobs.job(delete).status)
            assertFalse(File(kokoro.path).exists())
        }

    @Test
    fun `renames books, numbering a name that's taken, and a change of case alone`() = runTest {
        val kokoro = onDevice("Kokoro.epub")
        val botchan = onDevice("botchan.epub")
        onDevice("Natsume Soseki - Kokoro.epub", "another")
        nas.caseSensitive = false
        val omoo = onNas("omoo.epub")
        val names =
            mapOf(
                kokoro.path to "Natsume Soseki - Kokoro.epub",
                botchan.path to "Botchan.epub",
                omoo.path to "Omoo.epub",
            )
        val jobs = jobs()

        val id = jobs.changeFiles(listOf(kokoro, botchan, omoo), FileChange.Rename(names), "NAS")
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertEquals("Kokoro.epub", File(books, "Natsume Soseki - Kokoro (1).epub").readText())
        assertEquals("another", File(books, "Natsume Soseki - Kokoro.epub").readText())
        assertEquals(
            setOf(
                "Natsume Soseki - Kokoro.epub",
                "Natsume Soseki - Kokoro (1).epub",
                "Botchan.epub",
            ),
            File(books).list()?.toSet(),
        )
        assertTrue(nas.bytesOf("/Books/Omoo.epub") != null)
        assertEquals(
            "server:nas/Books/Omoo.epub",
            jobs.job(id).made.getValue(omoo.path).file,
        )
    }

    @Test
    fun `moves a book by renaming it, and copies and moves books between the device and a server`() =
        runTest {
            val kokoro = onDevice("Kokoro.epub")
            val botchan = onDevice("Botchan.epub")
            val omoo = onNas("Omoo.epub", size = 600_000)
            onDevice("Omoo.epub", "another", folder = shelf)
            val jobs = jobs()

            jobs.changeFiles(listOf(kokoro), FileChange.Move(shelf))
            jobs.changeFiles(listOf(botchan), FileChange.Move("server:nas/Books", copies = true))
            jobs.changeFiles(listOf(omoo), FileChange.Move(shelf), "NAS")
            advanceUntilIdle()

            assertFalse(File(kokoro.path).exists())
            assertEquals("Kokoro.epub", File(shelf, "Kokoro.epub").readText())
            assertEquals("Botchan.epub", File(botchan.path).readText())
            assertEquals("Botchan.epub", nas.bytesOf("/Books/Botchan.epub")?.decodeToString())
            assertNull(nas.bytesOf("/Books/Omoo.epub"))
            assertArrayEquals(
                Random("Omoo.epub".hashCode()).nextBytes(600_000),
                File(shelf, "Omoo (1).epub").readBytes(),
            )
            assertEquals("another", File(shelf, "Omoo.epub").readText())
            assertNoParts()
            assertEquals(
                listOf(
                    "placed ${kokoro.path} at $shelf/Kokoro.epub",
                    "copied ${botchan.path} at server:nas/Books/Botchan.epub",
                    "placed ${omoo.path} at $shelf/Omoo (1).epub",
                ),
                told,
            )
        }

    @Test
    fun `a book moved or copied into the folder it's in stays as it is`() = runTest {
        val kokoro = onDevice("Kokoro.epub")
        val jobs = jobs()

        val copy = jobs.changeFiles(listOf(kokoro), FileChange.Move(books, copies = true))
        val move = jobs.changeFiles(listOf(kokoro), FileChange.Move(books))
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.job(copy).status)
        assertEquals(Job.Status.Saved, jobs.job(move).status)
        assertEquals(listOf("Kokoro.epub"), File(books).list()?.toList())
    }

    @Test
    fun `a book a failure leaves under its hidden name stops the job, for Try again to put back`() =
        runTest {
            nas.caseSensitive = false
            val omoo = onNas("omoo.epub")
            var refusing = true
            nasFiles =
                object : FileSystem by nas {
                    override suspend fun rename(from: String, to: String): Boolean {
                        // The book reaches its hidden name, then can go neither on nor back.
                        if (refusing && ".kendai-" in from) {
                            throw FileSystemException.AccessDenied(to)
                        }
                        return nas.rename(from, to)
                    }
                }
            val jobs = jobs()
            val names = mapOf(omoo.path to "Omoo.epub")

            val id = jobs.changeFiles(listOf(omoo), FileChange.Rename(names), "NAS")
            advanceUntilIdle()

            val stopped = jobs.job(id)
            assertEquals(Job.Status.Stopped, stopped.status)
            assertEquals(mapOf(omoo.path to ChangeFailure.Locked), stopped.unchanged)
            assertNotNull(stopped.writing)
            assertNull(nas.bytesOf("/Books/omoo.epub"))

            refusing = false
            jobs.retry(id)
            advanceUntilIdle()

            assertEquals(Job.Status.Saved, jobs.job(id).status)
            assertNotNull(nas.bytesOf("/Books/Omoo.epub"))
            assertNoParts()
        }

    @Test
    fun `a copy that fails part-way leaves the book where it was, and nothing behind`() = runTest {
        val kokoro = onDevice("Kokoro.epub", "x".repeat(2000))
        val botchan = onDevice("Botchan.epub", "y".repeat(2000))
        nas.folder("/Books")
        nas.room = 3000
        val jobs = jobs()

        val id =
            jobs.changeFiles(listOf(kokoro, botchan), FileChange.Move("server:nas/Books"), "NAS")
        advanceUntilIdle()

        // The first fits, and moves; the second doesn't, and stays, and the job says why.
        val job = jobs.job(id)
        assertEquals(Job.Status.Saved, job.status)
        assertEquals(mapOf(botchan.path to ChangeFailure.NoSpace), job.unchanged)
        assertFalse(File(kokoro.path).exists())
        assertEquals(2000, nas.bytesOf("/Books/Kokoro.epub")?.size)
        assertEquals("y".repeat(2000), File(botchan.path).readText())
        assertNull(nas.bytesOf("/Books/Botchan.epub"))
        assertNoParts()
    }

    @Test
    fun `a server that drops mid-copy stops the job, for Try again to carry on`() = runTest {
        val kokoro = onDevice("Kokoro.epub", "x".repeat(2000))
        nas.folder("/Books")
        nas.writeDrops += 1000L
        val jobs = jobs()

        val id = jobs.changeFiles(listOf(kokoro), FileChange.Move("server:nas/Books"), "NAS")
        advanceUntilIdle()

        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(kokoro.path to ChangeFailure.OutOfReach), jobs.job(id).unchanged)
        assertTrue(File(kokoro.path).exists())
        assertNoParts()

        jobs.retry(id)
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertFalse(File(kokoro.path).exists())
        assertEquals(2000, nas.bytesOf("/Books/Kokoro.epub")?.size)
    }

    @Test
    fun `cancelling a copy part-way leaves the book where it was, and nothing behind`() = runTest {
        val omoo = onNas("Omoo.epub", size = 600_000)
        val jobs = jobs()
        var id = 0L
        nasFiles = cancellingAt(300_000) { jobs.cancel(id) }

        id = jobs.changeFiles(listOf(omoo), FileChange.Move(shelf), "NAS")
        advanceUntilIdle()

        assertTrue(jobs.all.value.none { it.id == id })
        assertEquals(600_000, nas.bytesOf("/Books/Omoo.epub")?.size)
        assertEquals(emptyList<String>(), File(shelf).list()?.toList())
    }

    @Test
    fun `what a change was in the middle of as kendai stopped is undone as it starts again`() =
        runTest {
            val omoo = onNas("Omoo.epub")
            val kokoro = onDevice("Kokoro.epub")
            nas.put("/Shelf/.kendai-7.part", ByteArray(100))
            File(kokoro.path).renameTo(File(books, ".kendai-8.part"))
            JobsJournal(File(kept, "jobs.json"))
                .write(
                    listOf(
                        Job(
                            7,
                            into = null,
                            books = listOf(omoo),
                            status = Job.Status.Running,
                            change = FileChange.Move("server:nas/Shelf"),
                            writing = Writing("server:nas/Shelf/.kendai-7.part", omoo.path),
                        ),
                        Job(
                            8,
                            into = null,
                            books = listOf(kokoro),
                            status = Job.Status.Running,
                            change = FileChange.Rename(mapOf(kokoro.path to "kokoro.epub")),
                            writing = Writing("$books/.kendai-8.part", kokoro.path),
                        ),
                    )
                )

            val jobs = jobs()
            advanceUntilIdle()

            // The part copy's gone, and the book half renamed has its name back.
            assertNull(nas.bytesOf("/Shelf/.kendai-7.part"))
            assertEquals("Kokoro.epub", File(kokoro.path).readText())
            assertTrue(jobs.all.value.all { it.status == Job.Status.Paused && it.writing == null })
        }

    /** No hidden part file is left anywhere. */
    private fun assertNoParts() {
        val onDevice = File(books).list().orEmpty().toList() + File(shelf).list().orEmpty()
        assertTrue(onDevice.none { it.startsWith(".kendai-") })
        assertTrue(nas.paths.none { ".kendai-" in it })
    }

    /** The NAS, whose files do [what] once, as a read first reaches byte [byte] of one. */
    private fun cancellingAt(byte: Long, what: () -> Unit): FileSystem =
        object : FileSystem by nas {
            private var done = false

            override suspend fun open(path: String): Source {
                val source = nas.open(path)
                // Not by delegation, which would pass its stream on to the source's.
                return object : Source {
                    override val size = source.size

                    override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
                        if (position >= byte && !done) {
                            done = true
                            what()
                        }
                        return source.read(position, into, at, length)
                    }

                    override fun close() = source.close()
                }
            }
        }
}
