package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * Books on servers, fetched to be read: each copied whole into kendai's own storage, out of other
 * apps' reach, and kept there by its fingerprint, so it opens again at once, whether its server can
 * be reached or not, while the library knows its file by that fingerprint. A copy is written to a
 * partial file and takes its name only once it's whole, so a partial file never opens; one left by
 * a run of kendai that was stopped while fetching is cleared at the next start ([clearLeftovers]).
 * The copies stay within [cap], the least recently opened going first to make room for a new one,
 * never one that's open.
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
) {
    /** This run of kendai's partial files start with it, so those of earlier runs can go. */
    private val run = UUID.randomUUID().toString()
    private val partials = AtomicInteger()

    /**
     * The copies open, each with how many times it's open. Held while the copies themselves change,
     * so none is dropped as it's opened.
     */
    private val open = mutableMapOf<File, Int>()

    /** The copy of the book with [fingerprint], opened, if one is kept. */
    suspend fun kept(fingerprint: String): FetchedCopy? =
        withContext(io) {
            synchronized(open) {
                File(folder, fingerprint)
                    .listFiles()
                    ?.maxByOrNull { it.lastModified() }
                    ?.let { opened(it, fingerprint) }
            }
        }

    /**
     * Fetches the book at [location] into a copy of its own, telling [progress] how many of its
     * bytes have come of how many it has: none once it's found, then as they come. A connection
     * lost on the way is made again, and the fetch carries on from where it got to, for as long as
     * each new connection gets somewhere. It stops with a CancellationException once whatever asked
     * stops waiting, leaving nothing behind; a copy that's whole is kept and opened even then, so
     * it can be closed again.
     *
     * It fails with the server's own [io.github.frankgrobbelaar.kendai.files.FileSystemException]
     * if the file can't be opened, [ConnectionLost] if the connection kept dropping, [NoRoom] if
     * there's no room for it on the phone, and an [IOException] if the server couldn't read it.
     */
    suspend fun fetch(
        location: String,
        progress: (done: Long, size: Long) -> Unit = { _, _ -> },
    ): FetchedCopy {
        val asking = currentCoroutineContext().job
        return withContext(NonCancellable) {
            withContext(io) {
                val partial = File(folder, "$run-${partials.incrementAndGet()}$PARTIAL")
                try {
                    Fetch(location, files.open(location), wanted = { asking.isActive }).use {
                        it.into(partial, progress)
                    }
                    keep(partial, fitted(nameOf(location)))
                } finally {
                    // Gone already once it's kept.
                    partial.delete()
                }
            }
        }
    }

    /**
     * Deletes the partial files earlier runs of kendai left, stopped while fetching, and the folder
     * of a copy that was dropped, if it's left empty.
     */
    suspend fun clearLeftovers() =
        withContext(io) {
            synchronized(open) {
                folder.listFiles().orEmpty().forEach { file ->
                    // A folder is deleted only if it's empty.
                    if (file.isDirectory || !file.name.startsWith(run)) file.delete()
                }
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
            opened(copy, fingerprint)
        }
    }

    /** Opens [copy], of the book with [fingerprint]: it's the most recently opened now. */
    private fun opened(copy: File, fingerprint: String): FetchedCopy {
        open.merge(copy, 1, Int::plus)
        // When it was last opened, the order copies go in to make room: one that can't be told
        // goes a little sooner.
        copy.setLastModified(clock())
        return FetchedCopy(copy, fingerprint) { closed(copy) }
    }

    private fun closed(copy: File) {
        synchronized(open) {
            val left = open[copy]?.minus(1) ?: return
            if (left > 0) open[copy] = left else open -= copy
        }
    }

    /**
     * Drops the least recently opened copies, never one that's open, until [size] more bytes fit
     * within the cap, as far as they can, counting the copies on their way.
     */
    private fun makeRoom(size: Long) {
        synchronized(open) {
            val (folders, partials) = folder.listFiles().orEmpty().partition { it.isDirectory }
            val copies = folders.flatMap { it.listFiles().orEmpty().asList() }
            var held = copies.sumOf { it.length() } + partials.sumOf { it.length() }
            val dropped = copies.filterNot { it in open }.sortedBy { it.lastModified() }.iterator()
            while (held + size > cap && dropped.hasNext()) {
                val copy = dropped.next()
                held -= copy.length()
                copy.delete()
                // Its folder too, once it's empty.
                copy.parentFile?.delete()
            }
        }
    }

    /**
     * One fetch of the file at [location], read through [source], while it's [wanted]: where it's
     * got to, and on which connection. A connection lost is made again, until two in a row get
     * nowhere.
     */
    private inner class Fetch(
        private val location: String,
        private var source: Source,
        private val wanted: () -> Boolean,
    ) : Closeable {
        private val size = source.size
        private var done = 0L

        /** The file read through from where the fetch got to, on the connection it's on. */
        private var input = source.inputStream()

        /** How many connections in a row were lost without getting anywhere. */
        private var lostInARow = 0

        /**
         * Copies the file into [partial], telling [progress] how far it's got. It's as long as the
         * file from the start, so it counts toward the cap, and its bytes are on the disk before
         * it's done.
         */
        suspend fun into(partial: File, progress: (done: Long, size: Long) -> Unit) {
            // Called off as the file opened: nothing's dropped to make room for it.
            checkWanted()
            makeRoom(size)
            folder.mkdirs()
            RandomAccessFile(partial, "rw").use { out ->
                writing {
                    // Allocating nothing is an error.
                    if (size > 0) allocate(out.fd, size)
                    out.setLength(size)
                }
                progress(done, size)
                val buffer = ByteArray(minOf(CHUNK.toLong(), size).toInt())
                while (done < size) {
                    checkWanted()
                    val read = next(buffer)
                    write(out, buffer, read)
                    done += read
                    progress(done, size)
                }
                writing { out.fd.sync() }
            }
        }

        /**
         * Reads the next bytes into [buffer]: how many. A connection lost meanwhile is made again,
         * to read them on.
         */
        private suspend fun next(buffer: ByteArray): Int {
            while (true) {
                val read =
                    try {
                        input.read(buffer, 0, minOf(buffer.size.toLong(), size - done).toInt())
                    } catch (e: ConnectionLost) {
                        reconnect(e)
                        continue
                    }
                if (read <= 0) throw EOFException("$location ended at byte $done of $size")
                lostInARow = 0
                return read
            }
        }

        /** Opens the file again on a new connection, the last one [lost]; or gives up. */
        private suspend fun reconnect(lost: ConnectionLost) {
            closeLost()
            if (++lostInARow > RECONNECTS) throw lost
            checkWanted()
            source = files.open(location)
            if (source.size != size) throw IOException("$location changed while it was fetched")
            input = source.inputStream(done)
        }

        private fun checkWanted() {
            if (!wanted()) throw CancellationException("Nothing's waiting for $location")
        }

        private fun write(out: RandomAccessFile, buffer: ByteArray, count: Int) = writing {
            out.write(buffer, 0, count)
        }

        /** Writes to the phone: a write that fails is out of room, as good as always. */
        private inline fun writing(block: () -> Unit) {
            try {
                block()
            } catch (e: IOException) {
                throw NoRoom(size, e)
            }
        }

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

        const val PARTIAL = ".partial"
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

/** There's no room on the phone for a book of [size] bytes, even with older copies dropped. */
class NoRoom(val size: Long, cause: Throwable? = null) :
    IOException("No room for $size bytes", cause)

/** The most bytes a file's name can take on Android's file systems. */
private const val NAME_BYTES = 255

/** The longest extension a name keeps as it's cut: a book's, such as ".epub", is short. */
private const val EXTENSION_CHARS = 16

/**
 * [name], cut to the bytes a file's name can take, keeping its extension and every character whole:
 * a book's copy is named as its file is, and names on servers can be longer.
 */
internal fun fitted(name: String): String {
    if (name.toByteArray().size <= NAME_BYTES) return name
    val dot = name.lastIndexOf('.')
    val tail = if (dot > 0 && name.length - dot <= EXTENSION_CHARS) name.substring(dot) else ""
    val head = name.dropLast(tail.length)
    var room = NAME_BYTES - tail.toByteArray().size
    val stem = StringBuilder()
    var at = 0
    while (at < head.length) {
        val point = head.codePointAt(at)
        room -= String(Character.toChars(point)).toByteArray().size
        if (room < 0) break
        stem.appendCodePoint(point)
        at += Character.charCount(point)
    }
    return stem.toString() + tail
}
