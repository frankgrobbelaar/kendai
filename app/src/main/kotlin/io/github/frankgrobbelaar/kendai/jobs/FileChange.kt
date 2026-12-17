package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.isServerTop
import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What a job does to its books' files: deletes, renames, moves or copies them. */
@Serializable
sealed interface FileChange {
    /** Deletes them for good. */
    @Serializable @SerialName("delete") data object Delete : FileChange

    /** Gives each the name in [names], by its path, numbered if another file has it. */
    @Serializable
    @SerialName("rename")
    data class Rename(val names: Map<String, String>) : FileChange

    /**
     * Moves them [into] a folder, or copies them there if it [copies]: the folder [named] as the
     * user saw it, for the job's words.
     */
    @Serializable
    @SerialName("move")
    data class Move(val into: String, val copies: Boolean = false, val named: String = "") :
        FileChange

    /** Whether it waits for a book open in the reader to close: all but a copy do. */
    val waitsForReader: Boolean
        get() = this !is Move || !copies
}

/**
 * The hidden [part] in a folder that a change is using for the [book] at that path: a copy on its
 * way, or the name a file passes through as it's renamed. It's written down before it's used, so a
 * job stopped meanwhile can undo it.
 */
@Serializable data class Writing(val part: String, val book: String)

/** Why a book's file couldn't be changed. */
@Serializable
enum class ChangeFailure {
    /** The file isn't where it was. */
    Gone,

    /** Kendai isn't allowed to change it. */
    Locked,

    /** It's on storage that can only be read. */
    ReadOnly,

    /** There's no room where it was going. */
    NoSpace,

    /** Its server didn't answer, or stopped answering. */
    OutOfReach,

    /** Its server turned kendai away, or isn't one of kendai's any more. */
    Refused,

    /** Anything else: the copy wasn't whole, or the storage said no without saying why. */
    Failed,

    /** It changed as it was copied to be moved: it's kept, and so is the copy. */
    Changed,

    /**
     * It was copied to be moved, but whether it's still where it was couldn't be found out: the
     * copy is kept, and it may be too.
     */
    Unchecked;

    /**
     * Whether it stops the job, as it would stop the books after it too: a server out of reach or
     * turning kendai away, a disk full, or storage that can't say what it holds.
     */
    val stopsAll: Boolean
        get() = this == OutOfReach || this == Refused || this == NoSpace || this == Unchecked
}

/** A book's file not changed for the reason [why], beyond what its storage said, its [cause]. */
class ChangeException(val why: ChangeFailure, cause: Throwable? = null) : Exception(why.name, cause)

/** What [e], changing a book's file, says went wrong. */
fun changeFailureOf(e: FileSystemException): ChangeFailure =
    when (e) {
        is FileSystemException.NotFound ->
            if (isServerTop(e.path)) ChangeFailure.Refused else ChangeFailure.Gone
        is FileSystemException.AccessDenied -> ChangeFailure.Locked
        is FileSystemException.Unwritable ->
            when (e.why) {
                FileSystemException.Unwritable.Why.NoSpace -> ChangeFailure.NoSpace
                FileSystemException.Unwritable.Why.ReadOnly -> ChangeFailure.ReadOnly
                else -> ChangeFailure.Failed
            }
        is FileSystemException.Unreadable -> ChangeFailure.Failed
        is FileSystemException.Unreachable -> ChangeFailure.OutOfReach
        is FileSystemException.AuthFailed,
        is FileSystemException.BadKey,
        is FileSystemException.SecurityKeyNeeded,
        is FileSystemException.GuestRefused,
        is FileSystemException.Incompatible,
        is FileSystemException.ShareMissing,
        is FileSystemException.HostKeyUnknown,
        is FileSystemException.HostKeyChanged -> ChangeFailure.Refused
    }

/** What [e], reading a book's file to copy it, says went wrong. */
fun changeFailureOf(e: IOException): ChangeFailure =
    if (e is ConnectionLost) ChangeFailure.OutOfReach else ChangeFailure.Failed

/** What changing books' files tells the rest of kendai, as each one changes. */
interface FileShelf {
    /** [book]'s file was deleted. */
    suspend fun deleted(book: JobBook)

    /** [book]'s file is now [to], renamed or moved, or a copy of it is, if it was [copied]. */
    suspend fun placed(book: JobBook, to: Entry, copied: Boolean)

    /**
     * A job is done changing the files at [paths], or in those folders: they're looked at again, so
     * a look that read them before they changed can't leave them as they were.
     */
    fun done(paths: Collection<String>)

    /** Tells nobody. */
    object Nobody : FileShelf {
        override suspend fun deleted(book: JobBook) = Unit

        override suspend fun placed(book: JobBook, to: Entry, copied: Boolean) = Unit

        override fun done(paths: Collection<String>) = Unit
    }
}
