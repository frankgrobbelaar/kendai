package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.cutToBytes
import io.github.frankgrobbelaar.kendai.files.extensionOf
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.readFully
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Books on servers, fetched to be read or downloaded to keep offline: each copied whole into
 * kendai's own storage, out of other apps' reach, and kept there by its fingerprint, so it opens
 * again at once, whether its server can be reached or not, while the library knows its file by that
 * fingerprint. A copy is written to a partial file and takes its name only once it's whole, so a
 * partial file never opens; one left by a run of kendai that was stopped while fetching is carried
 * on from by the next fetch of its file, or else cleared at the next start ([clearLeftovers]), and
 * goes first when room's needed. The copies stay within [cap], the least recently opened going
 * first to make room for a new one, never one that's open or was handed to another app in the last
 * day ([handedOver]). [onBusy] is told as a book starts on its way to be opened, so kendai is kept
 * going until it's come ([opening]), and its notification's Cancel calls it off ([cancel]).
 */
class FetchedBooks(
    private val folder: File,
    private val files: FileSystem,
    /**
     * Sets aside [size] bytes on the phone for the file open at [fd], as Android's StorageManager
     * does, clearing other apps' cached files if it must; fails with an IOException if there isn't
     * room.
     */
    private val allocate: (fd: FileDescriptor, size: Long) -> Unit,
    private val cap: Long = CAP,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onBusy: () -> Unit = {},
    /**
     * The copy of the book with a fingerprint fetched to be read, opened, if the cache has one: a
     * book downloaded to keep is copied from it, rather than from its server once more.
     */
    private val cached: suspend (fingerprint: String) -> FetchedCopy? = { null },
) {
    /** This run of kendai's partial files start with it, so those of earlier runs can go. */
    private val run = UUID.randomUUID().toString()
    private val partials = AtomicInteger()

    /**
     * The copies open, each with how many times it's open. Held while the copies themselves change,
     * so none is dropped as it's opened.
     */
    private val open = mutableMapOf<File, Int>()

    /**
     * The fingerprints of the copies removed while they were open, as for a moment as they're
     * shared or their download ends: each is deleted once it's closed. Held as [open] is.
     */
    private val removing = mutableSetOf<String>()

    /** Where a copy removed while it was open is deleted, off the thread it's closed on. */
    private val background = CoroutineScope(SupervisorJob() + io)

    private val keptNow = MutableStateFlow(emptySet<String>())

    private val openingNow = MutableStateFlow(emptyList<Opening>())

    /** The books on their way to be opened called off from their notification, by their ids. */
    private val calledOff = ConcurrentHashMap.newKeySet<Int>()

    /**
     * The partial files the fetches under way write to, so no two write the same, and neither
     * [clearLeftovers] nor [makeRoom] takes one away. A set safe to change without holding [open],
     * as a fetch changes it on the thread it's asked on, often the main one, where waiting on
     * [open], held across the disk's work, would hold the screen up.
     */
    private val fetching = ConcurrentHashMap.newKeySet<File>()

    /**
     * The downloads under way, by the partial files they write to, so one let go of while it waited
     * on its server ends before another writes the same file.
     */
    private val downloads = ConcurrentHashMap<File, Job>()

    /** The books on their way to be opened ([fetch]), and how far each has got. */
    val opening: StateFlow<List<Opening>> = openingNow.asStateFlow()

    /**
     * The fingerprints of the books with a copy kept, as they change, from when [clearLeftovers]
     * has found those kept before.
     */
    val fingerprints: StateFlow<Set<String>> = keptNow.asStateFlow()

    /**
     * The copy of the book with [fingerprint], opened, if one is kept and isn't being removed: the
     * one fetched last, or given the [name] of the file it's to be of, one with its extension, as
     * twins byte for byte under other extensions, such as a ZIP and a CBZ, each open as what its
     * name says it is. Null if there's none, so the file's fetched under its own name.
     */
    suspend fun kept(fingerprint: String, name: String? = null): FetchedCopy? =
        withContext(io) {
            requireFingerprint(fingerprint)
            synchronized(open) {
                val kept = File(folder, fingerprint)
                // Being removed, in this run or one Android ended first.
                if (fingerprint in removing || File(kept, REMOVED).exists())
                    return@synchronized null
                copiesIn(kept)
                    .filter { name == null || sameExtension(it.name, name) }
                    .maxByOrNull { it.lastModified() }
                    ?.let { opened(it, fingerprint) }
            }
        }

    /**
     * Whether the server's file at [location] was written again since [copy] was kept of it, at the
     * same size, which a look, going by size and date, doesn't notice if its date was kept too:
     * told by the samples its fingerprint reads. False if it can't be told, as with the server out
     * of reach, and if its size changed, as a look sees to that.
     */
    suspend fun rewritten(location: String, copy: FetchedCopy): Boolean =
        withContext(io) {
            try {
                val now = files.find(location)
                now != null &&
                    now.size == copy.file.length() &&
                    files.open(location).use { Fingerprint.of(it) } != copy.fingerprint
            } catch (_: FileSystemException) {
                false
            } catch (_: IOException) {
                false
            }
        }

    /**
     * Marks the copy of the book with [fingerprint], if one is kept, as handed to another app just
     * now. The app may read it a while later, as one sent several files reads them one at a time,
     * or a viewer turned on its side opens it again, so for a day it isn't dropped to make room.
     */
    suspend fun handedOver(fingerprint: String) =
        withContext(io) {
            requireFingerprint(fingerprint)
            synchronized(open) {
                val kept = File(folder, fingerprint)
                if (copiesIn(kept).isEmpty()) return@synchronized
                stamp(File(kept, HANDED))
            }
        }

    /**
     * Fetches the book at [location] into a copy of its own, telling [progress] how many of its
     * bytes have come of how many it has: none once it's found, then as they come. A connection
     * lost on the way is made again, and the fetch carries on from where it got to, for as long as
     * each new connection gets somewhere. It stops with a CancellationException once whatever asked
     * stops waiting, leaving nothing behind; a copy that's whole is kept and opened even then, so
     * it can be closed again. Called off from its notification ([cancel]), it stops the same way,
     * with [CalledOff], while whatever asked still waits. One Android ends, with kendai, is carried
     * on by the next fetch of the file, from what it had safely written, if the server's file is
     * still as long and changed at the same time; otherwise it starts again. One carried on that
     * doesn't end as the book the library knows, by its fingerprint, [known], began as another
     * file, changed since at the same size and time, so it starts once more from the start.
     *
     * It fails with the server's own [io.github.frankgrobbelaar.kendai.files.FileSystemException]
     * if the file can't be opened, [ConnectionLost] if the connection kept dropping, [NoRoom] if
     * there's no room for it on the phone, and an [IOException] if the server couldn't read it.
     */
    suspend fun fetch(
        location: String,
        known: String? = null,
        progress: (done: Long, size: Long) -> Unit = { _, _ -> },
    ): FetchedCopy {
        val number = partials.incrementAndGet()
        val partial = partialFor(location, number)
        openingNow.update { it + Opening(number, nameOf(location)) }
        onBusy()
        try {
            val told = { done: Long, size: Long ->
                openingNow.update { all ->
                    all.map { if (it.id == number) it.copy(done = done, size = size) else it }
                }
                progress(done, size)
            }
            val (from, synced) = carryOn(location, partial)
            val asking = currentCoroutineContext().job
            val copy =
                copy(location, partial, from, told, synced, known, record = recordOf(partial)) {
                    asking.isActive && number !in calledOff
                }
            // Called off as it came, after it last looked: kept for the next time, but not handed.
            if (number in calledOff) {
                copy.close()
                throw CalledOff(location)
            }
            return copy
        } catch (e: CancellationException) {
            // Called off from its notification, while whatever asked still waits.
            val asked = e !is CalledOff && number in calledOff && currentCoroutineContext().isActive
            throw if (asked) CalledOff(location, e) else e
        } finally {
            fetching -= partial
            calledOff -= number
            openingNow.update { all -> all.filterNot { it.id == number } }
        }
    }

    /**
     * The partial file the [number]th fetch, of [location], writes to: one named after its
     * location, which a fetch Android ended may have left, to carry on from; or, while another
     * fetch of it is under way, one of this run's own.
     */
    private fun partialFor(location: String, number: Int): File {
        val named = File(folder, "${UUID.nameUUIDFromBytes(location.toByteArray())}$PARTIAL")
        // Taken as it's added, so two fetches of it at once can't both take it.
        if (fetching.add(named)) return named
        return File(folder, "$run-$number$PARTIAL").also { fetching += it }
    }

    /**
     * Where a fetch of [location] into [partial] starts, and what it's told as more of it is safely
     * written: from what a fetch Android ended had safely written into it, if the server's file is
     * still as long and changed at the same time, as the record beside it ([SYNCED]) says; or else
     * the start. The server's asked for the file's size and time only then, or once [SYNC_EVERY]
     * bytes have come, as the first record's kept, as most books come sooner, and never as a fetch
     * stops, as on a link that's gone the answer would be long coming. A partial of this run's own
     * starts at the start, and keeps no record.
     */
    private suspend fun carryOn(
        location: String,
        partial: File,
    ): Pair<Long, suspend (Long) -> Unit> {
        if (partial.name.startsWith(run)) return 0L to {}
        val record = recordOf(partial)
        val held = withContext(io) { heldIn(record) }
        val found = if (held != null) files.find(location) else null
        val from =
            held
                ?.takeIf { found != null && it.size == found.size && it.modified == found.modified }
                ?.synced
        // Starting again, what it had is no longer safely written.
        if (from == null) withContext(io) { record.delete() }
        var file = found
        var asked = found != null
        return (from ?: 0) to
            { synced ->
                if (!asked && synced >= SYNC_EVERY) {
                    asked = true
                    file = findOrNull(location)
                }
                file?.let { keepRecord(record, Held(it.size, it.modified, synced)) }
            }
    }

    /** The server's file at [location], or null if it can't say just now. */
    private suspend fun findOrNull(location: String): Entry? =
        try {
            files.find(location)
        } catch (_: FileSystemException) {
            null
        }

    /**
     * The record of what's safely written into a fetch's or download's [partial] file, beside it.
     */
    private fun recordOf(partial: File) = File("${partial.path}$SYNCED")

    /** What [record] says its partial file holds, or null if there's none, or it can't be read. */
    private fun heldIn(record: File): Held? =
        try {
            val numbers = record.readText().split(' ').mapNotNull(String::toLongOrNull)
            numbers
                .takeIf { it.size == HELD_NUMBERS }
                ?.let { (size, modified, synced) ->
                    Held(size, modified, synced)
                }
        } catch (_: IOException) {
            null
        }

    /** Writes [held] into [record], for a fetch Android ends to carry on from. */
    private fun keepRecord(record: File, held: Held) {
        try {
            record.writeText("${held.size} ${held.modified} ${held.synced}")
        } catch (_: IOException) {
            // A fetch Android ends starts again instead.
        }
    }

    /**
     * What a fetch's partial file holds: [synced] bytes safely written of the server's file, of
     * [size] bytes changed at [modified].
     */
    private data class Held(val size: Long, val modified: Long, val synced: Long)

    /**
     * Calls off the book on its way to be opened with [id], as its notification's Cancel does: its
     * fetch stops, leaving nothing behind, as if whatever asked had stopped waiting.
     */
    fun cancel(id: Int) {
        if (openingNow.value.any { it.id == id }) calledOff += id
    }

    /**
     * A book on its way to be opened, by its file's [name], with [done] of its [size] bytes come.
     */
    data class Opening(val id: Int, val name: String, val done: Long = 0, val size: Long = 0)

    /**
     * The fetch of the book at [location] was called off from its notification ([cancel]), as it
     * stopped for the [cause] given, if it hadn't come already: what waits for it does as its own
     * Cancel would.
     */
    class CalledOff(location: String, cause: Throwable? = null) :
        CancellationException("Fetching $location was called off") {
        init {
            initCause(cause)
        }
    }

    /**
     * Downloads the book at [location] to keep, as [fetch] does, into [partial], whoever's file
     * that is, carrying on from its first [from] bytes if they're of the server's file as it is
     * now, as the record kept beside [partial] says ([carriedOn]): a download paused, or broken
     * off, picks up where it was. One carried on that doesn't end as the book with [fingerprint]
     * began as another file, changed since at the same size, so it starts once more from the start.
     * [synced] is told how many bytes are safely on the disk, every few megabytes and as it stops,
     * for a download carried on later to start from. A download that stops part-way leaves
     * [partial] as it is. A book fetched to be read already is copied from the cache's copy
     * ([cached]) instead, while the server's file is still the one the library last found, of
     * [size] bytes changed at [modified], or while it's out of reach.
     *
     * It's done in the background while whatever asked waits for it, so whatever asked can stop
     * waiting at once, as a job paused or cancelled does, even on a link that's gone bad, where a
     * server can take until its timeout to answer. The download, let go of, stops as soon as the
     * server answers, closing what it opened, and doesn't keep the book even if that answer was its
     * last bytes: they're left whole in [partial], [synced] told so, for one carried on to keep.
     * One carried on into the same [partial] waits for it to stop first.
     */
    // Deferred.getCompleted, for a copy kept as whatever asked stopped waiting.
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun download(
        location: String,
        partial: File,
        from: Long,
        fingerprint: String,
        size: Long = 0,
        modified: Long = 0,
        progress: (done: Long, size: Long) -> Unit = { _, _ -> },
        synced: (Long) -> Unit = {},
    ): FetchedCopy {
        // One let go of may still be waiting on its server, and both would write [partial].
        downloads[partial]?.join()
        val asking = currentCoroutineContext().job
        val work = background.async {
            // Open while it's copied, so the cache doesn't drop it to make room meanwhile.
            cachedFor(location, fingerprint, size, modified).use { there ->
                val (start, kept) = carriedOn(location, partial, from, cached = there != null)
                val record = recordOf(partial)
                copy(
                        location,
                        partial,
                        start,
                        progress,
                        { bytes ->
                            kept(bytes)
                            synced(bytes)
                        },
                        fingerprint,
                        there?.file,
                        record,
                        onlyWanted = true,
                    ) {
                        asking.isActive
                    }
                    .also { withContext(io) { record.delete() } }
            }
        }
        downloads[partial] = work
        work.invokeOnCompletion { downloads.remove(partial, work) }
        return try {
            work.await()
        } catch (e: CancellationException) {
            // Kept just as whatever asked stopped waiting: closed, as nothing else will close it.
            work.invokeOnCompletion { cause -> if (cause == null) work.getCompleted().close() }
            throw e
        }
    }

    /**
     * Keeps [file], a book just saved on a server at [location], as that book's copy, moved here,
     * so it opens without being fetched back. One that can't be moved here is left where it is.
     */
    suspend fun keepSaved(file: File, location: String) {
        withContext(io) {
            makeRoom(file.length())
            keep(file, fitted(nameOf(location))).close()
        }
    }

    /**
     * Where a download of [location] into [partial] carries on from, and what it's told as more of
     * it is safely written, as a fetch's [carryOn] is: its first [from] bytes, if the record beside
     * it says they're of the server's file as it is now, as long and changed at the same time; or
     * else the start, as bytes of a file rewritten since at the same size, where no fingerprint
     * looks, would make a book of two. A server out of reach fails the download as it is, keeping
     * the record for later, but for a book coming whole from the cache's copy ([cached]) meanwhile,
     * of which no record's kept.
     */
    private suspend fun carriedOn(
        location: String,
        partial: File,
        from: Long,
        cached: Boolean,
    ): Pair<Long, suspend (Long) -> Unit> {
        val record = recordOf(partial)
        val held = withContext(io) { heldIn(record) }
        val found =
            try {
                files.find(location)
            } catch (e: FileSystemException) {
                if (!cached) throw e
                null
            }
        val same =
            held != null &&
                found != null &&
                held.size == found.size &&
                held.modified == found.modified
        // Starting again, what it had is no longer safely written.
        if (!same) withContext(io) { record.delete() }
        return (if (same) from else 0) to
            { synced ->
                found?.let { keepRecord(record, Held(it.size, it.modified, synced)) }
            }
    }

    /**
     * The cache's copy of the book with [fingerprint], opened, if it has one and the server's file
     * at [location] is still the one the library last found, of [size] bytes changed at [modified]:
     * one changed since is copied from the server as it is now. While the server's out of reach,
     * the cache's copy is as good as it gets. One that's gone, or any other trouble asking for the
     * file, fails the download as it would without the cache's copy, so nothing is kept from it.
     */
    private suspend fun cachedFor(
        location: String,
        fingerprint: String,
        size: Long,
        modified: Long,
    ): FetchedCopy? {
        val there = cached(fingerprint) ?: return null
        val current =
            try {
                files.find(location).let {
                    it != null && it.size == size && it.modified == modified
                }
            } catch (e: FileSystemException) {
                failureOf(e) == FetchFailure.OutOfReach
            }
        if (!current) there.close()
        return there.takeIf { current }
    }

    /**
     * Copies the book at [location] into [partial], from [from] on if that's still the file's, and
     * keeps it, while whatever asked waits; once more from the start if it carried on and didn't
     * end as the book with [fingerprint], its [record] of what's safely in [partial] going first. A
     * fetch's partial, with its record, goes as it stops, but waits for Try again to carry on from
     * it if it fails with a record to carry on from. It's read from [cachedCopy], the book's copy
     * in the cache, if there's one. It's all done before whatever asked hears of it, so a copy kept
     * is always handed over, to be closed. It stops as soon as it isn't [wanted] any more, and
     * [progress] isn't told after that; a copy that's whole by then is kept all the same, but for
     * one kept [onlyWanted], which is left whole in [partial], [synced] told so, to carry on from.
     */
    private suspend fun copy(
        location: String,
        partial: File,
        from: Long,
        progress: (done: Long, size: Long) -> Unit,
        synced: suspend (Long) -> Unit,
        fingerprint: String? = null,
        cachedCopy: File? = null,
        record: File? = null,
        onlyWanted: Boolean = false,
        wanted: () -> Boolean,
    ): FetchedCopy {
        val told = { done: Long, size: Long -> if (wanted()) progress(done, size) }
        return withContext(NonCancellable) {
            withContext(io) {
                var kept = false
                try {
                    val (copy, start) =
                        copyOnce(
                            location,
                            partial,
                            from,
                            wanted,
                            told,
                            synced,
                            cachedCopy,
                            onlyWanted,
                        )
                    if (start == 0L || fingerprint == null || copy.fingerprint == fingerprint) {
                            copy
                        } else {
                            // What it carried on from was the file before it changed.
                            copy.close()
                            remove(copy.fingerprint)
                            record?.delete()
                            copyOnce(
                                    location,
                                    partial,
                                    0,
                                    wanted,
                                    told,
                                    synced,
                                    cachedCopy,
                                    onlyWanted,
                                )
                                .first
                        }
                        .also { kept = true }
                } finally {
                    // A fetch's is gone already once it's kept, and its record goes with it; one
                    // stopped starts again; one that failed waits for Try again, if it has a record
                    // of what's safely written. A download's waits to carry on, with its record.
                    val waits = onlyWanted || !kept && wanted() && record?.isFile == true
                    if (record != null && !waits) {
                        partial.delete()
                        record.delete()
                    }
                }
            }
        }
    }

    /**
     * Copies the book at [location] into [partial] once, from [from] on if that's still the file's,
     * as far as the bytes before it tell ([Fetch.into]), and keeps it: the copy, and where it
     * started. It's read from [cachedCopy], if there's one that still opens, rather than from its
     * server. One kept [onlyWanted] isn't kept once it isn't [wanted], even whole.
     */
    private suspend fun copyOnce(
        location: String,
        partial: File,
        from: Long,
        wanted: () -> Boolean,
        progress: (done: Long, size: Long) -> Unit,
        synced: suspend (Long) -> Unit,
        cachedCopy: File?,
        onlyWanted: Boolean,
    ): Pair<FetchedCopy, Long> {
        val fromCache = cachedCopy?.let(::sourceOrNull)
        val source = fromCache ?: files.open(location)
        val size = source.size
        val fetch = Fetch(location, source, wanted)
        // No server's asked for a copy from the cache's, so any trouble is the phone's.
        val start =
            if (fromCache == null) fetch.use { it.into(partial, from, progress, synced) }
            else onPhone(size) { fetch.use { it.into(partial, from, progress, synced) } }
        if (onlyWanted && !wanted()) {
            // Let go of as its last bytes came: they're all on the disk, to carry on from.
            synced(size)
            throw CancellationException("Nothing's waiting for $location")
        }
        return onPhone(size) { keep(partial, fitted(nameOf(location))) } to start
    }

    /**
     * Deletes the partial files earlier runs of kendai left, stopped while fetching, but those with
     * a record of what's safely in them to carry on from, the folder of a copy that was dropped, if
     * it's left without one, and the copies being removed as kendai was ended, before they were
     * closed.
     */
    suspend fun clearLeftovers() =
        withContext(io) {
            synchronized(open) {
                folder.listFiles().orEmpty().forEach { file ->
                    when {
                        // A folder holding no copy may still hold its stamp. One whose copy is
                        // open, as a reader opened as kendai started, goes once it's closed.
                        file.isDirectory ->
                            if (
                                open.keys.none { it.parentFile == file } &&
                                    (copiesIn(file).isEmpty() || File(file, REMOVED).exists())
                            ) {
                                file.deleteRecursively()
                            }
                        !underWay(file) && !carriesOn(file) -> file.delete()
                    }
                }
                val kept =
                    folder
                        .listFiles()
                        .orEmpty()
                        .filter { it.isDirectory && !File(it, REMOVED).exists() }
                        .map { it.name }
                keptNow.update { it + kept }
            }
        }

    /**
     * Deletes the copy kept of the book with [fingerprint], if there is one, freeing its room: at
     * once, or, while it's open, as for a moment as it's shared or its download ends, once it's
     * closed, or as kendai next starts, if it's ended first.
     */
    suspend fun remove(fingerprint: String) {
        requireFingerprint(fingerprint)
        withContext(io) {
            synchronized(open) {
                val kept = File(folder, fingerprint)
                if (open.keys.any { it.parentFile == kept }) {
                    removing += fingerprint
                    markRemoved(kept)
                } else {
                    kept.deleteRecursively()
                }
                keptNow.update { it - fingerprint }
            }
        }
    }

    /** Stamps [kept], a book's copies, as being removed, which [clearLeftovers] finishes. */
    private fun markRemoved(kept: File) {
        try {
            File(kept, REMOVED).createNewFile()
        } catch (_: IOException) {
            // No room even for the stamp: the copies go once they're closed, while kendai runs.
        }
    }

    /** Keeps [partial], now whole, as the copy of the book it is, named [name], and opens it. */
    private fun keep(partial: File, name: String): FetchedCopy {
        val fingerprint = Fingerprint.of(partial)
        val copy = File(File(folder, fingerprint), name)
        return synchronized(open) {
            copy.parentFile?.mkdirs()
            Files.move(
                partial.toPath(),
                copy.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            // Dated when it was fetched, by the clock its stamps go by, which opening it leaves.
            copy.setLastModified(clock())
            // Kept again before an old copy that was being removed is closed: it stays.
            removing -= fingerprint
            File(copy.parentFile, REMOVED).delete()
            keptNow.update { it + fingerprint }
            opened(copy, fingerprint)
        }
    }

    /** Opens [copy], of the book with [fingerprint]: it's the most recently opened now. */
    private fun opened(copy: File, fingerprint: String): FetchedCopy {
        open.merge(copy, 1, Int::plus)
        // When it was last opened, the order copies go in to make room, is stamped beside it, not
        // on it: its own date stays, as what's kept by it, such as a guide's index, goes by it.
        stamp(File(copy.parentFile, OPENED))
        return FetchedCopy(copy, fingerprint) { closed(copy) }
    }

    /**
     * Stamps [stamp] with the time now; with no room even for the stamp, its copy only gives up its
     * room sooner.
     */
    private fun stamp(stamp: File) {
        try {
            stamp.createNewFile()
        } catch (_: IOException) {
            return
        }
        stamp.setLastModified(clock())
    }

    /**
     * Closes [copy], deleting its book's copies once none is open, if they're being removed: in the
     * background, as a copy may be closed on the main thread.
     */
    private fun closed(copy: File) {
        val kept =
            synchronized(open) {
                val left = open[copy]?.minus(1) ?: return
                if (left > 0) open[copy] = left else open -= copy
                copy.parentFile?.takeIf(::dueToGo)
            }
        if (kept != null) background.launch { deleteIfDue(kept) }
    }

    /** Deletes [kept], a book's copies, if they're still due to go, not kept again meanwhile. */
    private fun deleteIfDue(kept: File) {
        synchronized(open) {
            if (dueToGo(kept)) {
                removing -= kept.name
                kept.deleteRecursively()
            }
        }
    }

    /** Whether [kept], a book's copies, is being removed and none of them is open. Under [open]. */
    private fun dueToGo(kept: File): Boolean =
        kept.name in removing && open.keys.none { it.parentFile == kept }

    /**
     * Drops the least recently opened copies, never one that's open or was handed to another app in
     * the last day, until [size] more bytes fit within the cap, as far as they can, counting the
     * copies on their way: with only those left, the copies go over the cap for a while.
     */
    private fun makeRoom(size: Long) {
        synchronized(open) {
            val (folders, partials) = folder.listFiles().orEmpty().partition { it.isDirectory }
            val copies = folders.flatMap(::copiesIn)
            var held = copies.sumOf { it.length() } + partials.sumOf { it.length() }
            // What fetches Android ended left goes first, with its record: a book fetched again
            // starts again.
            for (left in partials.filter { it.name.endsWith(PARTIAL) && !underWay(it) }) {
                if (held + size <= cap) break
                held -= left.length()
                left.delete()
                recordOf(left).delete()
            }
            val lately = clock() - HANDED_MILLIS
            val dropped =
                copies
                    .filterNot { it in open || handedSince(it, lately) }
                    .sortedBy { File(it.parentFile, OPENED).lastModified() }
                    .iterator()
            while (held + size > cap && dropped.hasNext()) {
                val copy = dropped.next()
                held -= copy.length()
                copy.delete()
                // Its folder too, with its stamp, once it holds no copy.
                val folder = copy.parentFile ?: continue
                if (copiesIn(folder).isEmpty() && folder.deleteRecursively()) {
                    keptNow.update { it - folder.name }
                }
            }
        }
    }

    /**
     * The copies in a fingerprint's [folder], its stamps aside: one for each name it was fetched
     * by.
     */
    private fun copiesIn(folder: File): List<File> =
        folder.listFiles { file -> file.name !in STAMPS }.orEmpty().asList()

    /** Whether [file] is a fetch's under way: its partial file, or its record. Under [open]. */
    private fun underWay(file: File): Boolean = File(file.path.removeSuffix(SYNCED)) in fetching

    /**
     * Whether [file] is what a fetch Android ended left to carry on from: its partial file, or the
     * record of what's safely in it, each with the other.
     */
    private fun carriesOn(file: File): Boolean {
        val partial = File(file.path.removeSuffix(SYNCED))
        return partial.name.endsWith(PARTIAL) && partial.isFile && recordOf(partial).isFile
    }

    /** Whether [copy] was handed to another app after [since]. */
    private fun handedSince(copy: File, since: Long): Boolean {
        val stamp = File(copy.parentFile, HANDED)
        return stamp.isFile && stamp.lastModified() > since
    }

    /**
     * One fetch of the file at [location], read through [source], while it's [wanted]: where it's
     * got to, and on which connection. A connection lost is made again, until two in a row get
     * nowhere, as what it had is read back to carry on from too.
     */
    private inner class Fetch(
        private val location: String,
        private var source: Source,
        private val wanted: () -> Boolean,
    ) : Closeable {
        private val size = source.size
        private var done = 0L

        /**
         * The file read through from where the fetch got to, on the connection it's on, once it's
         * opened.
         */
        private var input: InputStream? = null

        /** How many connections in a row were lost without getting anywhere. */
        private var lostInARow = 0

        /**
         * Copies the file into [partial], from [from] on if [partial] holds its bytes before that,
         * as far as those just before it tell ([endsAlike]), or else from its start, telling
         * [progress] how far it's got and [synced] how much of it is safely on the disk: where it
         * started. It's as long as the file from the start, so it counts toward the cap, and all
         * its bytes are on the disk before it's done.
         */
        suspend fun into(
            partial: File,
            from: Long,
            progress: (done: Long, size: Long) -> Unit,
            synced: suspend (Long) -> Unit,
        ): Long {
            // Called off as the file opened: nothing's dropped to make room for it.
            checkWanted()
            val carriesOn = from in 1..size && partial.length() == size
            done = if (carriesOn && endsAlike(partial, from)) from else 0
            val start = done
            // One carried on is that long already.
            makeRoom((size - partial.length()).coerceAtLeast(0))
            folder.mkdirs()
            val opened = onPhone(size) { RandomAccessFile(partial, "rw") }
            opened.use { out ->
                onPhone(size) {
                    // Allocating nothing is an error.
                    if (size > 0) allocate(out.fd, size)
                    out.setLength(size)
                    out.seek(done)
                }
                progress(done, size)
                var whole = false
                try {
                    copyRest(out, progress, synced)
                    onPhone(size) { out.fd.sync() }
                    whole = true
                } finally {
                    if (!whole) keepWritten(out, synced)
                }
            }
            return start
        }

        /**
         * Whether the [OVERLAP] bytes before [at] in [partial] are still the file's. A file
         * rewritten since at the same size and time, as some tools and SFTP's whole seconds leave
         * one, mostly isn't, even where no fingerprint looks, so one carried on from there starts
         * again rather than making a book of two.
         */
        private suspend fun endsAlike(partial: File, at: Long): Boolean {
            val length = minOf(OVERLAP.toLong(), at).toInt()
            val there = ByteArray(length)
            reconnecting { source.readFully(at - length, there) }
            val here = ByteArray(length)
            FileSource(partial).use { it.readFully(at - length, here) }
            return there.contentEquals(here)
        }

        private suspend fun copyRest(
            out: RandomAccessFile,
            progress: (done: Long, size: Long) -> Unit,
            synced: suspend (Long) -> Unit,
        ) {
            val buffer = ByteArray(minOf(CHUNK.toLong(), size).toInt())
            var unsynced = 0L
            while (done < size) {
                checkWanted()
                val read = next(buffer)
                write(out, buffer, read)
                done += read
                progress(done, size)
                unsynced += read
                if (unsynced >= SYNC_EVERY) {
                    onPhone(size) { out.fd.sync() }
                    synced(done)
                    unsynced = 0
                }
            }
        }

        /**
         * Syncs what's been written, for a download carried on later to start from, if it can: the
         * trouble that stopped the copy is what's said.
         */
        private suspend fun keepWritten(out: RandomAccessFile, synced: suspend (Long) -> Unit) {
            try {
                out.fd.sync()
                synced(done)
            } catch (_: IOException) {
                // It carries on from what was synced before.
            }
        }

        /** Reads the next bytes into [buffer]: how many. */
        private suspend fun next(buffer: ByteArray): Int {
            val read = reconnecting {
                val stream = input ?: source.inputStream(done).also { input = it }
                stream.read(buffer, 0, minOf(buffer.size.toLong(), size - done).toInt())
            }
            if (read <= 0) throw EOFException("$location ended at byte $done of $size")
            return read
        }

        /**
         * What [read] reads, on the connection the fetch is on, which is made again should it be
         * lost meanwhile, to read it on.
         */
        private suspend fun <T> reconnecting(read: () -> T): T {
            while (true) {
                try {
                    return read().also { lostInARow = 0 }
                } catch (e: ConnectionLost) {
                    reconnect(e)
                }
            }
        }

        /** Opens the file again on a new connection, the last one [lost]; or gives up. */
        private suspend fun reconnect(lost: ConnectionLost) {
            closeLost()
            if (++lostInARow > RECONNECTS) throw lost
            checkWanted()
            source = files.open(location)
            if (source.size != size) throw IOException("$location changed while it was fetched")
            input = null
        }

        private fun checkWanted() {
            if (!wanted()) throw CancellationException("Nothing's waiting for $location")
        }

        private fun write(out: RandomAccessFile, buffer: ByteArray, count: Int) =
            onPhone(size) { out.write(buffer, 0, count) }

        override fun close() = closeLost()

        /**
         * Closes the file. One read to its end, or that failed already, loses nothing if its
         * connection is lost as it closes.
         */
        private fun closeLost() {
            try {
                source.close()
            } catch (_: IOException) {
                // Gone with its connection.
            }
        }
    }

    private companion object {
        /** Room for about ten comics, or hundreds of EPUBs. */
        const val CAP = 1024L * 1024 * 1024

        /** How much is read at once: from an SMB server, as much as smbj asks for at once. */
        const val CHUNK = 1024 * 1024

        /** How many times in a row a lost connection is made again without getting anywhere. */
        const val RECONNECTS = 2

        /** How much is written between syncs: what a download stopped by force fetches again. */
        const val SYNC_EVERY = 16L * 1024 * 1024

        /** How much of what a fetch had is read again from its file as it carries on: 64 KB. */
        const val OVERLAP = 64 * 1024

        const val PARTIAL = ".partial"

        /** Beside a fetch's partial file, the record of what's safely in it. */
        const val SYNCED = ".synced"

        /** How many numbers a record holds: the file's size and time, and the bytes synced. */
        const val HELD_NUMBERS = 3

        /** The stamp in a copy's folder saying when it was last handed to another app. */
        const val HANDED = ".handed"

        /** How long a copy handed to another app is kept for it: a day. */
        const val HANDED_MILLIS = 24L * 60 * 60 * 1000

        /** The stamp in a copy's folder saying it's being removed, once it's closed. */
        const val REMOVED = ".removed"

        /** The stamp in a copy's folder saying when it was last opened. */
        const val OPENED = ".opened"

        /** The stamps in a copy's folder, which aren't copies. */
        val STAMPS = setOf(HANDED, REMOVED, OPENED)
    }
}

/**
 * A book's copy, fetched from its server, at [file]: the book with [fingerprint]. It's open until
 * it's closed, and no copy that's open is dropped to make room.
 */
class FetchedCopy
internal constructor(
    val file: File,
    val fingerprint: String,
    private val onClose: () -> Unit,
) : Closeable {
    private val closed = AtomicBoolean()

    override fun close() {
        if (closed.compareAndSet(false, true)) onClose()
    }
}

/** Whether files called [one] and [other] have the same extension, whatever its case. */
private fun sameExtension(one: String, other: String): Boolean =
    extensionOf(one).equals(extensionOf(other), ignoreCase = true)

/** There's no room on the phone for a book of [size] bytes, even with older copies dropped. */
class NoRoom(val size: Long, cause: Throwable? = null) :
    IOException("No room for $size bytes", cause)

/**
 * Fails unless [fingerprint] is one: anything else, such as nothing at all, would name the copies'
 * own folder, holding partial files still being written, or a folder beside it.
 */
private fun requireFingerprint(fingerprint: String) =
    require(fingerprint.isNotEmpty() && fingerprint.all { it.isLetterOrDigit() }) {
        "Not a fingerprint: $fingerprint"
    }

/**
 * Does [block] on the phone's own storage, for a book of [size] bytes. What fails there is out of
 * room, as good as always, or else the storage failing, which a job stops for as surely: never the
 * server's trouble, or the file's.
 */
private inline fun <T> onPhone(size: Long, block: () -> T): T =
    try {
        block()
    } catch (e: IOException) {
        throw e as? NoRoom ?: NoRoom(size, e)
    }

/**
 * [file] opened to be read, or null if it can't be, as when Android has cleared it from the cache
 * meanwhile.
 */
private fun sourceOrNull(file: File): Source? =
    try {
        FileSource(file)
    } catch (_: IOException) {
        null
    }

/** The most bytes a file's name can take on Android's file systems. */
private const val NAME_BYTES = 255

/** The longest extension a name keeps as it's cut: a book's, such as ".epub", is short. */
private const val EXTENSION_CHARS = 16

/**
 * [name], cut to the bytes a file's name can take, keeping its extension and every character whole
 * ([cutToBytes]): a book's copy is named as its file is, and names on servers can be longer.
 */
internal fun fitted(name: String): String {
    if (name.toByteArray().size <= NAME_BYTES) return name
    val dot = name.lastIndexOf('.')
    val tail = if (dot > 0 && name.length - dot <= EXTENSION_CHARS) name.substring(dot) else ""
    return name.dropLast(tail.length).cutToBytes(NAME_BYTES - tail.toByteArray().size) + tail
}
