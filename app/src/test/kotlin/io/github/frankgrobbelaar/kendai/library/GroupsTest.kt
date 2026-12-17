package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GroupsTest {
    private lateinit var database: LibraryDatabase
    private lateinit var groups: Groups
    private var made = 0

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        groups = Groups(database.groups(), newId = { "group-${++made}" })
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    /** The groups, without when each changed, which sync's tests look at. */
    private suspend fun all() = groups.all.first().map { it.copy(changedAt = 0) }.sortedBy { it.id }

    private suspend fun members() =
        groups.members.first().map { it.groupId to it.fingerprint }.toSet()

    @Test
    fun `a group is made anywhere, named without the spaces typed around it`() = runTest {
        val games = groups.make(" Games ", parent = null)
        val starfall = groups.make("Starfall Tactics", parent = games)

        assertEquals(
            listOf(
                GroupEntity(games, "Games", parent = null),
                GroupEntity(starfall, "Starfall Tactics", parent = games),
            ),
            all(),
        )
    }

    @Test
    fun `a group needs a name`() = runTest {
        val failure = runCatching { groups.make("  ", parent = null) }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertEquals(emptyList<GroupEntity>(), all())
    }

    @Test
    fun `a group is renamed, pinned to Home and unpinned`() = runTest {
        val games = groups.make("Games", parent = null)

        groups.rename(games, "Video games")
        groups.pin(games, pinned = true)
        assertEquals(
            GroupEntity(games, "Video games", parent = null, pinned = true),
            all().single(),
        )

        groups.pin(games, pinned = false)
        assertEquals(false, all().single().pinned)
    }

    @Test
    fun `a group moves into another, or to the top, with the groups inside it`() = runTest {
        val games = groups.make("Games", parent = null)
        val starfall = groups.make("Starfall Tactics", parent = null)
        val walkthroughs = groups.make("Walkthroughs", parent = starfall)

        groups.move(starfall, parent = games)
        assertEquals(games, all().single { it.id == starfall }.parent)
        assertEquals(starfall, all().single { it.id == walkthroughs }.parent)

        groups.move(starfall, parent = null)
        assertEquals(null, all().single { it.id == starfall }.parent)
    }

    @Test
    fun `a group never goes inside itself, and asking it to does nothing`() = runTest {
        val games = groups.make("Games", parent = null)
        val starfall = groups.make("Starfall Tactics", parent = games)

        for (inside in listOf(games, starfall)) groups.move(games, parent = inside)

        assertEquals(null, all().single { it.id == games }.parent)
    }

    @Test
    fun `books are put in groups, several each, and taken out, never twice in one`() = runTest {
        val games = groups.make("Games", parent = null)
        val toRead = groups.make("To read", parent = null)

        groups.add(games, listOf("starfall", "crown"))
        groups.add(toRead, listOf("starfall"))
        groups.add(games, listOf("starfall"))
        assertEquals(
            setOf(games to "starfall", games to "crown", toRead to "starfall"),
            members(),
        )

        groups.remove(games, listOf("starfall"))
        assertEquals(setOf(games to "crown", toRead to "starfall"), members())
    }

    @Test
    fun `books move out of one group into another, or only into it from none`() = runTest {
        val games = groups.make("Games", parent = null)
        val toRead = groups.make("To read", parent = null)
        val done = groups.make("Done", parent = null)
        groups.add(games, listOf("starfall", "crown"))
        groups.add(toRead, listOf("starfall"))

        groups.moveBooks(listOf("starfall"), from = games, to = done)
        assertEquals(
            setOf(games to "crown", toRead to "starfall", done to "starfall"),
            members(),
        )

        groups.moveBooks(listOf("crown"), from = null, to = done)
        assertEquals(
            setOf(games to "crown", toRead to "starfall", done to "starfall", done to "crown"),
            members(),
        )
    }

    @Test
    fun `a book saved from another goes in every group that one is in, which stays in them too`() =
        runTest {
            val games = groups.make("Games", parent = null)
            val toRead = groups.make("To read", parent = null)
            val done = groups.make("Done", parent = null)
            groups.add(games, listOf("manual"))
            groups.add(toRead, listOf("manual"))
            groups.add(toRead, listOf("manual.cbz"))
            groups.add(done, listOf("manual.cbz"))

            groups.carryOver(from = "manual", to = "manual.cbz")

            assertEquals(
                setOf(
                    games to "manual",
                    toRead to "manual",
                    games to "manual.cbz",
                    toRead to "manual.cbz",
                    done to "manual.cbz",
                ),
                members(),
            )
        }

    @Test
    fun `deleting a group moves the groups in it up, and keeps their books`() = runTest {
        val games = groups.make("Games", parent = null)
        val starfall = groups.make("Starfall Tactics", parent = games)
        val walkthroughs = groups.make("Walkthroughs", parent = starfall)
        groups.add(games, listOf("manual"))
        groups.add(starfall, listOf("starfall"))

        groups.delete(starfall, withGroupsInside = false)

        assertEquals(listOf(games, walkthroughs), all().map { it.id })
        assertEquals(games, all().single { it.id == walkthroughs }.parent)
        assertEquals(setOf(games to "manual"), members())
    }

    @Test
    fun `deleting a group with the groups in it deletes them at every depth, and no book`() =
        runTest {
            val games = groups.make("Games", parent = null)
            val starfall = groups.make("Starfall Tactics", parent = games)
            groups.make("Walkthroughs", parent = starfall)
            val toRead = groups.make("To read", parent = null)
            groups.add(starfall, listOf("starfall"))
            groups.add(toRead, listOf("starfall"))

            groups.delete(games, withGroupsInside = true)

            assertEquals(listOf(toRead), all().map { it.id })
            assertEquals(setOf(toRead to "starfall"), members())
        }

    @Test
    fun `the groups inside a group are found at every depth`() {
        val tree =
            listOf(
                GroupEntity("games", "Games", parent = null),
                GroupEntity("starfall", "Starfall Tactics", parent = "games"),
                GroupEntity("walkthroughs", "Walkthroughs", parent = "starfall"),
                GroupEntity("books", "Books", parent = null),
            )

        assertEquals(setOf("starfall", "walkthroughs"), insideOf("games", tree))
        assertEquals(emptySet<String>(), insideOf("books", tree))
    }
}
