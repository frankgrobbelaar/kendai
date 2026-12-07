package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.library.BookFormat
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Converting one or more books [into] another format. Jobs are immutable: [Jobs] replaces a job
 * with its next state as it runs. The converted books wait in kendai's own storage until they're
 * saved.
 */
@Serializable
data class Job(
    val id: Long,
    val into: BookFormat,
    val books: List<JobBook>,
    val status: Status = Status.Queued,
    /** What each book became, by its path, until it's saved. */
    val made: Map<String, Made> = emptyMap(),
    /** The books that couldn't be converted, by their paths. */
    val failures: Map<String, ConvertFailure> = emptyMap(),
    /** Where the converted books were saved. */
    val saved: List<String> = emptyList(),
    /** When it was converted, stopped or saved. */
    val finishedAt: Long? = null,
    @Transient val progress: Progress = Progress(),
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

        /** None of its books could be converted. */
        Stopped,
        Saved,
    }

    /** Still to finish: queued, running or paused. */
    val active: Boolean
        get() = status == Status.Queued || status == Status.Running || status == Status.Paused

    /** The books still to convert, which a resumed job carries on with. */
    val left: List<JobBook>
        get() = books.filter { it.path !in made && it.path !in failures }

    /** The converted books' size, in bytes. */
    val madeBytes: Long
        get() = made.values.sumOf { it.size }
}

/** A book a job converts: its file, its title and its fingerprint, which keeps its place. */
@Serializable data class JobBook(val path: String, val title: String, val fingerprint: String)

/** A converted [file] in kendai's own storage, waiting to be saved, and its [size]. */
@Serializable data class Made(val file: String, val size: Long)

/**
 * How far the running job has got: the [book] it's on, counting from 0, and how much of the whole
 * job is done. [secondsLeft] is a guess from the time so far, once there's enough to go on.
 */
data class Progress(val book: Int = 0, val fraction: Float = 0f, val secondsLeft: Long? = null)
