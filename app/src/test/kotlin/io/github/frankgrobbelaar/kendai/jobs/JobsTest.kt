package io.github.frankgrobbelaar.kendai.jobs

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.CleanProgress
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.PageMoves
import io.github.frankgrobbelaar.kendai.cleanup.Piece
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.cleanup.Reading
import io.github.frankgrobbelaar.kendai.convert.ConvertException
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
import io.github.frankgrobbelaar.kendai.places.PlaceMove
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.jobs.JobWords
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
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

// Under Robolectric, as a job that stops in a way nobody foresaw is noted down in Android's log.
@RunWith(RobolectricTestRunner::class)
// The test scheduler's advanceUntilIdle, to run jobs to where they wait.
@OptIn(ExperimentalCoroutinesApi::class)
class JobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { temporary.newFolder("Books") }
    private val kept by lazy { temporary.newFolder("jobs") }
    private val converter = FakeConverter()

    /**
     * Cleans a book up by writing a line, keeping its pages in order; one reading "bad" is damaged,
     * and one reading "loops" runs out of stack, as a page tree looping back on itself can.
     */
    private val cleaner = Cleaner { source, _, cleanup, to, progress ->
        if (source.readText() == "bad") throw ConvertException(ConvertFailure.Damaged)
        if (source.readText() == "loops") throw StackOverflowError("A page tree loops")
        progress(CleanProgress(0.5f))
        to.writeText("Cleaned up ${source.name}")
        cleanup.pages.map { Piece(it.page) }
    }
    private val shelved = mutableListOf<Pair<JobBook, File>>()
    private val moves = mutableListOf<PlaceMove?>()

    /** The paths of the books a job said it deleted the files of. */
    private val deleted = mutableListOf<String>()
    private val gone = mutableListOf<Long>()
    private var busy = 0
    private var now = 1_000_000L

    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** The NAS as kendai knows it, or null once it's removed. */
    private var nasServer: Server? = server

    /** The servers whose files changed since the library looked, as the jobs say. */
    private val changed = mutableListOf<String>()

    /** What connecting to the NAS gets: its files, unless a test has it otherwise. */
    private var nasFiles: FileSystem = nas
    private val locations by lazy {
        Locations(device = DeviceFileSystem(), serverOf = { nasServer }, connect = { nasFiles })
    }
    private val offlineFolder by lazy { temporary.newFolder("offline") }

    /** The books kept offline, as the latest [jobs] keep them. */
    private lateinit var offline: FetchedBooks

    /** A book on the NAS of [size] made-up bytes, to keep offline. */
    private fun onNas(name: String, size: Int = MB): JobBook {
        val bytes = Random(name.hashCode()).nextBytes(size)
        nas.put("/Books/$name", bytes)
        val fingerprint = Fingerprint.of(CountingSource(bytes))
        return JobBook(
            "server:nas/Books/$name",
            name.substringBeforeLast('.'),
            fingerprint,
            size.toLong(),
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

    private fun book(name: String, text: String = name): JobBook {
        val file = File(books, name).apply { writeText(text) }
        return JobBook(file.path, name.substringBeforeLast('.'), Fingerprint.of(file))
    }

    /**
     * Jobs on the test's scheduler, in a scope of their own: the test scheduler runs a background
     * scope's work only alongside the test's own.
     */
    private fun TestScope.jobs(
        scope: CoroutineScope = scopeOf(this),
        shelf: Shelf = Shelf { book, saved, move, _ ->
            shelved += book to File(saved.path)
            moves += move
        },
        cleaner: Cleaner = this@JobsTest.cleaner,
    ): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        offline = FetchedBooks(offlineFolder, locations, allocate = { _, _ -> }, io = io)
        return Jobs(
            scope = scope,
            folder = kept,
            converter = converter,
            shelf = shelf,
            offline = offline,
            cleaner = cleaner,
            onBusy = { busy++ },
            onGone = { gone += it },
            onChanged = { changed += it },
            io = io,
            clock = { now },
            filed =
                object : FileShelf {
                    override suspend fun deleted(book: JobBook) {
                        deleted += book.path
                    }

                    override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) = Unit

                    override fun done(paths: Collection<String>) = Unit
                },
        )
    }

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

    private fun scopeOf(test: TestScope) =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))

    @Test
    fun `a job converts its books, which wait to be saved`() = runTest {
        val jobs = jobs()

        val id = jobs.convert(listOf(book("Kokoro.fb2"), book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        val job = jobs.job(id)
        assertEquals(Job.Status.Ready, job.status)
        assertEquals(2, job.made.size)
        assertTrue(job.made.values.all { File(it.file).readText().startsWith("EPUB of") })
        assertEquals(job.made.values.sumOf { File(it.file).length() }, job.madeBytes)
        assertEquals(now, job.finishedAt)
    }

    @Test
    fun `a Clean up job cleans its book up into a new one, which waits to be saved`() = runTest {
        val jobs = jobs()
        val scan = book("Scan.pdf")
        val cleanup = Cleanup(Fixes(), pages = listOf(PlannedPage(1), PlannedPage(0)))

        val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
        advanceUntilIdle()

        val job = jobs.job(id)
        assertEquals(Job.Status.Ready, job.status)
        assertEquals(listOf(Piece(1), Piece(0)), job.cleanup?.made)
        assertEquals("Cleaned up Scan.pdf", File(job.made.getValue(scan.path).file).readText())
        // And it comes back so when kendai starts again.
        assertEquals(job.cleanup, jobs().find(id)?.cleanup)
    }

    @Test
    fun `a Clean up job says which page's text it's reading, and pauses partway through one`() =
        runTest {
            var holding = true
            val reading = Cleaner { source, _, cleanup, to, progress ->
                progress(CleanProgress(0.5f, Reading(2, 4)))
                if (holding) awaitCancellation()
                to.writeText("Cleaned up ${source.name}")
                cleanup.pages.map { Piece(it.page) }
            }
            val jobs = jobs(cleaner = reading)
            val cleanup =
                Cleanup(
                    Fixes(recognise = true),
                    List(4) { PlannedPage(it) },
                    languages = listOf("eng"),
                )
            val id = jobs.cleanUp(book("Scan.pdf"), cleanup, BookFormat.Pdf)
            advanceUntilIdle()
            assertEquals(Reading(2, 4), jobs.job(id).progress.reading)

            jobs.pause(id)
            advanceUntilIdle()
            assertEquals(Job.Status.Paused, jobs.job(id).status)
            assertNull(jobs.job(id).progress.reading)

            holding = false
            jobs.resume(id)
            advanceUntilIdle()
            assertEquals(Job.Status.Ready, jobs.job(id).status)
            assertEquals(listOf("eng"), jobs().find(id)?.cleanup?.languages)
        }

    @Test
    fun `a cleaned-up book replaces its original under its name, its places going along`() =
        runTest {
            val jobs = jobs()
            val scan = book("Scan.pdf")
            val id = jobs.cleanUp(scan, Cleanup(Fixes(), listOf(PlannedPage(0))), BookFormat.Pdf)
            advanceUntilIdle()

            val outcome = jobs.save(id, Saving.Replace)
            advanceUntilIdle()

            val saved = File(books, "Scan.pdf")
            assertEquals(listOf(saved.path), outcome.savedAs)
            assertEquals("Cleaned up Scan.pdf", saved.readText())
            assertEquals(listOf(saved), shelved.map { it.second })
            assertTrue(moves.single() is PageMoves)
            assertTrue(books.list()!!.none { it.startsWith(".") })
            // Its file's still there, as the book it was.
            assertEquals(emptyList<String>(), deleted)
        }

    @Test
    fun `a book shrunk says how much smaller once it's saved`() = runTest {
        val jobs = jobs()
        val scan = book("Scan.pdf", text = "A".repeat(100)).copy(size = 100)
        val shrunk = Cleanup(Fixes(shrink = true), listOf(PlannedPage(0)))
        val id = jobs.cleanUp(scan, shrunk, BookFormat.Pdf)
        advanceUntilIdle()

        jobs.save(id, Saving.Replace)
        advanceUntilIdle()

        // As the journal keeps it, for after kendai starts again.
        val job = jobs().find(id)!!
        val resources = ApplicationProvider.getApplicationContext<Application>().resources
        // The cleaner writes "Cleaned up Scan.pdf", 19 bytes.
        assertEquals("Saved as Scan.pdf · 100 B to 19 B", JobWords.detail(job, resources))
    }

    @Test
    fun `a book that can't be cleaned up stops its job, saying why`() = runTest {
        val jobs = jobs()

        val scan = book("Scan.pdf", text = "bad")
        val id = jobs.cleanUp(scan, Cleanup(Fixes(), listOf(PlannedPage(0))), BookFormat.Pdf)
        advanceUntilIdle()

        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(scan.path to ConvertFailure.Damaged), jobs.job(id).failures)
    }

    @Test
    fun `a job that fails in a way nobody foresaw stops alone, and the jobs after it run`() =
        runTest {
            val jobs = jobs()
            val scan = book("Loops.pdf", text = "loops")

            val looping =
                jobs.cleanUp(scan, Cleanup(Fixes(), listOf(PlannedPage(0))), BookFormat.Pdf)
            val after = jobs.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
            advanceUntilIdle()

            assertEquals(Job.Status.Stopped, jobs.job(looping).status)
            assertEquals(mapOf(scan.path to ConvertFailure.Damaged), jobs.job(looping).failures)
            assertEquals(Job.Status.Ready, jobs.job(after).status)
            // And a job added later still runs.
            val later = jobs.convert(listOf(book("Botchan.fb2")), BookFormat.Epub)
            advanceUntilIdle()
            assertEquals(Job.Status.Ready, jobs.job(later).status)
        }

    @Test
    fun `a book that can't be converted fails, and a job with none converted stops`() = runTest {
        val jobs = jobs()
        val bad = book("Damaged.fb2", text = "bad")

        val some = jobs.convert(listOf(bad, book("Kokoro.fb2")), BookFormat.Epub)
        val none = jobs.convert(listOf(book("Broken.fb2", text = "bad")), BookFormat.Epub)
        advanceUntilIdle()

        assertEquals(Job.Status.Ready, jobs.job(some).status)
        assertEquals(mapOf(bad.path to ConvertFailure.Damaged), jobs.job(some).failures)
        assertEquals(Job.Status.Stopped, jobs.job(none).status)

        // Mended, the book converts when it's tried again.
        File(books, "Broken.fb2").writeText("mended")
        jobs.retry(none)
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(none).status)
        assertTrue(jobs.job(none).failures.isEmpty())
    }

    @Test
    fun `a paused job keeps what it converted and carries on with the rest`() = runTest {
        val jobs = jobs()
        converter.holdOn = "Botchan.fb2"
        val id = jobs.convert(listOf(book("Kokoro.fb2"), book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(Job.Status.Running, jobs.job(id).status)
        assertEquals(1, jobs.job(id).progress.book)

        jobs.pause(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Paused, jobs.job(id).status)
        assertEquals(setOf(File(books, "Kokoro.fb2").path), jobs.job(id).made.keys)

        converter.release()
        jobs.resume(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(id).status)
        assertEquals(listOf("Kokoro.fb2", "Botchan.fb2"), converter.converted)
    }

    @Test
    fun `cancelling forgets a job and what it made`() = runTest {
        val jobs = jobs()
        val id = jobs.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        val made = File(jobs.job(id).made.values.single().file)
        assertTrue(made.isFile)

        jobs.cancel(id)
        advanceUntilIdle()

        assertTrue(jobs.all.value.isEmpty())
        assertFalse(made.exists())
        assertEquals(listOf(id), gone)
    }

    @Test
    fun `cancelling a running job stops it at once`() = runTest {
        val jobs = jobs()
        converter.holdOn = "Kokoro.fb2"
        val id = jobs.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        jobs.cancel(id)
        advanceUntilIdle()

        assertTrue(jobs.all.value.isEmpty())
        assertTrue(converter.converted.isEmpty())
        assertFalse(File(kept, id.toString()).exists())
    }

    @Test
    fun `a pause doesn't take back a cancel`() = runTest {
        val jobs = jobs()
        converter.holdOn = "Kokoro.fb2"
        val id = jobs.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        // Tapped one after the other, before the job has had a moment to stop.
        jobs.cancel(id)
        jobs.pause(id)
        advanceUntilIdle()

        assertTrue(jobs.all.value.isEmpty())
        assertEquals(listOf(id), gone)
    }

    @Test
    fun `a job is found once the jobs kendai had are back`() = runTest {
        val id = jobs().convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        val again = jobs()
        assertTrue(again.all.value.isEmpty())

        assertEquals(Job.Status.Ready, again.find(id)?.status)
        assertNull(again.find(id + 1))
    }

    @Test
    fun `jobs come back when kendai starts again`() = runTest {
        val closing = scopeOf(this)
        val before = jobs(closing)
        val ready = before.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        val stopped = before.convert(listOf(book("Broken.fb2", text = "bad")), BookFormat.Epub)
        converter.holdOn = "Botchan.fb2"
        val running = before.convert(listOf(book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(Job.Status.Running, before.job(running).status)
        closing.cancel()

        now += 6 * DAY
        val after = jobs()
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, after.job(ready).status)
        assertEquals(Job.Status.Stopped, after.job(stopped).status)
        assertEquals(Job.Status.Paused, after.job(running).status)

        // A week after it finished, a job that stopped is forgotten; one waiting to be saved isn't.
        now += 2 * DAY
        val later = jobs()
        advanceUntilIdle()
        assertNull(later.all.value.find { it.id == stopped })
        assertEquals(Job.Status.Ready, later.job(ready).status)
        // New jobs don't take the ids of those brought back.
        assertTrue(later.convert(listOf(book("Mon.fb2")), BookFormat.Epub) > running)
    }

    @Test
    fun `saving puts new files next to the originals, named after them`() = runTest {
        val jobs = jobs()
        File(books, "Kokoro.epub").writeText("an older EPUB")
        val id = jobs.convert(listOf(book("Kokoro.fb2"), book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.NewFiles())
        advanceUntilIdle()

        val files = listOf(File(books, "Kokoro (1).epub"), File(books, "Botchan.epub"))
        assertEquals(files.map { it.path }, outcome.savedAs)
        assertEquals("EPUB of Kokoro.fb2", files[0].readText())
        assertEquals("an older EPUB", File(books, "Kokoro.epub").readText())
        assertTrue(File(books, "Kokoro.fb2").isFile)
        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertEquals(files.map { it.path }, jobs.job(id).saved)
        assertEquals(files, shelved.map { it.second })
        assertFalse(File(kept, id.toString()).exists())
        // Nothing hidden is left behind.
        assertTrue(books.list()!!.none { it.startsWith(".") })
    }

    @Test
    fun `a name that's taken or can't be a file's is refused, and nothing is written`() = runTest {
        val jobs = jobs()
        val taken = File(books, "Mine.epub").apply { writeText("mine") }
        val id = jobs.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        assertEquals(
            SaveOutcome.Failed(SaveFailure.NameTaken),
            jobs.save(id, Saving.NewFiles(name = "Mine")),
        )
        assertEquals(
            SaveOutcome.Failed(SaveFailure.BadName),
            jobs.save(id, Saving.NewFiles(name = "a/b")),
        )
        assertEquals(
            SaveOutcome.Failed(SaveFailure.BadName),
            jobs.save(id, Saving.NewFiles(name = "名".repeat(90))),
        )
        assertEquals("mine", taken.readText())
        assertEquals(Job.Status.Ready, jobs.job(id).status)

        val outcome = jobs.save(id, Saving.NewFiles(name = "Kokoro, the novel.epub"))
        assertEquals(listOf(File(books, "Kokoro, the novel.epub").path), outcome.savedAs)
    }

    @Test
    fun `replacing removes the originals once the new files are whole`() = runTest {
        val jobs = jobs()
        val kokoro = book("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.Replace)
        advanceUntilIdle()

        assertEquals(listOf(File(books, "Kokoro.epub").path), outcome.savedAs)
        assertFalse(File(books, "Kokoro.fb2").exists())
        assertEquals(kokoro.fingerprint, shelved.single().first.fingerprint)
        // The library's told the original's gone, as kendai deleted it.
        assertEquals(listOf(kokoro.path), deleted)
        assertEquals(listOf(id), gone)
        // Saved once, it can't be saved again.
        assertEquals(SaveOutcome.Failed(SaveFailure.Gone), jobs.save(id, Saving.Replace))
    }

    @Test
    fun `a book that changed after it was converted isn't replaced`() = runTest {
        val jobs = jobs()
        val id = jobs.convert(listOf(book("Kokoro.fb2"), book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        File(books, "Botchan.fb2").writeText("Botchan, a newer copy")

        assertEquals(SaveOutcome.Failed(SaveFailure.Changed), jobs.save(id, Saving.Replace))

        assertEquals("Kokoro.fb2", File(books, "Kokoro.fb2").readText())
        assertEquals("Botchan, a newer copy", File(books, "Botchan.fb2").readText())
        assertFalse(File(books, "Kokoro.epub").exists())
        assertEquals(Job.Status.Ready, jobs.job(id).status)
        // As new files, it's saved all the same.
        assertTrue(jobs.save(id, Saving.NewFiles()) is SaveOutcome.Saved)
    }

    @Test
    fun `a job being saved keeps kendai busy, and can't be cancelled meanwhile`() = runTest {
        val going = CompletableDeferred<Unit>()
        val jobs = jobs(shelf = { _, _, _, _ -> going.await() })
        val id = jobs.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        val wasBusy = busy

        val saving = async { jobs.save(id, Saving.NewFiles()) }
        advanceUntilIdle()
        assertTrue(jobs.job(id).saving)
        assertEquals(wasBusy + 1, busy)
        jobs.cancel(id)
        advanceUntilIdle()
        assertTrue(jobs.job(id).saving)

        going.complete(Unit)
        assertTrue(saving.await() is SaveOutcome.Saved)
        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertFalse(jobs.job(id).saving)
        assertEquals(listOf(id), gone)
    }

    @Test
    fun `a library that can't take note of a saved book doesn't undo the save`() = runTest {
        val jobs =
            jobs(shelf = { _, _, _, _ -> throw IllegalStateException("The database is full") })
        val id = jobs.convert(listOf(book("Kokoro.fb2"), book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.NewFiles())

        val files = listOf(File(books, "Kokoro.epub"), File(books, "Botchan.epub"))
        assertEquals(files.map { it.path }, outcome.savedAs)
        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertFalse(jobs.job(id).saving)
    }

    @Test
    fun `a converted book cut short as kendai closed is converted again`() = runTest {
        val closing = scopeOf(this)
        val before = jobs(closing)
        val id = before.convert(listOf(book("Kokoro.fb2"), book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        val botchan = File(books, "Botchan.fb2").path
        File(before.job(id).made.getValue(botchan).file).writeText("EPUB")
        closing.cancel()

        val after = jobs()
        advanceUntilIdle()

        assertEquals(Job.Status.Paused, after.job(id).status)
        assertEquals(setOf(File(books, "Kokoro.fb2").path), after.job(id).made.keys)
        after.resume(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, after.job(id).status)
        assertEquals(
            "EPUB of Botchan.fb2",
            File(after.job(id).made.getValue(botchan).file).readText(),
        )
    }

    @Test
    fun `saving into another folder`() = runTest {
        val jobs = jobs()
        val elsewhere = temporary.newFolder("Elsewhere")
        val id = jobs.convert(listOf(book("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        assertEquals(
            SaveOutcome.Failed(SaveFailure.NotAllowed),
            jobs.save(id, Saving.NewFiles(folder = File(elsewhere, "nowhere").path)),
        )
        jobs.save(id, Saving.NewFiles(folder = elsewhere.path))

        assertTrue(File(elsewhere, "Kokoro.epub").isFile)
    }

    @Test
    fun `a job keeps a server's books offline, one by one`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.epub")
        val nemo = onNas("Little Nemo.cbz", 3 * MB)

        val id = jobs.keepOffline(listOf(kokoro, nemo), from = "NAS")
        advanceUntilIdle()

        val job = jobs.job(id)
        assertEquals(Job.Status.Saved, job.status)
        assertEquals(setOf(kokoro.fingerprint, nemo.fingerprint), offline.fingerprints.value)
        assertEquals(4L * MB, job.madeBytes)
        assertEquals(now, job.finishedAt)
        assertEquals("NAS", job.from)
        assertTrue(busy > 0)
    }

    @Test
    fun `a paused download carries on where it stopped, after kendai closes too`() = runTest {
        lateinit var jobs: Jobs
        var id = 0L
        nasFiles = doingAt(MB.toLong()) { jobs.pause(id) }
        jobs = jobs()
        val nemo = onNas("Little Nemo.cbz", 3 * MB)

        id = jobs.keepOffline(listOf(nemo), from = "NAS")
        advanceUntilIdle()
        assertEquals(Job.Status.Paused, jobs.job(id).status)
        assertEquals(mapOf(nemo.path to 2L * MB), jobs.job(id).partlyDownloaded)

        val after = jobs()
        advanceUntilIdle()
        after.resume(id)
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, after.job(id).status)
        // Nothing read twice, but the 64 KB before where it carried on, to check they're the same.
        assertEquals(3L * MB + OVERLAP, nas.read)
        assertEquals(setOf(nemo.fingerprint), offline.fingerprints.value)
    }

    @Test
    fun `a download that can't reach its server stops, and Try again carries on`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.epub")
        val nemo = onNas("Little Nemo.cbz")
        nas.reachable = false

        val id = jobs.keepOffline(listOf(kokoro, nemo), from = "NAS")
        advanceUntilIdle()
        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(kokoro.path to FetchFailure.OutOfReach), jobs.job(id).notKept)

        nas.reachable = true
        jobs.retry(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertEquals(setOf(kokoro.path, nemo.path), jobs.job(id).made.keys)
        assertTrue(jobs.job(id).notKept.isEmpty())
    }

    @Test
    fun `a download kendai was stopped in the middle of comes back paused, and carries on`() =
        runTest {
            lateinit var jobs: Jobs
            var id = 0L
            nasFiles = doingAt(MB.toLong()) { jobs.pause(id) }
            jobs = jobs()
            val nemo = onNas("Little Nemo.cbz", 3 * MB)
            id = jobs.keepOffline(listOf(nemo), from = "NAS")
            advanceUntilIdle()
            // As if kendai was stopped while it ran, after the journal last took note.
            val journal = File(kept, "jobs.json")
            journal.writeText(journal.readText().replace("\"Paused\"", "\"Running\""))
            assertTrue("\"Running\"" in journal.readText())

            val after = jobs()
            advanceUntilIdle()
            assertEquals(Job.Status.Paused, after.job(id).status)
            assertEquals(mapOf(nemo.path to 2L * MB), after.job(id).partlyDownloaded)
            after.resume(id)
            advanceUntilIdle()

            assertEquals(Job.Status.Saved, after.job(id).status)
            assertEquals(3L * MB + OVERLAP, nas.read)
            assertEquals(setOf(nemo.fingerprint), offline.fingerprints.value)
        }

    @Test
    fun `Try again carries on from what a download that stopped had safely written`() = runTest {
        val jobs = jobs()
        val nemo = onNas("Little Nemo.cbz", 3 * MB)
        // The connection drops a byte past the first megabyte, however often it's made again.
        repeat(3) { nas.drops += MB + 1L }

        val id = jobs.keepOffline(listOf(nemo), from = "NAS")
        advanceUntilIdle()
        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(nemo.path to MB.toLong()), jobs.job(id).partlyDownloaded)

        val before = nas.read
        jobs.retry(id)
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertEquals(2L * MB + OVERLAP, nas.read - before)
        assertEquals(setOf(nemo.fingerprint), offline.fingerprints.value)
    }

    @Test
    fun `a book changed on its server since the library looked is kept, and the library looks`() =
        runTest {
            val jobs = jobs()
            // As the library knew it before it changed.
            val kokoro = onNas("Kokoro.epub").copy(fingerprint = "0123")

            val id = jobs.keepOffline(listOf(kokoro), from = "NAS")
            advanceUntilIdle()

            assertEquals(Job.Status.Saved, jobs.job(id).status)
            assertEquals(listOf("nas"), changed)
            assertEquals(1, offline.fingerprints.value.size)
        }

    @Test
    fun `a book the phone can't keep stops the job, rather than being passed over`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.epub")
        val nemo = onNas("Little Nemo.cbz")
        // A file where the books kept offline go, so none can be moved there.
        offlineFolder.deleteRecursively()
        offlineFolder.writeText("")

        val id = jobs.keepOffline(listOf(kokoro, nemo), from = "NAS")
        advanceUntilIdle()
        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(kokoro.path to FetchFailure.NoRoom), jobs.job(id).notKept)

        offlineFolder.delete()
        jobs.retry(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertEquals(setOf(kokoro.fingerprint, nemo.fingerprint), offline.fingerprints.value)
    }

    @Test
    fun `a download from a server removed meanwhile stops, saying so`() = runTest {
        val jobs = jobs()
        val kokoro = onNas("Kokoro.epub")
        val nemo = onNas("Little Nemo.cbz")
        nasServer = null

        val id = jobs.keepOffline(listOf(kokoro, nemo), from = "NAS")
        advanceUntilIdle()

        assertEquals(Job.Status.Stopped, jobs.job(id).status)
        assertEquals(mapOf(kokoro.path to FetchFailure.ServerGone), jobs.job(id).notKept)
    }

    @Test
    fun `a book gone from its server is passed over, and the others are kept`() = runTest {
        val jobs = jobs()
        val gone = JobBook("server:nas/Books/Gone.epub", "Gone", "0123", size = 1000)
        val kokoro = onNas("Kokoro.epub")

        val id = jobs.keepOffline(listOf(gone, kokoro), from = "NAS")
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.job(id).status)
        assertEquals(mapOf(gone.path to FetchFailure.Gone), jobs.job(id).notKept)
        assertEquals(setOf(kokoro.path), jobs.job(id).made.keys)
    }

    @Test
    fun `cancelling a download keeps the books it kept, and lets go of the rest`() = runTest {
        lateinit var jobs: Jobs
        var id = 0L
        nasFiles = doingAt(MB.toLong()) { jobs.cancel(id) }
        jobs = jobs()
        val kokoro = onNas("Kokoro.epub")
        val nemo = onNas("Little Nemo.cbz", 3 * MB)

        id = jobs.keepOffline(listOf(kokoro, nemo), from = "NAS")
        advanceUntilIdle()

        assertNull(jobs.all.value.find { it.id == id })
        assertEquals(setOf(kokoro.fingerprint), offline.fingerprints.value)
        assertFalse(File(kept, id.toString()).exists())
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
        const val MB = 1024 * 1024

        /** How much a download carried on reads again of what it had: 64 KB. */
        const val OVERLAP = 64 * 1024
    }
}

/** Where saving put the books, or else what went wrong. */
private val SaveOutcome.savedAs: Any
    get() = (this as? SaveOutcome.Saved)?.files ?: this
