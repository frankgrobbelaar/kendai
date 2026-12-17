package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.places.PlaceMove
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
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

/**
 * Clean up's jobs: those that write a book's details alone, as for an EPUB or an FB2, and those
 * that convert a guide to UTF-8.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CleanUpJobsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { temporary.newFolder("Books") }
    private val kept by lazy { temporary.newFolder("jobs") }
    private val moves = mutableListOf<PlaceMove?>()

    /** Writes a line in place of the book's details, as no pages are cleaned up. */
    private val cleaner = Cleaner { source, _, _, to, _ ->
        to.writeText("Details of ${source.name}")
        emptyList()
    }

    private fun TestScope.jobs(open: OpenBooks = OpenBooks(), onBusy: () -> Unit = {}): Jobs {
        val io = StandardTestDispatcher(testScheduler)
        val locations =
            Locations(device = DeviceFileSystem(), serverOf = { null }, connect = { error("None") })
        return Jobs(
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            folder = kept,
            converter = FakeConverter(),
            shelf = Shelf { _, _, move, _ -> moves += move },
            offline =
                FetchedBooks(temporary.newFolder(), locations, allocate = { _, _ -> }, io = io),
            cleaner = cleaner,
            onBusy = onBusy,
            openBooks = open,
            io = io,
        )
    }

    private fun book(name: String): JobBook {
        val file = File(books, name).apply { writeText(name) }
        return JobBook(file.path, name.substringBeforeLast('.'), Fingerprint.of(file))
    }

    @Test
    fun `a cover picture goes with its Clean up job, into the job's own folder`() = runTest {
        val jobs = jobs()
        val picked = temporary.newFile("picked.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val details = NewDetails(title = "Emma", cover = NewCover.Picture(picked.path))

        val id =
            jobs.cleanUp(
                book("Emma.epub"),
                Cleanup(Fixes.none, emptyList(), details = details),
                BookFormat.Epub,
            )
        picked.delete()
        advanceUntilIdle()

        val job = jobs.all.value.single { it.id == id }
        val cover = job.cleanup?.details?.cover as NewCover.Picture
        assertEquals(File(kept, "$id/cover.jpg").path, cover.file)
        assertEquals(listOf<Byte>(1, 2, 3), File(cover.file).readBytes().toList())
        assertEquals(Job.Status.Ready, job.status)
    }

    @Test
    fun `a book whose details alone are written keeps its places as they are`() = runTest {
        val jobs = jobs()
        val cleanup = Cleanup(Fixes.none, emptyList(), details = NewDetails(title = "Emma"))
        val id = jobs.cleanUp(book("Emma.epub"), cleanup, BookFormat.Epub)
        advanceUntilIdle()

        jobs.save(id, Saving.Replace)
        advanceUntilIdle()

        assertEquals("Details of Emma.epub", File(books, "Emma.epub").readText())
        assertEquals(listOf<PlaceMove?>(null), moves)
    }

    @Test
    fun `a job that replaces its book saves it in its place once it's ready`() = runTest {
        val jobs = jobs()
        val cleanup = Cleanup(Fixes.none, emptyList(), details = NewDetails(title = "Emma"))
        val id = jobs.cleanUp(book("Emma.epub"), cleanup, BookFormat.Epub, replaces = true)
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.all.value.single { it.id == id }.status)
        assertEquals("Details of Emma.epub", File(books, "Emma.epub").readText())
        assertEquals(listOf<PlaceMove?>(null), moves)
    }

    @Test
    fun `a job whose book changed meanwhile waits to be saved by hand`() = runTest {
        val jobs = jobs()
        val emma = book("Emma.epub")
        val cleanup = Cleanup(Fixes.none, emptyList(), details = NewDetails(title = "Emma"))
        val id = jobs.cleanUp(emma, cleanup, BookFormat.Epub, replaces = true)
        File(emma.path).writeText("Emma, changed")
        advanceUntilIdle()

        assertEquals(Job.Status.Ready, jobs.all.value.single { it.id == id }.status)
        assertEquals("Emma, changed", File(emma.path).readText())
        assertEquals(emptyList<PlaceMove?>(), moves)
    }

    @Test
    fun `a job that replaces a book open in the reader waits until it's closed`() = runTest {
        val open = OpenBooks()
        val jobs = jobs(open)
        val emma = book("Emma.epub")
        open.opened(emma.fingerprint)
        val id = jobs.cleanUp(emma, titled("Emma"), BookFormat.Epub, replaces = true)
        advanceUntilIdle()

        assertEquals(Job.Status.Ready, jobs.all.value.single { it.id == id }.status)
        assertEquals("Emma.epub", File(emma.path).readText())

        open.closed(emma.fingerprint)
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.all.value.single { it.id == id }.status)
        assertEquals("Details of Emma.epub", File(emma.path).readText())
    }

    @Test
    fun `a job that replaces a book moved meanwhile doesn't bring it back`() = runTest {
        val open = OpenBooks()
        val jobs = jobs(open)
        val emma = book("Emma.epub")
        open.opened(emma.fingerprint)
        val id = jobs.cleanUp(emma, titled("Emma"), BookFormat.Epub, replaces = true)
        advanceUntilIdle()

        File(emma.path).renameTo(File(books, "Emma, moved.epub"))
        open.closed(emma.fingerprint)
        advanceUntilIdle()

        val job = jobs.all.value.single { it.id == id }
        assertEquals(Job.Status.Ready, job.status)
        assertFalse(job.replaces)
        assertFalse(File(emma.path).exists())
        assertEquals(emptyList<PlaceMove?>(), moves)
    }

    @Test
    fun `a save nobody foresaw failing stops its job, and the jobs after it go on`() = runTest {
        var refusing = true
        lateinit var jobs: Jobs
        // Android refusing to start the job service, as the save begins.
        jobs =
            jobs(
                onBusy = {
                    if (refusing && jobs.all.value.any { it.saving }) error("Not in the foreground")
                }
            )
        val emma = book("Emma.epub")
        val id = jobs.cleanUp(emma, titled("Emma"), BookFormat.Epub, replaces = true)
        advanceUntilIdle()

        val stopped = jobs.all.value.single { it.id == id }
        assertEquals(Job.Status.Stopped, stopped.status)
        assertEquals(mapOf(emma.path to ConvertFailure.NotSaved), stopped.failures)
        assertEquals("Emma.epub", File(emma.path).readText())

        refusing = false
        val persuasion = book("Persuasion.epub")
        val next = jobs.cleanUp(persuasion, titled("Persuasion"), BookFormat.Epub, replaces = true)
        advanceUntilIdle()

        assertEquals(Job.Status.Saved, jobs.all.value.single { it.id == next }.status)
    }

    @Test
    fun `a second job to replace a book takes the place of one not done yet`() = runTest {
        val jobs = jobs()
        val emma = book("Emma.epub")
        jobs.cleanUp(emma, titled("Emma"), BookFormat.Epub, replaces = true)
        val second = jobs.cleanUp(emma, titled("Emma Woodhouse"), BookFormat.Epub, replaces = true)
        advanceUntilIdle()

        val job = jobs.all.value.single()
        assertEquals(second, job.id)
        assertEquals(Job.Status.Saved, job.status)
        assertEquals("Details of Emma.epub", File(emma.path).readText())
    }

    /** Writing the [title] alone. */
    private fun titled(title: String) =
        Cleanup(Fixes.none, emptyList(), details = NewDetails(title = title))

    @Test
    fun `a guide is converted to UTF-8 from the encoding chosen, which kendai keeps`() = runTest {
        val id = jobs().convertGuide(book("Walkthrough.txt"), TextEncoding.ShiftJis)
        advanceUntilIdle()

        // As kendai finds it when it starts again.
        val again = jobs()
        advanceUntilIdle()

        val job = again.all.value.single { it.id == id }
        assertEquals(Job.Status.Ready, job.status)
        assertEquals(BookFormat.Txt, job.into)
        assertEquals(TextEncoding.ShiftJis, job.encoding)
        assertEquals(
            "UTF-8 of Walkthrough.txt, from Shift-JIS",
            File(job.made.values.single().file).readText(),
        )
    }
}
