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

/** A sync that stops, tried again while kendai's open, a little later each time. */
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

            // The device slept past it, which the wait doesn't count: its clock says it's due.
            phone.now += retryWait(2)
            server.reachable = true
            wait(MINUTE)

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
            val files =
                object : FileSystem by server {
                    override suspend fun list(path: String): List<Entry> =
                        throw FileSystemException.AuthFailed("nas")
                }
            val phone = device("phone", files)

            phone.syncs()

            val state = phone.sync.state.first()
            assertEquals(SyncProblem.SetUp, state.problem)
            assertNull(state.retryAt)
            wait(LAST)
            assertEquals(1, phone.sync.started)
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

    private companion object {
        const val MINUTE = 60_000L

        /** The longest a try waits: an hour. */
        const val LAST = 60 * MINUTE
    }
}
