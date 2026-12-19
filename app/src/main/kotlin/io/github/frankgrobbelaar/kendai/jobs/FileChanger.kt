package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.freeName
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.portableName
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Changes each job's books' files through [files], one at a time: deletes, renames, moves or copies
 * them. It never writes over a file: a name that's taken gets a number, as "Kokoro (1).epub", and
 * [Jobs] never runs two jobs putting files in one folder at once, as both could pick one name. A
 * copy is written under a hidden name first, checked to be the same as the file, and only then
 * given its own; a move deletes the original only after that. Nothing it does loses a file, however
 * it fails.
 */
class FileChanger(
    private val files: FileSystem,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Deletes the file at [path], for good; one that's gone already is deleted enough. */
    suspend fun delete(path: String) {
        try {
            files.delete(path)
        } catch (_: FileSystemException.NotFound) {
            // Gone already.
        }
    }

    /**
     * Gives the file at [path] the [name], numbered if another file in its folder has it: the file
     * as it now is. A name that differs from its own only in case passes through the hidden [part]
     * on the way, as storage that doesn't tell cases apart takes one for the other.
     */
    suspend fun rename(path: String, name: String, part: String): Entry {
        val old = nameOf(path)
        if (name == old) return found(path)
        val folder = parentOf(path)
        val taken = namesIn(folder) - old.lowercase()
        val renamed =
            placed(folder, name, taken) { target ->
                if (!nameOf(target).equals(old, ignoreCase = true)) {
                    files.rename(path, target)
                } else {
                    check(files.rename(path, part)) { "A part is in its file's own folder" }
                    try {
                        files.rename(part, target)
                    } catch (e: FileSystemException) {
                        withContext(NonCancellable) { restore(part, path) }
                        throw e
                    }
                }
            }
        return checkNotNull(renamed) { "A file renamed in its own folder stays on its volume" }
    }

    /** Gives the file a rename left at the hidden [part] its name at [path] back, if it's there. */
    suspend fun restore(part: String, path: String) {
        try {
            files.rename(part, path)
        } catch (_: FileSystemException.NotFound) {
            // It never got there, or got back already.
        }
    }

    /**
     * Moves the file at [path] [into] a folder, or copies it there if it [copies], under its own
     * name made one any storage takes, numbered if another file there has it: the file as it now
     * is. A move within a volume is a rename. Otherwise the file is copied to the hidden [part]
     * there, checked to be the same as the file, given its name, and only then, for a move, deleted
     * where it was, unless it changed meanwhile. A copy that fails or is cancelled is deleted
     * again, and the file stays as it was. [copied] is told how much of it is copied.
     */
    suspend fun move(
        path: String,
        into: String,
        copies: Boolean,
        part: String,
        copied: (Float) -> Unit,
    ): Entry {
        // Where it's going already: a copy beside it would only be in the way.
        if (parentOf(path) == into) return found(path)
        val name = portableName(nameOf(path))
        val taken = namesIn(into)
        if (!copies)
            placed(into, name, taken) { files.rename(path, it) }
                ?.let {
                    return it
                }
        val original = found(path)
        copy(path, part, copied)
        val made =
            placed(into, name, taken) { files.rename(part, it) }
                ?: error("A part is in the folder its copy is for")
        if (!copies) deleteMoved(original, made)
        return made
    }

    /**
     * Deletes the [original] a move [made] a copy of, once it's found as it was when the copy
     * began: one that changed meanwhile is kept, and so is the copy. If the delete fails, the copy
     * goes again, so the book isn't in two places, but only once the original's found still there:
     * one that's gone was deleted, its answer lost on the way. One that can't be found out about is
     * kept, with its copy, and stops the job.
     */
    private suspend fun deleteMoved(original: Entry, made: Entry) {
        val now = checked(original.path) ?: return
        if (now.size != original.size || now.modified != original.modified) {
            throw ChangeException(ChangeFailure.Changed)
        }
        try {
            files.delete(original.path)
        } catch (_: FileSystemException.NotFound) {
            // Deleted by a try whose answer was lost.
        } catch (e: FileSystemException) {
            if (checked(original.path) == null) return
            withContext(NonCancellable) { delete(made.path) }
            throw e
        }
    }

    /** The file at [path], or null if it's gone; one that can't be found out about is unchecked. */
    private suspend fun checked(path: String): Entry? =
        try {
            files.find(path)
        } catch (e: FileSystemException) {
            throw ChangeException(ChangeFailure.Unchecked, e)
        }

    /**
     * Copies the file at [path] to the hidden [part], telling [copied] how far it's got, and checks
     * the copy is the same as the file. One that isn't, or that fails or is cancelled on the way,
     * is deleted.
     */
    private suspend fun copy(path: String, part: String, copied: (Float) -> Unit) {
        // One a copy left as it stopped, which the job couldn't clear then.
        delete(part)
        files.open(path).use { source ->
            var same = false
            try {
                files.create(part).use { sink -> pour(source, sink, copied) }
                same = sameAs(source, part)
                if (!same) {
                    throw FileSystemException.Unwritable(
                        part,
                        FileSystemException.Unwritable.Why.Other,
                    )
                }
            } finally {
                if (!same) withContext(NonCancellable) { clearQuietly(part) }
            }
        }
    }

    /** Whether the file at [copy] is the same as [source]: as big, and with its fingerprint. */
    private suspend fun sameAs(source: Source, copy: String): Boolean {
        if (files.find(copy)?.size != source.size) return false
        val made = files.open(copy)
        return withContext(io) { made.use { Fingerprint.of(it) } == Fingerprint.of(source) }
    }

    /** Writes all of [source] into [sink], and finishes it, stopping as soon as it's cancelled. */
    private suspend fun pour(source: Source, sink: Sink, copied: (Float) -> Unit) =
        withContext(io) {
            val size = source.size
            val buffer = ByteArray(PIECE)
            var done = 0L
            source.inputStream().use { input ->
                while (true) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    done += read
                    copied(if (size > 0) done.toFloat() / size else 1f)
                }
            }
            sink.finish()
        }

    /** Deletes [part], unless its storage can't be reached: the job clears it later, then. */
    private suspend fun clearQuietly(part: String) {
        try {
            delete(part)
        } catch (_: FileSystemException) {
            // Left for the job to clear on its next run, or as it's cancelled.
        }
    }

    /**
     * Puts a file in [folder] with [put], under [name], or the first numbered one that isn't
     * [taken], or that [put] doesn't find taken: the file as it then is, or null if [put] says the
     * folder is on another volume.
     */
    private suspend fun placed(
        folder: String,
        name: String,
        taken: Set<String>,
        put: suspend (target: String) -> Boolean,
    ): Entry? {
        var names = taken
        repeat(TRIES) {
            val target = join(folder, freeName(name, names))
            try {
                return if (put(target)) found(target) else null
            } catch (e: FileSystemException.Unwritable) {
                if (e.why != FileSystemException.Unwritable.Why.NameTaken) throw e
                // Made meanwhile, or there all along on storage that told it apart by case.
                names = names + nameOf(target).lowercase()
            }
        }
        throw FileSystemException.Unwritable(
            join(folder, name),
            FileSystemException.Unwritable.Why.NameTaken,
        )
    }

    /** The names in [folder], in lower case. */
    private suspend fun namesIn(folder: String): Set<String> =
        files.list(folder).mapTo(HashSet()) { it.name.lowercase() }

    private suspend fun found(path: String): Entry =
        files.find(path) ?: throw FileSystemException.NotFound(path)

    private companion object {
        /** How much is copied at a time. */
        const val PIECE = 256 * 1024

        /** How many names are tried before giving up on finding one free. */
        const val TRIES = 100
    }
}
