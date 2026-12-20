package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.convert.noSpace
import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.baseOf
import io.github.frankgrobbelaar.kendai.files.extensionOf
import io.github.frankgrobbelaar.kendai.files.freeName
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.random.Random
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Where a job's converted books go. */
sealed interface Saving {
    /**
     * New files in [folder], or next to each original when it's null. One book can have a [name] of
     * its own; otherwise each is named as its original is.
     */
    data class NewFiles(val folder: String? = null, val name: String? = null) : Saving

    /** In place of the originals, each removed only once its new file is whole. */
    data object Replace : Saving
}

/** Why converted books couldn't be saved. */
enum class SaveFailure {
    /** The job isn't waiting to be saved any more. */
    Gone,

    /** That folder can't be written to. */
    NotAllowed,

    /** There's no room left there. */
    NoSpace,

    /** There's a file with that name there already. */
    NameTaken,

    /** That name can't be a file's. */
    BadName,

    /** A book changed after it was converted, so it isn't replaced with its old words. */
    Changed,

    /** The server it goes on didn't answer, or stopped answering. */
    OutOfReach,
}

/** Saving converted books went well, or why it didn't. */
sealed interface SaveOutcome {
    /** The [books] saved. */
    data class Saved(val books: List<SavedBook>) : SaveOutcome {
        /** Where each book was saved. */
        val files: List<String>
            get() = books.map { it.path }
    }

    data class Failed(val why: SaveFailure) : SaveOutcome
}

/**
 * A book saved at [path], a file on the device or a location on a server, known by its
 * [fingerprint]; in place of its original, whose file was at [replaced], written over or gone for
 * one of another name, if it replaced it.
 */
data class SavedBook(val path: String, val fingerprint: String, val replaced: String? = null)

/** Where each book will be saved, or why it can't be. */
internal sealed interface Planned {
    data class Ready(val places: List<String>) : Planned

    data class Failed(val why: SaveFailure) : Planned
}

/** Where a book was saved, or why it couldn't be. */
internal sealed interface Written {
    data class At(val place: String) : Written

    /** Not saved, saying [why]. */
    data class Failed(val why: SaveFailure) : Written
}

/**
 * Where converted books are saved, and saving them there: on the device, or on a server through
 * [files], as a server's book is saved next to it or in its place.
 */
internal class SavedFiles(private val files: FileSystem) {
    /**
     * Where each of [books], converted or cleaned up [into] a format, goes for [saving]: a name
     * asked for must be free, and the others take their originals' names with the new extension,
     * made free with a number, such as "Kokoro (1).epub". Originals are replaced only if they
     * haven't changed since they were converted, and one replaced by a book in its own format, as a
     * cleaned-up PDF is, keeps its name. A job saving [byItself], as it was asked to, replaces only
     * originals still there: one deleted or moved meanwhile isn't brought back.
     */
    suspend fun plan(
        books: List<JobBook>,
        into: BookFormat,
        saving: Saving,
        byItself: Boolean = false,
    ): Planned =
        try {
            if (saving == Saving.Replace) {
                books
                    .firstNotNullOfOrNull { replaceFailure(it, byItself) }
                    ?.let {
                        return Planned.Failed(it)
                    }
            }
            Planned.Ready(placesOf(books, into, saving))
        } catch (e: SaveException) {
            Planned.Failed(e.why)
        }

    /** Where each of [books] goes, as [plan] says, failing with a [SaveException] if one can't. */
    private suspend fun placesOf(
        books: List<JobBook>,
        into: BookFormat,
        saving: Saving,
    ): List<String> {
        val extension = into.extensions.first()
        val asked = (saving as? Saving.NewFiles)?.name?.takeIf { books.size == 1 }
        val chosen = mutableSetOf<String>()
        val folders = mutableMapOf<String, Folder>()
        return books.map { book ->
            val path = (saving as? Saving.NewFiles)?.folder ?: folderOf(book.path)
            val folder = folders.getOrPut(path) { folderAt(path) }
            val sameFormat = extensionOf(nameIn(book.path)).equals(extension, ignoreCase = true)
            val place =
                when {
                    saving == Saving.Replace && sameFormat -> book.path
                    asked != null -> folder.asked(withExtension(asked.trim(), extension))
                    else -> folder.free(baseOf(nameIn(book.path)), extension, chosen)
                }
            // A name made from a long one can come out too long.
            if (!fits(nameIn(place))) throw SaveException(SaveFailure.BadName)
            chosen += place.lowercase()
            place
        }
    }

    /**
     * The folder at [path], to save books in: one on the device that can be written to, or one on a
     * server, with the names in it.
     */
    private suspend fun folderAt(path: String): Folder {
        if (serverIdOf(path) != null) {
            val names = onServer { files.list(path) }.mapTo(HashSet()) { it.name.lowercase() }
            return ServerFolder(path, names)
        }
        val folder = File(path)
        if (!folder.isDirectory || !folder.canWrite()) throw SaveException(SaveFailure.NotAllowed)
        return DeviceFolder(folder)
    }

    /**
     * Saves [made] as [place], in place of the book it's [replacing], if any, for a job saving
     * [byItself] or not ([plan]): where it was saved, or why it couldn't be, leaving things as they
     * were. On a server, where a name can be taken between planning and saving, the name may then
     * take a number, unless the user [asked] for it. There, each name the book's about to be given
     * goes to [noting] first, so a try whose answer is lost, or that kendai stops, leaves it where
     * the next finds it: the book an earlier try [placed] in the same folder is carried on with, if
     * it's still there whole, rather than saved there twice, unless the user asked for a name.
     */
    suspend fun write(
        made: File,
        place: String,
        replacing: JobBook?,
        asked: Boolean = false,
        byItself: Boolean = false,
        placed: String? = null,
        noting: (String) -> Unit = {},
    ): Written {
        if (serverIdOf(place) != null) {
            return try {
                val saved =
                    placed
                        ?.takeIf { !asked && parentOf(it) == parentOf(place) }
                        ?.takeIf { onServer { isCopyOf(made, it) } }
                        ?: uploaded(made, place, replacing, byItself, numbered = !asked, noting)
                Written.At(replaced(saved, place, replacing))
            } catch (e: SaveException) {
                Written.Failed(e.why)
            }
        }
        val why = writeOnDevice(made, File(place), replacing?.let { File(it.path) })
        return if (why == null) Written.At(place) else Written.Failed(why)
    }

    /**
     * Copies [made] to [place] under a hidden name, and gives it its name only once it's whole;
     * then removes what it's [replacing], or, when that's [place] itself, takes its place in one
     * move. Null if that went well, or why it didn't, leaving things as they were.
     */
    private fun writeOnDevice(made: File, place: File, replacing: File?): SaveFailure? =
        if (replacing?.absoluteFile == place.absoluteFile) copy(made, place, over = true)
        else copy(made, place, over = false) ?: replacing?.let { removeOriginal(it, saved = place) }

    /**
     * Removes [original] now that its new file is [saved]; if it can't, the new file goes again.
     */
    private fun removeOriginal(original: File, saved: File): SaveFailure? {
        if (!original.exists() || original.delete()) return null
        saved.delete()
        return SaveFailure.NotAllowed
    }

    private fun copy(made: File, place: File, over: Boolean): SaveFailure? {
        // Short, so any name that fits a file still fits while it's copied, and the same each time,
        // so a copy kendai was stopped in the middle of goes with the next.
        val part = File(place.parentFile, PART)
        return try {
            made.inputStream().use { input ->
                part.outputStream().use { output ->
                    input.copyTo(output)
                    // On the disk before an original can go, so a crash can't leave half a book.
                    output.fd.sync()
                }
            }
            if (part.length() == made.length()) {
                if (over) {
                    // A rename, so the original is whole until the new file is, and then gone.
                    Files.move(part.toPath(), place.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } else {
                    // Unlike renaming, this won't replace a file that took the name meanwhile.
                    Files.move(part.toPath(), place.toPath())
                }
                null
            } else {
                SaveFailure.NoSpace
            }
        } catch (_: FileAlreadyExistsException) {
            SaveFailure.NameTaken
        } catch (e: IOException) {
            if (e.noSpace) SaveFailure.NoSpace else SaveFailure.NotAllowed
        } finally {
            part.delete()
        }
    }

    /**
     * Copies [made] to its server as [place]: under a hidden name of this try's own, checked to be
     * whole there, and given its name, or if that's been taken meanwhile and it can be [numbered],
     * the first numbered one free. The book it's [replacing], for a job saving [byItself] or not,
     * is checked again just before, as an upload can take minutes ([plan]); one taking the place of
     * a book in its own format is given a numbered name ([replaced]). Each name it's given is
     * passed to [noting] first ([write]). Where it is then.
     */
    private suspend fun uploaded(
        made: File,
        place: String,
        replacing: JobBook?,
        byItself: Boolean,
        numbered: Boolean,
        noting: (String) -> Unit,
    ): String {
        val part = join(parentOf(place), partName())
        try {
            onServer { upload(made, part) }
            replacing?.let { replaceFailure(it, byItself) }?.let { throw SaveException(it) }
            val name = nameOf(place)
            return onServer { placed(part, name, numbered || replacing?.path == place, noting) }
        } finally {
            // Whatever stopped the save, even its coroutine being cancelled.
            withContext(NonCancellable) { clearQuietly(part) }
        }
    }

    /**
     * Removes what the book [saved] on its server is [replacing], if anything. A book taking the
     * place of one in its own format was saved under a numbered name, as a server can't rename over
     * a file, and takes the original's name, its [place], once that's gone: so the book is never
     * under a hidden name alone, and if the name can't be taken back, it stays numbered. One whose
     * original had gone took its name at once. Where the book is then.
     */
    private suspend fun replaced(saved: String, place: String, replacing: JobBook?): String {
        // In its place already, as the original had gone, and left its name free.
        if (replacing == null || saved == replacing.path) return saved
        removeOriginal(replacing.path, saved)
        return if (replacing.path == place) takenBack(saved, place) else saved
    }

    /**
     * Gives the book [saved] on a server under a numbered name the name of the original it
     * replaced, its [place], now that's gone: where it is then, which is where it was if it can't.
     */
    private suspend fun takenBack(saved: String, place: String): String =
        try {
            onServer { if (renamed(saved, place)) place else saved }
        } catch (_: SaveException) {
            // Saved all the same, under its number.
            saved
        }

    /**
     * Deletes the [original] that the book [saved] on its server replaces. If that fails, the new
     * file goes again, so the book isn't there twice, but only once the original's found still
     * there: one that's gone was deleted, its answer lost on the way. One that can't be found out
     * about stays, with the new file, and the save fails: the next try carries on with that, as
     * where it is was noted before it took its name ([write]).
     */
    private suspend fun removeOriginal(original: String, saved: String) {
        try {
            onServer { clear(original) }
        } catch (e: SaveException) {
            when (foundThere(original)) {
                false -> return
                true -> clearQuietly(saved)
                null -> Unit
            }
            throw SaveException(e.why, e)
        }
    }

    /** Whether there's a file at [path] on its server, or null if that can't be found out. */
    private suspend fun foundThere(path: String): Boolean? =
        try {
            files.find(path) != null
        } catch (_: FileSystemException) {
            null
        } catch (_: IOException) {
            null
        }

    /**
     * Renames [from] to [to] on its server, as [FileSystem.rename] does, and once more should the
     * server's answer be lost on the way, unless the first went through, leaving [from] gone and
     * [to] there: so a book isn't left under a name no job knows, for the next save to make
     * another.
     */
    private suspend fun renamed(from: String, to: String): Boolean =
        try {
            files.rename(from, to)
        } catch (e: FileSystemException.Unreachable) {
            when {
                files.find(from) != null -> files.rename(from, to)
                files.find(to) != null -> true
                else -> throw e
            }
        }

    /**
     * Clears the hidden copies that saves cut short left beside [part], this save's own, a day or
     * more before it was made, as none still being written, on this device or another, is that old:
     * told by the server's clock, which [part] was made by just now, as a device's own can be a day
     * or more ahead of it and take a copy another device is writing for one left. One a server
     * still holds open, as an SMB server does for hours once a connection drops, goes with a later
     * save, as does any that can't be cleared now.
     */
    private suspend fun clearLeftParts(part: String) {
        val left =
            try {
                val now = files.find(part)?.modified ?: return
                files.list(parentOf(part)).filter {
                    !it.isFolder &&
                        it.name.startsWith(PART_START) &&
                        it.name.endsWith(PART_END) &&
                        it.modified < now - LEFT_FOR
                }
            } catch (_: FileSystemException) {
                // The save itself says what's wrong.
                return
            }
        left.forEach { clearQuietly(it.path) }
    }

    /**
     * Copies [made] to [part] on its server, and checks it's there whole: as big, and the same.
     * Copies saves cut short left beside it go first ([clearLeftParts]), making room for it.
     */
    private suspend fun upload(made: File, part: String) {
        files.create(part).use { sink ->
            clearLeftParts(part)
            made.inputStream().use { input ->
                val buffer = ByteArray(PIECE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                }
            }
            sink.finish()
        }
        if (!isCopyOf(made, part)) throw SaveException(SaveFailure.NoSpace)
    }

    /** Whether the file at [path] on its server is [made], whole: as big, and the same. */
    private suspend fun isCopyOf(made: File, path: String): Boolean =
        files.find(path)?.size == made.length() &&
            files.open(path).use { Fingerprint.of(it) } == Fingerprint.of(made)

    /**
     * Gives the hidden [part] its [name] in its folder, or, if it's [numbered], the first numbered
     * one free, should that be taken: where it now is. Each name is passed to [noting] before it's
     * given, as the answer can be lost, or kendai stopped, once the part has it.
     */
    private suspend fun placed(
        part: String,
        name: String,
        numbered: Boolean,
        noting: (String) -> Unit,
    ): String {
        val folder = parentOf(part)
        // A name asked for is tried as it is: the server says if it's taken, as renaming never
        // replaces a file.
        var taken: Set<String> =
            if (numbered) files.list(folder).mapTo(HashSet()) { it.name.lowercase() } else setOf()
        repeat(if (numbered) TRIES else 1) {
            val target = join(folder, freeName(name, taken))
            noting(target)
            try {
                check(renamed(part, target)) { "A part is in the folder its file is for" }
                return target
            } catch (e: FileSystemException.Unwritable) {
                if (e.why != FileSystemException.Unwritable.Why.NameTaken) throw e
                // Made meanwhile, or there all along on a server that told it apart by case.
                taken = taken + nameOf(target).lowercase()
            }
        }
        throw SaveException(SaveFailure.NameTaken)
    }

    /** Deletes [path], if it's there: one that's gone is deleted enough. */
    private suspend fun clear(path: String) {
        try {
            files.delete(path)
        } catch (_: FileSystemException.NotFound) {
            // Gone already.
        }
    }

    /** Deletes [path], unless its server can't now: the next save there clears a part. */
    private suspend fun clearQuietly(path: String) {
        try {
            files.delete(path)
        } catch (_: FileSystemException) {
            // Gone already, or left for later.
        } catch (_: IOException) {
            // Left for later.
        }
    }

    /**
     * Why [book]'s original can't be replaced, if it can't be: it's changed since, or can't be read
     * to tell, or, for a job saving [byItself], it's gone; or its server can't be reached to tell.
     */
    suspend fun replaceFailure(book: JobBook, byItself: Boolean): SaveFailure? {
        if (serverIdOf(book.path) == null) {
            val original = File(book.path)
            val replaceable = !changed(book) && (!byItself || original.exists())
            return if (replaceable) null else SaveFailure.Changed
        }
        return try {
            onServer {
                when {
                    files.find(book.path) == null -> if (byItself) SaveFailure.Changed else null
                    files.open(book.path).use { Fingerprint.of(it) } != book.fingerprint ->
                        SaveFailure.Changed
                    else -> null
                }
            }
        } catch (e: SaveException) {
            if (e.why == SaveFailure.OutOfReach) e.why else SaveFailure.Changed
        }
    }

    /** Whether [book]'s original has changed since it was converted, or can't be read to tell. */
    private fun changed(book: JobBook): Boolean {
        val original = File(book.path)
        if (!original.exists()) return false
        return try {
            Fingerprint.of(original) != book.fingerprint
        } catch (_: IOException) {
            true
        }
    }

    /** A folder books are saved in, and the names taken there. */
    private sealed interface Folder {
        /** Whether something there has [name], whatever its case. */
        fun taken(name: String): Boolean

        /** Where a book called [name] goes in it. */
        fun place(name: String): String

        /** Where a book the user asked to call [name] goes in it: a name that fits, and is free. */
        fun asked(name: String): String {
            if (!fits(name)) throw SaveException(SaveFailure.BadName)
            if (taken(name)) throw SaveException(SaveFailure.NameTaken)
            return place(name)
        }

        /**
         * "Kokoro.epub" in it, or "Kokoro (1).epub" and so on if that's taken, there or by
         * [chosen], places in lower case.
         */
        fun free(base: String, extension: String, chosen: Set<String>): String =
            generateSequence(0) { it + 1 }
                .map { n -> place(if (n == 0) "$base.$extension" else "$base ($n).$extension") }
                .first { !taken(nameIn(it)) && it.lowercase() !in chosen }
    }

    private class DeviceFolder(private val folder: File) : Folder {
        override fun taken(name: String) = File(folder, name).exists()

        override fun place(name: String): String = File(folder, name).path
    }

    private class ServerFolder(private val path: String, private val names: Set<String>) : Folder {
        override fun taken(name: String) = name.lowercase() in names

        override fun place(name: String) = join(path, name)
    }

    private companion object {
        /** The longest name, in bytes, that Android's file systems take. */
        const val LONGEST_NAME = 255
        const val PART_START = ".kendai-saving"
        const val PART_END = ".part"
        const val PART = "$PART_START$PART_END"

        /** How long a hidden copy a save cut short left on a server stays there: a day. */
        const val LEFT_FOR = 24 * 60 * 60 * 1000L
        const val HEX = 16

        /** How much is written to a server at a time. */
        const val PIECE = 256 * 1024

        /** How many names are tried before giving up on finding one free. */
        const val TRIES = 100

        /**
         * The hidden name a try's copy is written under on a server: its own, as a server can hold
         * one a try cut short left open for hours, as an SMB server does once a connection drops,
         * so it can't be written again or taken away till then; and as another device can be saving
         * in the same folder.
         */
        fun partName(): String = "$PART_START.${Random.nextInt().toUInt().toString(HEX)}$PART_END"

        /** The folder the book at [path] is in. */
        fun folderOf(path: String): String =
            if (serverIdOf(path) != null) parentOf(path) else File(path).parent.orEmpty()

        /** The name of the file at [path], on the device or a server. */
        fun nameIn(path: String): String =
            if (serverIdOf(path) != null) nameOf(path) else File(path).name

        fun withExtension(name: String, extension: String): String =
            if (name.endsWith(".$extension", ignoreCase = true)) name else "$name.$extension"

        /** Whether [name] can be a file's: not empty, not hidden, and without a folder in it. */
        fun fits(name: String): Boolean =
            name.isNotBlank() &&
                !name.startsWith(".") &&
                '/' !in name &&
                '\u0000' !in name &&
                name.toByteArray().size <= LONGEST_NAME

        /**
         * Does [block] on a server, failing with a [SaveException] that says why if the server
         * does: one out of reach, or turning kendai away, a name taken, no room, or a folder that's
         * gone.
         */
        suspend fun <T> onServer(block: suspend () -> T): T =
            try {
                block()
            } catch (e: FileSystemException) {
                throw SaveException(saveFailureOf(e), e)
            } catch (e: ConnectionLost) {
                throw SaveException(SaveFailure.OutOfReach, e)
            } catch (e: IOException) {
                throw SaveException(
                    if (e.noSpace) SaveFailure.NoSpace else SaveFailure.NotAllowed,
                    e,
                )
            }

        /**
         * What [e], saving a book on a server, says went wrong: a folder that's gone, or a server
         * turning kendai away, can't be saved in.
         */
        fun saveFailureOf(e: FileSystemException): SaveFailure =
            when (e) {
                is FileSystemException.Unreachable -> SaveFailure.OutOfReach
                is FileSystemException.Unwritable ->
                    when (e.why) {
                        FileSystemException.Unwritable.Why.NameTaken -> SaveFailure.NameTaken
                        FileSystemException.Unwritable.Why.NoSpace -> SaveFailure.NoSpace
                        else -> SaveFailure.NotAllowed
                    }
                else -> SaveFailure.NotAllowed
            }
    }
}

/** A save that can't go on, saying [why]. */
private class SaveException(val why: SaveFailure, cause: Throwable? = null) :
    Exception(why.name, cause)
