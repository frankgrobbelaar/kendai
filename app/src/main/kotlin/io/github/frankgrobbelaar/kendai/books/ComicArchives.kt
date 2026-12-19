package io.github.frankgrobbelaar.kendai.books

import android.os.ParcelFileDescriptor
import android.system.OsConstants
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException

/** Opens a comic's archive, whatever its name says it is: ZIPs are often called CBR. */
internal object ComicArchives {
    /**
     * Opens [file], keeping what's read from an archive that can only be read front to back in
     * [cache], which is first read through, saying how far it's got ([listed]), as each picture's
     * shape is read. Throws an IOException if it isn't an archive or can't be read, and stops with
     * a CancellationException once it's no longer [wanted].
     */
    fun open(
        file: File,
        cache: File,
        listed: (Float) -> Unit = {},
        wanted: () -> Boolean,
    ): ComicArchive =
        when (Container.of(file)) {
            Container.Zip ->
                try {
                    ZipComicArchive(file, wanted)
                } catch (_: IllegalArgumentException) {
                    // Java reads a ZIP's names as UTF-8, and old ones made on Windows often
                    // aren't; libarchive reads them whatever they are.
                    LibarchiveComic.open(file, cache, listed, wanted)
                } catch (_: ZipException) {
                    // Android refuses a ZIP with names such as "../page.jpg", or pictures packed
                    // in ways Java can't unpack; libarchive reads them, and kendai never unpacks a
                    // file by its name.
                    LibarchiveComic.open(file, cache, listed, wanted)
                }
            Container.Rar,
            Container.SevenZip,
            Container.Tar -> LibarchiveComic.open(file, cache, listed, wanted)
            Container.Pdf,
            null -> throw IOException("${file.name} isn't a comic's archive")
        }
}

/**
 * A CBZ: a ZIP, whose pictures can be read in any order. Each one's shape is read from its header
 * as it opens, while it's [wanted].
 */
internal class ZipComicArchive(file: File, wanted: () -> Boolean = { true }) : ComicArchive {
    private val zip = ZipFile(file)
    private val turns = Mutex()
    private var closed = false

    private val entries: List<ZipEntry>
    private val extras: List<ZipEntry>
    override val pictures: List<String>
    override val comicInfo: ByteArray?
    override val shapes: List<Float?>

    init {
        var listed = false
        try {
            val files = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val byName = files.associateBy { it.name }
            pictures = comicPagesOf(byName.keys.toList())
            entries = pictures.map { byName.getValue(it) }
            extras = files.filter { isComicExtra(it.name) }
            // Android 13 and older list files packed in ways Java can't unpack, such as BZip2, and
            // only fail reading them; libarchive reads them.
            (entries + extras)
                .find { it.method != ZipEntry.STORED && it.method != ZipEntry.DEFLATED }
                ?.let {
                    throw ZipException("${file.name} packs ${it.name} in a way Java can't read")
                }
            comicInfo =
                files
                    .find { isComicInfo(it.name) && it.size in 1..MAX_INFO_BYTES }
                    ?.let { read(it, MAX_INFO_BYTES.toInt()) }
            shapes = entries.map { entry ->
                if (!wanted()) throw CancellationException("${file.name} was left")
                shapeOf(entry)
            }
            listed = true
        } finally {
            if (!listed) zip.close()
        }
    }

    override suspend fun bytes(index: Int): ByteArray? = turns.withLock {
        if (closed) null
        else withContext(Dispatchers.IO) { read(entries[index], MAX_PICTURE_BYTES) }
    }

    override suspend fun eachExtra(each: (path: String, copy: (OutputStream) -> Unit) -> Unit) =
        turns.withLock {
            if (closed) throw IOException("The comic was closed")
            withContext(Dispatchers.IO) {
                for (extra in extras) {
                    each(extra.name) { to -> zip.getInputStream(extra).use { it.copyTo(to) } }
                }
            }
        }

    /** The shape of [entry]'s picture, from its header; null if it can't be read. */
    private fun shapeOf(entry: ZipEntry): Float? =
        try {
            zip.getInputStream(entry).use(Pictures::shapeOf)
        } catch (_: IOException) {
            null
        }

    /** [entry]'s bytes, refusing more than [max] of them, whatever its size says. */
    private fun read(entry: ZipEntry, max: Int): ByteArray =
        zip.getInputStream(entry).use { input ->
            val bytes = input.readUpTo(max + 1, expected = entry.size)
            if (bytes.size > max) throw IOException("${entry.name} is too big")
            bytes
        }

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            turns.withLock {
                closed = true
                zip.close()
            }
        }
    }
}

/**
 * A comic in an archive libarchive reads, such as RAR, 7z or tar. These can only be read front to
 * back, and in a solid archive reaching a picture means unpacking every one before it. So the
 * archive stays open where it got to, the pictures near the one asked for are kept in [cache] on
 * the way past, and only going back to one that isn't kept starts again from the beginning. In an
 * archive whose pictures aren't stored in their pages' order, as when they're numbered without
 * zeros in front (page1, page10, page100, page11…), the pages near one can be anywhere in it, so
 * every picture passed is kept, until they take [mostKept] bytes, when those farthest from the one
 * asked for go first: a comic smaller than that is read through once, however its pages are turned.
 */
internal class LibarchiveComic
private constructor(
    /** The archive's name, for saying what went wrong. */
    private val name: String,
    private val cache: File,
    override val pictures: List<String>,
    /** Where each picture is in the archive, counting its entries from 0. */
    private val positions: IntArray,
    override val shapes: List<Float?>,
    override val comicInfo: ByteArray?,
    /** The most bytes of pictures kept out of order. */
    private val mostKept: Long,
    /** What it holds open while it's open, if anything: its file. */
    private val held: AutoCloseable?,
    /** Opens the archive at its start. */
    private val reading: () -> ArchiveEntries,
) : ComicArchive {
    private val turns = Mutex()
    private var closed = false

    /** The picture at each position in the archive. */
    private val pictureAt = positions.withIndex().associate { (picture, at) -> at to picture }

    /** Whether the pictures are stored in their pages' order, as most archives' are. */
    private val inOrder = (1 until positions.size).all { positions[it - 1] < positions[it] }

    /** The open archive, where it got to; null until a picture's read, or after an error. */
    private var reader: ArchiveEntries? = null

    /** Pictures that couldn't be kept on the way past; they're read when they're asked for. */
    private val unkept = mutableSetOf<Int>()

    /** The bytes of each picture kept, by its index, and of them all. */
    private val keptSizes = mutableMapOf<Int, Long>()
    private var keptBytes = 0L

    override suspend fun bytes(index: Int): ByteArray? = turns.withLock {
        if (closed) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val kept = keptFile(index)
                if (!kept.exists()) readOnTo(index)
                forgetFarFrom(index)
                kept.readBytes()
            }
        }
    }

    /** Reads on to picture [index], keeping it and those near it on the way past. */
    private suspend fun readOnTo(index: Int) {
        val target = positions[index]
        val open = reader?.takeIf { it.read <= target } ?: restart()
        val near = if (inOrder) index - NEAR..index + NEAR else pictures.indices
        try {
            while (open.read <= target) {
                currentCoroutineContext().ensureActive()
                if (!open.next()) throw IOException("$name ended before ${pictures[index]}")
                val picture = pictureAt[open.read - 1] ?: continue
                if (picture == index) {
                    keep(open, picture)
                } else if (picture in near && picture !in unkept && !keptFile(picture).exists()) {
                    keepNear(open, picture, index)
                }
            }
        } catch (e: IOException) {
            // libarchive can't go on after an error, so the next picture asked for starts again.
            forgetReader()
            throw e
        }
    }

    private fun keep(open: ArchiveEntries, picture: Int) {
        val part = File(cache, "$picture.part")
        try {
            part.outputStream().use { open.copyTo(it, MAX_PICTURE_BYTES) }
            if (!part.renameTo(keptFile(picture))) {
                throw IOException("Couldn't keep picture $picture")
            }
            val bytes = keptFile(picture).length()
            keptSizes.put(picture, bytes)?.let { keptBytes -= it }
            keptBytes += bytes
        } finally {
            part.delete()
        }
    }

    /**
     * Keeps [picture], which is only near [index], the one asked for, if it's worth keeping. One
     * that's too big or damaged is left behind, so it doesn't stop the one asked for; it fails when
     * it's asked for itself.
     */
    private fun keepNear(open: ArchiveEntries, picture: Int, index: Int) {
        if (open.size !in 1..MAX_PICTURE_BYTES || !worthKeeping(picture, open.size, index)) return
        try {
            keep(open, picture)
        } catch (_: IOException) {
            unkept += picture
        }
        forgetFarFrom(index)
    }

    /**
     * Whether [picture], of [size] bytes, passed on the way to [index], is worth keeping: in order,
     * any near it is; out of order, one there's room for, or one nearer [index] than one kept,
     * which goes to make room.
     */
    private fun worthKeeping(picture: Int, size: Long, index: Int): Boolean =
        inOrder ||
            keptBytes + size <= mostKept ||
            keptSizes.keys.any { it != index && abs(it - index) > abs(picture - index) }

    /**
     * Deletes the kept pictures far from [index], so a long comic doesn't fill the phone: in order,
     * those more than [NEAR] away; out of order, the farthest, while they take more than [mostKept]
     * bytes.
     */
    private fun forgetFarFrom(index: Int) {
        if (inOrder) {
            keptSizes.keys.filter { it !in index - NEAR..index + NEAR }.forEach(::forget)
            return
        }
        while (keptBytes > mostKept) {
            forget(keptSizes.keys.filter { it != index }.maxByOrNull { abs(it - index) } ?: return)
        }
    }

    private fun forget(picture: Int) {
        keptFile(picture).delete()
        keptSizes.remove(picture)?.let { keptBytes -= it }
    }

    private fun restart(): ArchiveEntries {
        forgetReader()
        return reading().also { reader = it }
    }

    private fun forgetReader() {
        // Forgotten first: libarchive frees an archive even when freeing it fails.
        val open = reader
        reader = null
        open?.close()
    }

    private fun keptFile(picture: Int) = File(cache, picture.toString())

    override suspend fun eachExtra(each: (path: String, copy: (OutputStream) -> Unit) -> Unit) =
        turns.withLock {
            if (closed) throw IOException("The comic was closed")
            withContext(Dispatchers.IO) {
                reading().use { reader ->
                    while (reader.next()) {
                        ensureActive()
                        val path = reader.name
                        if (reader.isFile && isComicExtra(path)) {
                            each(path) { to -> reader.copyTo(to, max = Int.MAX_VALUE) }
                        }
                    }
                }
            }
        }

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            turns.withLock {
                closed = true
                forgetReader()
                held?.close()
                cache.deleteRecursively()
            }
        }
    }

    companion object {
        /** How many pictures either side of the one asked for are kept. */
        private const val NEAR = 8

        /** The most bytes of pictures kept from an archive stored out of order: 100 MB. */
        private const val MOST_KEPT_BYTES = 100L * 1024 * 1024

        /** The most times listing an archive says how far it's got: once a percent. */
        private const val SAID = 100

        /**
         * Lists [file]'s pictures, reading each one's shape from its header, and reads its
         * ComicInfo.xml, going through it once. In a big solid archive that takes a while, so it
         * says how far it's got as it goes ([listed]), and stops once the comic is no longer
         * [wanted].
         */
        fun open(
            file: File,
            cache: File,
            listed: (Float) -> Unit,
            wanted: () -> Boolean,
        ): LibarchiveComic {
            val held = HeldFile(file)
            var opened = false
            try {
                return of(file.name, file.length(), cache, listed, wanted, held = held) {
                        held.reader()
                    }
                    .also { opened = true }
            } finally {
                if (!opened) held.close()
            }
        }

        /**
         * As [open], for the archive called [name], [size] bytes long, that [reading] opens at its
         * start, keeping no more than [mostKept] bytes of its pictures if they're out of order.
         */
        internal fun of(
            name: String,
            size: Long,
            cache: File,
            listed: (Float) -> Unit,
            wanted: () -> Boolean,
            mostKept: Long = MOST_KEPT_BYTES,
            held: AutoCloseable? = null,
            reading: () -> ArchiveEntries,
        ): LibarchiveComic {
            if (!cache.mkdirs() && !cache.isDirectory) throw IOException("Can't make $cache")
            val contents =
                try {
                    Contents.of(name, size, listed, wanted, shapes = true, reading)
                } catch (_: IOException) {
                    // A picture too damaged to read its header can leave libarchive unable to go
                    // on, so the archive is listed again without reading any.
                    Contents.of(name, size, {}, wanted, shapes = false, reading)
                }
            val pictures = comicPagesOf(contents.positions.keys.toList())
            return LibarchiveComic(
                name = name,
                cache = cache,
                pictures = pictures,
                positions = IntArray(pictures.size) { contents.positions.getValue(pictures[it]) },
                shapes = pictures.map { contents.shapes[it] },
                comicInfo = contents.comicInfo,
                mostKept = mostKept,
                held = held,
                reading = reading,
            )
        }
    }

    /**
     * What an archive holds, by the path of each file: where it is, counting the archive's entries
     * from 0, a picture's shape, and the comic's ComicInfo.xml.
     */
    private class Contents(
        val positions: Map<String, Int>,
        val shapes: Map<String, Float?>,
        val comicInfo: ByteArray?,
    ) {
        companion object {
            /**
             * Goes through the archive called [name], [size] bytes long, that [reading] opens, as
             * [LibarchiveComic.of] says, reading each picture's header for its shape if [shapes].
             */
            fun of(
                name: String,
                size: Long,
                listed: (Float) -> Unit,
                wanted: () -> Boolean,
                shapes: Boolean,
                reading: () -> ArchiveEntries,
            ): Contents {
                val positionOf = mutableMapOf<String, Int>()
                val shapeOf = mutableMapOf<String, Float?>()
                var comicInfo: ByteArray? = null
                var said = 0
                reading().use { reader ->
                    while (reader.next()) {
                        if (!wanted()) throw CancellationException("$name was left")
                        // From the second entry on, as a 7z's list of its entries is at its end,
                        // and read with its first.
                        val far = (reader.position * SAID / size.coerceAtLeast(1)).toInt()
                        if (reader.read > 1 && far > said) {
                            said = far.coerceAtMost(SAID)
                            listed(said / SAID.toFloat())
                        }
                        if (!reader.isFile) continue
                        val path = reader.name
                        val first = positionOf.putIfAbsent(path, reader.read - 1) == null
                        if (shapes && first && isComicPage(path)) {
                            shapeOf[path] = Pictures.shapeOf(reader.stream())
                        }
                        if (isComicInfo(path) && reader.size in 1..MAX_INFO_BYTES) {
                            val info = ByteArrayOutputStream()
                            reader.copyTo(info, MAX_INFO_BYTES.toInt())
                            comicInfo = info.toByteArray()
                        }
                    }
                }
                return Contents(positionOf, shapeOf, comicInfo)
            }
        }
    }
}

/**
 * [file], held open while a comic read from it is, so libarchive, which opens the archive again to
 * go back, opens it through what's held, even once the file's gone from its folder, as a copy
 * fetched from a server may go from the cache, which Android clears when it's short of room.
 */
private class HeldFile(private val file: File) : AutoCloseable {
    private val held = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

    /** The archive, opened at its start. */
    fun reader(): Libarchive.Reader =
        try {
            Libarchive.Reader(File("/proc/self/fd/${held.fd}"))
        } catch (_: ArchiveException) {
            // By its name, should the phone not open what's held again.
            Libarchive.Reader(file)
        }

    override fun close() = held.close()
}

/** The most of a ComicInfo.xml kendai reads: far more than one ever holds. */
private const val MAX_INFO_BYTES = 1024L * 1024

/** An archive read front to back, one entry after another, as libarchive reads one. */
internal interface ArchiveEntries : AutoCloseable {
    /** How many entries [next] has moved on to: the current one is `read - 1`. */
    val read: Int

    /** How far into the archive's file it's read, in bytes. */
    val position: Long

    /** The current entry's path inside the archive. */
    val name: String

    val isFile: Boolean

    /** The current entry's size, as its header gives it; 0 if it doesn't. */
    val size: Long

    /** Moves on to the archive's next entry; false at its end. */
    fun next(): Boolean

    /** Copies the current entry's contents to [to], refusing more than [max] bytes of them. */
    fun copyTo(to: OutputStream, max: Int)

    /** The current entry's contents, to read as far as needed, till [next] moves on. */
    fun stream(): InputStream
}

/** libarchive, reading an archive front to back. */
internal object Libarchive {
    /**
     * An archive open for reading, one entry after another. Not safe to share between threads: its
     * owner takes turns with it.
     */
    class Reader private constructor(private val feed: Feed?) : ArchiveEntries {
        /** Opens [file] on the device. */
        constructor(file: File) : this(feed = null) {
            open { Archive.readOpenFileName(it, file.path.toByteArray(), BLOCK_SIZE) }
        }

        private val archive = Archive.readNew()
        private var entry = 0L

        override var read = 0
            private set

        // Where libarchive's reads of the file itself have got to, its last filter's.
        override val position: Long
            get() = Archive.filterBytes(archive, -1)

        init {
            if (feed != null) open(feed::attach)
        }

        private fun open(opening: (Long) -> Unit) {
            var opened = false
            try {
                Archive.setCharset(archive, UTF_8)
                Archive.readSupportFilterAll(archive)
                Archive.readSupportFormatAll(archive)
                opening(archive)
                opened = true
            } finally {
                if (!opened) Archive.free(archive)
            }
        }

        override fun next(): Boolean {
            entry = Archive.readNextHeader(archive)
            if (entry == 0L) return false
            read++
            return true
        }

        override val name: String
            get() =
                ArchiveEntry.pathnameUtf8(entry)
                    ?: ArchiveEntry.pathname(entry)?.toString(Charsets.ISO_8859_1).orEmpty()

        override val isFile: Boolean
            get() = ArchiveEntry.filetype(entry) == ArchiveEntry.AE_IFREG

        override val size: Long
            get() = ArchiveEntry.size(entry)

        override fun copyTo(to: OutputStream, max: Int) {
            val buffer = ByteBuffer.allocate(CHUNK)
            var copied = 0
            while (true) {
                buffer.clear()
                Archive.readData(archive, buffer)
                val count = buffer.position()
                if (count == 0) return
                copied += count
                if (copied > max) throw IOException("An entry of more than $max bytes")
                to.write(buffer.array(), 0, count)
            }
        }

        override fun stream(): InputStream =
            object : InputStream() {
                // Empty until it's first read into.
                private val chunk = ByteBuffer.allocate(CHUNK).apply { limit(0) }

                override fun read(): Int {
                    val one = ByteArray(1)
                    return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE
                }

                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    if (length == 0) return 0
                    if (!chunk.hasRemaining()) {
                        chunk.clear()
                        Archive.readData(archive, chunk)
                        chunk.flip()
                        if (!chunk.hasRemaining()) return -1
                    }
                    val count = minOf(length, chunk.remaining())
                    chunk.get(bytes, offset, count)
                    return count
                }
            }

        override fun close() = Archive.free(archive)

        companion object {
            private val UTF_8 = "UTF-8".toByteArray()
            private const val BYTE = 0xFF
            private const val BLOCK_SIZE = 64L * 1024
            private const val CHUNK = 64 * 1024

            /**
             * Opens the archive [source] reads: a file on the device by its name, as libarchive
             * reads fastest, and any other through callbacks, seeking past what isn't asked for.
             */
            fun of(source: Source): Reader =
                if (source is FileSource) Reader(source.file) else Reader(Feed(source))
        }
    }

    /**
     * [source] fed to libarchive from wherever it seeks or skips to: a little at first, as an
     * archive's headers are small and far apart, and more as reads run on through an entry.
     */
    internal class Feed(private val source: Source) :
        Archive.ReadCallback<Source>, Archive.SeekCallback<Source>, Archive.SkipCallback<Source> {
        private val bytes = ByteArray(MOST)
        private val block = ByteBuffer.allocateDirect(MOST)
        private var position = 0L
        private var length = LEAST

        fun attach(archive: Long) {
            Archive.readSetReadCallback(archive, this)
            Archive.readSetSeekCallback(archive, this)
            Archive.readSetSkipCallback(archive, this)
            Archive.readSetCallbackData(archive, source)
            Archive.readOpen1(archive)
        }

        override fun onRead(archive: Long, data: Source): ByteBuffer {
            val read = failing { source.read(position, bytes, 0, length) }
            length = minOf(length * 2, MOST)
            block.clear()
            if (read > 0) {
                block.put(bytes, 0, read)
                position += read
            }
            block.flip()
            return block
        }

        override fun onSeek(archive: Long, data: Source, offset: Long, whence: Int): Long {
            val to =
                when (whence) {
                    OsConstants.SEEK_SET -> offset
                    OsConstants.SEEK_CUR -> position + offset
                    OsConstants.SEEK_END -> source.size + offset
                    else -> throw ArchiveException(Archive.ERRNO_FATAL, "No such seek: $whence")
                }
            if (to != position) length = LEAST
            position = to
            return position
        }

        override fun onSkip(archive: Long, data: Source, request: Long): Long {
            val skipped = request.coerceIn(0, (source.size - position).coerceAtLeast(0))
            if (skipped > 0) length = LEAST
            position += skipped
            return skipped
        }

        /** Runs [read], saying a failure as libarchive's, which it passes on as the reader's. */
        private inline fun <T> failing(read: () -> T): T =
            try {
                read()
            } catch (e: IOException) {
                throw ArchiveException(Archive.ERRNO_FATAL, "Couldn't read the archive", e)
            } catch (expected: RuntimeException) {
                // A library's own failure, or a bug, would go out through libarchive's native code,
                // which only passes its own on.
                throw ArchiveException(Archive.ERRNO_FATAL, "Couldn't read the archive", expected)
            }

        private companion object {
            const val LEAST = 16 * 1024
            const val MOST = 64 * 1024
        }
    }
}
