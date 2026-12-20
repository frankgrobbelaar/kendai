package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.PdfLocks
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * Converting PDFs locked with a password, with the passwords asked for as the job started, or by
 * the job, once it has the PDF on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class LockedPdfJobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { temporary.newFolder("Books") }
    private val kept by lazy { temporary.newFolder("jobs") }
    private val converter = FakeConverter()
    private val nas = FakeServer()
    private val server =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)

    /** A PDF opens with what it reads after "locked:", as [FakeConverter] has it, or none. */
    private val locks = PdfLocks { path, password ->
        val text = File(path).readText()
        !text.startsWith(FakeConverter.LOCKED) ||
            text.removePrefix(FakeConverter.LOCKED) == password
    }

    /** Jobs on the test's scheduler, in [scope], which closing stands for kendai closing. */
    private fun TestScope.jobs(scope: CoroutineScope = scopeOf(this)): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        val locations =
            Locations(device = DeviceFileSystem(), serverOf = { server }, connect = { nas })
        return Jobs(
            scope = scope,
            folder = kept,
            converter = converter,
            shelf = Shelf { _, _, _, _ -> },
            offline =
                FetchedBooks(temporary.newFolder(), locations, allocate = { _, _ -> }, io = io),
            io = io,
            fetched =
                FetchedBooks(temporary.newFolder(), locations, allocate = { _, _ -> }, io = io),
            passwords = JobPasswords(locks),
        )
    }

    private fun scopeOf(test: TestScope) =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))

    /** A PDF that opens with [password] alone, as [FakeConverter] reads it. */
    private fun locked(name: String, password: String): JobBook {
        val file = File(books, name).apply { writeText(FakeConverter.LOCKED + password) }
        return JobBook(file.path, name.substringBeforeLast('.'), Fingerprint.of(file))
    }

    /** A book that isn't locked, which [FakeConverter] converts at once, unless it's held. */
    private fun plain(name: String): JobBook {
        val file = File(books, name).apply { writeText(name) }
        return JobBook(file.path, name.substringBeforeLast('.'), Fingerprint.of(file))
    }

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

    /**
     * A locked PDF's job, which has let go of its turn to ask for its password, and the next job,
     * which runs meanwhile until [FakeConverter] lets it go on; the password typed, if [typed], so
     * the first waits to take its turn back. Their ids.
     */
    private suspend fun TestScope.steppedAside(jobs: Jobs, typed: Boolean): Pair<Long, Long> {
        val asking = jobs.convert(listOf(locked("Ledger.pdf", "open sesame")), BookFormat.Epub)
        advanceUntilIdle()
        converter.holdOn = "Kokoro.fb2"
        val running = jobs.convert(listOf(plain("Kokoro.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        if (typed) assertTrue(jobs.passwords.unlock(asking, "open sesame"))
        advanceUntilIdle()
        assertEquals(Job.Status.Running, jobs.job(running).status)
        assertEquals(!typed, jobs.job(asking).progress.locked)
        assertEquals(typed, jobs.job(asking).progress.waitingTurn)
        return asking to running
    }

    /**
     * Checks the lane goes on as it should once a job that let go of its turn stops: the job
     * [running] runs alone, one started now waits for it, and starts once it's done, so the one
     * that stopped neither let go of the turn twice nor kept it.
     */
    private suspend fun TestScope.goesOn(jobs: Jobs, running: Long) {
        val after = jobs.convert(listOf(plain("Mardi.fb2")), BookFormat.Epub)
        advanceUntilIdle()
        assertEquals(Job.Status.Running, jobs.job(running).status)
        assertEquals(Job.Status.Queued, jobs.job(after).status)

        converter.release()
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(running).status)
        assertEquals(Job.Status.Ready, jobs.job(after).status)
    }

    @Test
    fun `a PDF locked with a password converts with the one given, which isn't written down`() =
        runTest {
            val closing = scopeOf(this)
            val before = jobs(closing)
            val first = locked("Ledger.pdf", "open sesame")
            val second = locked("Accounts.pdf", "hunter2")
            converter.holdOn = "Accounts.pdf"
            val passwords = mapOf(first.path to "open sesame", second.path to "hunter2")

            val id = before.convert(listOf(first, second), BookFormat.Epub, passwords)
            advanceUntilIdle()

            assertEquals(setOf(first.path), before.job(id).made.keys)
            val written = kept.walk().filter { it.isFile }.joinToString { it.readText() }
            assertFalse("open sesame" in written || "hunter2" in written)

            // Kendai closed as it converts the second, so its password is gone when it carries
            // on, and the job asks for it again.
            closing.cancel()
            converter.release()
            val after = jobs()
            advanceUntilIdle()
            after.resume(id)
            advanceUntilIdle()
            assertTrue(after.job(id).progress.locked)
            assertEquals(1, after.job(id).progress.book)
            assertFalse(after.passwords.unlock(id, "hunter3"))
            assertTrue(after.passwords.unlock(id, "hunter2"))
            advanceUntilIdle()
            assertEquals(setOf(first.path, second.path), after.job(id).made.keys)
        }

    @Test
    fun `a server's PDF locked with a password is asked for once it's fetched`() = runTest {
        val jobs = jobs()
        val bytes = (FakeConverter.LOCKED + "open sesame").toByteArray()
        nas.put("/Books/Ledger.pdf", bytes)
        val book =
            JobBook(
                "server:nas/Books/Ledger.pdf",
                "Ledger",
                Fingerprint.of(CountingSource(bytes)),
                bytes.size.toLong(),
                modified = 1,
            )

        val id = jobs.convert(listOf(book), BookFormat.Epub)
        advanceUntilIdle()

        // Fetched, as only the copy on the phone says it's locked.
        assertTrue(jobs.job(id).progress.locked)
        assertTrue(jobs.passwords.unlock(id, "open sesame"))
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(id).status)
        assertEquals(setOf(book.path), jobs.job(id).made.keys)
    }

    @Test
    fun `a PDF left without its password isn't converted, and the job goes on`() = runTest {
        val jobs = jobs()
        val ledger = locked("Ledger.pdf", "open sesame")
        val kokoro = File(books, "Kokoro.fb2").apply { writeText("Kokoro") }
        val other = JobBook(kokoro.path, "Kokoro", Fingerprint.of(kokoro))

        val id = jobs.convert(listOf(ledger, other), BookFormat.Epub)
        advanceUntilIdle()
        assertTrue(jobs.job(id).progress.locked)

        jobs.passwords.leave(id)
        advanceUntilIdle()
        assertEquals(mapOf(ledger.path to ConvertFailure.Password), jobs.job(id).failures)
        assertEquals(setOf(other.path), jobs.job(id).made.keys)
    }

    @Test
    fun `a job waiting for a password lets the next job run, and takes its turn back once typed`() =
        runTest {
            val jobs = jobs()
            val ledger = locked("Ledger.pdf", "open sesame")
            val bytes = "Mardi".toByteArray()
            nas.put("/Books/Mardi.epub", bytes)
            val mardi =
                JobBook(
                    "server:nas/Books/Mardi.epub",
                    "Mardi",
                    Fingerprint.of(CountingSource(bytes)),
                    bytes.size.toLong(),
                )
            val kokoro = File(books, "Kokoro.fb2").apply { writeText("Kokoro") }

            val asking = jobs.convert(listOf(ledger), BookFormat.Epub)
            val keeping = jobs.keepOffline(listOf(mardi), from = "NAS")
            advanceUntilIdle()
            // Kept offline while the conversion waits for its password.
            assertTrue(jobs.job(asking).progress.locked)
            assertEquals(Job.Status.Saved, jobs.job(keeping).status)

            converter.holdOn = "Kokoro.fb2"
            val next =
                jobs.convert(
                    listOf(JobBook(kokoro.path, "Kokoro", Fingerprint.of(kokoro))),
                    BookFormat.Epub,
                )
            advanceUntilIdle()
            assertTrue(jobs.passwords.unlock(asking, "open sesame"))
            advanceUntilIdle()
            // Typed while the next conversion runs: it waits its turn.
            assertEquals(Job.Status.Running, jobs.job(next).status)
            assertEquals(Job.Status.Running, jobs.job(asking).status)
            assertFalse(jobs.job(asking).progress.locked)
            assertTrue(jobs.job(asking).progress.waitingTurn)

            converter.release()
            advanceUntilIdle()
            assertEquals(Job.Status.Ready, jobs.job(next).status)
            assertEquals(Job.Status.Ready, jobs.job(asking).status)
            assertEquals(setOf(ledger.path), jobs.job(asking).made.keys)
        }

    @Test
    fun `a job paused as it asks, while the next job runs, stops there, and the lane goes on`() =
        runTest {
            val jobs = jobs()
            val (asking, running) = steppedAside(jobs, typed = false)

            jobs.pause(asking)
            advanceUntilIdle()

            assertEquals(Job.Status.Paused, jobs.job(asking).status)
            goesOn(jobs, running)
        }

    @Test
    fun `a job cancelled as it asks, while the next job runs, goes, and the lane goes on`() =
        runTest {
            val jobs = jobs()
            val (asking, running) = steppedAside(jobs, typed = false)

            jobs.cancel(asking)
            advanceUntilIdle()

            assertTrue(jobs.all.value.none { it.id == asking })
            goesOn(jobs, running)
        }

    @Test
    fun `a job paused as it waits to take its turn back stops there, and the lane goes on`() =
        runTest {
            val jobs = jobs()
            val (asking, running) = steppedAside(jobs, typed = true)

            jobs.pause(asking)
            advanceUntilIdle()

            assertEquals(Job.Status.Paused, jobs.job(asking).status)
            assertFalse(jobs.job(asking).progress.waitingTurn)
            goesOn(jobs, running)
        }

    @Test
    fun `a job cancelled as it waits to take its turn back goes, and the lane goes on`() = runTest {
        val jobs = jobs()
        val (asking, running) = steppedAside(jobs, typed = true)

        jobs.cancel(asking)
        advanceUntilIdle()

        assertTrue(jobs.all.value.none { it.id == asking })
        goesOn(jobs, running)
    }

    @Test
    fun `a job paused while it asks asks again as it carries on`() = runTest {
        val jobs = jobs()
        val ledger = locked("Ledger.pdf", "open sesame")

        val id = jobs.convert(listOf(ledger), BookFormat.Epub)
        advanceUntilIdle()
        jobs.pause(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Paused, jobs.job(id).status)
        assertFalse(jobs.job(id).progress.locked)

        jobs.resume(id)
        advanceUntilIdle()
        assertTrue(jobs.job(id).progress.locked)
        assertTrue(jobs.passwords.unlock(id, "open sesame"))
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(id).status)
    }

    @Test
    fun `a password whose book failed goes as its job ends, when there's no Try again`() = runTest {
        val jobs = jobs()
        val first = locked("Ledger.pdf", "open sesame")
        val second = locked("Accounts.pdf", "hunter2")
        File(second.path).delete()
        val passwords = mapOf(first.path to "open sesame", second.path to "hunter2")

        val id = jobs.convert(listOf(first, second), BookFormat.Epub, passwords)
        advanceUntilIdle()

        assertEquals(Job.Status.Ready, jobs.job(id).status)
        assertEquals(mapOf(second.path to ConvertFailure.Missing), jobs.job(id).failures)
        assertEquals(emptySet<String>(), jobs.passwords.keptFor(id))
    }

    @Test
    fun `a password given is kept for Try again while kendai runs`() = runTest {
        val jobs = jobs()
        val book = locked("Ledger.pdf", "open sesame")
        val file = File(book.path)
        file.renameTo(File(books, "Away.pdf"))

        val id = jobs.convert(listOf(book), BookFormat.Epub, mapOf(book.path to "open sesame"))
        advanceUntilIdle()
        assertEquals(mapOf(book.path to ConvertFailure.Missing), jobs.job(id).failures)
        assertEquals(setOf(book.path), jobs.passwords.keptFor(id))

        File(books, "Away.pdf").renameTo(file)
        jobs.retry(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(id).status)
        assertEquals(listOf("Ledger.pdf"), converter.converted)
    }
}
