package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A sync that stops, tried again while kendai's in front, as what stopped it allows. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SyncRetriesTest {
    private val synced = SyncDevices()
    private val server = synced.server

    private fun TestScope.device(id: String, files: FileSystem = server) =
        synced.device(this, id, files)

    @After fun closeDevices() = synced.close()

    /** Lets [millis] pass, and what's due then run. */
    private fun TestScope.wait(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    /** What [device]'s sync says once the sync under way has finished, and what it left to do. */
    private suspend fun TestScope.finished(device: SyncDevice): SyncState {
        device.sync.state.first { !it.syncing }
        runCurrent()
        return device.sync.state.first()
    }

    @Test
    fun `a sync that stops is tried again, a little later each time, till one goes through`() =
        runTest {
            val phone = device("phone")
            server.reachable = false

            phone.syncs()

            assertEquals(SyncProblem.NoAnswer, phone.sync.state.first().problem)
            assertEquals(1_000L + retryWait(1), phone.sync.state.first().retryAt)
            wait(retryWait(1) - MINUTE)
            assertEquals(1, phone.sync.started)
            wait(MINUTE)
            assertEquals(2, phone.sync.started)
            assertEquals(1_000L + retryWait(2), finished(phone).retryAt)

            server.reachable = true
            wait(retryWait(2))

            assertEquals(3, phone.sync.started)
            val state = finished(phone)
            assertNull(state.problem)
            assertNull(state.retryAt)
            // Nothing more to try.
            wait(LAST)
            assertEquals(3, phone.sync.started)
        }

    @Test
    fun `the wait doubles from two minutes, up to an hour`() {
        assertEquals(
            listOf(2L, 4, 8, 16, 32, 60, 60),
            (1..7).map { retryWait(it) / MINUTE },
        )
        assertEquals(LAST, retryWait(Int.MAX_VALUE))
    }

    @Test
    fun `a server that doesn't let kendai in isn't tried again, as only its settings mend it`() =
        runTest {
            val phone = device("phone", refusing { FileSystemException.AuthFailed("nas") })

            phone.syncs()

            val state = phone.sync.state.first()
            assertEquals(SyncProblem.SetUp, state.problem)
            assertNull(state.retryAt)
            wait(LAST)
            assertEquals(1, phone.sync.started)
        }

    @Test
    fun `a sync whose folder has gone isn't tried again by itself, as only the user can mend it`() =
        runTest {
            val phone = device("phone", refusing { FileSystemException.NotFound(it) })

            phone.syncs()

            val state = phone.sync.state.first()
            assertEquals(SyncProblem.FolderGone, state.problem)
            assertNull(state.retryAt)
            wait(LAST)
            assertEquals(1, phone.sync.started)
        }

    @Test
    fun `a sync that finds its folder locked is tried hourly a few times, and more on Sync now`() =
        runTest {
            val phone = device("phone", refusing { FileSystemException.AccessDenied(it) })

            phone.syncs()

            assertEquals(SyncProblem.Locked, phone.sync.state.first().problem)
            repeat(3) {
                assertEquals(1_000L + LAST, finished(phone).retryAt)
                wait(LAST)
            }
            assertEquals(4, phone.sync.started)
            assertNull(finished(phone).retryAt)
            wait(LAST)
            assertEquals(4, phone.sync.started)

            phone.sync.syncNow().await()

            assertEquals(5, phone.sync.started)
            assertEquals(1_000L + LAST, finished(phone).retryAt)
        }

    @Test
    fun `a try is made only while kendai's in front, and as it comes back if its time came`() =
        runTest {
            val phone = device("phone")
            server.reachable = false
            phone.syncs()

            // Out of sight, as on a phone that doesn't freeze apps there, nothing's tried.
            phone.inFront.value = false
            phone.now += 2 * LAST
            wait(2 * LAST)
            assertEquals(1, phone.sync.started)

            phone.inFront.value = true
            runCurrent()

            assertEquals(2, phone.sync.started)
            assertEquals(phone.now + retryWait(2), finished(phone).retryAt)
        }

    @Test
    fun `a try waits by the clock, which counts the time the phone slept`() = runTest {
        val phone = device("phone")
        server.reachable = false
        phone.syncs()

        // A minute asleep, out of sight, which waiting doesn't count.
        phone.inFront.value = false
        runCurrent()
        phone.now += MINUTE
        phone.inFront.value = true
        wait(retryWait(1) - 2 * MINUTE)
        assertEquals(1, phone.sync.started)
        wait(MINUTE)

        assertEquals(2, phone.sync.started)
    }

    @Test
    fun `stopping syncing, or a sync that goes through meanwhile, tries nothing again`() = runTest {
        val phone = device("phone")
        server.reachable = false
        phone.syncs()
        server.reachable = true

        phone.syncs()

        assertNull(phone.sync.state.first().retryAt)
        server.reachable = false
        phone.syncs()
        phone.sync.stop()

        assertNull(phone.sync.state.first().retryAt)
        wait(LAST)
        assertEquals(3, phone.sync.started)
    }

    /**
     * The server, whose folders turn kendai away with what [refusal] makes of their paths, as they
     * do the kendai folder sync makes in one that's gone.
     */
    private fun refusing(refusal: (String) -> FileSystemException) =
        object : FileSystem by server {
            override suspend fun list(path: String): List<Entry> = throw refusal(path)

            override suspend fun makeFolder(path: String) = throw refusal(path)
        }

    private companion object {
        const val MINUTE = 60_000L

        /** The longest a try waits: an hour. */
        const val LAST = 60 * MINUTE
    }
}
