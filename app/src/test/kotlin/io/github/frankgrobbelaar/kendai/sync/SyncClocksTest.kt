package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Devices whose clocks disagree, set back, behind or far ahead, still keep every change made after
 * what it replaces.
 */
@RunWith(RobolectricTestRunner::class)
class SyncClocksTest {
    private val synced = SyncDevices()
    private val server = synced.server

    private fun TestScope.device(id: String, files: FileSystem = server) =
        synced.device(this, id, files)

    @After fun closeDevices() = synced.close()

    @Test
    fun `a clock set back, or one behind, still lets what's changed since win`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.now = 5_000L
        phone.places.keep(MOBY, at(0.2))
        phone.states.hide(listOf(TYPEE))
        phone.syncs()
        tablet.syncs()

        // The phone's clock is set back, and the tablet's was behind all along.
        phone.now = 1_000L
        phone.places.keep(MOBY, at(0.4))
        tablet.states.unhide(TYPEE)
        phone.syncs()
        tablet.syncs()
        phone.syncs()

        assertEquals(mapOf("phone" to 0.4), tablet.othersPlaces())
        assertFalse(phone.hidden(TYPEE))
        assertFalse(tablet.hidden(TYPEE))
    }

    @Test
    fun `what's dated far ahead is taken as changed a day from now, and said`() = runTest {
        val phone = device("phone")
        val forever = SyncedStatus(Long.MAX_VALUE, "laptop", status = ReadingStatus.Finished)
        synced.put(MOBY, BookFile.serializer(), BookFile(SYNC_VERSION, MOBY, status = forever))
        val loop =
            listOf(
                SyncedGroup("a", Long.MAX_VALUE, "laptop", name = "A", parent = "b"),
                SyncedGroup("b", Long.MAX_VALUE, "laptop", name = "B", parent = "a"),
            )
        synced.put(GROUPS, GroupsFile.serializer(), GroupsFile(SYNC_VERSION, groups = loop))

        phone.syncs()

        assertEquals(SyncProblem.Ahead(2), phone.sync.state.first().problem)
        val day = 24L * 60 * 60 * 1000
        assertEquals(
            1_000L + day,
            phone.database.syncedBooks().statuses(listOf(MOBY)).single().setAt,
        )
        // A loop of groups so dated still leaves none.
        assertNull(phone.groupOf("B").parent)
        assertEquals("b", phone.groupOf("A").parent)

        phone.states.mark(listOf(MOBY), ReadingStatus.Reading)
        phone.syncs()

        // Marked again here, after it, it's newer.
        assertEquals(ReadingStatus.Reading, phone.status(MOBY))
        assertEquals(ReadingStatus.Reading, synced.bookThere().status?.status)
        assertNull(phone.sync.state.first().problem)
    }

    @Test
    fun `where this device left a book stays its own, whatever a file says of it`() = runTest {
        val phone = device("phone")
        phone.places.keep(MOBY, at(0.2))
        val later = SyncedPlace("phone", 2_000L, "{}", 0.9)
        synced.put(
            MOBY,
            BookFile.serializer(),
            BookFile(SYNC_VERSION, MOBY, places = listOf(later)),
        )

        phone.syncs()

        assertEquals(0.2, phone.database.places().place(MOBY)?.progression)
        assertEquals(listOf(0.2), synced.bookThere().places.map { it.progression })
    }
}
