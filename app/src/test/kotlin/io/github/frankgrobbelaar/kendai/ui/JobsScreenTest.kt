package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Made
import io.github.frankgrobbelaar.kendai.jobs.Progress
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.ui.jobs.JobsScreen
import io.github.frankgrobbelaar.kendai.ui.jobs.JobsUiState
import io.github.frankgrobbelaar.kendai.ui.jobs.sectionsOf
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class JobsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val kokoro = JobBook("/b/Kokoro.fb2", "Kokoro", "k")
    private val valley = JobBook("/b/Valley.fb2", "The Valley of Fear", "v")

    @Test
    fun `each job says how it's going, with what can be done with it`() {
        val running =
            Job(
                1,
                BookFormat.Epub,
                listOf(kokoro),
                Job.Status.Running,
                progress = Progress(0, 0.3f),
            )
        val stopped =
            Job(
                2,
                BookFormat.Epub,
                listOf(valley),
                Job.Status.Stopped,
                failures = mapOf(valley.path to ConvertFailure.Missing),
            )
        val asked = mutableListOf<String>()
        compose.setContent {
            KendaiTheme {
                JobsScreen(
                    state = JobsUiState(sectionsOf(listOf(running, stopped))),
                    onPause = { asked += "pause $it" },
                    onResume = { asked += "resume $it" },
                    onCancel = { asked += "cancel $it" },
                    onRetry = { asked += "retry $it" },
                    onOpen = { asked += "open $it" },
                )
            }
        }

        compose.onNodeWithText("Converting Kokoro to EPUB").assertExists()
        compose.onNodeWithText("30%").assertExists()
        compose.onNodeWithText("The file isn't where it was").assertExists()
        compose.onNodeWithText("Kendai left the book as it was.").assertExists()
        compose.onNodeWithContentDescription("Pause, Converting Kokoro to EPUB").performClick()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Dismiss").performClick()

        assertEquals(listOf("pause 1", "retry 2", "cancel 2"), asked)
    }

    @Test
    fun `a job's buttons say which job they're on, as TalkBack hears Cancel for each`() {
        val first = Job(1, BookFormat.Epub, listOf(kokoro), Job.Status.Queued)
        val second = Job(2, BookFormat.Epub, listOf(valley), Job.Status.Queued)
        compose.setContent {
            KendaiTheme {
                JobsScreen(
                    state = JobsUiState(sectionsOf(listOf(first, second))),
                    onPause = {},
                    onResume = {},
                    onCancel = {},
                    onRetry = {},
                    onOpen = {},
                )
            }
        }

        compose.onNodeWithContentDescription("Cancel, Converting Kokoro to EPUB").assertExists()
        compose
            .onNodeWithContentDescription("Cancel, Converting The Valley of Fear to EPUB")
            .assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h1600dp")
    fun `a download says what it fetches and from where, where it paused, and what it kept`() {
        val nemo = JobBook("server:nas/Nemo.cbz", "Little Nemo, vol. 2", "n", size = 64_000_000)
        val kokoro = JobBook("server:nas/Kokoro.epub", "Kokoro", "k", size = 640_000)
        val next = Job(1, null, listOf(nemo), from = "NAS")
        val paused =
            Job(
                2,
                null,
                listOf(nemo),
                Job.Status.Paused,
                from = "NAS",
                partlyDownloaded = mapOf(nemo.path to 18_000_000L),
            )
        val kept =
            Job(
                3,
                null,
                listOf(kokoro),
                Job.Status.Saved,
                made = mapOf(kokoro.path to Made("/offline/k/Kokoro.epub", 640_000)),
                finishedAt = System.currentTimeMillis(),
                from = "NAS",
            )
        val stopped =
            Job(
                4,
                null,
                listOf(kokoro),
                Job.Status.Stopped,
                notKept = mapOf(kokoro.path to FetchFailure.OutOfReach),
                from = "NAS",
            )
        compose.setContent {
            KendaiTheme {
                JobsScreen(
                    state = JobsUiState(sectionsOf(listOf(next, paused, kept, stopped))),
                    onPause = {},
                    onResume = {},
                    onCancel = {},
                    onRetry = {},
                    onOpen = {},
                )
            }
        }

        compose.onAllNodesWithText("Downloading Little Nemo, vol. 2").assertCountEquals(2)
        compose.onNodeWithText("Starts next · 64 MB from NAS").assertExists()
        compose.onNodeWithText("Paused at 18 of 64 MB").assertExists()
        compose.onNodeWithText("Kept offline: Kokoro").assertExists()
        compose.onNodeWithText("640 KB from NAS · today").assertExists()
        compose.onNodeWithText("Couldn't reach NAS").assertExists()
        compose.onNodeWithText("Try again carries on from where it stopped.").assertExists()
    }
}
