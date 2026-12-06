package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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

// The test scheduler's advanceUntilIdle, to run jobs to where they wait.
@OptIn(ExperimentalCoroutinesApi::class)
class JobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { temporary.newFolder("Books") }
    private val kept by lazy { temporary.newFolder("jobs") }
    private val converter = FakeConverter()
    private val shelved = mutableListOf<Pair<JobBook, File>>()
    private val gone = mutableListOf<Long>()
    private var busy = 0
    private var now = 1_000_000L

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
        shelf: Shelf = Shelf { book, file -> shelved += book to file },
    ): Jobs =
        Jobs(
            scope = scope,
            folder = kept,
            converter = converter,
            shelf = shelf,
            onBusy = { busy++ },
            onGone = { gone += it },
            io = StandardTestDispatcher(testScheduler),
            clock = { now },
        )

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
        assertEquals(SaveOutcome.Saved(files.map { it.path }), outcome)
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
        assertEquals(SaveOutcome.Saved(listOf(File(books, "Kokoro, the novel.epub").path)), outcome)
    }

    @Test
    fun `replacing removes the originals once the new files are whole`() = runTest {
        val jobs = jobs()
        val kokoro = book("Kokoro.fb2")
        val id = jobs.convert(listOf(kokoro), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.Replace)
        advanceUntilIdle()

        assertEquals(SaveOutcome.Saved(listOf(File(books, "Kokoro.epub").path)), outcome)
        assertFalse(File(books, "Kokoro.fb2").exists())
        assertEquals(kokoro.fingerprint, shelved.single().first.fingerprint)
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
        val jobs = jobs(shelf = { _, _ -> going.await() })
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
        val jobs = jobs(shelf = { _, _ -> throw IllegalStateException("The database is full") })
        val id = jobs.convert(listOf(book("Kokoro.fb2"), book("Botchan.fb2")), BookFormat.Epub)
        advanceUntilIdle()

        val outcome = jobs.save(id, Saving.NewFiles())

        val files = listOf(File(books, "Kokoro.epub"), File(books, "Botchan.epub"))
        assertEquals(SaveOutcome.Saved(files.map { it.path }), outcome)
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
    fun `progress comes once a percent, with the time left once there's a pace`() {
        var time = 0L
        val job = Job(1, BookFormat.Epub, listOf(JobBook("a", "A", "1"), JobBook("b", "B", "2")))
        val clock = ProgressClock(job, clock = { time })

        assertEquals(Progress(0, 0.25f, null), clock.at(0, 0.5f))
        assertNull(clock.at(0, 0.501f))
        time = 10_000
        // Half took ten seconds, so the other half takes ten more.
        assertEquals(Progress(1, 0.5f, 10L), clock.done(0))
        time = 20_000
        assertEquals(Progress(1, 0.75f, 6L), clock.at(1, 0.5f))
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
