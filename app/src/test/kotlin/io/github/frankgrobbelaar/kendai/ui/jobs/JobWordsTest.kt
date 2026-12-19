package io.github.frankgrobbelaar.kendai.ui.jobs

import androidx.test.core.app.ApplicationProvider
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.jobs.FileChange
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Made
import io.github.frankgrobbelaar.kendai.library.BookFormat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JobWordsTest {
    private val resources =
        ApplicationProvider.getApplicationContext<android.app.Application>().resources

    /** Cleaning up Router manual, 18 MB, into a PDF of [made] bytes, with [fixes]. */
    private fun cleanup(made: Long, fixes: Fixes = Fixes.forScans) =
        Job(
            id = 1,
            into = BookFormat.Pdf,
            books = listOf(JobBook("/Download/Router manual.pdf", "Router manual", "f", 18 * MB)),
            status = Job.Status.Ready,
            made = mapOf("/Download/Router manual.pdf" to Made("/jobs/1.pdf", made)),
            cleanup = Cleanup(fixes, listOf(PlannedPage(0))),
        )

    /** [job] saved, as Jobs saves it: what it made let go of, and its size kept. */
    private fun saved(job: Job) =
        job.copy(
            status = Job.Status.Saved,
            made = emptyMap(),
            saved = listOf("/Download/Router manual (clean).pdf"),
            savedBytes = job.madeBytes,
        )

    @Test
    fun `a guide converted to UTF-8 says so`() {
        val guide = JobBook("/Download/Walkthrough.txt", "Walkthrough", "f", MB)
        val job =
            Job(id = 1, into = BookFormat.Txt, books = listOf(guide), encoding = TextEncoding.EucJp)

        assertEquals("Converting Walkthrough to UTF-8", JobWords.title(job, resources))
        // The save sheet names it so too, rather than "TXT".
        assertEquals("UTF-8", JobWords.formatOf(job))
        assertEquals("TXT", JobWords.formatOf(job.copy(encoding = null)))
    }

    @Test
    fun `a change to several of one book's files names the book`() {
        val kokoro = JobBook("/Download/Kokoro.epub", "Kokoro", "k", MB)
        val emma = JobBook("/Download/Emma.epub", "Emma", "e", MB)
        val both = listOf(kokoro, kokoro.copy(path = "server:nas/Books/Kokoro.epub"))

        val one = Job(id = 1, into = null, books = both, change = FileChange.Delete)
        val two = one.copy(books = both + emma)

        assertEquals("Deleting Kokoro", JobWords.title(one, resources))
        assertEquals("Deleting 2 books", JobWords.title(two, resources))
    }

    @Test
    fun `each way a book can fail has words of its own`() {
        val words = ConvertFailure.entries.map { resources.getString(JobWords.failureWords(it)) }

        assertEquals(ConvertFailure.entries.size, words.toSet().size)
        assertEquals(
            "Text recognition couldn't start",
            resources.getString(JobWords.failureWords(ConvertFailure.NoRecogniser)),
        )
    }

    @Test
    fun `a book shrunk says how much once it's saved, as the board's done notice does`() {
        val shrunk = cleanup(made = 41 * MB / 10)
        val done = saved(shrunk)

        assertEquals("Ready to save · 4.1 MB", JobWords.detail(shrunk, resources))
        assertEquals(
            "Saved as Router manual (clean).pdf · 18 MB to 4.1 MB",
            JobWords.detail(done, resources),
        )
        // Without Shrink, it says where it went, as before.
        val kept =
            done.copy(cleanup = done.cleanup?.copy(fixes = Fixes.forScans.copy(shrink = false)))
        assertEquals("Saved as Router manual (clean).pdf", JobWords.detail(kept, resources))
    }

    @Test
    fun `a book shrunk no smaller says so rather than pass for shrunk`() {
        val bigger = cleanup(made = 19 * MB)

        assertEquals(
            "Ready to save · 19 MB, no smaller than it was",
            JobWords.detail(bigger, resources),
        )
        assertEquals(
            "Saved as Router manual (clean).pdf",
            JobWords.detail(
                saved(bigger),
                resources,
            ),
        )
    }

    @Test
    fun `a book shrunk by less than its size shows says it's no smaller`() {
        val barely = cleanup(made = 18 * MB - 84)

        assertEquals(
            "Ready to save · 18 MB, no smaller than it was",
            JobWords.detail(barely, resources),
        )
        assertEquals(
            "Saved as Router manual (clean).pdf",
            JobWords.detail(saved(barely), resources),
        )
    }

    private companion object {
        const val MB = 1_000_000L
    }
}
