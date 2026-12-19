package io.github.frankgrobbelaar.kendai.library

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * A group the user made, a shelf of their own: inside the group [parent], or at the top when that's
 * null, and on Home when it's [pinned]. It changed last [changedAt] then, on the [device] with that
 * sync id, empty for this one.
 */
@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val parent: String?,
    val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "0") val changedAt: Long = 0,
    @ColumnInfo(defaultValue = "") val device: String = "",
)

/**
 * A book in a group, by its fingerprint, wherever its files are, put there [changedAt] then, on the
 * [device] with that sync id, empty for this one.
 */
@Entity(tableName = "group_books", primaryKeys = ["groupId", "fingerprint"])
data class GroupBookEntity(
    val groupId: String,
    val fingerprint: String,
    @ColumnInfo(defaultValue = "0") val changedAt: Long = 0,
    @ColumnInfo(defaultValue = "") val device: String = "",
)

@Dao
abstract class GroupsDao : StampsDao() {
    @Query("SELECT * FROM groups") abstract fun groups(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM group_books") abstract fun members(): Flow<List<GroupBookEntity>>

    @Query("SELECT * FROM groups") protected abstract suspend fun groupList(): List<GroupEntity>

    @Insert abstract suspend fun make(group: GroupEntity)

    // A change made here comes after the one it replaces, as sync keeps the latest (stampAfter).
    @Query(
        "UPDATE groups SET name = :name, changedAt = MAX(:at, changedAt + 1), device = '' " +
            "WHERE id = :id"
    )
    abstract suspend fun rename(id: String, name: String, at: Long)

    @Query(
        "UPDATE groups SET pinned = :pinned, changedAt = MAX(:at, changedAt + 1), device = '' " +
            "WHERE id = :id"
    )
    abstract suspend fun pin(id: String, pinned: Boolean, at: Long)

    /**
     * Moves the group [id] into the group [parent], or to the top, at [at]; never into itself or a
     * group inside it, which a sheet left open over an older tree could ask, and which does
     * nothing.
     */
    @Transaction
    open suspend fun move(id: String, parent: String?, at: Long) {
        if (parent != null && (parent == id || parent in insideOf(id, groupList()))) return
        setParent(id, parent, at)
    }

    @Query(
        "UPDATE groups SET parent = :parent, changedAt = MAX(:at, changedAt + 1), device = '' " +
            "WHERE id = :id"
    )
    protected abstract suspend fun setParent(id: String, parent: String?, at: Long)

    /**
     * Deletes the group [id] at [at], and every group inside it if [withGroupsInside]; otherwise
     * the groups directly inside it move up into its place. Its books only leave the groups
     * deleted. Each group deleted is remembered, for sync, after it and its books last changed
     * ([stampAfter]), and takes its books with it there too.
     */
    @Transaction
    open suspend fun delete(id: String, withGroupsInside: Boolean, at: Long) {
        val groups = groupList()
        val group = groups.find { it.id == id } ?: return
        if (!withGroupsInside) moveUp(id, group.parent, at)
        val gone = if (withGroupsInside) insideOf(id, groups) + id else setOf(id)
        val changed = groups.associate { it.id to it.changedAt }
        gone.chunked(BATCH).forEach { some ->
            val filled = lastFilled(some).associate { it.id to it.at }
            emptyGroups(some)
            deleteGroups(some)
            putRemovals(
                some.map {
                    RemovalEntity(Removed.Group, it, "", stampAfter(at, changed[it], filled[it]))
                }
            )
        }
    }

    @Query(
        "UPDATE groups SET parent = :parent, changedAt = MAX(:at, changedAt + 1), device = '' " +
            "WHERE parent = :id"
    )
    protected abstract suspend fun moveUp(id: String, parent: String?, at: Long)

    /** When a book was last put in each of the groups with these [ids] that hold any. */
    @Query(
        "SELECT groupId AS id, MAX(changedAt) AS at FROM group_books " +
            "WHERE groupId IN (:ids) GROUP BY groupId"
    )
    protected abstract suspend fun lastFilled(ids: List<String>): List<LastChange>

    @Query("DELETE FROM group_books WHERE groupId IN (:ids)")
    protected abstract suspend fun emptyGroups(ids: List<String>)

    @Query("DELETE FROM groups WHERE id IN (:ids)")
    protected abstract suspend fun deleteGroups(ids: List<String>)

    /**
     * Puts the books with these [fingerprints] in the group [id] at [at], after they were taken out
     * of it, if they were ([stampAfter]), as well as any they're in.
     */
    @Transaction
    open suspend fun add(id: String, fingerprints: List<String>, at: Long) {
        addMembers(
            fingerprints.map {
                GroupBookEntity(
                    id,
                    it,
                    stampAfter(at, removedAt(Removed.Member, memberKey(id, it))),
                )
            }
        )
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addMembers(members: List<GroupBookEntity>)

    /** Puts the book [to] in every group the book [from] is in at [at], as well as any it's in. */
    @Transaction
    open suspend fun carryOver(from: String, to: String, at: Long) {
        groupsOf(from).forEach { add(it, listOf(to), at) }
    }

    @Query("SELECT groupId FROM group_books WHERE fingerprint = :fingerprint")
    protected abstract suspend fun groupsOf(fingerprint: String): List<String>

    /**
     * Takes the books with these [fingerprints] out of the group [id] at [at], remembering those
     * that were in it, for sync.
     */
    @Transaction
    open suspend fun remove(id: String, fingerprints: List<String>, at: Long) {
        fingerprints.chunked(BATCH).forEach { some ->
            val were = membersAmong(id, some)
            removeMembers(id, some)
            putRemovals(
                were.map {
                    val book = it.fingerprint
                    val key = memberKey(id, book)
                    RemovalEntity(Removed.Member, key, book, stampAfter(at, it.changedAt))
                }
            )
        }
    }

    /** Takes the book [fingerprint] out of every group it's in at [at], as [remove] does. */
    @Transaction
    open suspend fun removeEverywhere(fingerprint: String, at: Long) {
        groupsOf(fingerprint).forEach { remove(it, listOf(fingerprint), at) }
    }

    /**
     * Moves the books with these [fingerprints] out of the group [from] into the group [to] at
     * [at]; with no [from], they're only put in [to].
     */
    @Transaction
    open suspend fun moveBooks(fingerprints: List<String>, from: String?, to: String, at: Long) {
        if (from != null) remove(from, fingerprints, at)
        add(to, fingerprints, at)
    }

    @Query("SELECT * FROM group_books WHERE groupId = :id AND fingerprint IN (:fingerprints)")
    protected abstract suspend fun membersAmong(
        id: String,
        fingerprints: List<String>,
    ): List<GroupBookEntity>

    @Query("DELETE FROM group_books WHERE groupId = :id AND fingerprint IN (:fingerprints)")
    protected abstract suspend fun removeMembers(id: String, fingerprints: List<String>)

    @Upsert protected abstract suspend fun putRemovals(removals: List<RemovalEntity>)

    private companion object {
        /** Within the most values SQLite takes in one statement. */
        const val BATCH = 500
    }
}

/**
 * The user's groups: shelves of their own, inside one another as deep as they like, each holding
 * books by their fingerprints. A book can be in any number of them. Nothing here touches a file.
 */
class Groups(
    private val dao: GroupsDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val all: Flow<List<GroupEntity>> = dao.groups()

    /** Which books are in which groups. */
    val members: Flow<List<GroupBookEntity>> = dao.members()

    /** Makes a group called [name] inside the group [parent], or at the top, and says its id. */
    suspend fun make(name: String, parent: String?): String =
        withContext(io) {
            val id = newId()
            dao.make(
                GroupEntity(id = id, name = nameOf(name), parent = parent, changedAt = clock())
            )
            id
        }

    suspend fun rename(id: String, name: String) =
        withContext(io) { dao.rename(id, nameOf(name), clock()) }

    /** Shows the group on Home, under Pinned groups, or stops showing it there. */
    suspend fun pin(id: String, pinned: Boolean) = withContext(io) { dao.pin(id, pinned, clock()) }

    /**
     * Moves the group [id] into the group [parent], or to the top, with the groups inside it; a
     * move into itself or a group inside it does nothing.
     */
    suspend fun move(id: String, parent: String?) =
        withContext(io) { dao.move(id, parent, clock()) }

    /**
     * Deletes the group [id], and every group inside it if [withGroupsInside]; otherwise those
     * directly inside it move up into its place. No book is ever deleted with a group.
     */
    suspend fun delete(id: String, withGroupsInside: Boolean) =
        withContext(io) { dao.delete(id, withGroupsInside, clock()) }

    /** Puts the books with these [fingerprints] in the group [id], as well as any they're in. */
    suspend fun add(id: String, fingerprints: List<String>) =
        withContext(io) { dao.add(id, fingerprints, clock()) }

    /** Takes the books with these [fingerprints] out of the group [id]. */
    suspend fun remove(id: String, fingerprints: List<String>) =
        withContext(io) { dao.remove(id, fingerprints, clock()) }

    /** Takes the book [fingerprint] out of every group it's in. */
    suspend fun removeEverywhere(fingerprint: String) =
        withContext(io) { dao.removeEverywhere(fingerprint, clock()) }

    /**
     * Puts the book [to], converted or cleaned up from the book [from], in every group [from] is
     * in, as well as any it's in. [from] stays in them too, as its place and marks are kept: a copy
     * of it can still be somewhere else.
     */
    suspend fun carryOver(from: String, to: String) =
        withContext(io) { dao.carryOver(from, to, clock()) }

    /**
     * Moves the books with these [fingerprints] out of the group [from] into the group [to]; with
     * no [from], they're only put in [to].
     */
    suspend fun moveBooks(fingerprints: List<String>, from: String?, to: String) =
        withContext(io) { dao.moveBooks(fingerprints, from, to, clock()) }

    /** A group's [name] as typed, without the spaces around it; there has to be one. */
    private fun nameOf(name: String): String =
        name.trim().also { require(it.isNotEmpty()) { "A group needs a name" } }
}

/** The ids of every group inside the group [id] among [groups], at any depth. */
internal fun insideOf(id: String, groups: List<GroupEntity>): Set<String> {
    val inside = groups.groupBy { it.parent }
    val found = mutableSetOf<String>()
    val waiting = ArrayDeque(listOf(id))
    while (waiting.isNotEmpty()) {
        inside[waiting.removeFirst()].orEmpty().forEach {
            // Each once, so a loop, which kendai never makes, can't go round for ever.
            if (it.id != id && found.add(it.id)) waiting.add(it.id)
        }
    }
    return found
}
