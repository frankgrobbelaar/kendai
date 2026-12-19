package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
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
    private val converter = FakeConverter()

    /** What connecting to the NAS gets: its files, unless a test has it otherwise. */
    private var nasFiles: FileSystem = nas

    /** What the jobs told the library, in order. */
    private val told = mutableListOf<String>()

    /** What the library was asked to look at again, as each job was done. */
    private val looked = mutableListOf<Collection<String>>()

    private val filed =
        object : FileShelf {
            override suspend fun deleted(book: JobBook) {
                told += "deleted ${book.path}"
            }

            override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) {
                told += (if (copied) "copied " else "placed ") + "${book.path} at ${to.path}"
            }

            override fun done(paths: Collection<String>) {
                looked += paths
            }
        }

    /** The time, as the jobs see it. */
    private var now = 1_000_000L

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
            converter = converter,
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
            clock = { now },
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
        // Looked at again, so a look that read them before can't bring them back.
        assertEquals(listOf(listOf(kokoro.path, omoo.path)), looked)
    }

    @Test
    fun `a delete or a rename on the device doesn't wait behind a long job, but one on a server does`() =
        runTest {
            val kokoro = onDevice("Kokoro.fb2")
            val omoo = onDevice("Omoo.epub")
            val typee = onDevice("Typee.epub")
            val mardi = onNas("Mardi.epub")
            converter.holdOn = "Kokoro.fb2"
            val jobs = jobs()

            val long = jobs.convert(listOf(kokoro), BookFormat.Epub)
            val deleting = jobs.changeFiles(listOf(omoo), FileChange.Delete)
            val renaming =
                jobs.changeFiles(
                    listOf(typee),
                    FileChange.Rename(mapOf(typee.path to "Typee (1846).epub")),
                )
            val onServer = jobs.changeFiles(listOf(mardi), FileChange.Delete, servers = "NAS")
            advanceUntilIdle()

            assertEquals(Job.Status.Running, jobs.job(long).status)
            assertEquals(Job.Status.Saved, jobs.job(deleting).status)
            assertEquals(Job.Status.Saved, jobs.job(renaming).status)
            assertFalse(File(omoo.path).exists())
            assertTrue(File(books, "Typee (1846).epub").isFile)
            assertEquals(Job.Status.Queued, jobs.job(onServer).status)
            converter.release()
            advanceUntilIdle()
            assertEquals(Job.Status.Ready, jobs.job(long).status)
            assertEquals(Job.Status.Saved, jobs.job(onServer).status)
        }

    @Test
    fun `a change to a book a job before it has in hand waits for that job`() = runTest {
        val kokoro = onDevice("Kokoro.fb2")
        converter.holdOn = "Kokoro.fb2"
        val jobs = jobs()

        val long = jobs.convert(listOf(kokoro), BookFormat.Epub)
        val deleting = jobs.changeFiles(listOf(kokoro), FileChange.Delete)
        advanceUntilIdle()
        assertEquals(Job.Status.Queued, jobs.job(deleting).status)
        assertTrue(File(kokoro.path).exists())

        converter.release()
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(long).status)
        assertEquals(Job.Status.Saved, jobs.job(deleting).status)
        assertFalse(File(kokoro.path).exists())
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
            // The book reaches its hidden name, then can go neither on nor back.
            val (jobs, id, omoo) = stoppedUnderHiddenName()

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
        val omoo = onDevice("Omoo.epub", "z".repeat(500))
        nas.folder("/Books")
        nas.room = 3000
        val jobs = jobs()

        val moved = listOf(kokoro, botchan, omoo)
        val id = jobs.changeFiles(moved, FileChange.Move("server:nas/Books"), "NAS")
        advanceUntilIdle()

        // The first fits, and moves; the second doesn't, and stays, and the job stops, saying
        // why, rather than fill the server again with each book after it.
        val job = jobs.job(id)
        assertEquals(Job.Status.Stopped, job.status)
        assertEquals(mapOf(botchan.path to ChangeFailure.NoSpace), job.unchanged)
        assertEquals(listOf(omoo), job.left)
        assertFalse(File(kokoro.path).exists())
        assertEquals(2000, nas.bytesOf("/Books/Kokoro.epub")?.size)
        assertEquals("y".repeat(2000), File(botchan.path).readText())
        assertNull(nas.bytesOf("/Books/Botchan.epub"))
        assertTrue(File(omoo.path).exists())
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
        nasFiles = readingPast(300_000) { jobs.cancel(id) }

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
                    JobsJournal.Written(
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
                )

            val jobs = jobs()
            advanceUntilIdle()

            // The part copy's gone, and the book half renamed has its name back.
            assertNull(nas.bytesOf("/Shelf/.kendai-7.part"))
            assertEquals("Kokoro.epub", File(kokoro.path).readText())
            assertTrue(jobs.all.value.all { it.status == Job.Status.Paused && it.writing == null })
        }

    @Test
    fun `a move whose original went though its answer was lost keeps its copy`() = runTest {
        val omoo = onNas("Omoo.epub")
        val typee = onNas("Typee.epub")
        val mardi = onNas("Mardi.epub")
        nasFiles =
            object : FileSystem by nas {
                override suspend fun delete(path: String) {
                    // Refused, Mardi is still there; the others are deleted, then Omoo's answer is
                    // lost as the connection drops, and Typee's try again on a new connection finds
                    // it gone.
                    if (nameOf(path) != "Mardi.epub") nas.delete(path)
                    throw when (nameOf(path)) {
                        "Omoo.epub" -> FileSystemException.Unreachable("nas")
                        "Typee.epub" -> FileSystemException.NotFound(path)
                        else -> FileSystemException.AccessDenied(path)
                    }
                }
            }
        val jobs = jobs()

        val id = jobs.changeFiles(listOf(omoo, typee, mardi), FileChange.Move(shelf), "NAS")
        advanceUntilIdle()

        val job = jobs.job(id)
        assertEquals(mapOf(mardi.path to ChangeFailure.Locked), job.unchanged)
        assertEquals(setOf("Omoo.epub", "Typee.epub"), File(shelf).list()?.toSet())
        assertNull(nas.bytesOf("/Books/Omoo.epub"))
        assertNull(nas.bytesOf("/Books/Typee.epub"))
        // The one refused stays where it was, and its copy goes again.
        assertNotNull(nas.bytesOf("/Books/Mardi.epub"))
        assertNoParts()
    }

    @Test
    fun `a move whose original can't be found out about keeps both, and stops the job`() = runTest {
        val omoo = onNas("Omoo.epub")
        val typee = onNas("Typee.epub")
        nasFiles =
            object : FileSystem by nas {
                override suspend fun delete(path: String) {
                    nas.reachable = false
                    throw FileSystemException.Unreachable("nas")
                }
            }
        val jobs = jobs()

        val id = jobs.changeFiles(listOf(omoo, typee), FileChange.Move(shelf), "NAS")
        advanceUntilIdle()

        val job = jobs.job(id)
        assertEquals(Job.Status.Stopped, job.status)
        assertEquals(mapOf(omoo.path to ChangeFailure.Unchecked), job.unchanged)
        assertEquals(listOf(typee), job.left)
        assertEquals(listOf("Omoo.epub"), File(shelf).list()?.toList())
        assertNotNull(nas.bytesOf("/Books/Omoo.epub"))
    }

    @Test
    fun `a book that changes as it's copied is kept, and so is its copy`() = runTest {
        val omoo = onNas("Omoo.epub", size = 600_000)
        val changed = Random(1).nextBytes(700_000)
        nasFiles = readingPast(300_000) { nas.put("/Books/Omoo.epub", changed, modified = 5L) }
        val jobs = jobs()

        val id = jobs.changeFiles(listOf(omoo), FileChange.Move(shelf), "NAS")
        advanceUntilIdle()

        assertEquals(mapOf(omoo.path to ChangeFailure.Changed), jobs.job(id).unchanged)
        assertArrayEquals(changed, nas.bytesOf("/Books/Omoo.epub"))
        assertEquals(600_000L, File(shelf, "Omoo.epub").length())
        assertNoParts()
    }

    @Test
    fun `a copy that isn't the same as its book goes again, and the book stays`() = runTest {
        val kokoro = onDevice("Kokoro.epub", "x".repeat(2000))
        nas.folder("/Books")
        nasFiles =
            object : FileSystem by nas {
                // As big as it should be, but not the same.
                override suspend fun create(path: String): Sink {
                    val sink = nas.create(path)
                    return object : Sink by sink {
                        override fun write(from: ByteArray, at: Int, length: Int) =
                            sink.write(ByteArray(length), 0, length)
                    }
                }
            }
        val jobs = jobs()

        val id = jobs.changeFiles(listOf(kokoro), FileChange.Move("server:nas/Books"), "NAS")
        advanceUntilIdle()

        assertEquals(mapOf(kokoro.path to ChangeFailure.Failed), jobs.job(id).unchanged)
        assertTrue(File(kokoro.path).exists())
        assertTrue(nas.paths.isEmpty())
    }

    @Test
    fun `a book from a server is moved under a name any storage takes`() = runTest {
        val holmes = onNas("Holmes: The Hound?.epub")
        val jobs = jobs()

        jobs.changeFiles(listOf(holmes), FileChange.Move(shelf), "NAS")
        advanceUntilIdle()

        assertEquals(listOf("Holmes - The Hound.epub"), File(shelf).list()?.toList())
        assertEquals(listOf(listOf(holmes.path, shelf)), looked)
    }

    @Test
    fun `a book that can't be renamed on the device is passed over, and the rest are renamed`() =
        runTest {
            val kokoro = onDevice("Kokoro.epub")
            val botchan = onDevice("Botchan.epub")
            val omoo = onDevice("Omoo.epub")
            val names =
                mapOf(
                    kokoro.path to "Natsume Soseki - Kokoro.epub",
                    // Longer than any storage takes.
                    botchan.path to "b".repeat(300) + ".epub",
                    omoo.path to "Herman Melville - Omoo.epub",
                )
            val jobs = jobs()

            val id = jobs.changeFiles(listOf(kokoro, botchan, omoo), FileChange.Rename(names))
            advanceUntilIdle()

            val job = jobs.job(id)
            assertEquals(Job.Status.Saved, job.status)
            assertEquals(mapOf(botchan.path to ChangeFailure.Failed), job.unchanged)
            assertEquals(
                setOf(
                    "Natsume Soseki - Kokoro.epub",
                    "Botchan.epub",
                    "Herman Melville - Omoo.epub",
                ),
                File(books).list()?.toSet(),
            )
        }

    @Test
    fun `a change that can't be written down first uses no hidden file, and stops`() = runTest {
        val kokoro = onDevice("Kokoro.epub")
        val jobs = jobs()
        advanceUntilIdle()
        // The journal can't be written from here on, as on a device that's full.
        File(kept, "jobs.json.part").mkdirs()

        val names = mapOf(kokoro.path to "kokoro.epub")
        val id = jobs.changeFiles(listOf(kokoro), FileChange.Rename(names))
        advanceUntilIdle()

        val job = jobs.job(id)
        assertEquals(Job.Status.Stopped, job.status)
        assertEquals(mapOf(kokoro.path to ChangeFailure.NoSpace), job.unchanged)
        assertNull(job.writing)
        assertEquals(listOf("Kokoro.epub"), File(books).list()?.toList())
    }

    @Test
    fun `a hidden file that can't be put back yet stops the job again, and outlasts a week`() =
        runTest {
            val (jobs, id, omoo) = stoppedUnderHiddenName()

            nas.reachable = false
            jobs.retry(id)
            advanceUntilIdle()

            val stopped = jobs.job(id)
            assertEquals(Job.Status.Stopped, stopped.status)
            assertEquals(mapOf(omoo.path to ChangeFailure.OutOfReach), stopped.unchanged)
            assertNotNull(stopped.writing)

            // Kendai starts again more than a week on, the server still out of reach: the job
            // stays.
            now += EIGHT_DAYS
            val later = jobs()
            advanceUntilIdle()
            assertNotNull(later.find(id)?.writing)
        }

    @Test
    fun `a job dismissed before its hidden file can be put back has it put back later`() = runTest {
        val (jobs, id, _) = stoppedUnderHiddenName()

        nas.reachable = false
        jobs.cancel(id)
        advanceUntilIdle()
        assertTrue(jobs.all.value.none { it.id == id })
        assertNull(nas.bytesOf("/Books/omoo.epub"))

        // Kendai starts again with the server back.
        nas.reachable = true
        refusing = false
        jobs()
        advanceUntilIdle()
        assertNotNull(nas.bytesOf("/Books/omoo.epub"))
        assertNoParts()
    }

    @Test
    fun `a new job never takes the number of a leftover still to be undone`() = runTest {
        val (jobs, id, _) = stoppedUnderHiddenName()
        nas.reachable = false
        jobs.cancel(id)
        advanceUntilIdle()

        // Kendai starts again with the server still out of reach, at the same moment by its clock.
        val later = jobs()
        advanceUntilIdle()
        val kokoro = onDevice("Kokoro.epub")
        val next = later.changeFiles(listOf(kokoro), FileChange.Delete)
        advanceUntilIdle()

        assertTrue(next > id)
        // Undone once the server's back, the new job's book still deleted.
        nas.reachable = true
        refusing = false
        jobs()
        advanceUntilIdle()
        assertNotNull(nas.bytesOf("/Books/omoo.epub"))
        assertFalse(File(kokoro.path).exists())
    }

    /** Whether the NAS refuses to rename a book from its hidden name, either on or back. */
    private var refusing = true

    /**
     * Jobs with a job that stopped renaming a book on the NAS, the book left under its hidden name,
     * as the NAS let it go there but not on or back.
     */
    private suspend fun TestScope.stoppedUnderHiddenName(): Triple<Jobs, Long, JobBook> {
        nas.caseSensitive = false
        val omoo = onNas("omoo.epub")
        nasFiles =
            object : FileSystem by nas {
                override suspend fun rename(from: String, to: String): Boolean {
                    val refuses = refusing && nas.reachable && ".kendai-" in from
                    if (refuses) throw FileSystemException.AccessDenied(to)
                    return nas.rename(from, to)
                }
            }
        val jobs = jobs()
        val names = mapOf(omoo.path to "Omoo.epub")
        val id = jobs.changeFiles(listOf(omoo), FileChange.Rename(names), "NAS")
        advanceUntilIdle()
        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertNull(nas.bytesOf("/Books/omoo.epub"))
        return Triple(jobs, id, omoo)
    }

    /** No hidden part file is left anywhere. */
    private fun assertNoParts() {
        val onDevice = File(books).list().orEmpty().toList() + File(shelf).list().orEmpty()
        assertTrue(onDevice.none { it.startsWith(".kendai-") })
        assertTrue(nas.paths.none { ".kendai-" in it })
    }

    private companion object {
        const val EIGHT_DAYS = 8 * 24 * 60 * 60 * 1000L
    }

    /** The NAS, whose files do [what] once, as a read first reaches byte [byte] of one. */
    private fun readingPast(byte: Long, what: () -> Unit): FileSystem =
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
