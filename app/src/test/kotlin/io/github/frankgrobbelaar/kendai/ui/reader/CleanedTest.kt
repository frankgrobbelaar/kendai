package io.github.frankgrobbelaar.kendai.ui.reader

import android.app.Application
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Fixes
import io.github.frankgrobbelaar.kendai.cleanup.PlannedPage
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The cleaned-up book saved, opening in the reader saying what cleaning it up did. */
@RunWith(RobolectricTestRunner::class)
class CleanedTest {
    @get:Rule val compose = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Application>().resources

    /** Router manual, 18 MB, cleaned up with [fixes] and saved, [saved] bytes. */
    private fun cleanedUp(fixes: Fixes, saved: Long = 4_100_000) =
        Job(
            id = 1,
            into = BookFormat.Pdf,
            books =
                listOf(JobBook("/Download/Router manual.pdf", "Router manual", "f", 18_000_000)),
            status = Job.Status.Saved,
            saved = listOf("/Download/Router manual (clean).pdf"),
            savedBytes = saved,
            cleanup = Cleanup(fixes, listOf(PlannedPage(0))),
        )

    /** What the reader says as [job]'s book opens, or null if it doesn't open. */
    private fun said(job: Job): List<String>? = cleanedBy(job)?.words("Router manual", resources)

    @Test
    fun `a scan recognised and shrunk says so as the board does`() {
        val job = cleanedUp(Fixes.forScans.copy(recognise = true))

        assertEquals(Cleaned(searchable = true, Shrunk(18_000_000, 4_100_000)), cleanedBy(job))
        assertEquals(listOf("Router manual is searchable now", "18 MB to 4.1 MB"), said(job))
    }

    @Test
    fun `a book only shrunk says it's smaller, and only a book shrunk says by how much`() {
        assertEquals(
            listOf("Router manual is smaller now", "18 MB to 4.1 MB"),
            said(cleanedUp(Fixes.none.copy(shrink = true))),
        )
        assertEquals(
            listOf("Router manual is searchable now"),
            said(cleanedUp(Fixes.none.copy(recognise = true))),
        )
        assertEquals(
            listOf("Router manual is searchable now"),
            said(cleanedUp(Fixes.forScans.copy(recognise = true), saved = 19_000_000)),
        )
    }

    @Test
    fun `a book cleaned up any other way, or shrunk no smaller, doesn't open`() {
        assertNull(said(cleanedUp(Fixes.none.copy(straighten = true))))
        assertNull(said(cleanedUp(Fixes.none.copy(shrink = true), saved = 18_000_000)))
        // Smaller by less than its size shows, "18 MB to 18 MB", it's no smaller to the reader.
        assertNull(said(cleanedUp(Fixes.none.copy(shrink = true), saved = 17_999_916)))
        assertNull(said(cleanedUp(Fixes.none).copy(cleanup = null)))
    }

    @Test
    fun `the notice is shown once, not again as the screen turns or the reader comes back`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            KendaiTheme { CleanedNotice("Router manual", Cleaned(searchable = true)) }
        }
        compose.onNodeWithContentDescription("Router manual is searchable now").assertExists()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithContentDescription("Router manual is searchable now").assertDoesNotExist()
    }
}
