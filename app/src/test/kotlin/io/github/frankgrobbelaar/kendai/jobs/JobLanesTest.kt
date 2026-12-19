package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The jobs' two lanes: deleting and renaming on the device beside every other job, and when a job
 * in one waits for a job in the other.
 */
// Under Robolectric, as a job that stops in a way nobody foresaw is noted down in Android's log.
@RunWith(RobolectricTestRunner::class)
// The test scheduler's advanceUntilIdle, to run jobs to where they wait.
@OptIn(ExperimentalCoroutinesApi::class)
class JobLanesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { path(temporary.newFolder("Books")) }
    private val shelf by lazy { path(temporary.newFolder("Shelf")) }
    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val converter = FakeConverter()

    /** What connecting to the NAS gets: its files, unless a test has it otherwise. */
    private var nasFiles: FileSystem = nas

    private fun path(folder: File) = folder.toPath().invariantSeparatorsPathString

    /** A book on the device, in [books]. */
    private fun onDevice(name: String): JobBook {
        File(books, name).writeText(name)
        return JobBook("$books/$name", name.substringBeforeLast('.'), name, name.length.toLong())
    }

    /** A book on the NAS of a thousand made-up bytes. */
    private fun onNas(name: String): JobBook {
        nas.put("/Books/$name", Random(name.hashCode()).nextBytes(SIZE))
        return JobBook("server:nas/Books/$name", name.substringBeforeLast('.'), name, SIZE.toLong())
    }

    /** Jobs on the test's scheduler, in a scope of their own, as kendai would start them. */
    private fun TestScope.jobs(): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        val locations =
            Locations(device = DeviceFileSystem(io), serverOf = { server }, connect = { nasFiles })
        return Jobs(
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            folder = temporary.newFolder("jobs"),
            converter = converter,
            shelf = { _, _, _, _ -> },
            offline =
                FetchedBooks(temporary.newFolder(), locations, allocate = { _, _ -> }, io = io),
            openBooks = OpenBooks(),
            io = io,
            clock = { 1_000_000L },
            changer = FileChanger(locations, io),
            filed =
                object : FileShelf {
                    override suspend fun deleted(book: JobBook) = Unit

                    override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) = Unit

                    override fun done(paths: Collection<String>) = Unit
                },
        )
    }

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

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
    fun `a change waits for a job started before it on its book, even one still waiting`() =
        runTest {
            val kokoro = onDevice("Kokoro.fb2")
            val omoo = onDevice("Omoo.epub")
            converter.holdOn = "Kokoro.fb2"
            val jobs = jobs()

            jobs.convert(listOf(kokoro), BookFormat.Epub)
            val moving = jobs.changeFiles(listOf(omoo), FileChange.Move(shelf))
            val deleting = jobs.changeFiles(listOf(omoo), FileChange.Delete)
            advanceUntilIdle()

            assertEquals(Job.Status.Queued, jobs.job(moving).status)
            assertEquals(Job.Status.Queued, jobs.job(deleting).status)
            assertTrue(File(omoo.path).exists())
            converter.release()
            advanceUntilIdle()
            // Moved first, as it was started first, so the delete didn't take the book from it.
            assertEquals(Job.Status.Saved, jobs.job(moving).status)
            assertTrue(File(shelf, "Omoo.epub").isFile)
        }

    @Test
    fun `pausing or cancelling a job a change waits for lets the change start at once`() = runTest {
        val kokoro = onDevice("Kokoro.fb2")
        val omoo = onDevice("Omoo.epub")
        val typee = onDevice("Typee.epub")
        converter.holdOn = "Kokoro.fb2"
        val jobs = jobs()

        val long = jobs.convert(listOf(kokoro), BookFormat.Epub)
        val movingOmoo = jobs.changeFiles(listOf(omoo), FileChange.Move(shelf))
        val movingTypee = jobs.changeFiles(listOf(typee), FileChange.Move(shelf))
        val deletingOmoo = jobs.changeFiles(listOf(omoo), FileChange.Delete)
        val deletingTypee = jobs.changeFiles(listOf(typee), FileChange.Delete)
        advanceUntilIdle()
        assertEquals(Job.Status.Queued, jobs.job(deletingOmoo).status)
        assertEquals(Job.Status.Queued, jobs.job(deletingTypee).status)

        jobs.pause(movingOmoo)
        jobs.cancel(movingTypee)
        advanceUntilIdle()

        assertEquals(Job.Status.Running, jobs.job(long).status)
        assertEquals(Job.Status.Saved, jobs.job(deletingOmoo).status)
        assertEquals(Job.Status.Saved, jobs.job(deletingTypee).status)
        assertFalse(File(omoo.path).exists())
        assertFalse(File(typee.path).exists())
    }

    @Test
    fun `a rename waits while a move puts files in its folder, so they never take one name`() =
        runTest {
            val omoo = onNas("Omoo.epub")
            val typee = onDevice("Typee.epub")
            val reading = CompletableDeferred<Unit>()
            nasFiles =
                object : FileSystem by nas {
                    override suspend fun open(path: String): Source {
                        reading.await()
                        return nas.open(path)
                    }
                }
            val jobs = jobs()

            val moving = jobs.changeFiles(listOf(omoo), FileChange.Move(books), servers = "NAS")
            val renaming =
                jobs.changeFiles(
                    listOf(typee),
                    FileChange.Rename(mapOf(typee.path to "Omoo.epub")),
                )
            advanceUntilIdle()

            assertEquals(Job.Status.Running, jobs.job(moving).status)
            assertEquals(Job.Status.Queued, jobs.job(renaming).status)
            reading.complete(Unit)
            advanceUntilIdle()
            assertEquals(Job.Status.Saved, jobs.job(moving).status)
            assertEquals(Job.Status.Saved, jobs.job(renaming).status)
            assertTrue(File(books, "Omoo.epub").isFile)
            assertTrue(File(books, "Omoo (1).epub").isFile)
        }

    private companion object {
        const val SIZE = 1000
    }
}
