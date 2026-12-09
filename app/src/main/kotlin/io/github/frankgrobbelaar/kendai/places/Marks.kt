package io.github.frankgrobbelaar.kendai.places

import androidx.compose.runtime.Immutable
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Locator

/** A place in a book the reader marked, with a name if they gave it one. */
@Entity(tableName = "bookmarks", indices = [Index("fingerprint")])
data class BookmarkEntity(
    /** Its own, so it stays the same on every device it's synced to. */
    @PrimaryKey val id: String,
    val fingerprint: String,
    /** Readium's locator, as JSON. */
    val locator: String,
    /** How far through the whole book, from 0 to 1, to list bookmarks in reading order. */
    val progression: Double,
    /** The first words on the page, to know it by. */
    val excerpt: String,
    val name: String,
    /** When it was made, in milliseconds since the epoch. */
    val madeAt: Long,
)

@Dao
abstract class MarksDao {
    @Query("SELECT * FROM bookmarks WHERE fingerprint = :fingerprint ORDER BY progression, madeAt")
    abstract fun bookmarks(fingerprint: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE fingerprint = :fingerprint")
    abstract suspend fun bookmarkList(fingerprint: String): List<BookmarkEntity>

    @Insert abstract suspend fun addBookmarks(bookmarks: List<BookmarkEntity>)

    @Query("SELECT * FROM bookmarks WHERE fingerprint = :fingerprint AND locator = :locator")
    abstract suspend fun bookmarksAt(fingerprint: String, locator: String): List<BookmarkEntity>

    /** Adds [bookmark], unless its book has one at the same place already. */
    @Transaction
    open suspend fun addBookmark(bookmark: BookmarkEntity) {
        if (bookmarksAt(bookmark.fingerprint, bookmark.locator).isEmpty()) {
            addBookmarks(listOf(bookmark))
        }
    }

    @Query(
        "UPDATE bookmarks SET excerpt = :excerpt " +
            "WHERE fingerprint = :fingerprint AND locator = :locator AND excerpt = ''"
    )
    abstract suspend fun describeBookmarks(fingerprint: String, locator: String, excerpt: String)

    @Query("UPDATE bookmarks SET name = :name WHERE id = :id")
    abstract suspend fun nameBookmark(id: String, name: String)

    @Query("DELETE FROM bookmarks WHERE id IN (:ids)")
    abstract suspend fun removeBookmarks(ids: List<String>)

    /** Gives the book [to] copies of [from]'s bookmarks, unless it has some of its own. */
    @Transaction
    open suspend fun copyBookmarks(from: String, to: String, newId: () -> String) {
        if (bookmarkList(to).isNotEmpty()) return
        addBookmarks(bookmarkList(from).map { it.copy(id = newId(), fingerprint = to) })
    }
}

/** A bookmark, as the reader sees it: where it is, the first words there, and its name. */
@Immutable
data class Bookmark(val id: String, val locator: Locator, val excerpt: String, val name: String)

/**
 * The reader's marks in each book, by its fingerprint, so they stay with the book wherever its file
 * is: its bookmarks.
 */
class Marks(
    private val dao: MarksDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** The book's bookmarks in reading order, as they change. */
    fun bookmarks(fingerprint: String): Flow<List<Bookmark>> =
        dao.bookmarks(fingerprint).map { rows -> rows.mapNotNull { it.toBookmark() } }.flowOn(io)

    /**
     * Marks [locator] in the book, where the page starts with [excerpt], unless it's marked there
     * already: a second tap on the ribbon before the first shows doesn't mark it twice.
     */
    suspend fun bookmark(fingerprint: String, locator: Locator, excerpt: String = "") =
        withContext(io) {
            dao.addBookmark(
                BookmarkEntity(
                    id = newId(),
                    fingerprint = fingerprint,
                    locator = locator.toJSON().toString(),
                    progression = locator.locations.totalProgression ?: 0.0,
                    excerpt = excerpt,
                    name = "",
                    madeAt = clock(),
                )
            )
        }

    /**
     * Says that the page marked at [locator] starts with [excerpt], once the words have been read
     * off it, if it's still marked and that's not been said.
     */
    suspend fun describe(fingerprint: String, locator: Locator, excerpt: String) =
        withContext(io) {
            dao.describeBookmarks(fingerprint, locator.toJSON().toString(), excerpt)
        }

    /** Names the bookmark, or takes its name away for a blank [name]. */
    suspend fun name(id: String, name: String) =
        withContext(io) { dao.nameBookmark(id, name.trim()) }

    suspend fun remove(ids: List<String>) = withContext(io) { dao.removeBookmarks(ids) }

    /**
     * Gives the book [to], converted from the book [from], its marks: the converters write a book
     * the same way each time, so they point into the same chapters. A book with marks of its own
     * keeps them.
     */
    suspend fun carryOver(from: String, to: String) =
        withContext(io) { dao.copyBookmarks(from, to, newId) }
}

/** The bookmark this row holds, or null if its place can't be read back. */
private fun BookmarkEntity.toBookmark(): Bookmark? =
    locatorOf(locator)?.let { Bookmark(id, it, excerpt, name) }
