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
import io.github.frankgrobbelaar.kendai.places.PLACES
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** How far a book's reading has got: not started, being read, or read to its end. */
enum class ReadingStatus {
    New,
    Reading,
    Finished,
}

/**
 * The status reading gives a book whose place is [progression] through it, from 0 to 1, or null if
 * it's never been opened: finished once its reader has counted its last screen or page.
 */
fun readingStatusOf(progression: Double?): ReadingStatus =
    when {
        progression == null -> ReadingStatus.New
        progression >= 1.0 -> ReadingStatus.Finished
        else -> ReadingStatus.Reading
    }

/**
 * A book's status as it was marked by hand, by the book's fingerprint, and when. It holds until the
 * reader moves on in the book ([io.github.frankgrobbelaar.kendai.places.PlacesDao.keep]); reading
 * sets the status from then on.
 */
@Entity(tableName = "statuses")
data class StatusEntity(
    @PrimaryKey val fingerprint: String,
    val status: ReadingStatus,
    /** When it was marked, in milliseconds since the epoch. Sync keeps the latest mark. */
    val setAt: Long,
    /**
     * The book saved from this one that carries its reading on, when that marked it finished
     * ([BookStatesDao.carryOver]) rather than the user: a mark the books saved from it later don't
     * take.
     */
    val retiredFor: String? = null,
    /** The device that marked it, by its sync id; empty for this one. */
    @ColumnInfo(defaultValue = "") val device: String = "",
    /**
     * When it was marked, or sync brought the mark, by this device's clock, or [setAt], if that's
     * sooner, as the library orders books by when they were read or marked, as places do
     * ([io.github.frankgrobbelaar.kendai.places.DevicePlaceEntity.seenAt]).
     */
    @ColumnInfo(defaultValue = "0") val seenAt: Long = setAt,
)

/**
 * A book starred as a favourite, by its fingerprint, when, and on which device, by its sync id,
 * empty for this one.
 */
@Entity(tableName = "favourites")
data class FavouriteEntity(
    @PrimaryKey val fingerprint: String,
    @ColumnInfo(defaultValue = "0") val changedAt: Long = 0,
    @ColumnInfo(defaultValue = "") val device: String = "",
)

/**
 * A book hidden from the library, by its fingerprint, wherever its files are, when, and on which
 * device, by its sync id, empty for this one. Its files stay where they are.
 */
@Entity(tableName = "hidden_books")
data class HiddenBookEntity(
    @PrimaryKey val fingerprint: String,
    @ColumnInfo(defaultValue = "0") val changedAt: Long = 0,
    @ColumnInfo(defaultValue = "") val device: String = "",
)

/**
 * A folder hidden from the library, by its location, as the library's folders and files are known:
 * a path on the device, or `server:<id>/path` on a server. Every book file in it, at any depth, is
 * hidden with it; the files stay where they are.
 */
@Entity(tableName = "hidden_folders") data class HiddenFolderEntity(@PrimaryKey val path: String)

/** A hidden folder at [path], and the [books] with a file in it, of one [kind] if they're alike. */
data class HiddenFolder(val path: String, val books: Int, val kind: BookKind?)

@Dao
abstract class BookStatesDao : SeenStampsDao() {
    /**
     * Marks the books with these [fingerprints] [status] by hand at [now], but for those that are
     * that already, which keep their mark and when it was made.
     */
    @Transaction
    open suspend fun mark(fingerprints: List<String>, status: ReadingStatus, now: Long) {
        seenBefore(now)
        put(
            fingerprints
                .filterNot { isAlready(it, status) }
                .map { StatusEntity(it, status, markedAt(it, now), seenAt = now) }
        )
    }

    /**
     * When the book with [fingerprint], marked by hand at [now], is said to be marked: after the
     * mark it replaces, or its removal, and after the book's reading data was cleared, as sync
     * keeps the latest ([stampAfter]).
     */
    private suspend fun markedAt(fingerprint: String, now: Long): Long =
        stampAfter(
            now,
            status(fingerprint)?.setAt,
            removedAt(Removed.Status, fingerprint),
            clearedAt(fingerprint),
        )

    @Upsert protected abstract suspend fun put(statuses: List<StatusEntity>)

    /**
     * Stars the books with these [fingerprints] at [now], after their stars were taken away, if
     * they were ([stampAfter]); those starred already keep theirs.
     */
    @Transaction
    open suspend fun favour(fingerprints: List<String>, now: Long) {
        addFavourites(
            fingerprints.map {
                FavouriteEntity(it, stampAfter(now, removedAt(Removed.Favourite, it)))
            }
        )
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addFavourites(books: List<FavouriteEntity>)

    /**
     * Takes the books with these [fingerprints] out of the favourites at [at], remembering those
     * that were, for sync.
     */
    @Transaction
    open suspend fun unfavour(fingerprints: List<String>, at: Long) {
        fingerprints.chunked(BATCH).forEach { some ->
            val were = favouritesAmong(some)
            removeFavourites(some)
            putRemovals(
                were.map {
                    val book = it.fingerprint
                    RemovalEntity(Removed.Favourite, book, book, stampAfter(at, it.changedAt))
                }
            )
        }
    }

    @Query("SELECT * FROM favourites WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun favouritesAmong(
        fingerprints: List<String>
    ): List<FavouriteEntity>

    @Query("DELETE FROM favourites WHERE fingerprint IN (:fingerprints)")
    protected abstract suspend fun removeFavourites(fingerprints: List<String>)

    @Upsert protected abstract suspend fun putRemovals(removals: List<RemovalEntity>)

    /**
     * Hides the books with these [fingerprints] at [now], after they were shown again, if they were
     * ([stampAfter]); those hidden already stay as they were.
     */
    @Transaction
    open suspend fun hide(fingerprints: List<String>, now: Long) {
        addHidden(
            fingerprints.map {
                HiddenBookEntity(it, stampAfter(now, removedAt(Removed.Hidden, it)))
            }
        )
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addHidden(books: List<HiddenBookEntity>)

    /** Shows the book with [fingerprint] again at [at], remembering it was hidden, for sync. */
    @Transaction
    open suspend fun unhide(fingerprint: String, at: Long) {
        val hidden = hiddenAt(fingerprint) ?: return
        show(fingerprint)
        putRemovals(
            listOf(RemovalEntity(Removed.Hidden, fingerprint, fingerprint, stampAfter(at, hidden)))
        )
    }

    @Query("SELECT changedAt FROM hidden_books WHERE fingerprint = :fingerprint")
    protected abstract suspend fun hiddenAt(fingerprint: String): Long?

    @Query("DELETE FROM hidden_books WHERE fingerprint = :fingerprint")
    protected abstract suspend fun show(fingerprint: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun hideFolder(folder: HiddenFolderEntity)

    @Query("DELETE FROM hidden_folders WHERE path = :path")
    abstract suspend fun unhideFolder(path: String)

    /** The hidden books with a file in the library's folders, each once, with one of its files. */
    @Query(
        "SELECT $EDITED_BOOK, MIN(c.path) AS path FROM hidden_books h " +
            "JOIN books b ON b.fingerprint = h.fingerprint " +
            "JOIN copies c ON c.fingerprint = b.fingerprint " +
            "JOIN folders f ON f.path = c.folder $EDITED GROUP BY b.fingerprint"
    )
    abstract fun hiddenBooks(): Flow<List<ShelvedBook>>

    @Query("SELECT path FROM hidden_folders") abstract fun hiddenFolderPaths(): Flow<List<String>>

    /** The hidden folders, each with the books that have a file in it. */
    @Query(
        "SELECT h.path AS path, COUNT(DISTINCT b.fingerprint) AS books, " +
            "CASE WHEN COUNT(DISTINCT COALESCE(e.kind, b.kind)) = 1 " +
            "THEN MIN(COALESCE(e.kind, b.kind)) END AS kind " +
            "FROM hidden_folders h LEFT JOIN copies c ON " +
            "substr(c.path, 1, length(h.path) + 1) = h.path || '/' " +
            "LEFT JOIN books b ON b.fingerprint = c.fingerprint $EDITED GROUP BY h.path"
    )
    abstract fun hiddenFolders(): Flow<List<HiddenFolder>>

    /**
     * Gives the book [to], saved at [path] from the book [from], [from]'s status marked by hand,
     * unless it has one of its own, and its star. With both being read, and the library showing the
     * new book, [from] is marked finished at [now] for [to]: the new book carries the reading on,
     * so Continue reading shows it alone until [from] is read again. A file that's the same as its
     * original changes nothing.
     */
    @Transaction
    open suspend fun carryOver(from: String, to: String, path: String, now: Long) {
        if (from == to) return
        // Still when it was marked, as the library tells how recently a book was read by it, but
        // after what it replaces in the new book.
        status(from)
            ?.takeIf { it.retiredFor == null }
            ?.let {
                keepOwn(it.copy(fingerprint = to, setAt = markedAt(to, it.setAt), device = ""))
            }
        if (isFavourite(from)) favour(listOf(to), now)
        if (
            isShown(to, path) &&
                statusOf(from) == ReadingStatus.Reading &&
                statusOf(to) == ReadingStatus.Reading
        ) {
            put(
                listOf(
                    StatusEntity(
                        from,
                        ReadingStatus.Finished,
                        markedAt(from, now),
                        retiredFor = to,
                        seenAt = now,
                    )
                )
            )
        }
    }

    /**
     * The status of the book with [fingerprint]: as it's marked by hand, or as far as it's read.
     */
    private suspend fun statusOf(fingerprint: String): ReadingStatus =
        status(fingerprint)?.status ?: readingStatusOf(progressionOf(fingerprint))

    /**
     * Whether the book with [fingerprint] is [status] already, as it's marked or as far as it's
     * read, and not by the mark a book saved from it made.
     */
    private suspend fun isAlready(fingerprint: String, status: ReadingStatus): Boolean =
        status(fingerprint)?.retiredFor == null && statusOf(fingerprint) == status

    /**
     * Whether the library shows the book with [fingerprint] with a file at [path]: in one of the
     * library's folders, in no hidden folder, and the book not hidden.
     */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM folders f " +
            "WHERE substr(:path, 1, length(f.path) + 1) = f.path || '/') " +
            "AND NOT EXISTS (SELECT 1 FROM hidden_folders h " +
            "WHERE substr(:path, 1, length(h.path) + 1) = h.path || '/') " +
            "AND :fingerprint NOT IN (SELECT fingerprint FROM hidden_books)"
    )
    protected abstract suspend fun isShown(fingerprint: String, path: String): Boolean

    @Query("SELECT * FROM statuses WHERE fingerprint = :fingerprint")
    protected abstract suspend fun status(fingerprint: String): StatusEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun keepOwn(status: StatusEntity)

    @Query("SELECT EXISTS (SELECT 1 FROM favourites WHERE fingerprint = :fingerprint)")
    protected abstract suspend fun isFavourite(fingerprint: String): Boolean

    @Query("SELECT progression FROM $PLACES WHERE fingerprint = :fingerprint")
    protected abstract suspend fun progressionOf(fingerprint: String): Double?

    private companion object {
        /** Within the most values SQLite takes in one statement. */
        const val BATCH = 500
    }
}

/**
 * What the user says of their books, by their fingerprints, wherever their files are: the status
 * each is marked by hand, the favourites, and the books and folders hidden from the library.
 * Nothing here touches a file.
 */
class BookStates(
    private val dao: BookStatesDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The hidden books with a file in the library's folders, each with one of its files. */
    val hiddenBooks: Flow<List<ShelvedBook>> = dao.hiddenBooks()

    /** The hidden folders, each with the books that have a file in it. */
    val hiddenFolders: Flow<List<HiddenFolder>> = dao.hiddenFolders()

    /** The hidden folders' locations alone. */
    val hiddenFolderPaths: Flow<List<String>> = dao.hiddenFolderPaths()

    /**
     * Marks the books with these [fingerprints] [status] by hand, until their reader moves on in
     * them; those that are that already keep their mark, and when it was made.
     */
    suspend fun mark(fingerprints: List<String>, status: ReadingStatus) =
        withContext(io) { dao.mark(fingerprints, status, clock()) }

    /** Stars the books with these [fingerprints] as favourites, or takes their stars away. */
    suspend fun favour(fingerprints: List<String>, favourite: Boolean) =
        withContext(io) {
            val now = clock()
            if (favourite) dao.favour(fingerprints, now) else dao.unfavour(fingerprints, now)
        }

    /** Hides the books with these [fingerprints] from the library, wherever their files are. */
    suspend fun hide(fingerprints: List<String>) =
        withContext(io) { dao.hide(fingerprints, clock()) }

    suspend fun unhide(fingerprint: String) = withContext(io) { dao.unhide(fingerprint, clock()) }

    /** Hides the folder at [path], with every book file in it at any depth, from the library. */
    suspend fun hideFolder(path: String) =
        withContext(io) { dao.hideFolder(HiddenFolderEntity(path)) }

    suspend fun unhideFolder(path: String) = withContext(io) { dao.unhideFolder(path) }

    /**
     * Gives the book [to], converted or cleaned up from the book [from] and saved at [path],
     * [from]'s status and star, as [Groups.carryOver] gives it its groups; one with a status of its
     * own keeps it. With both being read, and the library showing the new book, [from] is marked
     * finished, so Continue reading shows the new book alone until [from] is read again. The new
     * book's place has to have been carried over first.
     */
    suspend fun carryOver(from: String, to: String, path: String) =
        withContext(io) { dao.carryOver(from, to, path, clock()) }
}
