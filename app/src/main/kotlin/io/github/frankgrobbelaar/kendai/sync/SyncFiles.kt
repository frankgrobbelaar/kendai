package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import java.security.MessageDigest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The version of the sync files this kendai writes, and the newest it reads. A change an older
 * kendai would read wrong, rather than only not know, makes a new one.
 */
internal const val SYNC_VERSION = 1

/**
 * The latest a change in a sync file can be dated: the start of 2100, UTC. No clock that's anywhere
 * near right dates one later, but a file made to win forever would, and a change so dated would
 * leave none to come after it.
 */
internal const val LATEST_STAMP = 4_102_444_800_000L

/** Something sync keeps that changed [at] then, on the [device] with that sync id. */
internal interface Stamped {
    /** When, in milliseconds since the epoch, by that device's clock. */
    val at: Long
    val device: String
}

/** A sync file: a book's, or the groups'. */
internal sealed interface SyncFile {
    /** The version of sync's files it was written in. */
    val version: Int

    /** When the latest change it holds was made, or null if it holds none. */
    val latest: Long?
}

/**
 * What the user's devices know of one [book], by its fingerprint: where each left it, its bookmarks
 * and highlights, its status, whether it's a favourite or hidden, its edited details, and when its
 * reading data was last cleared. What's been taken away stays, marked [removed], so it's taken away
 * everywhere.
 */
@Serializable
internal data class BookFile(
    override val version: Int,
    val book: String,
    /** Where each device left it, one each. */
    val places: List<SyncedPlace> = emptyList(),
    val bookmarks: List<SyncedBookmark> = emptyList(),
    val highlights: List<SyncedHighlight> = emptyList(),
    val status: SyncedStatus? = null,
    val favourite: SyncedFlag? = null,
    val hidden: SyncedFlag? = null,
    val edits: SyncedEdits? = null,
    /** When its reading data was cleared: what changed before then is gone. */
    val cleared: SyncedFlag? = null,
) : SyncFile {
    /** Whether it says anything of its book, so there's something to keep. */
    val holdsAnything: Boolean
        get() =
            places.isNotEmpty() ||
                bookmarks.isNotEmpty() ||
                highlights.isNotEmpty() ||
                listOf(status, favourite, hidden, edits, cleared).any { it != null }

    override val latest: Long?
        get() {
            val ones = listOfNotNull(status, favourite, hidden, edits, cleared)
            return (places + bookmarks + highlights + ones).maxOfOrNull { it.at }
        }
}

@Serializable
internal data class SyncedPlace(
    override val device: String,
    override val at: Long,
    val locator: String,
    val progression: Double,
) : Stamped

@Serializable
internal data class SyncedBookmark(
    val id: String,
    override val at: Long,
    override val device: String,
    val removed: Boolean = false,
    val locator: String = "",
    val progression: Double = 0.0,
    val excerpt: String = "",
    val name: String = "",
    val madeAt: Long = 0,
) : Stamped

/** A highlight, kept whole once it's taken away too, as kendai keeps it: without words or note. */
@Serializable
internal data class SyncedHighlight(
    val id: String,
    override val at: Long,
    override val device: String,
    val removed: Boolean = false,
    val locator: String,
    val chapter: String,
    val startsAt: Int? = null,
    val endsAt: Int? = null,
    val progression: Double,
    val colour: HighlightColour,
    val note: String = "",
    val madeAt: Long,
) : Stamped

/** The status a book was marked by hand, or that it no longer is. */
@Serializable
internal data class SyncedStatus(
    override val at: Long,
    override val device: String,
    val removed: Boolean = false,
    val status: ReadingStatus? = null,
    val retiredFor: String? = null,
) : Stamped

/** Something a book is, or no longer is if [removed]: a favourite, or hidden. */
@Serializable
internal data class SyncedFlag(
    override val at: Long,
    override val device: String,
    val removed: Boolean = false,
) : Stamped

/** A book's edited details, all of them at once, but its cover, which stays on its device. */
@Serializable
internal data class SyncedEdits(
    override val at: Long,
    override val device: String,
    val removed: Boolean = false,
    val title: String? = null,
    val author: String? = null,
    val series: String? = null,
    val seriesNumber: String? = null,
    val language: String? = null,
    val kind: BookKind? = null,
    val description: String? = null,
) : Stamped

/** The user's groups, and which books are in which. */
@Serializable
internal data class GroupsFile(
    override val version: Int,
    val groups: List<SyncedGroup> = emptyList(),
    val members: List<SyncedMember> = emptyList(),
) : SyncFile {
    /** Whether it says anything of a group, so there's something to keep. */
    val holdsAnything: Boolean
        get() = groups.isNotEmpty() || members.isNotEmpty()

    override val latest: Long?
        get() = (groups + members).maxOfOrNull { it.at }
}

@Serializable
internal data class SyncedGroup(
    val id: String,
    override val at: Long,
    override val device: String,
    val removed: Boolean = false,
    val name: String = "",
    val parent: String? = null,
    val pinned: Boolean = false,
) : Stamped

/** The [book] with that fingerprint in the [group] with that id, or taken out of it. */
@Serializable
internal data class SyncedMember(
    val group: String,
    val book: String,
    override val at: Long,
    override val device: String,
    val removed: Boolean = false,
) : Stamped

/** What reading a sync file found. */
internal sealed interface Read<out T> {
    data class Fine<T>(val file: T) : Read<T>

    /** A file a newer kendai wrote, which this one can't read safely. */
    data object Newer : Read<Nothing>

    /** A file that isn't a sync file, or is broken, or dated past [LATEST_STAMP]. */
    data object Broken : Read<Nothing>
}

/** How sync files are written: what isn't said is the default, so they're small. */
private val json = Json { ignoreUnknownKeys = true }

/**
 * [file] as sync writes it. What it holds always comes out the same, so two devices that agree
 * write the same bytes, under the same name ([syncNameOf]).
 */
internal fun <T> bytesOf(serializer: KSerializer<T>, file: T): ByteArray =
    json.encodeToString(serializer, file).toByteArray()

/**
 * What [bytes] say, as a sync file of this kendai's version or an older one, with nothing in it
 * dated past [LATEST_STAMP]. They're read straight into what they hold, its version first, never
 * into a tree of all of it, which takes far more.
 */
internal fun <T : SyncFile> readOf(serializer: KSerializer<T>, bytes: ByteArray): Read<T> {
    val text = bytes.decodeToString()
    return try {
        val version = json.decodeFromString(Versioned.serializer(), text).version
        if (version > SYNC_VERSION) Read.Newer
        else
            json.decodeFromString(serializer, text).let { file ->
                if ((file.latest ?: 0) > LATEST_STAMP) Read.Broken else Read.Fine(file)
            }
    } catch (_: IllegalArgumentException) {
        // What JSON that isn't a sync file throws, a SerializationException among them.
        Read.Broken
    }
}

/** A sync file's version alone, read past everything else in it. */
@Serializable private data class Versioned(val version: Int)

/** What a sync file's name says of it: whose it is, by its [key], and what it holds, by [hash]. */
internal data class SyncName(val key: String, val hash: String)

/** The key of the groups' file; each book's is its fingerprint. */
internal const val GROUPS = "groups"

/** How many hex digits of what a file holds its name has: enough that two never share one. */
private const val HASH_LENGTH = 16

/** The name of the file of [key] holding [bytes]: `<key>.<hash>.json`. */
internal fun syncNameOf(key: String, bytes: ByteArray): String = "$key.${hashOf(bytes)}.json"

/** A short hash of [bytes], in hex: what a file's name says it holds. */
internal fun hashOf(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
        .take(HASH_LENGTH)

/**
 * What the file called [name] is, if it's a sync file: a book's, by its fingerprint, or groups'.
 */
internal fun syncNameIn(name: String): SyncName? =
    SYNC_NAME.matchEntire(name)?.let { SyncName(it.groupValues[1], it.groupValues[2]) }

/** Whether [key] is a book's fingerprint, as kendai makes them, which can name a sync file. */
internal fun isFingerprint(key: String): Boolean = FINGERPRINT.matches(key)

private const val FINGERPRINT_PATTERN = "[0-9a-f]{32}"

private val FINGERPRINT = Regex(FINGERPRINT_PATTERN)

private val SYNC_NAME = Regex("""($FINGERPRINT_PATTERN|$GROUPS)\.([0-9a-f]{$HASH_LENGTH})\.json""")
