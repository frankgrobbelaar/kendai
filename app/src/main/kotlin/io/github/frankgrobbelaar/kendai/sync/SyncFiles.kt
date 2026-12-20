package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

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

/** A sync file: a book's, the groups', or the devices'. */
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

/** The devices that sync through the folder: what each last said of itself. */
@Serializable
internal data class DevicesFile(
    override val version: Int,
    val devices: List<SyncedDevice> = emptyList(),
) : SyncFile {
    /** Whether it says anything of a device, so there's something to keep. */
    val holdsAnything: Boolean
        get() = devices.isNotEmpty()

    override val latest: Long?
        get() = devices.maxOfOrNull { it.at }
}

/**
 * The [device] with that sync id, as it said [at] then, which it says again as it syncs once a day
 * has passed: called [name], and the [kind] of device it is, in words ([DeviceKind.word]), so a
 * kind only a newer kendai knows is only not known. One the user forgot on another device is said a
 * moment after it last said itself, with the kind [FORGOTTEN]: an older kendai, knowing no such
 * kind, still lists it, as one whose kind it doesn't know, and keeps it as it is as it writes the
 * file, as it would a field of its own.
 */
@Serializable
internal data class SyncedDevice(
    override val device: String,
    override val at: Long,
    val name: String,
    val kind: String,
) : Stamped {
    /** Whether the user forgot it, so it's listed no more till it says itself again. */
    val forgotten: Boolean
        get() = kind == FORGOTTEN
}

/** The kind a device the user forgot is said to be ([SyncedDevice.forgotten]). */
internal const val FORGOTTEN = "forgotten"

/** What reading a sync file found. */
internal sealed interface Read<out T> {
    data class Fine<T>(val file: T) : Read<T>

    /** A file a newer kendai wrote, which this one can't read safely. */
    data object Newer : Read<Nothing>

    /** A file that isn't a sync file, or is broken, bigger than [LARGEST] or dated too late. */
    data object Broken : Read<Nothing>
}

/**
 * The biggest a sync file can be, in bytes, to write or to read: a book's with some 16,000
 * highlights. One is never held whole, but what it says is, as it's merged, and each change to its
 * book sends it all again.
 */
internal const val LARGEST = 16L * 1024 * 1024

/** How sync files are written: what isn't said is the default, so they're small. */
private val json = Json { ignoreUnknownKeys = true }

/**
 * Writes [file] to [out] as sync writes it, a little at a time. What it holds always comes out the
 * same, so two devices that agree write the same bytes, under the same name ([syncNameOf]).
 */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> writeTo(out: OutputStream, serializer: KSerializer<T>, file: T) =
    json.encodeToStream(serializer, file, out)

/** The devices' [file] as sync writes it, as text, to keep with sync's settings. */
internal fun textOf(file: DevicesFile): String = json.encodeToString(DevicesFile.serializer(), file)

/** The devices' file [text] says, as [textOf] made it. */
internal fun devicesIn(text: String): DevicesFile =
    json.decodeFromString(DevicesFile.serializer(), text)

/** How big [file] is as sync writes it, and the hash its name has, found without holding it. */
internal fun <T> measureOf(serializer: KSerializer<T>, file: T): Measure =
    Measuring().also { writeTo(it, serializer, file) }.measured()

/** A sync file's [size], in bytes, and the [hash] of its bytes its name has ([syncNameOf]). */
internal data class Measure(val size: Long, val hash: String)

/** What's written to it, measured, and let go. */
private class Measuring : OutputStream() {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var size = 0L

    override fun write(byte: Int) {
        digest.update(byte.toByte())
        size++
    }

    override fun write(bytes: ByteArray, at: Int, length: Int) {
        digest.update(bytes, at, length)
        size += length
    }

    /** What's been written, measured: once, as that starts the hash over. */
    fun measured() =
        Measure(size, digest.digest().joinToString("") { "%02x".format(it) }.take(HASH_LENGTH))
}

/**
 * What the file in [source] says, as a sync file of this kendai's version or an older one, no
 * bigger than [LARGEST], with nothing in it dated past [LATEST_STAMP]. It's read a little at a time
 * straight into what it holds, never held whole, nor as a tree of all of it, which takes far more.
 */
internal fun <T : SyncFile> readOf(serializer: KSerializer<T>, source: Source): Read<T> {
    if (source.size > LARGEST) return Read.Broken
    val file = decodedFrom(source, serializer)
    // One this kendai can't read may be a newer kendai's, which says so.
    val version = file?.version ?: decodedFrom(source, Versioned.serializer())?.version
    return when {
        version == null -> Read.Broken
        version > SYNC_VERSION -> Read.Newer
        file == null || (file.latest ?: 0) > LATEST_STAMP -> Read.Broken
        else -> Read.Fine(file)
    }
}

/** What [source] holds, as [strategy] reads it, or null if it isn't that. */
@OptIn(ExperimentalSerializationApi::class)
private fun <T> decodedFrom(source: Source, strategy: DeserializationStrategy<T>): T? =
    try {
        source.inputStream().buffered(bufferFor(source.size)).use {
            json.decodeFromStream(strategy, it)
        }
    } catch (_: IllegalArgumentException) {
        // What JSON that isn't a sync file throws, a SerializationException among them.
        null
    }

/**
 * How much of a sync file [size] bytes big to read or write at a time: all of it, up to a megabyte,
 * so it takes as few goes as can be, as each may cross the network.
 */
internal fun bufferFor(size: Long): Int = size.coerceIn(1, CHUNK_BYTES).toInt()

private const val CHUNK_BYTES = 1024L * 1024

/** A sync file's version alone, read past everything else in it. */
@Serializable private data class Versioned(val version: Int)

/** What a sync file's name says of it: whose it is, by its [key], and what it holds, by [hash]. */
internal data class SyncName(val key: String, val hash: String)

/** The key of the groups' file; each book's is its fingerprint. */
internal const val GROUPS = "groups"

/** The key of the devices' file. */
internal const val DEVICES = "devices"

/** How many hex digits of what a file holds its name has: enough that two never share one. */
private const val HASH_LENGTH = 16

/**
 * The name of the file of [key] whose bytes have [hash] ([measureOf]): `<key>.<hash>.json`, the
 * hash the first hex digits of their SHA-256.
 */
internal fun syncNameOf(key: String, hash: String): String = "$key.$hash.json"

/**
 * What the file called [name] is, if it's a sync file: a book's, by its fingerprint, the groups' or
 * the devices'. Kendai 0.30 knew no devices' file, so it leaves one alone.
 */
internal fun syncNameIn(name: String): SyncName? =
    SYNC_NAME.matchEntire(name)?.let { SyncName(it.groupValues[1], it.groupValues[2]) }

/** Whether [key] is a book's fingerprint, as kendai makes them, which can name a sync file. */
internal fun isFingerprint(key: String): Boolean = FINGERPRINT.matches(key)

private const val FINGERPRINT_PATTERN = "[0-9a-f]{32}"

private val FINGERPRINT = Regex(FINGERPRINT_PATTERN)

private val SYNC_NAME =
    Regex("""($FINGERPRINT_PATTERN|$GROUPS|$DEVICES)\.([0-9a-f]{$HASH_LENGTH})\.json""")
