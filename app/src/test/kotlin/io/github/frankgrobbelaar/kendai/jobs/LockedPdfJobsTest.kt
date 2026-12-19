package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Converting PDFs locked with a password, with the passwords asked for as the job started. */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class LockedPdfJobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { temporary.newFolder("Books") }
    private val kept by lazy { temporary.newFolder("jobs") }
    private val converter = FakeConverter()

    /** Jobs on the test's scheduler, in [scope], which closing stands for kendai closing. */
    private fun TestScope.jobs(scope: CoroutineScope = scopeOf(this)): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        val locations =
            Locations(device = DeviceFileSystem(), serverOf = { null }, connect = { error("None") })
        return Jobs(
            scope = scope,
            folder = kept,
            converter = converter,
            shelf = Shelf { _, _, _, _ -> },
            offline =
                FetchedBooks(temporary.newFolder(), locations, allocate = { _, _ -> }, io = io),
            io = io,
        )
    }

    private fun scopeOf(test: TestScope) =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))

    /** A PDF that opens with [password] alone, as [FakeConverter] reads it. */
    private fun locked(name: String, password: String): JobBook {
        val file = File(books, name).apply { writeText(FakeConverter.LOCKED + password) }
        return JobBook(file.path, name.substringBeforeLast('.'), Fingerprint.of(file))
    }

    private fun Jobs.job(id: Long): Job = all.value.single { it.id == id }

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

            // Kendai closed as it converts the second, so its password is gone when it carries on.
            closing.cancel()
            val after = jobs()
            advanceUntilIdle()
            after.resume(id)
            advanceUntilIdle()
            assertEquals(mapOf(second.path to ConvertFailure.Password), after.job(id).failures)
            assertEquals(setOf(first.path), after.job(id).made.keys)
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

        File(books, "Away.pdf").renameTo(file)
        jobs.retry(id)
        advanceUntilIdle()
        assertEquals(Job.Status.Ready, jobs.job(id).status)
        assertEquals(listOf("Ledger.pdf"), converter.converted)
    }
}
