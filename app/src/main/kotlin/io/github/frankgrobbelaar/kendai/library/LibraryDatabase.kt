package io.github.frankgrobbelaar.kendai.library

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.frankgrobbelaar.kendai.places.BookmarkEntity
import io.github.frankgrobbelaar.kendai.places.HighlightEntity
import io.github.frankgrobbelaar.kendai.places.LayoutEntity
import io.github.frankgrobbelaar.kendai.places.MarksDao
import io.github.frankgrobbelaar.kendai.places.PageLayoutEntity
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.PlacesDao
import kotlinx.coroutines.flow.Flow

/** A book, known by its fingerprint wherever its files are. Kept when its files go. */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val fingerprint: String,
    val title: String,
    val author: String,
    val series: String,
    val seriesIndex: Double?,
    val format: BookFormat,
    val kind: BookKind,
    val size: Long,
    /** When it was first found, in milliseconds since the epoch. */
    val addedAt: Long,
    val hasCover: Boolean,
    /** A plain-text guide's first lines, for its drawn cover. */
    val excerpt: String,
    /**
     * Whether its details were read only in part, as there was too much to read of it on a server
     * without downloading it. The first copy read whole completes them.
     */
    @ColumnInfo(defaultValue = "0") val partial: Boolean = false,
)

/**
 * A book's details, as [BookEntity] has them but for when it was found: what completes a book known
 * only in part.
 */
data class CompletedBook(
    val fingerprint: String,
    val title: String,
    val author: String,
    val series: String,
    val seriesIndex: Double?,
    val format: BookFormat,
    val kind: BookKind,
    val size: Long,
    val hasCover: Boolean,
    val excerpt: String,
    val partial: Boolean,
) {
    companion object {
        fun of(book: BookEntity) =
            with(book) {
                CompletedBook(
                    fingerprint = fingerprint,
                    title = title,
                    author = author,
                    series = series,
                    seriesIndex = seriesIndex,
                    format = format,
                    kind = kind,
                    size = size,
                    hasCover = hasCover,
                    excerpt = excerpt,
                    partial = partial,
                )
            }
    }
}

/** Where one of a book's files is, and the library folder it was found in. */
@Entity(tableName = "copies", indices = [Index("fingerprint")])
data class CopyEntity(
    @PrimaryKey val path: String,
    val fingerprint: String,
    val folder: String,
    val size: Long,
    val modified: Long,
)

/** A folder the user added to the library. */
@Entity(tableName = "folders")
data class FolderEntity(@PrimaryKey val path: String, val addedAt: Long)

/** A book, with where one of its files is. */
data class ShelvedBook(@Embedded val book: BookEntity, val path: String)

/**
 * A book in the library, with where one of its files is, and where it was left if it was opened.
 */
data class LibraryBook(
    @Embedded val book: BookEntity,
    val path: String,
    /** Readium's locator for its place, as JSON, or null if it's never been opened. */
    val locator: String?,
    /** How far through the book its place is, from 0 to 1, or null if it's never been opened. */
    val progression: Double?,
    /**
     * When its place was saved, in milliseconds since the epoch, or null if it's never been opened.
     */
    val readAt: Long?,
) {
    val shelved: ShelvedBook
        get() = ShelvedBook(book, path)
}

/** Unicode's last character, which sorts after any a path holds. */
private const val PAST_ANY = "\uDBFF\uDFFF"

@Dao
abstract class LibraryDao {
    @Query("SELECT path FROM folders ORDER BY path") abstract fun folders(): Flow<List<String>>

    @Query("SELECT path FROM folders ORDER BY path") abstract suspend fun folderList(): List<String>

    /** Adds [added] to the library's folders and takes [gone] out, together. */
    @Transaction
    open suspend fun changeFolders(gone: List<String>, added: List<FolderEntity>) {
        removeFolders(gone)
        addFolders(added)
    }

    /** Takes [folder] out of the library, with the files found in it. */
    @Transaction
    open suspend fun removeFolder(folder: String) {
        removeFolders(listOf(folder))
        removeCopiesIn(folder)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addFolders(folders: List<FolderEntity>)

    @Query("DELETE FROM folders WHERE path IN (:paths)")
    protected abstract suspend fun removeFolders(paths: List<String>)

    @Query("DELETE FROM copies WHERE folder = :folder")
    protected abstract suspend fun removeCopiesIn(folder: String)

    @Query("SELECT * FROM copies") abstract suspend fun copies(): List<CopyEntity>

    /** The books whose details were read whole, as those read in part are read again. */
    @Query("SELECT fingerprint FROM books WHERE NOT partial")
    abstract suspend fun wholeFingerprints(): List<String>

    // The paths that start with a prefix are a range of them, from the prefix up to the prefix and
    // the last character there is, so the copies' key finds them without reading every copy.

    /** How many books have a file whose path starts with [prefix], as they change. */
    fun countUnder(prefix: String): Flow<Int> = countBetween(prefix, prefix + PAST_ANY)

    /** How many books have a file whose path starts with [prefix]. */
    suspend fun booksUnder(prefix: String): Int = booksBetween(prefix, prefix + PAST_ANY)

    /** How many books have files only where paths start with [prefix], and none anywhere else. */
    suspend fun booksOnlyUnder(prefix: String): Int = booksOnlyBetween(prefix, prefix + PAST_ANY)

    @Query("SELECT COUNT(DISTINCT fingerprint) FROM copies WHERE path >= :from AND path < :to")
    protected abstract fun countBetween(from: String, to: String): Flow<Int>

    @Query("SELECT COUNT(DISTINCT fingerprint) FROM copies WHERE path >= :from AND path < :to")
    protected abstract suspend fun booksBetween(from: String, to: String): Int

    @Query(
        "SELECT COUNT(DISTINCT fingerprint) FROM copies WHERE path >= :from AND path < :to " +
            "AND fingerprint NOT IN " +
            "(SELECT fingerprint FROM copies WHERE path < :from OR path >= :to)"
    )
    protected abstract suspend fun booksOnlyBetween(from: String, to: String): Int

    /**
     * Adds [book] unless it's known, and says whether it was new. A book known only in part takes
     * [book]'s details instead, keeping when it was found.
     */
    @Transaction
    open suspend fun putBook(book: BookEntity): Boolean {
        if (isPartial(book.fingerprint)) {
            completeBook(CompletedBook.of(book))
            return false
        }
        return addBook(book) != -1L
    }

    @Query("SELECT EXISTS (SELECT 1 FROM books WHERE fingerprint = :fingerprint AND partial)")
    protected abstract suspend fun isPartial(fingerprint: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addBook(book: BookEntity): Long

    /** Writes [book]'s details over those read in part, and only them. */
    @Update(entity = BookEntity::class)
    protected abstract suspend fun completeBook(book: CompletedBook)

    @Upsert abstract suspend fun putCopy(copy: CopyEntity)

    @Query("DELETE FROM copies WHERE path IN (:paths)")
    abstract suspend fun removeCopies(paths: List<String>)

    /** The books found most recently in the library's folders, each once, with one of its files. */
    @Query(
        "SELECT b.*, MIN(c.path) AS path FROM copies c " +
            "JOIN books b ON b.fingerprint = c.fingerprint JOIN folders f ON f.path = c.folder " +
            "GROUP BY b.fingerprint ORDER BY b.addedAt DESC, b.title LIMIT :limit"
    )
    abstract fun recentlyAdded(limit: Int): Flow<List<ShelvedBook>>

    /**
     * Every book in the library's folders, each once, with one of its files and where it was left.
     */
    @Query(
        "SELECT b.*, MIN(c.path) AS path, p.locator AS locator, p.progression AS progression, " +
            "p.savedAt AS readAt FROM copies c " +
            "JOIN books b ON b.fingerprint = c.fingerprint JOIN folders f ON f.path = c.folder " +
            "LEFT JOIN places p ON p.fingerprint = b.fingerprint GROUP BY b.fingerprint"
    )
    abstract fun books(): Flow<List<LibraryBook>>

    /** Every file of every book, for the folder view. */
    @Query("SELECT b.*, c.path AS path FROM copies c JOIN books b ON b.fingerprint = c.fingerprint")
    abstract fun shelved(): Flow<List<ShelvedBook>>
}

@Database(
    entities =
        [
            BookEntity::class,
            CopyEntity::class,
            FolderEntity::class,
            PlaceEntity::class,
            LayoutEntity::class,
            PageLayoutEntity::class,
            BookmarkEntity::class,
            HighlightEntity::class,
            GroupEntity::class,
            GroupBookEntity::class,
        ],
    version = 8,
    autoMigrations =
        [
            // 2: where each book was left, and pages or scrolling for each book.
            AutoMigration(from = 1, to = 2),
            // 3: how each PDF's or comic's pages are fitted, paired and turned.
            AutoMigration(from = 2, to = 3),
            // 4: Kindle books' details are read now.
            AutoMigration(from = 3, to = 4, spec = LibraryDatabase.ReadKindleBooksAgain::class),
            // 5: bookmarks.
            AutoMigration(from = 4, to = 5),
            // 6: highlights and notes.
            AutoMigration(from = 5, to = 6),
            // 7: whether a book's details were read only in part, on a server.
            AutoMigration(from = 6, to = 7),
            // 8: the user's groups, and the books in each.
            AutoMigration(from = 7, to = 8),
        ],
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    abstract fun places(): PlacesDao

    abstract fun marks(): MarksDao

    abstract fun groups(): GroupsDao

    /**
     * Kendai used to know Kindle books only by their files' names: they're forgotten, so the next
     * look finds them afresh, with their titles, authors and covers. None could be opened, so none
     * had a place to keep.
     */
    class ReadKindleBooksAgain : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM copies WHERE fingerprint IN ($KINDLE_BOOKS)")
            db.execSQL("DELETE FROM books WHERE fingerprint IN ($KINDLE_BOOKS)")
        }

        private companion object {
            const val KINDLE_BOOKS =
                "SELECT fingerprint FROM books WHERE format IN ('Mobi', 'Azw', 'Azw3')"
        }
    }
}
