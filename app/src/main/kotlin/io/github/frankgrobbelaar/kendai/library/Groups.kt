package io.github.frankgrobbelaar.kendai.library

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * A group the user made, a shelf of their own: inside the group [parent], or at the top when that's
 * null, and on Home when it's [pinned].
 */
@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val parent: String?,
    val pinned: Boolean = false,
)

/** A book in a group, by its fingerprint, wherever its files are. */
@Entity(tableName = "group_books", primaryKeys = ["groupId", "fingerprint"])
data class GroupBookEntity(val groupId: String, val fingerprint: String)

@Dao
abstract class GroupsDao {
    @Query("SELECT * FROM groups") abstract fun groups(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM group_books") abstract fun members(): Flow<List<GroupBookEntity>>

    @Query("SELECT * FROM groups") protected abstract suspend fun groupList(): List<GroupEntity>

    @Insert abstract suspend fun make(group: GroupEntity)

    @Query("UPDATE groups SET name = :name WHERE id = :id")
    abstract suspend fun rename(id: String, name: String)

    @Query("UPDATE groups SET pinned = :pinned WHERE id = :id")
    abstract suspend fun pin(id: String, pinned: Boolean)

    /** Moves the group [id] into the group [parent], or to the top; never into itself. */
    @Transaction
    open suspend fun move(id: String, parent: String?) {
        require(parent == null || (parent != id && parent !in insideOf(id, groupList()))) {
            "A group can't go inside itself"
        }
        setParent(id, parent)
    }

    @Query("UPDATE groups SET parent = :parent WHERE id = :id")
    protected abstract suspend fun setParent(id: String, parent: String?)

    /**
     * Deletes the group [id], and every group inside it if [withGroupsInside]; otherwise the groups
     * directly inside it move up into its place. Its books only leave the groups deleted.
     */
    @Transaction
    open suspend fun delete(id: String, withGroupsInside: Boolean) {
        val groups = groupList()
        val group = groups.find { it.id == id } ?: return
        if (!withGroupsInside) moveUp(id, group.parent)
        val gone = if (withGroupsInside) insideOf(id, groups) + id else setOf(id)
        gone.chunked(BATCH).forEach {
            emptyGroups(it)
            deleteGroups(it)
        }
    }

    @Query("UPDATE groups SET parent = :parent WHERE parent = :id")
    protected abstract suspend fun moveUp(id: String, parent: String?)

    @Query("DELETE FROM group_books WHERE groupId IN (:ids)")
    protected abstract suspend fun emptyGroups(ids: List<String>)

    @Query("DELETE FROM groups WHERE id IN (:ids)")
    protected abstract suspend fun deleteGroups(ids: List<String>)

    /** Puts the books with these [fingerprints] in the group [id], as well as any they're in. */
    @Transaction
    open suspend fun add(id: String, fingerprints: List<String>) {
        addMembers(fingerprints.map { GroupBookEntity(id, it) })
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addMembers(members: List<GroupBookEntity>)

    /** Puts the book [to] in every group the book [from] is in, as well as any it's in. */
    @Transaction
    open suspend fun carryOver(from: String, to: String) {
        addMembers(groupsOf(from).map { GroupBookEntity(it, to) })
    }

    @Query("SELECT groupId FROM group_books WHERE fingerprint = :fingerprint")
    protected abstract suspend fun groupsOf(fingerprint: String): List<String>

    /** Takes the books with these [fingerprints] out of the group [id]. */
    @Transaction
    open suspend fun remove(id: String, fingerprints: List<String>) {
        fingerprints.chunked(BATCH).forEach { removeMembers(id, it) }
    }

    /**
     * Moves the books with these [fingerprints] into the group [to]: out of the group [from], or
     * out of every group they're in when it's null.
     */
    @Transaction
    open suspend fun moveBooks(fingerprints: List<String>, from: String?, to: String) {
        fingerprints.chunked(BATCH).forEach {
            if (from == null) removeFromEvery(it) else removeMembers(from, it)
        }
        add(to, fingerprints)
    }

    @Query("DELETE FROM group_books WHERE groupId = :id AND fingerprint IN (:fingerprints)")
    protected abstract suspend fun removeMembers(id: String, fingerprints: List<String>)

    @Query("DELETE FROM group_books WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun removeFromEvery(fingerprints: List<String>)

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
) {
    val all: Flow<List<GroupEntity>> = dao.groups()

    /** Which books are in which groups. */
    val members: Flow<List<GroupBookEntity>> = dao.members()

    /** Makes a group called [name] inside the group [parent], or at the top, and says its id. */
    suspend fun make(name: String, parent: String?): String =
        withContext(io) {
            val id = newId()
            dao.make(GroupEntity(id = id, name = nameOf(name), parent = parent))
            id
        }

    suspend fun rename(id: String, name: String) = withContext(io) { dao.rename(id, nameOf(name)) }

    /** Shows the group on Home, under Pinned groups, or stops showing it there. */
    suspend fun pin(id: String, pinned: Boolean) = withContext(io) { dao.pin(id, pinned) }

    /** Moves the group [id] into the group [parent], or to the top, with the groups inside it. */
    suspend fun move(id: String, parent: String?) = withContext(io) { dao.move(id, parent) }

    /**
     * Deletes the group [id], and every group inside it if [withGroupsInside]; otherwise those
     * directly inside it move up into its place. No book is ever deleted with a group.
     */
    suspend fun delete(id: String, withGroupsInside: Boolean) =
        withContext(io) { dao.delete(id, withGroupsInside) }

    /** Puts the books with these [fingerprints] in the group [id], as well as any they're in. */
    suspend fun add(id: String, fingerprints: List<String>) =
        withContext(io) { dao.add(id, fingerprints) }

    /** Takes the books with these [fingerprints] out of the group [id]. */
    suspend fun remove(id: String, fingerprints: List<String>) =
        withContext(io) { dao.remove(id, fingerprints) }

    /**
     * Puts the book [to], converted or cleaned up from the book [from], in every group [from] is
     * in, as well as any it's in. [from] stays in them too, as its place and marks are kept: a copy
     * of it can still be somewhere else.
     */
    suspend fun carryOver(from: String, to: String) = withContext(io) { dao.carryOver(from, to) }

    /**
     * Moves the books with these [fingerprints] into the group [to]: out of the group [from], or
     * out of every group they're in when it's null.
     */
    suspend fun moveBooks(fingerprints: List<String>, from: String?, to: String) =
        withContext(io) { dao.moveBooks(fingerprints, from, to) }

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
