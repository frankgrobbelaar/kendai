package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.SavedStateHandle
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.Piece
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.cleanup.Reading
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.PdfLocks
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.JobPasswords
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.jobs.Made
import io.github.frankgrobbelaar.kendai.jobs.Progress
import io.github.frankgrobbelaar.kendai.jobs.SaveFailure
import io.github.frankgrobbelaar.kendai.jobs.Shelf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.ui.jobs.JobPassword
import io.github.frankgrobbelaar.kendai.ui.jobs.JobSection
import io.github.frankgrobbelaar.kendai.ui.jobs.JobWords
import io.github.frankgrobbelaar.kendai.ui.jobs.JobsViewModel
import io.github.frankgrobbelaar.kendai.ui.jobs.jobsToSeeTo
import io.github.frankgrobbelaar.kendai.ui.jobs.labelOf
import io.github.frankgrobbelaar.kendai.ui.jobs.sectionsOf
import io.github.frankgrobbelaar.kendai.ui.library.PasswordAsk
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

// The test scheduler's advanceUntilIdle, to run a save to where it waits.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class JobsViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val temporary = TemporaryFolder()

    private val books by lazy { temporary.newFolder("Books") }

    /**
     * Where the jobs run, on the test's own scheduler: on another thread, a save could finish after
     * the test, telling the screen while the next test swaps the main thread.
     */
    private val background = StandardTestDispatcher(main.dispatcher.scheduler)
    private val scope = CoroutineScope(SupervisorJob() + background)
    private val resources = RuntimeEnvironment.getApplication().resources
    private val offline by lazy {
        FetchedBooks(temporary.newFolder("offline"), DeviceFileSystem(), allocate = { _, _ -> })
    }

    @After
    fun stop() {
        scope.cancel()
    }

    private fun book(name: String, text: String = name): JobBook {
        val file = File(books, name).apply { writeText(text) }
        return JobBook(file.path, name.substringBeforeLast('.'), Fingerprint.of(file))
    }

    private fun jobs(
        shelf: Shelf = Shelf { _, _, _, _ -> },
        passwords: JobPasswords = JobPasswords(),
    ) =
        Jobs(
            scope,
            temporary.newFolder("jobs"),
            FakeConverter(),
            shelf = shelf,
            offline = offline,
            // Cleans a book up by writing a line, keeping its pages as they were.
            cleaner =
                Cleaner { _, _, cleanup, to, _ ->
                    to.writeText("Cleaned up")
                    cleanup.pages.map { Piece(it.page) }
                },
            io = background,
            passwords = passwords,
        )

    /** A job for [books] converted, waiting to be saved. */
    private suspend fun Jobs.converted(vararg books: JobBook): Long {
        val id = convert(books.toList(), BookFormat.Epub)
        all.first { all -> all.any { it.id == id && it.status == Job.Status.Ready } }
        return id
    }

    @Test
    fun `a converted book's sheet names it as its original, next to it, and saves it`() = runTest {
        val jobs = jobs()
        val id = jobs.converted(book("Kokoro.fb2"))
        val screen = JobsViewModel(jobs, SavedStateHandle())

        screen.openSave(id)
        val sheet = checkNotNull(screen.state.first { it.saving != null }.saving)
        assertEquals("Kokoro.epub", sheet.name)
        assertEquals(books.path, sheet.folder)
        assertFalse(sheet.replace)

        screen.rename("Kokoro, new.epub")
        screen.save()

        assertNull(
            screen.state
                .first { it.saving == null && it.sections.containsKey(JobSection.Earlier) }
                .saving
        )
        assertTrue(File(books, "Kokoro, new.epub").isFile)
    }

    @Test
    fun `a PDF a job finds locked is asked for, and the sheet says if a password is wrong`() =
        runTest {
            // A PDF opens with what it reads after "locked:", as the fake converter has it.
            val locks = PdfLocks { path, password ->
                File(path).readText().removePrefix(FakeConverter.LOCKED) == password
            }
            val jobs = jobs(passwords = JobPasswords(locks))
            val id = jobs.convert(listOf(book("Ledger.pdf", "locked:open sesame")), BookFormat.Epub)
            val screen = JobsViewModel(jobs, SavedStateHandle())

            val asked = screen.state.first { it.password != null }.password
            assertEquals(JobPassword(id, 0, PasswordAsk("Ledger")), asked)

            screen.unlock("open sez me")
            assertEquals(
                PasswordAsk("Ledger", wrong = true),
                screen.state.first { it.password?.ask?.wrong == true }.password?.ask,
            )

            screen.unlock("open sesame")
            screen.state.first { it.sections.containsKey(JobSection.Done) }
            assertNull(screen.state.value.password)
        }

    @Test
    fun `a password tried wrong is forgotten once the job's paused and carried on`() = runTest {
        val locks = PdfLocks { path, password ->
            File(path).readText().removePrefix(FakeConverter.LOCKED) == password
        }
        val jobs = jobs(passwords = JobPasswords(locks))
        val id = jobs.convert(listOf(book("Ledger.pdf", "locked:open sesame")), BookFormat.Epub)
        val screen = JobsViewModel(jobs, SavedStateHandle())
        screen.state.first { it.password != null }
        screen.unlock("open sez me")
        screen.state.first { it.password?.ask?.wrong == true }

        screen.pause(id)
        jobs.all.first { all -> all.single().status == Job.Status.Paused }
        screen.resume(id)

        assertEquals(
            PasswordAsk("Ledger"),
            screen.state.first { it.password != null }.password?.ask,
        )
    }

    @Test
    fun `a PDF left without its password isn't converted`() = runTest {
        val locks = PdfLocks { _, password -> password == "open sesame" }
        val jobs = jobs(passwords = JobPasswords(locks))
        val id = jobs.convert(listOf(book("Ledger.pdf", "locked:open sesame")), BookFormat.Epub)
        val screen = JobsViewModel(jobs, SavedStateHandle())
        screen.state.first { it.password != null }

        screen.leaveLocked()

        screen.state.first { it.sections.containsKey(JobSection.Stopped) }
        assertNull(screen.state.value.password)
        assertEquals(
            ConvertFailure.Password,
            jobs.all.value.single { it.id == id }.failures.values.single(),
        )
    }

    @Test
    fun `a cleaned-up book's sheet names it as its original, cleaned up`() = runTest {
        val jobs = jobs()
        val scan = book("Manual.pdf")
        val cleanup = Cleanup(Fixes(), List(3) { PlannedPage(it) })
        val id = jobs.cleanUp(scan, cleanup, BookFormat.Pdf)
        jobs.all.first { all -> all.any { it.id == id && it.status == Job.Status.Ready } }
        val screen = JobsViewModel(jobs, SavedStateHandle())

        screen.openSave(id)

        assertEquals("Manual (clean).pdf", screen.state.first { it.saving != null }.saving?.name)
    }

    @Test
    fun `a guide converted to UTF-8 is named as its original, in UTF-8`() = runTest {
        val jobs = jobs()
        val id = jobs.convertGuide(book("Walkthrough.txt"), TextEncoding.ShiftJis)
        jobs.all.first { all -> all.any { it.id == id && it.status == Job.Status.Ready } }
        val screen = JobsViewModel(jobs, SavedStateHandle())

        screen.openSave(id)

        assertEquals(
            "Walkthrough (UTF-8).txt",
            screen.state.first { it.saving != null }.saving?.name,
        )
    }

    @Test
    fun `the sheet says why it can't save, until the choice changes`() = runTest {
        val jobs = jobs()
        val id = jobs.converted(book("Kokoro.fb2"))
        File(books, "Kokoro.epub").writeText("there already")
        val screen = JobsViewModel(jobs, SavedStateHandle())
        screen.openSave(id)

        screen.save()
        val taken = screen.state.first { it.saving?.failure != null }.saving
        assertEquals(SaveFailure.NameTaken, taken?.failure)
        assertFalse(taken?.busy ?: true)

        screen.chooseFolder(null)
        assertEquals(
            SaveFailure.NotAllowed,
            screen.state.first { it.saving?.failure == SaveFailure.NotAllowed }.saving?.failure,
        )

        screen.chooseReplace(true)
        val replacing = screen.state.first { it.saving?.replace == true }.saving
        assertNull(replacing?.failure)

        // Choosing where the new file goes, or naming it, chooses to save a new file.
        screen.chooseFolder(books.path)
        assertFalse(screen.state.first { it.saving?.replace == false }.saving?.replace ?: true)
        screen.chooseReplace(true)
        screen.state.first { it.saving?.replace == true }
        screen.rename("Kokoro, again.epub")
        assertEquals(
            "Kokoro, again.epub",
            screen.state.first { it.saving?.replace == false }.saving?.name,
        )
    }

    @Test
    fun `discarding throws the converted book away with its job`() = runTest {
        val jobs = jobs()
        val id = jobs.converted(book("Kokoro.fb2"))
        val screen = JobsViewModel(jobs, SavedStateHandle())
        screen.openSave(id)
        screen.state.first { it.saving != null }

        screen.discard()

        assertTrue(screen.state.first { it.sections.isEmpty() }.saving == null)
        assertTrue(jobs.all.value.isEmpty())
    }

    @Test
    fun `what the sheet says outlives kendai being closed behind the folder picker`() = runTest {
        val jobs = jobs()
        val id = jobs.converted(book("Kokoro.fb2"))
        val saved = SavedStateHandle()
        val before = JobsViewModel(jobs, saved)
        before.openSave(id)
        before.rename("Kokoro, kept.epub")
        before.chooseFolder(books.path)
        before.state.first { it.saving?.name == "Kokoro, kept.epub" }

        val after =
            JobsViewModel(jobs, SavedStateHandle(mapOf("sheet" to saved.get<String>("sheet"))))
        val sheet = checkNotNull(after.state.first { it.saving != null }.saving)

        assertEquals(id, sheet.job.id)
        assertEquals("Kokoro, kept.epub", sheet.name)
        assertEquals(books.path, sheet.folder)
    }

    @Test
    fun `a notification opens its job's sheet, even before the jobs are back`() = runTest {
        // On the test's scheduler, so the jobs come back when the test says.
        val work = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val folder = temporary.newFolder("jobs")
        val start = {
            Jobs(
                work,
                folder,
                FakeConverter(),
                shelf = { _, _, _, _ -> },
                offline = offline,
                io = StandardTestDispatcher(testScheduler),
            )
        }
        val id = start().converted(book("Kokoro.fb2"))
        advanceUntilIdle()

        // Kendai opened again from the notification, before it has read its jobs back.
        val again = start()
        val screen = JobsViewModel(again, SavedStateHandle())
        screen.openSave(id)
        assertTrue(again.all.value.isEmpty())
        advanceUntilIdle()

        assertEquals("Kokoro.epub", screen.state.first { it.saving != null }.saving?.name)
        work.cancel()
    }

    @Test
    fun `opening the sheet that's open keeps what it says`() = runTest {
        val jobs = jobs()
        val id = jobs.converted(book("Kokoro.fb2"))
        val screen = JobsViewModel(jobs, SavedStateHandle())
        screen.openSave(id)
        screen.rename("Kokoro, mine.epub")

        screen.openSave(id)

        assertEquals("Kokoro, mine.epub", screen.state.first { it.saving != null }.saving?.name)
    }

    @Test
    fun `a save under way can't be discarded, and keeps to its own sheet`() = runTest {
        // On the test's scheduler, so the save waits where the test says.
        val work = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val going = CompletableDeferred<Unit>()
        val jobs =
            Jobs(
                work,
                temporary.newFolder("jobs"),
                FakeConverter(),
                shelf = { _, _, _, _ -> going.await() },
                offline = offline,
                io = StandardTestDispatcher(testScheduler),
            )
        val kokoro = jobs.converted(book("Kokoro.fb2"), book("Botchan.fb2"))
        val mon = jobs.converted(book("Mon.fb2"))
        val screen = JobsViewModel(jobs, SavedStateHandle())
        screen.openSave(kokoro)
        screen.save()
        advanceUntilIdle()
        // The first book is saved and the second waits; the sheet still shows both.
        assertEquals(2, screen.state.first { it.saving?.busy == true }.saving?.books?.size)

        screen.discard()
        screen.closeSave()
        screen.openSave(kokoro)
        // Opened again, it's still saving, and still can't be discarded.
        assertTrue(screen.state.first { it.saving != null }.saving?.busy == true)
        screen.discard()
        screen.closeSave()
        screen.openSave(mon)
        going.complete(Unit)
        advanceUntilIdle()

        val after = screen.state.first { it.sections.containsKey(JobSection.Earlier) }
        assertEquals(mon, after.saving?.job?.id)
        assertNull(after.saving?.failure)
        assertTrue(File(books, "Kokoro.epub").isFile)
        assertTrue(File(books, "Botchan.epub").isFile)
        work.cancel()
    }

    @Test
    fun `jobs go in their sections, earlier ones newest first`() {
        fun job(id: Long, status: Job.Status) =
            Job(id, BookFormat.Epub, listOf(JobBook("/b/$id.fb2", "$id", "$id")), status)
        val jobs =
            listOf(
                job(1, Job.Status.Saved),
                job(2, Job.Status.Queued),
                job(3, Job.Status.Running),
                job(4, Job.Status.Saved),
                job(5, Job.Status.Queued),
                job(6, Job.Status.Ready),
                job(7, Job.Status.Stopped),
            )

        val sections = sectionsOf(jobs)

        assertEquals(
            listOf(
                JobSection.Now,
                JobSection.Done,
                JobSection.Stopped,
                JobSection.Next,
                JobSection.Earlier,
            ),
            sections.keys.toList(),
        )
        assertEquals(listOf(2L, 5L), sections.getValue(JobSection.Next).map { it.id })
        assertEquals(listOf(4L, 1L), sections.getValue(JobSection.Earlier).map { it.id })
        // The badge counts every job but those saved.
        assertEquals(5, jobsToSeeTo(jobs))
    }

    @Test
    fun `a folder reads from the device down`() {
        val root = "/storage/emulated/0"
        assertEquals("Device", labelOf(root, root, "Device"))
        assertEquals("Device › Books › Classics", labelOf("$root/Books/Classics", root, "Device"))
        assertEquals("mnt › sd › Books", labelOf("/mnt/sd/Books", root, "Device"))
        assertEquals("NAS › Books", labelOf("server:nas/Books", root, "Device", "NAS"))
        assertEquals("NAS", labelOf("server:nas", root, "Device", "NAS"))
    }

    @Test
    fun `a job says what it does and how it's going`() {
        val kokoro = JobBook("/b/Kokoro.fb2", "Kokoro", "k")
        val three = listOf(kokoro, kokoro.copy(path = "/b/2.fb2"), kokoro.copy(path = "/b/3.fb2"))
        val running =
            Job(
                1,
                BookFormat.Epub,
                three,
                Job.Status.Running,
                progress = Progress(book = 1, fraction = 0.4f, secondsLeft = 90),
            )
        val ready =
            Job(
                2,
                BookFormat.Epub,
                listOf(kokoro),
                Job.Status.Ready,
                made = mapOf(kokoro.path to Made("/jobs/2/1.epub", 412_000)),
            )
        val stopped =
            Job(
                3,
                BookFormat.Epub,
                listOf(kokoro),
                Job.Status.Stopped,
                failures = mapOf(kokoro.path to ConvertFailure.Damaged),
            )

        assertEquals("Converting 3 books to EPUB", JobWords.title(running, resources))
        assertEquals("Book 2 of 3 · 40% · 2 min left", JobWords.detail(running, resources))
        assertEquals("Converted Kokoro to EPUB", JobWords.title(ready, resources))
        assertEquals("Ready to save · 412 KB", JobWords.detail(ready, resources))
        assertEquals("Saving…", JobWords.detail(ready.copy(saving = true), resources))
        // Once it's done, only the books it converted count.
        val some =
            running.copy(
                status = Job.Status.Ready,
                made =
                    mapOf(
                        three[1].path to Made("/jobs/1/2.epub", 1),
                        three[2].path to Made("/jobs/1/3.epub", 1),
                    ),
                failures = mapOf(kokoro.path to ConvertFailure.Damaged),
            )
        assertEquals("Converted 2 books to EPUB", JobWords.title(some, resources))
        assertEquals(
            "The file is damaged, or isn't what its name says",
            JobWords.detail(stopped, resources),
        )
        val waiting = ready.copy(status = Job.Status.Queued)
        assertEquals("Starts next", JobWords.detail(waiting, resources))
        assertEquals("Waiting its turn", JobWords.detail(waiting, resources, next = false))
        // A server's book on its way to be converted.
        val fetching = running.copy(progress = Progress(book = 1, fraction = 0.33f, fetched = 0.5f))
        assertEquals(
            "Book 2 of 3 · Getting it from its server · 50%",
            JobWords.detail(fetching, resources),
        )
        val unreached = stopped.copy(failures = mapOf(kokoro.path to ConvertFailure.NotFetched))
        assertEquals("Couldn't get it from its server", JobWords.detail(unreached, resources))
        // A PDF it has on the phone, locked with a password it hasn't been given.
        val locked = running.copy(progress = Progress(book = 1, fetched = 1f, locked = true))
        assertEquals("Waits for the password of Kokoro", JobWords.detail(locked, resources))
    }

    @Test
    fun `a Clean up job says which page it's on`() {
        val manual = JobBook("/b/Manual.pdf", "Manual", "m")
        // Of the book's own 64 pages, the first 32 left out: halfway, it's on page 49.
        val cleanup = Cleanup(Fixes(), List(32) { PlannedPage(it + 32) }, count = 64)
        val running =
            Job(
                1,
                BookFormat.Pdf,
                listOf(manual),
                Job.Status.Running,
                progress = Progress(fraction = 0.5f, secondsLeft = 150),
                cleanup = cleanup,
            )
        val ready =
            running.copy(
                status = Job.Status.Ready,
                made = mapOf(manual.path to Made("/jobs/1/1.pdf", 2_400_000)),
            )

        assertEquals("Cleaning up Manual", JobWords.title(running, resources))
        assertEquals("Page 49 of 64 · 3 min left", JobWords.detail(running, resources))
        // A job from before it knew the book's pages counts those planned.
        assertEquals(
            "Page 17 of 32 · 3 min left",
            JobWords.detail(running.copy(cleanup = cleanup.copy(count = 0)), resources),
        )
        // Reading its text, it says so, as reading a page takes far longer than cleaning it up.
        val reading = Progress(fraction = 0.5f, secondsLeft = 150, reading = Reading(32, 64))
        assertEquals(
            "Recognising text · page 32 of 64 · 3 min left",
            JobWords.detail(running.copy(progress = reading), resources),
        )
        assertEquals("Cleaned up Manual", JobWords.title(ready, resources))
        assertEquals("Ready to save · 2.4 MB", JobWords.detail(ready, resources))
    }
}
