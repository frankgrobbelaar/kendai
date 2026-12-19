package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.CleanProgress
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.Piece
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Converting and cleaning up a server's books, and saving them on the server. */
// Under Robolectric, as a job that stops in a way nobody foresaw is noted down in Android's log.
@RunWith(RobolectricTestRunner::class)
// The test scheduler's advanceUntilIdle, to run jobs to where they wait.
@OptIn(ExperimentalCoroutinesApi::class)
class ServerJobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val kept by lazy { temporary.newFolder("jobs") }

    /** Cleans a book up by writing a line, keeping its pages in order. */
    private val cleaner = Cleaner { source, _, cleanup, to, progress ->
        progress(CleanProgress(0.5f))
        to.writeText("Cleaned up ${source.name}")
        cleanup.pages.map { Piece(it.page) }
    }
    private val shelved = mutableListOf<Pair<JobBook, SavedBook>>()
    private val changed = mutableListOf<String>()

    /** The books whose files the jobs said were deleted. */
    private val deleted = mutableListOf<JobBook>()
    private val filed =
        object : FileShelf {
            override suspend fun deleted(book: JobBook) {
                deleted += book
            }

            override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) = Unit

            override fun done(paths: Collection<String>) = Unit
        }

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** What connecting to the NAS gets: its files, unless a test has it otherwise. */
    private var nasFiles: FileSystem = nas
    private val locations by lazy {
        Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nasFiles })
    }

    private val offlineFolder by lazy { temporary.newFolder("offline") }
    private val cacheFolder by lazy { temporary.newFolder("fetched") }

    /** The books kept offline, and those fetched to be read, as the latest [jobs] keep them. */
    private lateinit var offline: FetchedBooks
    private lateinit var fetched: FetchedBooks

    /** A book on the NAS in its Books folder, holding [bytes]. */
    private fun onNas(name: String, bytes: ByteArray = name.toByteArray()): JobBook {
        nas.put("/Books/$name", bytes)
        val fingerprint = Fingerprint.of(CountingSource(bytes))
        return JobBook(
            "server:nas/Books/$name",
            name.substringBeforeLast('.'),
            fingerprint,
            bytes.size.toLong(),
            modified = 1,
        )
    }

    /** The NAS, whose files do [what] once, as a read first reaches byte [byte] of one. */
    private fun doingAt(byte: Long, what: () -> Unit): FileSystem =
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

    /**
     * Jobs on the test's scheduler, in a scope of their own: the test scheduler runs a background
     * scope's work only alongside the test's own.
     */
    private fun TestScope.jobs(): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        offline = FetchedBooks(offlineFolder, locations, allocate = { _, _ -> }, io = io)
        fetched = FetchedBooks(cacheFolder, locations, allocate = { _, _ -> }, io = io)
        return Jobs(
            scope = scope,
            folder = kept,
            converter = FakeConverter(),
            shelf = { book, saved, _, _ -> shelved += book to saved },
            offline = offline,
            cleaner = cleaner,
            onChanged = { changed += it },
            io = io,
            files = locations,
            filed = filed,
            fetched = fetched,
        )
    }

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

    private fun text(path: String) = nas.bytesOf(path)?.decodeToString()

    @Test
    fun `a server's book is converted and saved next to it on its server`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(id).status)
        val outcome = jobs.save(id, Saving.NewFiles())

        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
        assertEquals("EPUB of Kokoro.fb2", text("/Books/Kokoro.epub"))
        assertEquals(setOf("/Books/Kokoro.fb2", "/Books/Kokoro.epub"), nas.paths)
        val saved = shelved.single().second
        assertEquals("server:nas/Books/Kokoro.epub", saved.path)
        val epub = "EPUB of Kokoro.fb2".toByteArray()
        assertEquals(Fingerprint.of(CountingSource(epub)), saved.fingerprint)
        // Fetched into the cache, where the reader finds it too, as it does the book saved.
        assertEquals(setOf(kokoro.fingerprint, saved.fingerprint), fetched.fingerprints.value)
        assertEquals(listOf(saved), (outcome as SaveOutcome.Saved).books)
    }

    @Test
    fun `a book kept offline is converted from its copy, without fetching it again`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        jobs.keepOffline(listOf(kokoro), from = "NAS")
        advanceUntilIdle()
        val read = nas.read

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        assertEquals(Job.Status.Ready, jobs.job(id).status)
        assertEquals(read, nas.read)
        assertTrue(fetched.fingerprints.value.isEmpty())
    }

    @Test
    fun `a cleaned-up server book replaces its original under its name`() = runTest {
        val jobs = jobs()
        val scan = onNas("Scan.pdf")
        val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))

        val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
        advanceUntilIdle()
        val outcome = jobs.save(id, Saving.Replace)

        assertEquals(listOf("server:nas/Books/Scan.pdf"), outcome.savedAs)
        assertEquals(setOf("/Books/Scan.pdf"), nas.paths)
        assertEquals("Cleaned up Scan.pdf", text("/Books/Scan.pdf"))
        assertEquals(Job.Status.Saved, jobs.job(id).status)
    }

    @Test
    fun `replacing a server's book with one in another format removes the original`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        val outcome = jobs.save(id, Saving.Replace)

        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
        assertEquals(setOf("/Books/Kokoro.epub"), nas.paths)
    }

    @Test
    fun `a book kept offline that's replaced is kept offline as the new book`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        jobs.keepOffline(listOf(kokoro), from = "NAS")
        advanceUntilIdle()
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.Replace)

        val saved = (outcome as SaveOutcome.Saved).books.single()
        assertTrue(saved.fingerprint in offline.fingerprints.value)
        // Its original is gone from its server, as if deleted, which frees its room offline.
        assertEquals(listOf(kokoro), deleted)
        assertTrue(fetched.fingerprints.value.isEmpty())
    }

    @Test
    fun `a server's book that changed after it was converted isn't replaced`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.put("/Books/Kokoro.fb2", "Kokoro, revised".toByteArray())

        val outcome = jobs.save(id, Saving.Replace)

        assertEquals(SaveOutcome.Failed(SaveFailure.Changed), outcome)
        assertEquals(setOf("/Books/Kokoro.fb2"), nas.paths)
        assertEquals(Job.Status.Ready, jobs.job(id).status)
    }

    @Test
    fun `a server out of reach as a book is saved fails, and saving again saves it`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.reachable = false

        assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.NewFiles()))
        assertEquals(Job.Status.Ready, jobs.job(id).status)

        nas.reachable = true
        val outcome = jobs.save(id, Saving.NewFiles())
        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
    }

    @Test
    fun `a connection that drops as a book is written leaves nothing half-written`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        nas.writeDrops += 4

        assertEquals(SaveOutcome.Failed(SaveFailure.OutOfReach), jobs.save(id, Saving.Replace))
        assertEquals(setOf("/Books/Kokoro.fb2"), nas.paths)

        val outcome = jobs.save(id, Saving.Replace)
        assertEquals(listOf("server:nas/Books/Kokoro.epub"), outcome.savedAs)
        assertEquals(setOf("/Books/Kokoro.epub"), nas.paths)
    }

    @Test
    fun `a name taken on the server is numbered, and one asked for that's taken is refused`() =
        runTest {
            val jobs = jobs()
            nas.caseSensitive = false
            nas.put("/Books/kokoro.epub", "Another Kokoro".toByteArray())
            val kokoro = onNas("Kokoro.fb2")
            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()

            val taken = jobs.save(id, Saving.NewFiles(name = "KOKORO"))
            assertEquals(SaveOutcome.Failed(SaveFailure.NameTaken), taken)

            val outcome = jobs.save(id, Saving.NewFiles())
            assertEquals(listOf("server:nas/Books/Kokoro (1).epub"), outcome.savedAs)
            assertEquals("Another Kokoro", text("/Books/kokoro.epub"))
        }

    @Test
    fun `a book saved into a folder on the server goes there`() = runTest {
        val jobs = jobs()
        nas.folder("/Converted")
        val kokoro = onNas("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.NewFiles(folder = "server:nas/Converted"))

        assertEquals(listOf("server:nas/Converted/Kokoro.epub"), outcome.savedAs)
        assertEquals("EPUB of Kokoro.fb2", text("/Converted/Kokoro.epub"))
    }

    @Test
    fun `a server's book that can't be fetched stops its job, saying why`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.fb2")
        val gone = JobBook("server:nas/Books/Gone.fb2", "Gone", "0123", size = 10)
        nas.reachable = false

        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(kokoro.path to ConvertFailure.NotFetched), jobs.job(id).failures)

        nas.reachable = true
        val other = jobs.convert(listOf(gone), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(mapOf(gone.path to ConvertFailure.Missing), jobs.job(other).failures)
    }

    @Test
    fun `a book changed on its server since the library looked is converted, and it looks`() =
        runTest {
            val jobs = jobs()
            val kokoro = onNas("Kokoro.fb2").copy(fingerprint = "0123")

            val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
            advanceUntilIdle()

            assertEquals(Job.Status.Ready, jobs.job(id).status)
            assertEquals(listOf("nas"), changed)
        }

    @Test
    fun `a pause as a server's book comes stops at once, and it comes again as the job resumes`() =
        runTest {
            lateinit var jobs: Jobs
            var id = 0L
            var seen: Progress? = null
            nasFiles =
                doingAt(MB.toLong()) {
                    seen = jobs.job(id).progress
                    jobs.pause(id)
                }
            jobs = jobs()
            val nemo = onNas("Little Nemo.cbz", Random(1).nextBytes(3 * MB))
            val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(0)))

            id = jobs.cleanUp(nemo, cleanup, BookFormat.Cbz)
            advanceUntilIdle()
            assertEquals(Job.Status.Paused, jobs.job(id).status)
            val progress = checkNotNull(seen)
            assertTrue(checkNotNull(progress.fetched) in 0.3f..0.34f)
            assertNull(progress.secondsLeft)

            jobs.resume(id)
            advanceUntilIdle()
            assertEquals(Job.Status.Ready, jobs.job(id).status)
            assertEquals(setOf(nemo.fingerprint), fetched.fingerprints.value)
            assertFalse(File(kept, "$id/1.partial").exists())
        }

    private companion object {
        const val MB = 1024 * 1024
    }
}

/** Where saving put the books, or else what went wrong. */
private val SaveOutcome.savedAs: Any
    get() = (this as? SaveOutcome.Saved)?.files ?: this
