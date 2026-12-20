package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.Reading
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.library.BookFormat
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Converting one or more books [into] another format, a guide from an older [encoding] into UTF-8,
 * cleaning up a book into a new one in [into], keeping books on a server offline, when [into] is
 * null, or deleting, renaming, moving or copying books' files, as its [change] says. Jobs are
 * immutable: [Jobs] replaces a job with its next state as it runs. The books it made wait in
 * kendai's own storage until they're saved; books kept offline are kept as each one comes, and
 * files are changed as each one's done.
 */
@Serializable
data class Job(
    val id: Long,
    /**
     * The format a conversion makes its books into, or null for keeping them offline or a change.
     */
    val into: BookFormat?,
    val books: List<JobBook>,
    val status: Status = Status.Queued,
    /**
     * What each book became, by its path: converted, until it's saved, kept offline, or its file as
     * it is after a change, none for one deleted.
     */
    val made: Map<String, Made> = emptyMap(),
    /** The books that couldn't be converted, by their paths. */
    val failures: Map<String, ConvertFailure> = emptyMap(),
    /** Where the converted books were saved. */
    val saved: List<String> = emptyList(),
    /** The saved books' size, in bytes, as they were made, once [made] has let go of them. */
    val savedBytes: Long = 0,
    /** When it was converted, stopped, saved or kept. */
    val finishedAt: Long? = null,
    /** The books that couldn't be kept offline, by their paths. */
    val notKept: Map<String, FetchFailure> = emptyMap(),
    /** The server whose books it keeps offline, by name as it was when it began. */
    val from: String = "",
    /**
     * How many bytes of each book it's keeping offline that's part-way down are safely on the
     * phone, by its path, for its download carried on later to start from, whichever book comes
     * first then.
     */
    val partlyDownloaded: Map<String, Long> = emptyMap(),
    /** What cleaning up its one book does, for a Clean up job. */
    val cleanup: Cleanup? = null,
    /** The encoding its one guide was written in, for a job writing it again in UTF-8. */
    val encoding: TextEncoding? = null,
    /**
     * Whether what it makes takes its one book's place as soon as it's ready, as the user said so
     * already: Edit details writing details into a book's file. Saved by hand, as any other job, if
     * that fails.
     */
    val replaces: Boolean = false,
    /**
     * Where a try to save each book on a server put it, by its original's path, written down before
     * it took that name: saving it again carries on with it, if it's still there whole, rather than
     * saving the book there twice, as when the try's answer was lost, kendai was stopped, or the
     * book it replaces couldn't be removed.
     */
    val placed: Map<String, String> = emptyMap(),
    @Transient val progress: Progress = Progress(),
    /** What it does to its books' files, for a job that deletes, renames, moves or copies them. */
    val change: FileChange? = null,
    /** The books whose files couldn't be changed, by their paths. */
    val unchanged: Map<String, ChangeFailure> = emptyMap(),
    /** The hidden file a change is using for the book it's on, if it is. */
    val writing: Writing? = null,
    /** Whether what it converted is being saved now. */
    @Transient val saving: Boolean = false,
) {
    enum class Status {
        Queued,
        Running,

        /** Paused by the user, or because kendai was closed while it ran. */
        Paused,

        /** Converted, waiting to be saved. */
        Ready,

        /** None of its books could be converted or kept offline, or a download couldn't go on. */
        Stopped,

        /** Saved, or its books kept offline. */
        Saved,
    }

    /** Whether it keeps books offline, rather than converting them or changing their files. */
    val keepsOffline: Boolean
        get() = into == null && change == null

    /** Whether the user can pause it: anything but a file change, which can only be cancelled. */
    val pauses: Boolean
        get() = change == null

    /** Still to finish: queued, running or paused. */
    val active: Boolean
        get() = status == Status.Queued || status == Status.Running || status == Status.Paused

    /** The books still to convert, keep or change, which a resumed job carries on with. */
    val left: List<JobBook>
        get() = books.filter {
            it.path !in made && it.path !in failures && it.path !in notKept && it.path !in unchanged
        }

    /** The converted or kept books' size, in bytes. */
    val madeBytes: Long
        get() = made.values.sumOf { it.size }

    /** How much of its books a job keeping them offline has on the phone, in bytes. */
    val keptBytes: Long
        get() = madeBytes + partlyDownloaded.values.sum()

    /** Its books' size, in bytes, as the library knew it. */
    val bytes: Long
        get() = books.sumOf { it.size }
}

/**
 * A book a job converts or keeps offline: its file, its title and its fingerprint, which keeps its
 * place, and its [size] in bytes, as the library knew it, which a download says it fetches. When
 * its file last changed, as the library found it, is [modified]: a download checks a copy of the
 * book in the cache against it, 0 if it's not known.
 */
@Serializable
data class JobBook(
    val path: String,
    val title: String,
    val fingerprint: String,
    val size: Long = 0,
    val modified: Long = 0,
)

/** A converted or kept [file] in kendai's own storage, and its [size]. */
@Serializable data class Made(val file: String, val size: Long)

/**
 * How far the running job has got: the [book] it's on, counting from 0, and how much of the whole
 * job is done. [secondsLeft] is a guess from the time so far, once there's enough to go on. While a
 * Clean up job recognises a book's text, it says the page it's [reading]; a change [waiting] waits
 * for the reader to close the book it's on; while a server's book comes to be converted or cleaned
 * up, how much of it has [fetched]; and a conversion waits for the password of a PDF [locked] with
 * one, and then, while another job has its lane, [waitingTurn] to carry on.
 */
data class Progress(
    val book: Int = 0,
    val fraction: Float = 0f,
    val secondsLeft: Long? = null,
    val reading: Reading? = null,
    val waiting: Boolean = false,
    val fetched: Float? = null,
    val locked: Boolean = false,
    val waitingTurn: Boolean = false,
)
