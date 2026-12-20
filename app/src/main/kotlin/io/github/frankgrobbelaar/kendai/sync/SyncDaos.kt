package io.github.frankgrobbelaar.kendai.sync

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.FavouriteEntity
import io.github.frankgrobbelaar.kendai.library.GroupBookEntity
import io.github.frankgrobbelaar.kendai.library.GroupEntity
import io.github.frankgrobbelaar.kendai.library.HiddenBookEntity
import io.github.frankgrobbelaar.kendai.library.RemovalEntity
import io.github.frankgrobbelaar.kendai.library.SeenStampsDao
import io.github.frankgrobbelaar.kendai.library.StatusEntity
import io.github.frankgrobbelaar.kendai.places.BookmarkEntity
import io.github.frankgrobbelaar.kendai.places.DevicePlaceEntity
import io.github.frankgrobbelaar.kendai.places.HighlightEntity
import io.github.frankgrobbelaar.kendai.places.PlaceEntity

/**
 * What sync last made of the sync file with this [key], a book's fingerprint or [GROUPS]: the
 * [file] it left in the sync folder, and the [hash] of what it held, as this device then had it
 * too. While neither has changed since, there's nothing to do.
 */
@Entity(tableName = "sync_files")
data class SyncFileEntity(@PrimaryKey val key: String, val file: String, val hash: String)

@Dao
abstract class SyncFilesDao {
    @Query("SELECT * FROM sync_files") abstract suspend fun all(): List<SyncFileEntity>

    @Upsert abstract suspend fun keep(record: SyncFileEntity)

    @Query("DELETE FROM sync_files") abstract suspend fun forget()

    /** Where the other devices left their books, never this device's own places. */
    @Query("DELETE FROM device_places") abstract suspend fun forgetPlacesElsewhere()
}

/**
 * What sync keeps of each book, as kendai's tables hold it, and how what it brings is put there.
 */
@Dao
abstract class SyncedBooksDao : SeenStampsDao() {
    /**
     * Brings when books were read or marked here, after [now], as a sync starts, back before it, as
     * keeping a place does ([seenBefore]): so what the sync brings that was read since, on another
     * device, comes after what was read while this device's clock was ahead. One seen at [now]
     * itself isn't ahead. All at once, so a place kept meanwhile isn't moved by what was found
     * before it.
     */
    @Transaction open suspend fun seenBy(now: Long) = seenBefore(now + 1)

    /** Every book with anything sync keeps, by its fingerprint. */
    @Query(
        "SELECT fingerprint FROM places UNION SELECT fingerprint FROM device_places " +
            "UNION SELECT fingerprint FROM bookmarks UNION SELECT fingerprint FROM highlights " +
            "UNION SELECT fingerprint FROM statuses UNION SELECT fingerprint FROM favourites " +
            "UNION SELECT fingerprint FROM hidden_books UNION SELECT fingerprint FROM edits " +
            "UNION SELECT fingerprint FROM removals WHERE $OF_BOOKS"
    )
    abstract suspend fun books(): List<String>

    @Query("SELECT * FROM places WHERE fingerprint IN (:books)")
    abstract suspend fun places(books: List<String>): List<PlaceEntity>

    @Query("SELECT * FROM device_places WHERE fingerprint IN (:books)")
    abstract suspend fun devicePlaces(books: List<String>): List<DevicePlaceEntity>

    @Query("SELECT * FROM bookmarks WHERE fingerprint IN (:books)")
    abstract suspend fun bookmarks(books: List<String>): List<BookmarkEntity>

    @Query("SELECT * FROM highlights WHERE fingerprint IN (:books)")
    abstract suspend fun highlights(books: List<String>): List<HighlightEntity>

    @Query("SELECT * FROM statuses WHERE fingerprint IN (:books)")
    abstract suspend fun statuses(books: List<String>): List<StatusEntity>

    @Query("SELECT * FROM favourites WHERE fingerprint IN (:books)")
    abstract suspend fun favourites(books: List<String>): List<FavouriteEntity>

    @Query("SELECT * FROM hidden_books WHERE fingerprint IN (:books)")
    abstract suspend fun hidden(books: List<String>): List<HiddenBookEntity>

    @Query("SELECT * FROM edits WHERE fingerprint IN (:books)")
    abstract suspend fun edits(books: List<String>): List<EditEntity>

    @Query("SELECT * FROM removals WHERE fingerprint IN (:books) AND $OF_BOOKS")
    abstract suspend fun removals(books: List<String>): List<RemovalEntity>

    @Query("DELETE FROM places WHERE fingerprint = :book")
    abstract suspend fun forgetPlace(book: String)

    @Query("DELETE FROM device_places WHERE fingerprint = :book")
    abstract suspend fun forgetDevicePlaces(book: String)

    @Query("DELETE FROM bookmarks WHERE fingerprint = :book")
    abstract suspend fun forgetBookmarks(book: String)

    @Query("DELETE FROM highlights WHERE fingerprint = :book")
    abstract suspend fun forgetHighlights(book: String)

    @Query("DELETE FROM statuses WHERE fingerprint = :book")
    abstract suspend fun forgetStatus(book: String)

    @Query("DELETE FROM favourites WHERE fingerprint = :book")
    abstract suspend fun forgetFavourite(book: String)

    @Query("DELETE FROM hidden_books WHERE fingerprint = :book")
    abstract suspend fun forgetHidden(book: String)

    @Query("DELETE FROM edits WHERE fingerprint = :book")
    abstract suspend fun forgetEdit(book: String)

    @Query("DELETE FROM removals WHERE fingerprint = :book AND $OF_BOOKS")
    abstract suspend fun forgetRemovals(book: String)

    @Upsert abstract suspend fun putDevicePlaces(places: List<DevicePlaceEntity>)

    @Upsert abstract suspend fun putBookmarks(bookmarks: List<BookmarkEntity>)

    @Upsert abstract suspend fun putHighlights(highlights: List<HighlightEntity>)

    @Upsert abstract suspend fun put(status: StatusEntity)

    @Upsert abstract suspend fun put(favourite: FavouriteEntity)

    @Upsert abstract suspend fun put(hidden: HiddenBookEntity)

    @Upsert abstract suspend fun put(edit: EditEntity)

    @Upsert abstract suspend fun putRemovals(removals: List<RemovalEntity>)

    private companion object {
        /** The removals of what's kept in each book's sync file: all but books in groups. */
        const val OF_BOOKS = "kind NOT IN ('Group', 'Member')"
    }
}

/**
 * What sync keeps of the groups, as kendai's tables hold it, and how what it brings is put there.
 */
@Dao
abstract class SyncedGroupsDao {
    @Query("SELECT * FROM groups") abstract suspend fun groups(): List<GroupEntity>

    @Query("SELECT * FROM group_books") abstract suspend fun members(): List<GroupBookEntity>

    @Query("SELECT * FROM removals WHERE $OF_GROUPS")
    abstract suspend fun removals(): List<RemovalEntity>

    @Query("DELETE FROM groups") abstract suspend fun forgetGroups()

    @Query("DELETE FROM group_books") abstract suspend fun forgetMembers()

    @Query("DELETE FROM removals WHERE $OF_GROUPS") abstract suspend fun forgetRemovals()

    @Upsert abstract suspend fun putGroups(groups: List<GroupEntity>)

    @Upsert abstract suspend fun putMembers(members: List<GroupBookEntity>)

    @Upsert abstract suspend fun putRemovals(removals: List<RemovalEntity>)

    private companion object {
        const val OF_GROUPS = "kind IN ('Group', 'Member')"
    }
}
