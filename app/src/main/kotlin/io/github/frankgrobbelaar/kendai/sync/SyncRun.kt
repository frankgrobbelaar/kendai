package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.bytesAt
import kotlinx.serialization.KSerializer

/** The folder kendai keeps its sync files in, inside the one the user picked. */
internal const val KENDAI_FOLDER = "kendai"

/**
 * What a sync found that it couldn't take as it is: files it couldn't read or replace, and ones a
 * newer kendai wrote; and whether it found changes dated more than a day [ahead] of this device's
 * clock.
 */
data class SyncReport(val unreadable: Int = 0, val newer: Int = 0, val ahead: Boolean = false)

/**
 * One sync with the sync folder at [folder], through [files]: each book's file and the groups'
 * compared with what this device, [me], holds, and where either changed since the last sync, what
 * they say together kept here and written there.
 *
 * Each file's name says what it holds ([syncNameOf]), so a listing alone shows what's changed, a
 * file is never written over, and two devices writing at once leave two files, which the next sync
 * takes together. A file is only taken away once what it held is in another.
 *
 * Changes are taken as they're dated, however far ahead, as a change made here is dated after what
 * it replaces, whatever this device's clock says. One dated more than a day after [now], by that
 * clock, is said, as a clock somewhere is wrong.
 */
internal class SyncRun(
    private val files: FileSystem,
    folder: String,
    private val local: LocalData,
    private val records: SyncFilesDao,
    private val me: String,
    now: Long,
) {
    private val kendai = "$folder/$KENDAI_FOLDER"
    private val dayFromNow = now + DAY
    private var unreadable = 0
    private var newer = 0
    private var ahead = false

    /** Syncs, failing with a [FileSystemException] if the folder couldn't be reached or changed. */
    suspend fun run(): SyncReport {
        val entries = entriesThere()
        // What a sync cut short here left, which no other device writes.
        entries.filter { it.name.endsWith(".$me$PART") }.forEach { deleteThere(it.name) }
        val there =
            entries
                .filter { it.size <= LARGEST }
                .mapNotNull { entry -> syncNameIn(entry.name)?.let { it.key to entry.name } }
                .groupBy({ it.first }, { it.second })
        unreadable += entries.count { it.size > LARGEST && syncNameIn(it.name) != null }
        val known = records.all().associateBy { it.key }
        sync(GROUPS, local.groups(), there[GROUPS].orEmpty(), known[GROUPS], Groups)
        val books = (there.keys + known.keys + local.books().filter(::isFingerprint)) - GROUPS
        for (some in books.sorted().chunked(CHUNK)) {
            val here = local.booksOf(some)
            for (book in some) {
                sync(book, here[book], there[book].orEmpty(), known[book], Books)
            }
        }
        return SyncReport(unreadable, newer, ahead)
    }

    /** The files in the kendai folder, which is made if it isn't there. */
    private suspend fun entriesThere(): List<Entry> =
        try {
            files.list(kendai)
        } catch (_: FileSystemException.NotFound) {
            try {
                files.makeFolder(kendai)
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
        if (isAhead(here)) ahead = true
        val hereHash = here?.let { hashOf(bytesOf(kind.serializer, it)) }
        if (known != null && there.toSet() == setOf(known.file) && hereHash == known.hash) return
        val read = there.mapNotNull { name -> readThere(name, kind.serializer)?.let { name to it } }
        newer += read.count { it.second == Read.Newer }
        unreadable += read.count { it.second == Read.Broken }
        val fine = read.mapNotNull { (name, file) ->
            if (file is Read.Fine) name to file.file else null
        }
        val taken = fine.map { (_, file) -> kind.fromElsewhere(file, me) }
        val merged = kind.merged(key, listOfNotNull(here) + taken)
        if (isAhead(merged)) ahead = true
        if (!kind.holdsAnything(merged)) return
        kind.keep(local, merged)
        val bytes = bytesOf(kind.serializer, merged)
        val kept = fine.firstOrNull { it.second == merged }?.first ?: write(key, bytes)
        fine.map { it.first }.filter { it != kept }.forEach { deleteThere(it) }
        records.keep(SyncFileEntity(key, kept, hashOf(bytes)))
    }

    /**
     * Whether [file] holds a change dated more than a day ahead of this device's clock: a clock is
     * wrong somewhere, this device's or another's.
     */
    private fun isAhead(file: SyncFile?): Boolean = (file?.latest ?: 0) > dayFromNow

    /**
     * What the file called [name] says, or null if it's gone, taken by another device. One the
     * server won't let kendai read is as broken, so the rest are still taken.
     */
    private suspend fun <T : SyncFile> readThere(
        name: String,
        serializer: KSerializer<T>,
    ): Read<T>? =
        try {
            files.open("$kendai/$name").use { readOf(serializer, it.bytesAt(0, LARGEST)) }
        } catch (_: FileSystemException.NotFound) {
            null
        } catch (_: FileSystemException.AccessDenied) {
            Read.Broken
        } catch (_: FileSystemException.Unreadable) {
            Read.Broken
        }

    /**
     * Writes [bytes] as the file of [key] that holds them, under a name of its own first, so a file
     * there is always whole: its name, which may have been there already, as another device that
     * made the same of it wrote it.
     */
    private suspend fun write(key: String, bytes: ByteArray): String {
        val name = syncNameOf(key, bytes)
        val part = "$kendai/.$name.$me$PART"
        files.create(part).use { sink ->
            sink.write(bytes, 0, bytes.size)
            sink.finish()
        }
        try {
            check(files.rename(part, "$kendai/$name")) { "$part and $name are on one volume" }
        } catch (e: FileSystemException.Unwritable) {
            if (e.why != FileSystemException.Unwritable.Why.NameTaken) throw e
            deleteThere(part.substringAfterLast('/'))
        }
        return name
    }

    /**
     * Takes the file called [name] away, unless another device has already. One the server won't
     * let kendai take away is left, and counted, as what it holds is in another now; a folder that
     * can only be read stops the sync.
     */
    private suspend fun deleteThere(name: String) {
        try {
            files.delete("$kendai/$name")
        } catch (_: FileSystemException.NotFound) {
            // Another device took what it held into its own file first.
        } catch (_: FileSystemException.AccessDenied) {
            unreadable++
        } catch (e: FileSystemException.Unwritable) {
            if (e.why == FileSystemException.Unwritable.Why.ReadOnly) throw e
            unreadable++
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

    private companion object {
        /** How a file being written is named, after the name it'll have and this device's id. */
        const val PART = ".part"

        /** How many books' files are compared at a time, to keep what's held of them small. */
        const val CHUNK = 200

        /**
         * The biggest a sync file is read, well within what reading it takes in memory: anything
         * bigger isn't one, as a book's file with thousands of highlights is a fraction of that.
         */
        const val LARGEST = 4 * 1024 * 1024

        /** How far ahead of this device's clock a change is dated before it's said, in ms. */
        const val DAY = 24L * 60 * 60 * 1000
    }
}
