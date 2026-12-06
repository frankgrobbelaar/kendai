package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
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
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Dismiss").performClick()

        assertEquals(listOf("pause 1", "retry 2", "cancel 2"), asked)
    }
}
