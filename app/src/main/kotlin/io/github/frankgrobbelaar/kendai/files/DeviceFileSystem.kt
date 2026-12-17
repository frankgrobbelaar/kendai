package io.github.frankgrobbelaar.kendai.files

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.name
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The device's own storage, read with `java.nio` under All files access. */
class DeviceFileSystem(private val io: CoroutineDispatcher = Dispatchers.IO) : FileSystem {

    override suspend fun list(path: String): List<Entry> =
        withContext(io) {
            mapErrors(path) {
                Files.newDirectoryStream(Paths.get(path)).use { children ->
                    // A big folder takes a while: stop as soon as nobody wants the listing.
                    children.mapNotNull { child ->
                        ensureActive()
                        entryOf(child)
                    }
                }
            }
        }

    override suspend fun open(path: String): Source =
        withContext(io) { mapErrors(path) { FileSource(File(path)) } }

    override suspend fun find(path: String): Entry? =
        withContext(io) { mapErrors(path) { entryOf(Paths.get(path)) } }

    override suspend fun create(path: String): Sink =
        openOn(io) {
            writing(path) {
                val channel =
                    FileChannel.open(
                        Paths.get(path),
                        StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE,
                    )
                DeviceSink(channel, path)
            }
        }

    override suspend fun makeFolder(path: String) {
        withContext(io) { writing(path) { Files.createDirectory(Paths.get(path)) } }
    }

    override suspend fun rename(from: String, to: String): Boolean =
        withContext(io) {
            writing(from) {
                val source = Paths.get(from)
                val target = Paths.get(to)
                // A file that isn't there says so, whatever's at [to], as a server's does.
                if (!Files.exists(source, LinkOption.NOFOLLOW_LINKS)) {
                    throw FileSystemException.NotFound(from)
                }
                // Only a move that may replace what's there is done in one step, so it's looked
                // for first, as java.nio does for a move that mustn't replace.
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw FileSystemException.Unwritable(
                        to,
                        FileSystemException.Unwritable.Why.NameTaken,
                    )
                }
                try {
                    Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
                    true
                } catch (_: AtomicMoveNotSupportedException) {
                    // On another volume, as the SD card is from the device's own storage.
                    false
                }
            }
        }

    override suspend fun delete(path: String) =
        withContext(io) { writing(path) { Files.delete(Paths.get(path)) } }

    /** The entry for [path]; null for one that's gone, as a file deleted mid-listing is. */
    private fun entryOf(path: Path): Entry? =
        try {
            val attributes =
                Files.readAttributes(
                    path,
                    BasicFileAttributes::class.java,
                    LinkOption.NOFOLLOW_LINKS,
                )
            Entry(
                name = path.name,
                path = path.invariantSeparatorsPathString,
                isFolder = attributes.isDirectory,
                size = if (attributes.isDirectory) 0 else attributes.size(),
                modified = attributes.lastModifiedTime().toMillis(),
            )
        } catch (_: NoSuchFileException) {
            null
        }

    private inline fun <T> mapErrors(path: String, block: () -> T): T =
        try {
            block()
        } catch (_: AccessDeniedException) {
            throw FileSystemException.AccessDenied(path)
        } catch (_: NoSuchFileException) {
            throw FileSystemException.NotFound(path)
        } catch (e: NotDirectoryException) {
            throw FileSystemException.Unreadable(path, e)
        } catch (e: DirectoryIteratorException) {
            // A listing that fails part-way, as when an SD card is taken out mid-walk.
            throw FileSystemException.Unreadable(path, e)
        } catch (e: IOException) {
            throw FileSystemException.Unreadable(path, e)
        } catch (_: SecurityException) {
            throw FileSystemException.AccessDenied(path)
        }
}

/** A new file on the device, written through [channel]. */
private class DeviceSink(private val channel: FileChannel, private val path: String) : Sink {
    override fun write(from: ByteArray, at: Int, length: Int) =
        writing(path) {
            val bytes = ByteBuffer.wrap(from, at, length)
            while (bytes.hasRemaining()) channel.write(bytes)
        }

    override fun finish() =
        writing(path) {
            // On the disk before it's said to be whole, so a crash can't leave half a book.
            channel.force(true)
            channel.close()
        }

    override fun close() {
        try {
            channel.close()
        } catch (_: IOException) {
            // Let go of all the same: what was written stays as it is.
        }
    }
}

/** Runs [block], which changes the file at [path], turning java.nio's failures into kendai's. */
private inline fun <T> writing(path: String, block: () -> T): T =
    try {
        block()
    } catch (_: FileAlreadyExistsException) {
        throw FileSystemException.Unwritable(path, FileSystemException.Unwritable.Why.NameTaken)
    } catch (_: AccessDeniedException) {
        throw FileSystemException.AccessDenied(path)
    } catch (_: NoSuchFileException) {
        throw FileSystemException.NotFound(path)
    } catch (e: IOException) {
        throw FileSystemException.Unwritable(path, whyNotWritten(e), e)
    } catch (_: SecurityException) {
        throw FileSystemException.AccessDenied(path)
    }

/** Why [e] says a file couldn't be written: the storage full or read-only, as Android says. */
internal fun whyNotWritten(e: IOException): FileSystemException.Unwritable.Why {
    val said = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.toList()
    fun says(vararg words: String) = said.any { message -> words.any { it in message } }
    return when {
        says("ENOSPC", "No space left") -> FileSystemException.Unwritable.Why.NoSpace
        says("EROFS", "Read-only file system") -> FileSystemException.Unwritable.Why.ReadOnly
        else -> FileSystemException.Unwritable.Why.Other
    }
}
