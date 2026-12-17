package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.convert.noSpace
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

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
}

/** Saving converted books went well, or why it didn't. */
sealed interface SaveOutcome {
    data class Saved(val files: List<String>) : SaveOutcome

    data class Failed(val why: SaveFailure) : SaveOutcome
}

/** Where each book will be saved, or why it can't be. */
internal sealed interface Planned {
    data class Ready(val places: List<File>) : Planned

    data class Failed(val why: SaveFailure) : Planned
}

/** Where converted books are saved, and saving them there. */
internal object SavedFiles {
    /**
     * Where each of [books], converted or cleaned up [into] a format, goes for [saving]: a name
     * asked for must be free, and the others take their originals' names with the new extension,
     * made free with a number, such as "Kokoro (1).epub". Originals are replaced only if they
     * haven't changed since they were converted, and one replaced by a book in its own format, as a
     * cleaned-up PDF is, keeps its name. A job saving [byItself], as it was asked to, replaces only
     * originals still there: one deleted or moved meanwhile isn't brought back.
     */
    fun plan(
        books: List<JobBook>,
        into: BookFormat,
        saving: Saving,
        byItself: Boolean = false,
    ): Planned {
        if (saving == Saving.Replace && !books.all { replaceable(it, byItself) }) {
            return Planned.Failed(SaveFailure.Changed)
        }
        val extension = into.extensions.first()
        val asked = (saving as? Saving.NewFiles)?.name?.takeIf { books.size == 1 }
        val chosen = mutableSetOf<String>()
        val places = books.map { book ->
            val original = File(book.path)
            val folder = (saving as? Saving.NewFiles)?.folder?.let(::File) ?: original.parentFile
            if (folder == null || !folder.isDirectory || !folder.canWrite()) {
                return Planned.Failed(SaveFailure.NotAllowed)
            }
            val place =
                if (saving == Saving.Replace && original.extension.equals(extension, true)) {
                    original
                } else if (asked != null) {
                    val name = withExtension(asked.trim(), extension)
                    if (!fits(name)) return Planned.Failed(SaveFailure.BadName)
                    File(folder, name).also {
                        if (it.exists()) return Planned.Failed(SaveFailure.NameTaken)
                    }
                } else {
                    free(folder, original.nameWithoutExtension, extension, chosen)
                }
            // A name made from a long one can come out too long.
            if (!fits(place.name)) return Planned.Failed(SaveFailure.BadName)
            chosen += place.path.lowercase()
            place
        }
        return Planned.Ready(places)
    }

    /**
     * Copies [made] to [place] under a hidden name, and gives it its name only once it's whole;
     * then removes what it's [replacing], or, when that's [place] itself, takes its place in one
     * move. Null if that went well, or why it didn't, leaving things as they were.
     */
    fun write(made: File, place: File, replacing: File?): SaveFailure? =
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
     * Whether [book]'s original can be replaced: it hasn't changed since, and, for a job saving
     * [byItself], it's still there.
     */
    private fun replaceable(book: JobBook, byItself: Boolean): Boolean =
        !changed(book) && (!byItself || File(book.path).exists())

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

    private fun withExtension(name: String, extension: String): String =
        if (name.endsWith(".$extension", ignoreCase = true)) name else "$name.$extension"

    /** Whether [name] can be a file's: not empty, not hidden, and without a folder in it. */
    private fun fits(name: String): Boolean =
        name.isNotBlank() &&
            !name.startsWith(".") &&
            '/' !in name &&
            '\u0000' !in name &&
            name.toByteArray().size <= LONGEST_NAME

    /** "Kokoro.epub", or "Kokoro (1).epub" and so on if that's taken, here or by [chosen]. */
    private fun free(folder: File, base: String, extension: String, chosen: Set<String>): File =
        generateSequence(0) { it + 1 }
            .map { n ->
                val name = if (n == 0) "$base.$extension" else "$base ($n).$extension"
                File(folder, name)
            }
            .first { !it.exists() && it.path.lowercase() !in chosen }

    /** The longest name, in bytes, that Android's file systems take. */
    private const val LONGEST_NAME = 255
    private const val PART = ".kendai-saving.part"
}
