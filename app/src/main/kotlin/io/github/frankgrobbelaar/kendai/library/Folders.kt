package io.github.frankgrobbelaar.kendai.library

import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import kotlinx.coroutines.flow.Flow

/** A folder inside one of the library's that's left out of it, which looks don't go into. */
@Entity(tableName = "left_out_folders") data class LeftOutFolderEntity(@PrimaryKey val path: String)

/**
 * The library's folders, those left out of them, and the files found in them, changed together.
 * [LibraryDao] is one.
 */
abstract class FoldersDao : DetailsDao() {
    @Query("SELECT path FROM folders ORDER BY path") abstract fun folders(): Flow<List<String>>

    @Query("SELECT path FROM folders ORDER BY path") abstract suspend fun folderList(): List<String>

    /** The folders left out of the library's folders, as they change. */
    @Query("SELECT path FROM left_out_folders ORDER BY path")
    abstract fun leftOut(): Flow<List<String>>

    @Query("SELECT path FROM left_out_folders ORDER BY path")
    abstract suspend fun leftOutList(): List<String>

    /** Adds [added] to the library's folders and takes [gone] out, together. */
    @Transaction
    open suspend fun changeFolders(gone: List<String>, added: List<FolderEntity>) {
        removeFolders(gone)
        addFolders(added)
    }

    /**
     * Makes the [changes] to the library's folders and those left out of them, as of [now], keeping
     * only those that make a difference ([FolderTree.tidied]). The files found where the library
     * doesn't look any more go, as they would with their folder; those in a folder of the library's
     * that gives way to one it's in stay, found through that one, as a look would find them. A
     * folder taken out forgets the folders hidden in it, as [removeFolder] does. The books whose
     * files on servers all went, by their fingerprints.
     */
    @Transaction
    open suspend fun arrange(changes: FolderChanges, now: Long): Set<String> {
        val before = treeNow()
        val after = before.with(changes)
        val gone = before.folders - after.folders
        changeFolders(
            gone = gone.toList(),
            added = (after.folders - before.folders).map { FolderEntity(it, now) },
        )
        forgetHidden(gone.flatMap { hiddenIn(it) }.filterNot(after::includes))
        forgetLeftOut((before.leftOut - after.leftOut).toList())
        leaveOut((after.leftOut - before.leftOut).map(::LeftOutFolderEntity))
        val (unheld, held) = copies().partition { before.holds(it.path) && !after.holds(it.path) }
        unheld.map { it.path }.chunked(BATCH).forEach { removeCopies(it) }
        gone.forEach { folder -> after.holderOf(folder)?.let { moveCopies(folder, to = it) } }
        return offServers(unheld, left = held)
    }

    /**
     * Takes [folder] out of the library, with the files found in it, and the folders hidden in it
     * and left out of it, unless they're in another of the library's folders. The books whose files
     * on servers all went, by their fingerprints.
     */
    @Transaction
    open suspend fun removeFolder(folder: String): Set<String> {
        val (found, left) = copies().partition { it.folder == folder }
        removeFolders(listOf(folder))
        removeCopiesIn(folder)
        val tree = treeNow()
        forgetHidden(hiddenIn(folder).filterNot(tree::includes))
        forgetLeftOut((tree.leftOut - tree.tidied().leftOut).toList())
        return offServers(found, left)
    }

    /** The books with files on servers among those [gone], but none among those [left]. */
    private fun offServers(gone: List<CopyEntity>, left: List<CopyEntity>): Set<String> {
        val onServers = { copies: List<CopyEntity> ->
            copies.filter { serverIdOf(it.path) != null }.mapTo(mutableSetOf()) { it.fingerprint }
        }
        return onServers(gone) - onServers(left)
    }

    /** The library's folders and those left out of them, as they are. */
    suspend fun treeNow() = FolderTree(folderList().toSet(), leftOutList().toSet())

    /**
     * The files found in the library's folders, with its folders and those left out of them, as
     * they are together: read apart, a folder that gives way between them would leave its files
     * naming a folder that's gone.
     */
    @Transaction
    open suspend fun copiesAndTree(): Pair<List<CopyEntity>, FolderTree> = copies() to treeNow()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addFolders(folders: List<FolderEntity>)

    @Query("DELETE FROM folders WHERE path IN (:paths)")
    protected abstract suspend fun removeFolders(paths: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun leaveOut(folders: List<LeftOutFolderEntity>)

    @Query("DELETE FROM left_out_folders WHERE path IN (:paths)")
    protected abstract suspend fun forgetLeftOut(paths: List<String>)

    @Query("DELETE FROM copies WHERE folder = :folder")
    protected abstract suspend fun removeCopiesIn(folder: String)

    /** Has the files found through the library's folder [from] found through [to]. */
    @Query("UPDATE copies SET folder = :to WHERE folder = :from")
    protected abstract suspend fun moveCopies(from: String, to: String)

    @Query(
        "SELECT path FROM hidden_folders " +
            "WHERE path = :folder OR substr(path, 1, length(:folder) + 1) = :folder || '/'"
    )
    protected abstract suspend fun hiddenIn(folder: String): List<String>

    @Query("DELETE FROM hidden_folders WHERE path IN (:paths)")
    protected abstract suspend fun forgetHidden(paths: List<String>)

    @Query("SELECT * FROM copies") abstract suspend fun copies(): List<CopyEntity>

    @Query("DELETE FROM copies WHERE path IN (:paths)")
    abstract suspend fun removeCopies(paths: List<String>)

    private companion object {
        /** Within the most values SQLite takes in one statement. */
        const val BATCH = 500
    }
}
