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
import io.github.frankgrobbelaar.kendai.places.DevicePlaceEntity
import io.github.frankgrobbelaar.kendai.places.HighlightEntity
import io.github.frankgrobbelaar.kendai.places.LayoutEntity
import io.github.frankgrobbelaar.kendai.places.MarksDao
import io.github.frankgrobbelaar.kendai.places.PLACES
import io.github.frankgrobbelaar.kendai.places.PageLayoutEntity
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.places.PlacesDao
import io.github.frankgrobbelaar.kendai.places.ReadingDataDao
import io.github.frankgrobbelaar.kendai.sync.SyncFileEntity
import io.github.frankgrobbelaar.kendai.sync.SyncFilesDao
import io.github.frankgrobbelaar.kendai.sync.SyncedBooksDao
import io.github.frankgrobbelaar.kendai.sync.SyncedGroupsDao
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
    /**
     * Its number in its [series] as it writes it, for that number as the book has it: "1A" or
     * "2.5". [seriesIndex] is the number it is, if it's one.
     */
    @ColumnInfo(defaultValue = "") val seriesNumber: String = "",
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
    val seriesNumber: String,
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
                    seriesNumber = seriesNumber,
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

/**
 * A book whose last file a look found gone from where the library looks, as when it was deleted or
 * moved away outside kendai, with where that file was. It's missing until a file of it turns up.
 */
@Entity(tableName = "missing")
data class MissingEntity(@PrimaryKey val fingerprint: String, val path: String)

/**
 * A book, as the library shows it ([EDITED_BOOK]), with where one of its files is, and the name of
 * the cover kendai keeps for it ([EditEntity.cover]), if it was given one.
 */
data class ShelvedBook(
    @Embedded val book: BookEntity,
    val path: String,
    val editedCover: String? = null,
) {
    /** The name of the cover the library shows: the one kendai keeps for it, or its own, if any. */
    val coverName: String?
        get() = editedCover ?: book.fingerprint.takeIf { book.hasCover }
}

/**
 * A book in the library, as it shows it ([EDITED_BOOK]), with where one of its files is, where it
 * was left if it was opened, its status if it's marked by hand, and whether it's a favourite.
 */
data class LibraryBook(
    @Embedded val book: BookEntity,
    val path: String,
    /** Readium's locator for its place, as JSON, or null if it's never been opened. */
    val locator: String?,
    /** How far through the book its place is, from 0 to 1, or null if it's never been opened. */
    val progression: Double?,
    /**
     * When it was read, by this device's clock, in milliseconds since the epoch, as the library
     * orders books by ([io.github.frankgrobbelaar.kendai.places.PlaceEntity.seenAt]), or null if
     * it's never been opened.
     */
    val readAt: Long?,
    /** The status it's marked by hand, until its reader moves on in it, or null. */
    val marked: ReadingStatus? = null,
    /** When it was marked by hand, by this device's clock, as [readAt], or null. */
    val markedAt: Long? = null,
    val favourite: Boolean = false,
    /** The name of the cover kendai keeps for it ([EditEntity.cover]), if it was given one. */
    val editedCover: String? = null,
) {
    val shelved: ShelvedBook
        get() = ShelvedBook(book, path, editedCover)

    /**
     * Whether it's been read to its end, as its reader counts its last screen or page, whatever
     * it's marked.
     */
    val finished: Boolean
        get() = readingStatusOf(progression) == ReadingStatus.Finished

    /** Its status: as it's marked by hand, while that holds, or else as far as it's been read. */
    val status: ReadingStatus
        get() = marked ?: readingStatusOf(progression)
}

/** Unicode's last character, which sorts after any a path holds. */
private const val PAST_ANY = "\uDBFF\uDFFF"

/**
 * The copies `c` of books `b` the library shows: not those of hidden books, nor those in hidden
 * folders, at any depth.
 */
private const val SHOWN =
    "b.fingerprint NOT IN (SELECT fingerprint FROM hidden_books) AND NOT EXISTS " +
        "(SELECT 1 FROM hidden_folders h WHERE substr(c.path, 1, length(h.path) + 1) = h.path || '/')"

/**
 * A book `b`'s columns as the library shows it: with the details the user edited in kendai `e`
 * ([EDITED]), if any, in place of its file's own, and the name of the cover kept for it, if one is.
 * An edited number in a series is the number it's written as, alone.
 */
internal const val EDITED_BOOK =
    "b.fingerprint, COALESCE(e.title, b.title) AS title, COALESCE(e.author, b.author) AS author, " +
        "COALESCE(e.series, b.series) AS series, " +
        "CASE WHEN e.seriesNumber IS NULL THEN b.seriesIndex END AS seriesIndex, b.format, " +
        "COALESCE(e.kind, b.kind) AS kind, b.size, b.addedAt, b.hasCover, b.excerpt, b.partial, " +
        "COALESCE(e.seriesNumber, b.seriesNumber) AS seriesNumber, e.cover AS editedCover"

/** The details the user edited in kendai `e` of each book `b`, if it has any. */
internal const val EDITED = "LEFT JOIN edits e ON e.fingerprint = b.fingerprint"

/**
 * The books `b` in the library's folders as [LibraryBook]s, each with every one of its files `c`
 * there, until they're grouped by book: where it was left, here or on another device ([PLACES]),
 * its status marked by hand and whether it's a favourite.
 */
private const val LIBRARY_BOOKS =
    "SELECT $EDITED_BOOK, MIN(c.path) AS path, p.locator AS locator, " +
        "p.progression AS progression, p.seenAt AS readAt, s.status AS marked, " +
        "s.seenAt AS markedAt, v.fingerprint IS NOT NULL AS favourite FROM copies c " +
        "JOIN books b ON b.fingerprint = c.fingerprint JOIN folders f ON f.path = c.folder " +
        "$EDITED LEFT JOIN $PLACES p ON p.fingerprint = b.fingerprint " +
        "LEFT JOIN statuses s ON s.fingerprint = b.fingerprint " +
        "LEFT JOIN favourites v ON v.fingerprint = b.fingerprint"

@Dao
abstract class LibraryDao : FoldersDao() {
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
     * Adds [book] by its [authors] unless it's known, and says whether it was new. A book known
     * only in part takes [book]'s details and [authors] instead, keeping when it was found.
     */
    @Transaction
    open suspend fun putBook(book: BookEntity, authors: List<Author>): Boolean {
        val new = !isPartial(book.fingerprint)
        if (new) {
            if (addBook(book) == -1L) return false
        } else {
            completeBook(CompletedBook.of(book))
        }
        setAuthors(book.fingerprint, authors)
        forgetReread(book.fingerprint)
        return new
    }

    /** Whether the book [fingerprint] is known only in part. */
    @Query("SELECT EXISTS (SELECT 1 FROM books WHERE fingerprint = :fingerprint AND partial)")
    abstract suspend fun isPartial(fingerprint: String): Boolean

    /**
     * Starts the book [to], a file the book [from] was written again as, as [from], known only in
     * part and without a cover, unless it's known: the look that reads its file completes it
     * ([putBook]), so it keeps when [from] was found rather than coming in as new.
     */
    @Query(
        "INSERT OR IGNORE INTO books (fingerprint, title, author, series, seriesIndex, format, " +
            "kind, size, addedAt, hasCover, excerpt, partial, seriesNumber) SELECT :to, title, " +
            "author, series, seriesIndex, format, kind, size, addedAt, 0, excerpt, 1, " +
            "seriesNumber FROM books WHERE fingerprint = :from"
    )
    abstract suspend fun carryOver(from: String, to: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addBook(book: BookEntity): Long

    /** Writes [book]'s details over those read in part, and only them. */
    @Update(entity = BookEntity::class)
    protected abstract suspend fun completeBook(book: CompletedBook)

    /** Puts [copy] in the library, so its book, if it was missing, is found again. */
    @Transaction
    open suspend fun putCopy(copy: CopyEntity) {
        upsertCopy(copy)
        forgetMissing(copy.fingerprint)
    }

    @Upsert protected abstract suspend fun upsertCopy(copy: CopyEntity)

    /**
     * Takes the files a look found [gone] out of the library, but those changed since it started,
     * as when kendai deleted, moved or renamed one, and those in a folder the look didn't go
     * through, as it wasn't one it [looked] through then, that's back where the library looks, as
     * when Undo put it back. Each that was its book's last leaves that book missing, with where it
     * was, if it's gone from where the library still looks: not one kendai let go, its folder taken
     * out or left out. In one go, so a book missing is never seen with no file before it's missing.
     */
    @Transaction
    open suspend fun dropGone(gone: List<CopyEntity>, looked: Set<String>) {
        val tree = treeNow()
        val still = gone.chunked(BATCH).flatMapTo(mutableSetOf()) { copiesAt(it.map { it.path }) }
        val dropped = gone.filter { it in still && (it.folder in looked || !tree.holds(it.path)) }
        dropped.map { it.path }.chunked(BATCH).forEach { removeCopies(it) }
        dropped
            .filter { it.folder in tree.folders && tree.holds(it.path) }
            .distinctBy { it.fingerprint }
            .forEach { markOneMissing(it.fingerprint, it.path) }
    }

    @Query("SELECT * FROM copies WHERE path IN (:paths)")
    protected abstract suspend fun copiesAt(paths: List<String>): List<CopyEntity>

    @Query(
        "INSERT OR REPLACE INTO missing (fingerprint, path) SELECT :fingerprint, :path " +
            "WHERE NOT EXISTS (SELECT 1 FROM copies WHERE fingerprint = :fingerprint)"
    )
    protected abstract suspend fun markOneMissing(fingerprint: String, path: String)

    /**
     * Stops the book [fingerprint] being missing, as a file of it is found, or kendai let it go.
     */
    @Query("DELETE FROM missing WHERE fingerprint = :fingerprint")
    protected abstract suspend fun forgetMissing(fingerprint: String)

    /** Stops the book [fingerprint] being missing, if it still is, with no file in the library. */
    @Query(
        "DELETE FROM missing WHERE fingerprint = :fingerprint " +
            "AND NOT EXISTS (SELECT 1 FROM copies WHERE fingerprint = :fingerprint)"
    )
    abstract suspend fun removeMissing(fingerprint: String)

    /**
     * The books missing, each with where its last file was, as the library shows them, leaving out
     * those hidden, or last seen in a hidden folder.
     */
    @Query(
        "SELECT $EDITED_BOOK, m.path AS path FROM missing m " +
            "JOIN books b ON b.fingerprint = m.fingerprint $EDITED " +
            "WHERE b.fingerprint NOT IN (SELECT fingerprint FROM hidden_books) AND NOT EXISTS " +
            "(SELECT 1 FROM hidden_folders h " +
            "WHERE substr(m.path, 1, length(h.path) + 1) = h.path || '/') " +
            "AND NOT EXISTS (SELECT 1 FROM copies c WHERE c.fingerprint = b.fingerprint)"
    )
    abstract fun missing(): Flow<List<ShelvedBook>>

    /**
     * Puts the copy of the book [fingerprint] that [copyIn] makes, from the library's folders as
     * they are, in the place of its copy at [from], either of them if given, in one go: read apart,
     * a folder that gives way between would leave the copy naming a folder that's gone. A book
     * whose file kendai took away isn't missing, though a look found it gone just before.
     */
    @Transaction
    open suspend fun replaceCopy(
        fingerprint: String,
        from: String?,
        copyIn: (FolderTree) -> CopyEntity?,
    ) {
        val copy = copyIn(treeNow())
        if (from != null) {
            removeCopies(listOf(from))
            forgetMissing(fingerprint)
        }
        copy?.let { putCopy(it) }
    }

    /**
     * The books found most recently in the library's folders, each once, with one of its files,
     * leaving out those hidden.
     */
    @Query(
        "SELECT $EDITED_BOOK, MIN(c.path) AS path FROM copies c " +
            "JOIN books b ON b.fingerprint = c.fingerprint JOIN folders f ON f.path = c.folder " +
            "$EDITED WHERE $SHOWN GROUP BY b.fingerprint ORDER BY b.addedAt DESC, title " +
            "LIMIT :limit"
    )
    abstract fun recentlyAdded(limit: Int): Flow<List<ShelvedBook>>

    /**
     * Every book in the library's folders, each once, with one of its files, where it was left, its
     * status marked by hand and whether it's a favourite, leaving out those hidden.
     */
    @Query("$LIBRARY_BOOKS WHERE $SHOWN GROUP BY b.fingerprint")
    abstract fun books(): Flow<List<LibraryBook>>

    /**
     * The book [fingerprint], as [books] has it, with one of its files in the library's folders,
     * hidden or not; null while it has none.
     */
    @Query("$LIBRARY_BOOKS WHERE b.fingerprint = :fingerprint GROUP BY b.fingerprint")
    abstract fun book(fingerprint: String): Flow<LibraryBook?>

    /** Where the book [fingerprint]'s files in the library's folders are, in order. */
    @Query(
        "SELECT c.path FROM copies c JOIN folders f ON f.path = c.folder " +
            "WHERE c.fingerprint = :fingerprint ORDER BY c.path"
    )
    abstract fun copiesOf(fingerprint: String): Flow<List<String>>

    /** The book's file at [path], as the library last found it, as it changes; null while none. */
    @Query("SELECT * FROM copies WHERE path = :path")
    abstract fun copyAt(path: String): Flow<CopyEntity?>

    /** The books with files at [paths], with those files, as the files have them, unedited. */
    @Query(
        "SELECT b.*, c.path AS path, NULL AS editedCover FROM copies c " +
            "JOIN books b ON b.fingerprint = c.fingerprint WHERE c.path IN (:paths)"
    )
    abstract suspend fun ownBooksAt(paths: List<String>): List<ShelvedBook>

    /** Every file of every book, for the folder view, leaving out those hidden. */
    @Query(
        "SELECT $EDITED_BOOK, c.path AS path FROM copies c " +
            "JOIN books b ON b.fingerprint = c.fingerprint $EDITED WHERE $SHOWN"
    )
    abstract fun shelved(): Flow<List<ShelvedBook>>

    /** The files at [paths], each with its book, as [shelved] has them. */
    @Query(
        "SELECT $EDITED_BOOK, c.path AS path FROM copies c " +
            "JOIN books b ON b.fingerprint = c.fingerprint $EDITED " +
            "WHERE c.path IN (:paths) AND $SHOWN"
    )
    abstract suspend fun shelvedAt(paths: List<String>): List<ShelvedBook>
}

@Database(
    entities =
        [
            BookEntity::class,
            CopyEntity::class,
            FolderEntity::class,
            LeftOutFolderEntity::class,
            PlaceEntity::class,
            LayoutEntity::class,
            PageLayoutEntity::class,
            BookmarkEntity::class,
            HighlightEntity::class,
            GroupEntity::class,
            GroupBookEntity::class,
            StatusEntity::class,
            FavouriteEntity::class,
            HiddenBookEntity::class,
            HiddenFolderEntity::class,
            AuthorEntity::class,
            RereadEntity::class,
            EditEntity::class,
            RemovalEntity::class,
            DevicePlaceEntity::class,
            SyncFileEntity::class,
            MissingEntity::class,
        ],
    version = 16,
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
            // 9: statuses marked by hand, favourites, and the books and folders hidden.
            AutoMigration(from = 8, to = 9),
            // 10: every author of each book, and series numbers as the books write them.
            AutoMigration(from = 9, to = 10, spec = LibraryDatabase.ReadDetailsAgain::class),
            // 11: the details the user edited in kendai.
            AutoMigration(from = 10, to = 11),
            // 12: sync: when each thing changed and on which device, what's been taken away,
            // where other devices left each book, and what sync last made of each file.
            AutoMigration(from = 11, to = 12, spec = LibraryDatabase.StampBookmarks::class),
            // 13: where on its page this device left each book, for it alone.
            AutoMigration(from = 12, to = 13),
            // 14: the folders left out of the library's folders.
            AutoMigration(from = 13, to = 14),
            // 15: the books missing, whose last files went from where the library looks; and each
            // author a PDF lists with commas or "and" is one of their own.
            AutoMigration(from = 14, to = 15, spec = LibraryDatabase.PartPdfAuthors::class),
            // 16: when each place and mark was kept, or sync brought it, by this device's clock.
            AutoMigration(from = 15, to = 16, spec = LibraryDatabase.SeenByThisClock::class),
        ],
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    abstract fun places(): PlacesDao

    abstract fun marks(): MarksDao

    abstract fun groups(): GroupsDao

    abstract fun states(): BookStatesDao

    abstract fun edits(): EditsDao

    /** What reading has left of each book, for the library's actions. */
    abstract fun readingData(): ReadingDataDao

    /** What sync keeps of each book. */
    abstract fun syncedBooks(): SyncedBooksDao

    /** What sync keeps of the groups. */
    abstract fun syncedGroups(): SyncedGroupsDao

    /** What sync last made of each of its files. */
    abstract fun syncFiles(): SyncFilesDao

    /**
     * The library ordered books by when their places and marks were stamped; when this device's
     * clock saw each is taken to be that, or now, if that's sooner, as a stamp past now is from a
     * clock that was ahead.
     */
    class SeenByThisClock : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            val now = arrayOf<Any>(System.currentTimeMillis())
            db.execSQL("UPDATE places SET seenAt = MIN(savedAt, ?)", now)
            db.execSQL("UPDATE device_places SET seenAt = MIN(savedAt, ?)", now)
            db.execSQL("UPDATE statuses SET seenAt = MIN(setAt, ?)", now)
        }
    }

    /**
     * A bookmark changes as it's made, named or given its first words. Until now, when it was made
     * is all kendai knew, so it's when each last changed too.
     */
    class StampBookmarks : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE bookmarks SET changedAt = madeAt")
        }
    }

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

    /**
     * Kendai used to keep only a book's first author, or a comic's or PDF's one line of them, and
     * its series number only if it was a number. Each book's number is written as the number it
     * was, and its authors are what that line names ([MigratedAuthors.ofVersion10]), so every book
     * is in the views by author and series at once. The books that may say more are read again,
     * once, as the next look finds each ([RereadEntity]): the EPUB, FB2 and Kindle books with an
     * author, which can name others and the names to sort them by, and the FB2 books without one,
     * which can be by a nickname; and the EPUB and FB2 books and comics in a series whose number
     * isn't a number, as "1A". A PDF says nothing more, and a book known only in part is read whole
     * anyway.
     */
    class ReadDetailsAgain : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "UPDATE books SET seriesNumber = CASE WHEN seriesIndex = CAST(seriesIndex AS " +
                    "INTEGER) THEN CAST(CAST(seriesIndex AS INTEGER) AS TEXT) ELSE " +
                    "CAST(seriesIndex AS TEXT) END WHERE seriesIndex IS NOT NULL"
            )
            db.query("SELECT fingerprint, author, format FROM books WHERE author != ''").use { rows
                ->
                while (rows.moveToNext()) {
                    val authors = MigratedAuthors.ofVersion10(rows.getString(1), rows.getString(2))
                    authors.forEachIndexed { i, name ->
                        db.execSQL(ADD_AUTHOR, arrayOf<Any>(rows.getString(0), i, name))
                    }
                }
            }
            db.execSQL(
                "INSERT INTO rereads (fingerprint) SELECT fingerprint FROM books WHERE NOT " +
                    "partial AND ((format IN ($MORE_AUTHORS) AND (author != '' OR format = " +
                    "'Fb2')) OR (series != '' AND seriesIndex IS NULL AND format IN ($NUMBERED)))"
            )
        }

        private companion object {
            /** The formats that can name more authors than kendai kept, and sort names. */
            const val MORE_AUTHORS = "'Epub', 'Fb2', 'Mobi', 'Azw', 'Azw3'"

            /** The formats that can number a book in its series with more than a number. */
            const val NUMBERED = "'Epub', 'Fb2', 'Cbz', 'Cbr', 'Cb7', 'Cbt'"
        }
    }

    /**
     * A PDF's Author that lists its authors with commas or "and", as "Neil Gaiman and Terry
     * Pratchett", named one author until now: each is one of their own
     * ([MigratedAuthors.ofVersion15]), as a PDF read now is.
     */
    class PartPdfAuthors : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.query(LISTING).use { rows ->
                while (rows.moveToNext()) {
                    val fingerprint = rows.getString(0)
                    val authors = MigratedAuthors.ofVersion15(rows.getString(1))
                    if (authors.size < 2) continue
                    db.execSQL("DELETE FROM authors WHERE fingerprint = ?", arrayOf(fingerprint))
                    authors.forEachIndexed { i, name ->
                        db.execSQL(ADD_AUTHOR, arrayOf<Any>(fingerprint, i, name))
                    }
                }
            }
        }

        private companion object {
            /** The PDFs whose Author has no semicolon, so may list its authors otherwise. */
            const val LISTING =
                "SELECT fingerprint, author FROM books WHERE format = 'Pdf' AND author != '' " +
                    "AND instr(author, ';') = 0"
        }
    }
}

/** A book's author, as the migrations that part a book's authors add each, with no sort name. */
private const val ADD_AUTHOR =
    "INSERT INTO authors (fingerprint, position, name, sortName) VALUES (?, ?, ?, '')"
