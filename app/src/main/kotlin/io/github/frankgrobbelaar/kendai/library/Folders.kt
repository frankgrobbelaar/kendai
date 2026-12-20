package io.github.frankgrobbelaar.kendai.library

import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** A folder inside one of the library's that's left out of it, which looks don't go into. */
@Entity(tableName = "left_out_folders") data class LeftOutFolderEntity(@PrimaryKey val path: String)

/**
 * One of the library's folders taken out of it ([FoldersDao.removeFolder]), as it was: its [path],
 * the files found in it ([copies]), the folders [hidden] in it and [leftOut] of it that went with
 * it, and the books [missing] that were last seen in it, to put back ([FoldersDao.putBack]); the
 * books [leaving] with it, whose files on servers all went, by their fingerprints; and its [id],
 * which tells it from the same folder taken out again.
 */
data class RemovedFolder(
    val path: String,
    val copies: List<CopyEntity> = emptyList(),
    val hidden: List<String> = emptyList(),
    val leftOut: List<String> = emptyList(),
    val leaving: Set<String> = emptySet(),
    val missing: List<MissingEntity> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
)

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
     * folder taken out forgets the folders hidden in it, and a book missing from where the library
     * doesn't look any more isn't missing, as [removeFolder] has it. The books whose files on
     * servers all went, by their fingerprints.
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
        forgetMissingOutside(after)
        return offServers(unheld, left = held)
    }

    /**
     * Takes [folder] out of the library, with the files found in it, and the folders hidden in it
     * and left out of it, unless they're in another of the library's folders; the books missing
     * that were last seen in it aren't missing any more, as they're not looked for there. What
     * went, to put back.
     */
    @Transaction
    open suspend fun removeFolder(folder: String): RemovedFolder {
        val (found, left) = copies().partition { it.folder == folder }
        removeFolders(listOf(folder))
        removeCopiesIn(folder)
        val tree = treeNow()
        val hidden = hiddenIn(folder).filterNot(tree::includes)
        forgetHidden(hidden)
        val leftOut = (tree.leftOut - tree.tidied().leftOut).toList()
        forgetLeftOut(leftOut)
        val missing = forgetMissingOutside(tree)
        return RemovedFolder(folder, found, hidden, leftOut, offServers(found, left), missing)
    }

    /**
     * Puts the folder [removed] took out back in the library, as of [now], as adding it would
     * ([arrange]), with the folders hidden in it and left out of it, the files found in it as they
     * were, so its books are back at once, and the books missing from it, but those found since;
     * the look that follows checks them.
     */
    @Transaction
    open suspend fun putBack(removed: RemovedFolder, now: Long) {
        arrange(FolderChanges(added = setOf(removed.path), leftOut = removed.leftOut.toSet()), now)
        hideFolders(removed.hidden.map(::HiddenFolderEntity))
        // Each under the folder that holds it now, as one added meanwhile may.
        val tree = treeNow()
        putCopies(
            removed.copies.mapNotNull { copy ->
                tree.holderOf(copy.path)?.let { copy.copy(folder = it) }
            }
        )
        removed.missing
            .filter { tree.holds(it.path) }
            .forEach { markMissingAgain(it.fingerprint, it.path) }
    }

    /**
     * Forgets the books missing that were last seen where the library doesn't look, as [tree] has
     * it, so none is said to be missing from a place kendai doesn't look in: those forgotten.
     */
    private suspend fun forgetMissingOutside(tree: FolderTree): List<MissingEntity> {
        val outside = missingList().filterNot { tree.holds(it.path) }
        outside.map { it.fingerprint }.chunked(BATCH).forEach { forgetMissingOf(it) }
        return outside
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

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun hideFolders(folders: List<HiddenFolderEntity>)

    /** Puts [copies] in the library, but where a file's been found since. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun putCopies(copies: List<CopyEntity>)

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

    @Query("SELECT * FROM missing")
    protected abstract suspend fun missingList(): List<MissingEntity>

    @Query("DELETE FROM missing WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun forgetMissingOf(fingerprints: List<String>)

    /**
     * Marks the book [fingerprint] missing again, last seen at [path], unless a file of it has been
     * found since, or it's been found missing from somewhere else.
     */
    @Query(
        "INSERT OR IGNORE INTO missing (fingerprint, path) SELECT :fingerprint, :path " +
            "WHERE NOT EXISTS (SELECT 1 FROM copies WHERE fingerprint = :fingerprint)"
    )
    protected abstract suspend fun markMissingAgain(fingerprint: String, path: String)

    @Query("SELECT * FROM copies") abstract suspend fun copies(): List<CopyEntity>

    @Query("DELETE FROM copies WHERE path IN (:paths)")
    abstract suspend fun removeCopies(paths: List<String>)

    protected companion object {
        /** Within the most values SQLite takes in one statement. */
        const val BATCH = 500
    }
}
