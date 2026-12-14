package io.github.frankgrobbelaar.kendai.places

import androidx.room.Dao
import androidx.room.Embedded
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

/** How a PDF's or a comic's pages are shown, for a book it's been chosen for. */
@Entity(tableName = "page_layouts")
data class PageLayoutEntity(
    @PrimaryKey val fingerprint: String,
    @Embedded val layout: PageLayout,
)

@Dao
interface PlacesDao {
    @Query("SELECT * FROM places WHERE fingerprint = :fingerprint")
    suspend fun place(fingerprint: String): PlaceEntity?

    @Upsert suspend fun keep(place: PlaceEntity)

    @Query("SELECT scroll FROM layouts WHERE fingerprint = :fingerprint")
    suspend fun scroll(fingerprint: String): Boolean?

    @Upsert suspend fun setLayout(layout: LayoutEntity)

    @Query("SELECT * FROM page_layouts WHERE fingerprint = :fingerprint")
    suspend fun pageLayout(fingerprint: String): PageLayoutEntity?

    @Upsert suspend fun setPageLayout(layout: PageLayoutEntity)
}

/**
 * Where each book was left, by its fingerprint, so it opens there again wherever its file is; and
 * how it's laid out: a reflowed book in pages or scrolling, fixed pages fitted and paired.
 */
class Places(
    private val dao: PlacesDao,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Where the book was left, or null if it's never been opened. */
    suspend fun of(fingerprint: String): Locator? =
        withContext(io) {
            // A place that can't be read back opens the book at its start.
            dao.place(fingerprint)?.let { locatorOf(it.locator) }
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

    /** How the book's pages are laid out, as chosen for it, or as they start out. */
    suspend fun pageLayoutOf(fingerprint: String): PageLayout =
        withContext(io) { dao.pageLayout(fingerprint)?.layout ?: PageLayout() }

    suspend fun setPageLayout(fingerprint: String, layout: PageLayout) =
        withContext(io) { dao.setPageLayout(PageLayoutEntity(fingerprint, layout)) }

    /**
     * Gives the book [to], converted or cleaned up from the book [from], its place and layout: the
     * converters write a book the same way each time, so the place points into the same chapters,
     * and Clean up says where its pages went ([move]). The pages' layout goes with them, and with
     * [samePages], as a book whose details alone were written has, or a comic converted to a CBZ. A
     * book with a place of its own keeps it.
     */
    suspend fun carryOver(
        from: String,
        to: String,
        move: PlaceMove? = null,
        samePages: Boolean = false,
    ) =
        withContext(io) {
            if (dao.place(to) == null) dao.place(from)?.let { carryPlace(it, to, move) }
            if (dao.scroll(to) == null)
                dao.scroll(from)?.let { dao.setLayout(LayoutEntity(to, it)) }
            if ((move != null || samePages) && dao.pageLayout(to) == null) {
                dao.pageLayout(from)?.let { dao.setPageLayout(it.copy(fingerprint = to)) }
            }
        }

    private suspend fun carryPlace(place: PlaceEntity, to: String, move: PlaceMove?) {
        if (move == null) return dao.keep(place.copy(fingerprint = to))
        val moved = locatorOf(place.locator)?.let(move::place) ?: return
        dao.keep(
            place.copy(
                fingerprint = to,
                locator = moved.toJSON().toString(),
                progression = moved.locations.totalProgression ?: place.progression,
            )
        )
    }
}

/** The locator [json] says, as [Locator.toJSON] writes it, or null if it can't be read. */
fun locatorOf(json: String): Locator? =
    try {
        Locator.fromJSON(JSONObject(json))
    } catch (_: JSONException) {
        null
    }
