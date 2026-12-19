package io.github.frankgrobbelaar.kendai.ui.jobs

import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.BookFormat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** What TalkBack is to say as jobs end, and when. */
@OptIn(ExperimentalCoroutinesApi::class)
class JobEndingWordsTest {
    private val kokoro = JobBook("/Download/Kokoro.mobi", "Kokoro", "k", 1_000_000)

    /** Converting Kokoro to EPUB, as it is at [status]. */
    private fun converting(status: Job.Status) =
        Job(id = 1, into = BookFormat.Epub, books = listOf(kokoro), status = status)

    @Test
    fun `the same words again are put away first, so they're heard as new`() = runTest {
        val jobs = MutableStateFlow(listOf(converting(Job.Status.Running)))
        val words =
            JobEndingWords(jobs, backgroundScope) { "${it.books.single().title} ${it.status}" }
        val said = mutableListOf<Pair<Long, String?>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            words.said.collect { said += testScheduler.currentTime to it }
        }
        runCurrent()

        // It stops, is tried again, and stops again a second later.
        jobs.value = listOf(converting(Job.Status.Stopped))
        advanceTimeBy(1_000)
        jobs.value = listOf(converting(Job.Status.Running))
        runCurrent()
        jobs.value = listOf(converting(Job.Status.Stopped))
        // Past the five seconds the words stay for.
        advanceTimeBy(10_000)

        val stopped = "Kokoro Stopped"
        assertEquals(
            listOf(0L to null, 200L to stopped, 1_000L to null, 1_200L to stopped, 6_200L to null),
            said,
        )
    }
}
