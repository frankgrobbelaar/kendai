package io.github.frankgrobbelaar.kendai.ui.sync

import androidx.lifecycle.SavedStateHandle
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.Locations
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.folders.ListingFailure
import io.github.frankgrobbelaar.kendai.ui.move.Crumb
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Choosing the folder sync goes through, on a server. */
// The test scheduler's advanceUntilIdle, to list folders.
@OptIn(ExperimentalCoroutinesApi::class)
class SyncFolderViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    private val nas = FakeServer()
    private var server: Server? =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)

    /** The folders sync was told to go through. */
    private val synced = mutableListOf<String>()

    private fun TestScope.screen(folder: String? = null): SyncFolderViewModel =
        SyncFolderViewModel(
            key = ChooseSyncFolder("nas", folder),
            find = { server },
            files =
                Locations(
                    device = DeviceFileSystem(StandardTestDispatcher(testScheduler)),
                    serverOf = { server },
                    connect = { nas },
                ),
            syncThrough = { synced += it },
            saved = SavedStateHandle(),
        )

    @Test
    fun `opens at the server's top, a level at a time, hidden folders left out`() = runTest {
        nas.folder("/Books/Classics")
        nas.folder("/Comics")
        nas.folder("/.recycle")
        nas.put("/notes.txt", byteArrayOf(1))
        val screen = screen()
        advanceUntilIdle()

        assertEquals(listOf(Crumb("", "server:nas")), screen.state.value.crumbs)
        assertEquals(listOf("Books", "Comics"), screen.state.value.folders?.map { it.name })
        assertEquals("NAS", screen.state.value.server)
        assertTrue(screen.state.value.canChoose)

        screen.open("server:nas/Books")
        advanceUntilIdle()
        assertEquals(listOf("Classics"), screen.state.value.folders?.map { it.name })
        assertEquals(
            listOf(Crumb("", "server:nas"), Crumb("Books", "server:nas/Books")),
            screen.state.value.crumbs,
        )
        assertTrue(screen.up())
        advanceUntilIdle()
        assertFalse(screen.up())
    }

    @Test
    fun `opens at the folder sync goes through, saying kendai syncs there, its own folder hidden`() =
        runTest {
            nas.put(
                "/Books/kendai/0123456789abcdef0123456789abcdef.0123456789abcdef.json",
                byteArrayOf(1),
            )
            // A folder of the user's own that's called kendai isn't one sync uses.
            nas.put("/Apps/kendai/kendai-0.29.0.apk", byteArrayOf(1))
            val screen = screen(folder = "server:nas/Books")
            advanceUntilIdle()

            assertEquals("server:nas/Books", screen.state.value.crumbs.last().location)
            assertTrue(screen.state.value.used)
            // Sync's own folder isn't one to choose: syncing through it would make another inside.
            assertEquals(emptyList<String>(), screen.state.value.folders?.map { it.name })

            screen.open("server:nas/Apps")
            advanceUntilIdle()
            assertFalse(screen.state.value.used)
            assertEquals(listOf("kendai"), screen.state.value.folders?.map { it.name })
        }

    @Test
    fun `Sync here syncs through the folder open, once, and the screen closes`() = runTest {
        nas.folder("/Books")
        val screen = screen()
        advanceUntilIdle()
        screen.open("server:nas/Books")
        advanceUntilIdle()

        screen.choose()
        screen.choose()
        advanceUntilIdle()

        assertEquals(listOf("server:nas/Books"), synced)
        assertTrue(screen.state.value.chosen)
        assertFalse(screen.state.value.canChoose)
    }

    @Test
    fun `a folder that can't be listed can't be synced through until it is`() = runTest {
        nas.folder("/Books")
        nas.reachable = false
        val screen = screen()
        advanceUntilIdle()

        assertEquals(ListingFailure.NoAnswer, screen.state.value.failure)
        screen.choose()
        advanceUntilIdle()
        assertTrue(synced.isEmpty())

        nas.reachable = true
        screen.retry()
        advanceUntilIdle()
        assertTrue(screen.state.value.canChoose)
    }

    @Test
    fun `a server that's been removed has no folders to choose`() = runTest {
        server = null
        val screen = screen()
        advanceUntilIdle()

        assertEquals(ListingFailure.Gone, screen.state.value.failure)
        assertFalse(screen.state.value.canChoose)
    }
}
