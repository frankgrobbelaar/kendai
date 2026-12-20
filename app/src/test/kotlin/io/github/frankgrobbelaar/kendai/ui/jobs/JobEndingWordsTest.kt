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

    private val sanshiro = JobBook("/Download/Sanshiro.mobi", "Sanshiro", "s", 2_000_000)

    /** Converting Kokoro to EPUB, as it is at [status]. */
    private fun converting(status: Job.Status) =
        Job(id = 1, into = BookFormat.Epub, books = listOf(kokoro), status = status)

    /** Converting Sanshiro to EPUB, another job, as it is at [status]. */
    private fun alsoConverting(status: Job.Status) =
        Job(id = 2, into = BookFormat.Epub, books = listOf(sanshiro), status = status)

    /** How [jobs] ended, briefly. */
    private fun wordsOf(jobs: List<Job>) =
        jobs.joinToString(". ") { "${it.books.single().title} ${it.status}" }

    @Test
    fun `the same words again are put away first, so they're heard as new`() = runTest {
        val jobs = MutableStateFlow(listOf(converting(Job.Status.Running)))
        val words = JobEndingWords(jobs, backgroundScope, ::wordsOf)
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

    @Test
    fun `jobs ending close together are said together, in the order they ended`() = runTest {
        val jobs =
            MutableStateFlow(
                listOf(converting(Job.Status.Running), alsoConverting(Job.Status.Running))
            )
        val words = JobEndingWords(jobs, backgroundScope, ::wordsOf)
        val said = mutableListOf<Pair<Long, String?>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            words.said.collect { said += testScheduler.currentTime to it }
        }
        runCurrent()

        // The second ends a tenth of a second after the first, before that's said.
        jobs.value = listOf(converting(Job.Status.Stopped), alsoConverting(Job.Status.Running))
        advanceTimeBy(100)
        jobs.value = listOf(converting(Job.Status.Stopped), alsoConverting(Job.Status.Ready))
        advanceTimeBy(10_000)

        assertEquals(
            listOf(0L to null, 300L to "Kokoro Stopped. Sanshiro Ready", 5_300L to null),
            said,
        )
    }

    @Test
    fun `words put away by another ending before TalkBack has them are said again with it`() =
        runTest {
            val jobs =
                MutableStateFlow(
                    listOf(converting(Job.Status.Running), alsoConverting(Job.Status.Running))
                )
            val words = JobEndingWords(jobs, backgroundScope, ::wordsOf)
            val said = mutableListOf<Pair<Long, String?>>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                words.said.collect { said += testScheduler.currentTime to it }
            }
            runCurrent()

            // The second ends just after the first is said, before Compose has told TalkBack.
            jobs.value = listOf(converting(Job.Status.Stopped), alsoConverting(Job.Status.Running))
            advanceTimeBy(250)
            jobs.value = listOf(converting(Job.Status.Stopped), alsoConverting(Job.Status.Ready))
            advanceTimeBy(10_000)

            val both = "Kokoro Stopped. Sanshiro Ready"
            assertEquals(
                listOf(
                    0L to null,
                    200L to "Kokoro Stopped",
                    250L to null,
                    450L to both,
                    5_450L to null,
                ),
                said,
            )
        }
}
