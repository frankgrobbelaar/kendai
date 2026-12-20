package io.github.frankgrobbelaar.kendai.ui.jobs

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.jobs.FileChange
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JobEndingsTest {
    @get:Rule val compose = createComposeRule()

    private val kokoro = JobBook("/Download/Kokoro.mobi", "Kokoro", "k", 1_000_000)
    private val emma = JobBook("/Download/Emma.epub", "Emma", "e", 1_000_000)

    /** Converting Kokoro to EPUB, as it is at [status]. */
    private fun converting(status: Job.Status) =
        Job(id = 1, into = BookFormat.Epub, books = listOf(kokoro), status = status)

    /** Deleting Emma, as it is at [status]. */
    private fun deleting(status: Job.Status) =
        Job(id = 2, into = null, books = listOf(emma), status = status, change = FileChange.Delete)

    private val jobs = MutableStateFlow<List<Job>>(emptyList())

    private fun show() {
        compose.setContent { KendaiTheme { JobEndings(jobs) } }
    }

    /** Long enough for the words to be said, after the pause before them. */
    private fun settle() = compose.mainClock.advanceTimeBy(500)

    private fun said(words: String) =
        compose
            .onNodeWithContentDescription(words)
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            )

    @Test
    fun `a job that ends is said once, briefly, then put away`() {
        jobs.value = listOf(converting(Job.Status.Running), deleting(Job.Status.Queued))
        show()

        jobs.value = listOf(converting(Job.Status.Ready), deleting(Job.Status.Queued))
        settle()
        said("Converted Kokoro to EPUB")

        jobs.value = listOf(converting(Job.Status.Saved), deleting(Job.Status.Saved))
        settle()
        // Saving what it converted is the user's own doing, so only the delete is said.
        said("Deleted Emma")

        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithContentDescription("Deleted Emma").assertDoesNotExist()
    }

    @Test
    fun `more than three jobs ending together are said as how many`() {
        val running = (1L..4L).map { converting(Job.Status.Running).copy(id = it) }
        jobs.value = running
        show()

        jobs.value = running.map { it.copy(status = Job.Status.Ready) }
        settle()

        said("4 jobs ended")
    }

    @Test
    fun `a job that stops says what stopped`() {
        jobs.value = listOf(converting(Job.Status.Running))
        show()

        jobs.value =
            listOf(
                converting(Job.Status.Stopped)
                    .copy(failures = mapOf(kokoro.path to ConvertFailure.Damaged))
            )
        settle()

        said("Converting Kokoro to EPUB stopped")
    }

    @Test
    fun `jobs that ended before kendai came into sight, or were cancelled, aren't said`() {
        jobs.value = listOf(converting(Job.Status.Ready), deleting(Job.Status.Running))
        show()

        // Cancelled, a job goes.
        jobs.value = listOf(converting(Job.Status.Ready))
        settle()

        compose.onNodeWithContentDescription("Converted Kokoro to EPUB").assertDoesNotExist()
        compose.onNodeWithContentDescription("Deleted Emma").assertDoesNotExist()
    }

    @Test
    fun `jobs that end while kendai is away aren't said as it comes back`() {
        val screen =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
        screen.lifecycle.currentState = Lifecycle.State.RESUMED
        jobs.value = listOf(converting(Job.Status.Running), deleting(Job.Status.Running))
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides screen) {
                KendaiTheme { JobEndings(jobs) }
            }
        }

        compose.runOnIdle { screen.lifecycle.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        jobs.value = listOf(converting(Job.Status.Ready), deleting(Job.Status.Running))
        compose.waitForIdle()
        compose.runOnIdle { screen.lifecycle.currentState = Lifecycle.State.RESUMED }
        settle()
        compose.onNodeWithContentDescription("Converted Kokoro to EPUB").assertDoesNotExist()

        // What ends once it's back is said.
        jobs.value = listOf(converting(Job.Status.Ready), deleting(Job.Status.Saved))
        settle()
        said("Deleted Emma")
    }

    @Test
    fun `only jobs that were going and aren't now have ended`() {
        val before =
            listOf(
                converting(Job.Status.Paused),
                deleting(Job.Status.Running),
                converting(Job.Status.Ready).copy(id = 3),
            )
        val now =
            listOf(
                converting(Job.Status.Stopped),
                deleting(Job.Status.Running),
                converting(Job.Status.Saved).copy(id = 3),
            )

        assertEquals(listOf(converting(Job.Status.Stopped)), endedBetween(before, now))
    }
}
