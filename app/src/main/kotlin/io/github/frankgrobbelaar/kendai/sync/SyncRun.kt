package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Sink
import java.io.IOException
import java.io.OutputStream
import kotlin.random.Random
import kotlinx.serialization.KSerializer

/** The folder kendai keeps its sync files in, inside the one the user picked. */
internal const val KENDAI_FOLDER = "kendai"

/**
 * What a sync found that it couldn't take as it is: files it couldn't read or replace, ones a newer
 * kendai wrote, books [tooBig] to write, whether the groups are ([groupsTooBig]), and whether
 * changes here are dated past 2100, [tooLate] to write.
 */
data class SyncReport(
    val unreadable: Int = 0,
    val newer: Int = 0,
    val tooBig: Int = 0,
    val tooLate: Boolean = false,
    val groupsTooBig: Boolean = false,
)

/**
 * One sync with the sync folder at [folder], through [files]: each book's file, the groups' and the
 * devices' compared with what this device, [me], holds, and where either changed since the last
 * sync, what they say together kept here and written there.
 *
 * Each file's name says what it holds ([syncNameOf]), so a listing alone shows what's changed, a
 * file is never written over, and two devices writing at once leave two files, which the next sync
 * takes together. A file is only taken away once what it held is in another.
 *
 * Changes are taken as they're dated, however far ahead, as a change made here is dated after what
 * it replaces, whatever this device's clock says. One that comes dated more than a day after [now],
 * by that clock, to a book, the groups or the devices that had none, is noted to say
 * ([broughtAhead]), as a clock somewhere is wrong.
 *
 * The books [open] go first, as their readers wait on what's read elsewhere, then the groups, the
 * other books and last the devices.
 */
internal class SyncRun(
    private val files: FileSystem,
    folder: String,
    private val local: LocalData,
    private val records: SyncFilesDao,
    private val me: String,
    private val now: Long,
    private val broughtAhead: suspend () -> Unit,
    private val open: Set<String> = emptySet(),
    /** Told how far the books have got, as each 200 are taken. */
    private val onProgress: (SyncProgress) -> Unit = {},
) {
    private val kendai = "$folder/$KENDAI_FOLDER"
    private val dayFromNow = now + DAY
    private var unreadable = 0
    private var newer = 0
    private var tooBig = 0
    private var groupsTooBig = false
    private var tooLate = false
    private var booksDone = 0
    private var booksTotal = 0
    /** Whether this sync has noted changes dated far ahead already. */
    private var ahead = false

    /**
     * Syncs, failing with a [FileSystemException] if the folder couldn't be reached or changed, or
     * [ConnectionLost] if the connection was lost as a file was read.
     */
    suspend fun run(): SyncReport {
        val entries = entriesThere()
        // What a sync cut short here left, which no other device writes.
        entries
            .filter { it.name.endsWith(".$me$PART") }
            .forEach { deleteThere(it.name, own = true) }
        val there =
            entries
                .filter { it.size <= LARGEST }
                .mapNotNull { entry -> syncNameIn(entry.name)?.let { it.key to entry.name } }
                .groupBy({ it.first }, { it.second })
        unreadable += entries.count { it.size > LARGEST && syncNameIn(it.name) != null }
        val known = records.all().associateBy { it.key }
        val books =
            there.keys + known.keys + local.books().filter(::isFingerprint) - GROUPS - DEVICES
        booksTotal = books.size
        onProgress(SyncProgress(0, booksTotal))
        val reading = books.filter { it in open }.toSet()
        syncBooks(reading, there, known)
        sync(GROUPS, local.groups(), there[GROUPS].orEmpty(), known[GROUPS], Groups)
        syncBooks(books - reading, there, known)
        // Last, as it's what matters least: a sync cut short has taken the rest first.
        sync(DEVICES, local.devices(now), there[DEVICES].orEmpty(), known[DEVICES], Devices)
        return SyncReport(unreadable, newer, tooBig, tooLate, groupsTooBig)
    }

    /**
     * Syncs [books], in order, 200 at a time: their files [there], by book, and what the last sync
     * kept of each ([known]).
     */
    private suspend fun syncBooks(
        books: Set<String>,
        there: Map<String, List<String>>,
        known: Map<String, SyncFileEntity>,
    ) {
        for (some in books.sorted().chunked(CHUNK)) {
            val here = local.booksOf(some)
            for (book in some) {
                sync(book, here[book], there[book].orEmpty(), known[book], Books)
            }
            booksDone += some.size
            onProgress(SyncProgress(booksDone, booksTotal))
        }
    }

    /** The files in the kendai folder, which is made if it isn't there. */
    private suspend fun entriesThere(): List<Entry> =
        try {
            files.list(kendai)
        } catch (_: FileSystemException.NotFound) {
            try {
                changing(kendai) { files.makeFolder(kendai) }
            } catch (e: FileSystemException.Unwritable) {
                // Another device made it just now: what it's written yet is taken next time.
                if (e.why != FileSystemException.Unwritable.Why.NameTaken) throw e
            }
            emptyList()
        }

    /**
     * Syncs the file with [key]: [here] is what this device holds of it, [there] the names of its
     * files in the folder, and [known] what the last sync made of it.
     */
    private suspend fun <T : SyncFile> sync(
        key: String,
        here: T?,
        there: List<String>,
        known: SyncFileEntity?,
        kind: Kind<T>,
    ) {
        val measured = here?.let { measureOf(kind.serializer, it) }
        if (measured?.hash == known?.hash && there.toSet() == setOfNotNull(known?.file)) {
            // Here and there as the last sync left them: there's nothing to do but say again what
            // can't be written.
            if (here != null && measured != null) writable(key, here, measured)
            return
        }
        val fine = fineThere(there, kind.serializer)
        val taken = fine.values.map { kind.fromElsewhere(it, me) }
        val merged = kind.merged(key, listOfNotNull(here) + taken)
        // Said once, as it comes, as what's changed after it is dated after it, wherever it's made;
        // noted before it's kept, so a sync that then fails doesn't lose it.
        if (!ahead && isAhead(merged) && !isAhead(here)) {
            ahead = true
            broughtAhead()
        }
        if (kind.holdsAnything(merged)) keep(key, merged, fine, kind)
    }

    /**
     * What the files called [names] say, by name, but those that can't be taken as they are, which
     * are counted, and those gone.
     */
    private suspend fun <T : SyncFile> fineThere(
        names: List<String>,
        serializer: KSerializer<T>,
    ): Map<String, T> {
        val read = names.mapNotNull { name -> readThere(name, serializer)?.let { name to it } }
        newer += read.count { it.second == Read.Newer }
        unreadable += read.count { it.second == Read.Broken }
        return read
            .mapNotNull { (name, file) -> (file as? Read.Fine)?.let { name to it.file } }
            .toMap()
    }

    /**
     * Keeps [merged], what's here with what the [fine] files there say, here, and there as the file
     * of [key], in their place. One too big for the folder is kept here alone.
     */
    private suspend fun <T : SyncFile> keep(
        key: String,
        merged: T,
        fine: Map<String, T>,
        kind: Kind<T>,
    ) {
        kind.keep(local, merged)
        val measure = measureOf(kind.serializer, merged)
        if (!writable(key, merged, measure)) {
            // No other device could read it: what's there stays for them, and while neither it nor
            // what's here changes, the next sync has nothing to do but say so again.
            fine.keys.singleOrNull()?.let { records.keep(SyncFileEntity(key, it, measure.hash)) }
            return
        }
        val kept =
            fine.entries.firstOrNull { it.value == merged }?.key
                ?: write(key, measure, kind.serializer, merged)
        (fine.keys - kept).forEach { deleteThere(it) }
        records.keep(SyncFileEntity(key, kept, measure.hash))
    }

    /**
     * Whether [file], the file of [key], [measure] as it would be written, is one every device
     * could read, counting why if it isn't: it's bigger than [LARGEST], or has a change dated past
     * [LATEST_STAMP], which only this device's clock can have made, as a file dated so is never
     * taken.
     */
    private fun writable(key: String, file: SyncFile, measure: Measure): Boolean {
        val big = measure.size > LARGEST
        val late = (file.latest ?: 0) > LATEST_STAMP
        if (big) {
            when (key) {
                GROUPS -> groupsTooBig = true
                // A few bytes a device, so never too big.
                DEVICES -> Unit
                else -> tooBig++
            }
        }
        if (late) tooLate = true
        return !big && !late
    }

    /**
     * Whether [file] holds a change dated more than a day ahead of this device's clock: a clock is
     * wrong somewhere, this device's or another's.
     */
    private fun isAhead(file: SyncFile?): Boolean = (file?.latest ?: 0) > dayFromNow

    /**
     * What the file called [name] says, or null if it's gone, taken by another device. One the
     * server won't let kendai read, or that fails part-way through, as a lock or a disk error makes
     * it, is as broken, so the rest are still taken; a connection lost stops the sync.
     */
    private suspend fun <T : SyncFile> readThere(
        name: String,
        serializer: KSerializer<T>,
    ): Read<T>? =
        try {
            files.open("$kendai/$name").use { readOf(serializer, it) }
        } catch (_: FileSystemException.NotFound) {
            null
        } catch (_: FileSystemException.AccessDenied) {
            Read.Broken
        } catch (_: FileSystemException.Unreadable) {
            Read.Broken
        } catch (e: IOException) {
            if (e is ConnectionLost) throw e
            Read.Broken
        }

    /**
     * Writes [file], which [measure] says how big it is and what its bytes' hash is, as the file of
     * [key], under a name of its own first, so a file there is always whole: its name, which may
     * have been there already, as another device that made the same of it wrote it. The first name
     * is this try's alone, as a server can hold one a try cut short left open for hours, as an SMB
     * server does once a connection drops, so it can't be written again or taken away till then.
     */
    private suspend fun <T> write(
        key: String,
        measure: Measure,
        serializer: KSerializer<T>,
        file: T,
    ): String {
        val name = syncNameOf(key, measure.hash)
        val part = "$kendai/.$name.${Random.nextInt().toUInt().toString(HEX)}.$me$PART"
        changing(part) { files.create(part) }
            .use { sink ->
                val out = SinkStream(sink).buffered(bufferFor(measure.size))
                writeTo(out, serializer, file)
                out.flush()
                sink.finish()
            }
        try {
            val renamed = changing(part) { files.rename(part, "$kendai/$name") }
            check(renamed) { "$part and $name are on one volume" }
        } catch (e: FileSystemException.Unwritable) {
            if (e.why != FileSystemException.Unwritable.Why.NameTaken) throw e
            deleteThere(part.substringAfterLast('/'), own = true)
        }
        return name
    }

    /**
     * Makes or renames [path] in the kendai folder by [change]. The folder could be looked in, so a
     * server that keeps kendai out of changing it lets kendai only read it, as rights on an SMB
     * share or `sftp-server -R` do, though they say it as no access.
     */
    private inline fun <T> changing(path: String, change: () -> T): T =
        try {
            change()
        } catch (e: FileSystemException.AccessDenied) {
            throw FileSystemException.Unwritable(
                path,
                FileSystemException.Unwritable.Why.ReadOnly,
                e,
            )
        }

    /**
     * Takes the file called [name] away, unless another device has already. One the server won't
     * let kendai take away is left, and counted, as what it holds is in another now; but this
     * device's [own] first try at a file, which the server may still hold open, is left for the
     * next sync. A folder that can only be read stops the sync.
     */
    private suspend fun deleteThere(name: String, own: Boolean = false) {
        try {
            files.delete("$kendai/$name")
        } catch (_: FileSystemException.NotFound) {
            // Another device took what it held into its own file first.
        } catch (_: FileSystemException.AccessDenied) {
            if (!own) unreadable++
        } catch (e: FileSystemException.Unwritable) {
            if (e.why == FileSystemException.Unwritable.Why.ReadOnly) throw e
            if (!own) unreadable++
        }
    }

    /** How sync takes one kind of file. */
    private sealed class Kind<T : SyncFile>(val serializer: KSerializer<T>) {
        abstract fun merged(key: String, files: List<T>): T

        abstract fun holdsAnything(file: T): Boolean

        abstract suspend fun keep(local: LocalData, file: T)

        /** What this device, [me], takes from [file], read from the folder. */
        open fun fromElsewhere(file: T, me: String): T = file
    }

    private data object Books : Kind<BookFile>(BookFile.serializer()) {
        override fun merged(key: String, files: List<BookFile>) = mergedBook(key, files)

        override fun holdsAnything(file: BookFile) = file.holdsAnything

        override suspend fun keep(local: LocalData, file: BookFile) = local.keep(file)

        // This device knows best where it left a book: a file's word for it, as an older one
        // or one a clock set back has made newer, never counts.
        override fun fromElsewhere(file: BookFile, me: String) =
            file.copy(places = file.places.filterNot { it.device == me })
    }

    private data object Groups : Kind<GroupsFile>(GroupsFile.serializer()) {
        override fun merged(key: String, files: List<GroupsFile>) = mergedGroups(files)

        override fun holdsAnything(file: GroupsFile) = file.holdsAnything

        override suspend fun keep(local: LocalData, file: GroupsFile) = local.keep(file)
    }

    private data object Devices : Kind<DevicesFile>(DevicesFile.serializer()) {
        override fun merged(key: String, files: List<DevicesFile>) = mergedDevices(files)

        override fun holdsAnything(file: DevicesFile) = file.holdsAnything

        override suspend fun keep(local: LocalData, file: DevicesFile) = local.keep(file)

        // This device alone says what it is, but that another forgot it, which the next sync
        // has it say itself again, as it still syncs.
        override fun fromElsewhere(file: DevicesFile, me: String) =
            file.copy(devices = file.devices.filterNot { it.device == me && !it.forgotten })
    }

    private companion object {
        /**
         * How a file being written is named, after the name it'll have, a try's own number, in
         * hexadecimal ([HEX]), and this device's id.
         */
        const val PART = ".part"
        const val HEX = 16

        /** How many books' files are compared at a time, to keep what's held of them small. */
        const val CHUNK = 200

        /** How far ahead of this device's clock a change is dated before it's said, in ms. */
        const val DAY = 24L * 60 * 60 * 1000
    }
}

/** [sink] as a stream, to write a sync file to ([writeTo]). */
private class SinkStream(private val sink: Sink) : OutputStream() {
    override fun write(byte: Int) = sink.write(byteArrayOf(byte.toByte()), 0, 1)

    override fun write(bytes: ByteArray, at: Int, length: Int) = sink.write(bytes, at, length)
}
