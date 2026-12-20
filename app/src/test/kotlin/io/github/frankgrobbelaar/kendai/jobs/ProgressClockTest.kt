package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.cleanup.Reading
import io.github.frankgrobbelaar.kendai.library.BookFormat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How far a job has got, and the time it has left, as its progress says them. */
class ProgressClockTest {
    @Test
    fun `a download carried on guesses the time left from this run's pace`() {
        var time = 0L
        val book = JobBook("server:nas/a", "A", "1", size = 100)
        val clock =
            ProgressClock(
                Job(1, null, listOf(book), partlyDownloaded = mapOf(book.path to 50L)),
                clock = { time },
            )

        assertEquals(Progress(0, 0.5f, null), clock.at(0, 0.5f))
        time = 10_000
        // A quarter more took ten seconds, so the quarter left takes ten more.
        assertEquals(Progress(0, 0.75f, 10L), clock.at(0, 0.75f))
    }

    @Test
    fun `progress comes once a percent, with the time left once there's a pace`() {
        var time = 0L
        val job = Job(1, BookFormat.Epub, listOf(JobBook("a", "A", "1"), JobBook("b", "B", "2")))
        val clock = ProgressClock(job, clock = { time })

        assertEquals(Progress(0, 0.25f, null), clock.at(0, 0.5f))
        assertNull(clock.at(0, 0.501f))
        time = 10_000
        // Half took ten seconds, so the other half takes ten more.
        assertEquals(Progress(1, 0.5f, 10L), clock.done(0))
        time = 20_000
        assertEquals(Progress(1, 0.75f, 6L), clock.at(1, 0.5f))
    }

    @Test
    fun `the time a job waits for a password isn't counted in its pace`() = runTest {
        var time = 0L
        val books = (1..4).map { JobBook("$it.pdf", "$it", "$it") }
        val clock = ProgressClock(Job(1, BookFormat.Epub, books), clock = { time })

        // Twenty minutes waiting for the first book's password.
        clock.waiting { time += 20 * 60_000L }
        time += 15_000
        // A book took fifteen seconds, so the three left take forty-five more.
        assertEquals(Progress(1, 0.25f, 45L), clock.done(0))
    }

    @Test
    fun `progress comes when another page's text is read, though it's the same percent`() {
        val job = Job(1, BookFormat.Pdf, listOf(JobBook("a", "A", "1")))
        val clock = ProgressClock(job, clock = { 0L })

        assertEquals(Progress(0, 0.5f, null, Reading(32, 64)), clock.at(0, 0.5f, Reading(32, 64)))
        assertNull(clock.at(0, 0.503f, Reading(32, 64)))
        assertEquals(Reading(33, 64), clock.at(0, 0.506f, Reading(33, 64))?.reading)
        // And so does its end.
        assertEquals(Progress(0, 0.509f, null), clock.at(0, 0.509f))
    }

    @Test
    fun `books kept offline count for their bytes, so a big one moves the progress`() {
        val small = JobBook("server:nas/a", "A", "1", size = 10)
        val big = JobBook("server:nas/b", "B", "2", size = 90)
        val clock = ProgressClock(Job(1, null, listOf(small, big)), clock = { 0L })

        assertEquals(0.05f, clock.at(0, 0.5f)?.fraction ?: -1f, EPSILON)
        assertEquals(0.1f, clock.done(0).fraction, EPSILON)
        assertEquals(1, clock.done(0).book)
        assertEquals(0.55f, clock.at(1, 0.5f)?.fraction ?: -1f, EPSILON)
        assertEquals(1f, clock.done(1).fraction, 0f)
    }

    @Test
    fun `a server's book on its way says how far it's come, its job waiting where it starts`() {
        val books = listOf(JobBook("a", "A", "1"), JobBook("server:nas/b", "B", "2"))
        val clock = ProgressClock(Job(1, BookFormat.Epub, books), clock = { 0L })

        assertEquals(Progress(1, 0.5f, fetched = 0.25f), clock.fetching(1, 0.25f))
        assertNull(clock.fetching(1, 0.251f))
        // The book's own first step shows, though it's where the book starts.
        assertEquals(Progress(1, 0.5f, null), clock.at(1, 0f))
    }

    private companion object {
        const val EPSILON = 0.0001f
    }
}
