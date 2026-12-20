package io.github.frankgrobbelaar.kendai.ui.sync

import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.sync.SyncDevices
import io.github.frankgrobbelaar.kendai.sync.SyncSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Settings › Sync, as it says how sync went. */
@RunWith(RobolectricTestRunner::class)
class SyncViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val synced = SyncDevices()

    @After fun closeDevices() = synced.close()

    @Test
    fun `changes that came dated far ahead are said while the screen's open, not when it's next`() =
        runTest {
            val store = MemoryStore()
            val phone = synced.device(this, "phone", store = store)
            SyncSettings(store).broughtAhead()
            val screen = SyncViewModel(phone.sync, flowOf(emptyList()))

            assertTrue(screen.state.first { it.servers != null }.ahead)

            screen.saidAhead()

            // Still there to read, though it's been noted as said.
            assertTrue(screen.state.first { it.servers != null }.ahead)
            assertFalse(phone.sync.state.first().ahead)
            val next = SyncViewModel(phone.sync, flowOf(emptyList()))
            assertFalse(next.state.first { it.servers != null }.ahead)
        }

    @Test
    fun `what's said of when things were is said against the clock`() = runTest {
        val phone = synced.device(this, "phone")
        val screen = SyncViewModel(phone.sync, flowOf(emptyList()), clock = { 5_000L })

        assertEquals(5_000L, screen.state.first { it.servers != null }.now)
    }
}
