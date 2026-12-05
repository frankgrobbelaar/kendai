package io.github.frankgrobbelaar.kendai.places

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator

/** Where a book was left: Readium's locator for it, and how far through the book that is. */
@Entity(tableName = "places")
data class PlaceEntity(
    @PrimaryKey val fingerprint: String,
    /** Readium's locator, as JSON. */
    val locator: String,
    /** How far through the whole book, from 0 to 1. */
    val progression: Double,
    /** When it was saved, in milliseconds since the epoch. */
    val savedAt: Long,
)

/** Pages or scrolling, for a book it's been chosen for. */
@Entity(tableName = "layouts")
data class LayoutEntity(@PrimaryKey val fingerprint: String, val scroll: Boolean)

@Dao
interface PlacesDao {
    @Query("SELECT * FROM places WHERE fingerprint = :fingerprint")
    suspend fun place(fingerprint: String): PlaceEntity?

    @Upsert suspend fun keep(place: PlaceEntity)

    @Query("SELECT scroll FROM layouts WHERE fingerprint = :fingerprint")
    suspend fun scroll(fingerprint: String): Boolean?

    @Upsert suspend fun setLayout(layout: LayoutEntity)
}

/**
 * Where each book was left, by its fingerprint, so it opens there again wherever its file is; and
 * whether it's read in pages or scrolling.
 */
class Places(
    private val dao: PlacesDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Where the book was left, or null if it's never been opened. */
    suspend fun of(fingerprint: String): Locator? =
        withContext(io) {
            val saved = dao.place(fingerprint) ?: return@withContext null
            try {
                Locator.fromJSON(JSONObject(saved.locator))
            } catch (_: JSONException) {
                // A place that can't be read back opens the book at its start.
                null
            }
        }

    suspend fun keep(fingerprint: String, locator: Locator) =
        withContext(io) {
            dao.keep(
                PlaceEntity(
                    fingerprint = fingerprint,
                    locator = locator.toJSON().toString(),
                    progression = locator.locations.totalProgression ?: 0.0,
                    savedAt = clock(),
                )
            )
        }

    /** Whether the book scrolls, if that's been chosen for it. */
    suspend fun scrollOf(fingerprint: String): Boolean? =
        withContext(io) { dao.scroll(fingerprint) }

    suspend fun setScroll(fingerprint: String, scroll: Boolean) =
        withContext(io) { dao.setLayout(LayoutEntity(fingerprint, scroll)) }
}
