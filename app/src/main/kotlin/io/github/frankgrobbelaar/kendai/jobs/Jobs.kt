package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.Converter
import io.github.frankgrobbelaar.kendai.convert.noSpace
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The jobs: converting books, one job at a time in the order they were started. A job can be
 * paused, resumed or cancelled, and one that stopped can be tried again. A converted job waits for
 * [save]. [onBusy] is told whenever there's work, so kendai can stay alive for it, and [onGone]
 * when a job is saved or thrown away.
 *
 * Jobs are kept in [folder] with the books they made, so a job kendai was closed in the middle of
 * comes back paused, and one waiting to be saved still waits. Finished ones are kept for a week.
 */
class Jobs(
    private val scope: CoroutineScope,
    private val folder: File,
    private val converter: Converter,
    private val shelf: Shelf,
    private val onBusy: () -> Unit = {},
    private val onGone: (Long) -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val journal = JobsJournal(File(folder, JOURNAL))
    private val jobs = MutableStateFlow(emptyList<Job>())

    /** Done once the jobs written down when kendai last ran are back. */
    private val loaded = CompletableDeferred<Unit>()
    private val ids = AtomicLong()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private val stops = ConcurrentHashMap<Long, Stop>()
    private val saver = Saver()

    /** Held while the running job is chosen or stopped, so the two never cross. */
    private val lock = Any()
    private var running: Running? = null

    /** Every job, oldest first. */
    val all: StateFlow<List<Job>> = jobs.asStateFlow()

    init {
        scope.launch(io) {
            val brought = broughtBack()
            // Before any job can start, so no new job's files are taken for leftovers.
            clearUnowned(brought)
            jobs.value = brought
            ids.set(brought.maxOfOrNull { it.id } ?: 0)
            loaded.complete(Unit)
        }
        scope.launch(io) {
            loaded.await()
            for (signal in writes) writeDown()
        }
        scope.launch {
            loaded.await()
            for (signal in wake) work()
        }
    }

    /** What books in [format] can become, or null for nothing. */
    fun targetOf(format: BookFormat): BookFormat? = converter.targetOf(format)

    /** The job with [id], once the jobs kendai had are back, or null if there's none. */
    suspend fun find(id: Long): Job? {
        loaded.await()
        return jobs.value.find { it.id == id }
    }

    /**
     * Converts [books] [into] another format, after the jobs before it, once the jobs kendai had
     * are back.
     */
    suspend fun convert(books: List<JobBook>, into: BookFormat): Long {
        require(books.isNotEmpty()) { "A job converts at least one book" }
        loaded.await()
        // Ids follow the clock, so none is given to a second job, even after kendai restarts.
        val job = Job(ids.updateAndGet { maxOf(it + 1, clock()) }, into, books)
        jobs.update { it + job }
        keep()
        nudge()
        return job.id
    }

    fun pause(id: Long) {
        stop(id, Stop.Pause) {
            if (it.status == Job.Status.Queued) it.copy(status = Job.Status.Paused) else it
        }
    }

    fun resume(id: Long) {
        change(id) {
            if (it.status == Job.Status.Paused) it.copy(status = Job.Status.Queued) else it
        }
        nudge()
    }

    /** Pauses every job running or waiting, as when Android stops kendai's work for the day. */
    fun pauseAll() {
        // The waiting ones first, so none of them starts as the running one stops.
        jobs.value
            .filter { it.status == Job.Status.Queued || it.status == Job.Status.Running }
            .sortedBy { it.status == Job.Status.Running }
            .forEach { pause(it.id) }
    }

    /**
     * Stops a job and forgets it, with what it converted: one that's running, waiting or done, but
     * not one being saved.
     */
    fun cancel(id: Long) {
        stop(id, Stop.Cancel) { null }
    }

    /** Converts a stopped job's books again. */
    fun retry(id: Long) {
        change(id) {
            if (it.status == Job.Status.Stopped) {
                it.copy(status = Job.Status.Queued, failures = emptyMap(), finishedAt = null)
            } else {
                it
            }
        }
        nudge()
    }

    /**
     * Saves what a converted job made, as [saving] says, and tells the [shelf] about each book
     * saved. Carries on even if whatever asked stops waiting.
     */
    suspend fun save(id: Long, saving: Saving): SaveOutcome =
        scope.async(io) { saver.save(id, saving) }.await()

    private fun nudge() {
        onBusy()
        wake.trySend(Unit)
    }

    /** Writes the jobs down, soon. */
    private fun keep() {
        writes.trySend(Unit)
    }

    /** Writes the jobs down now, as they are. */
    private fun writeDown() {
        synchronized(journal) {
            try {
                journal.write(jobs.value)
            } catch (_: IOException) {
                // The device is full: the jobs run all the same, and the next change tries writing
                // them down again.
            }
        }
    }

    /**
     * Stops the running job with [how]; a job that isn't running changes by [otherwise], or is
     * forgotten, with its files, when that gives null. A job being saved carries on.
     */
    private fun stop(id: Long, how: Stop, otherwise: (Job) -> Job?) {
        val forgotten =
            synchronized(lock) {
                val current = running
                val job = jobs.value.find { it.id == id }
                when {
                    job == null || job.saving -> null
                    current?.id == id && job.status == Job.Status.Running -> {
                        // A pause can't take back a cancel, while the job takes a moment to stop.
                        stops.merge(id, how) { asked, now ->
                            if (asked == Stop.Cancel) asked else now
                        }
                        current.work.cancel()
                        null
                    }
                    else -> changeOrForget(job, otherwise(job))
                }
            }
        forgotten?.let(::clearAway)
    }

    /**
     * Puts [changed] in [job]'s place, or forgets the job if it's null: the job forgotten, if so.
     */
    private fun changeOrForget(job: Job, changed: Job?): Job? {
        if (changed != null) {
            change(job.id) { changed }
            return null
        }
        jobs.update { list -> list.filterNot { it.id == job.id } }
        keep()
        return job
    }

    private fun change(id: Long, change: (Job) -> Job) {
        jobs.update { list -> list.map { if (it.id == id) change(it) else it } }
        keep()
    }

    /** Changes the job with [id] as it is now, without writing it down. */
    private fun show(id: Long, change: (Job) -> Job) {
        jobs.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    /** Lets word of a [forgotten] job go, and deletes its files off the main thread. */
    private fun clearAway(forgotten: Job) {
        onGone(forgotten.id)
        scope.launch(io) { filesOf(forgotten.id).deleteRecursively() }
    }

    /** Deletes the files none of the [owners] owns: those of jobs gone while kendai was closed. */
    private fun clearUnowned(owners: List<Job>) {
        val owned = owners.map { it.id.toString() }.toSet() + JOURNAL
        folder.listFiles()?.filter { it.name !in owned }?.forEach { it.deleteRecursively() }
    }

    private suspend fun work() {
        while (true) {
            val next = jobs.value.firstOrNull { it.status == Job.Status.Queued } ?: return
            execute(next)
        }
    }

    private suspend fun execute(job: Job) {
        val work = scope.async(io, start = CoroutineStart.LAZY) { run(job) }
        val started =
            synchronized(lock) {
                // Paused or cancelled just as it was about to start: that stands.
                val queued = jobs.value.any { it.id == job.id && it.status == Job.Status.Queued }
                if (queued) {
                    running = Running(job.id, work)
                    change(job.id) { it.copy(status = Job.Status.Running, progress = Progress()) }
                }
                queued
            }
        try {
            if (started) {
                val done = work.await()
                change(job.id) { done }
            } else {
                work.cancel()
            }
        } catch (_: CancellationException) {
            settle(job.id, stops[job.id])
            // Kendai itself is closing: let it.
            currentCoroutineContext().ensureActive()
        } finally {
            // A pause or cancel that came as the job finished came too late.
            stops.remove(job.id)
            synchronized(lock) { running = null }
        }
    }

    /** Converts what's [left] of a job, book by book, writing down each one done. */
    private suspend fun run(start: Job): Job {
        var job = start.copy(status = Job.Status.Running)
        val files = filesOf(job.id).apply { mkdirs() }
        val progress = ProgressClock(start, clock)
        for (book in start.left) {
            val index = job.books.indexOf(book)
            val made = File(files, "${index + 1}.${job.into.extensions.first()}")
            val failure =
                convertOne(book, job.into, made) { fraction ->
                    progress.at(index, fraction)?.let { now ->
                        show(start.id) { it.copy(progress = now) }
                    }
                }
            job =
                if (failure == null) {
                    job.copy(made = job.made + (book.path to Made(made.path, made.length())))
                } else {
                    job.copy(failures = job.failures + (book.path to failure))
                }
            val done = job.copy(progress = progress.done(index))
            show(start.id) { done }
            keep()
        }
        val status = if (job.made.isEmpty()) Job.Status.Stopped else Job.Status.Ready
        return job.copy(status = status, finishedAt = clock(), progress = Progress())
    }

    /** Converts [book] [into] [made]: null if that went well, else why it didn't. */
    private suspend fun convertOne(
        book: JobBook,
        into: BookFormat,
        made: File,
        progress: (Float) -> Unit,
    ): ConvertFailure? =
        try {
            converter.convert(File(book.path), into, made, progress)
            // On the disk before the journal says it's there, so a crash can't leave half a book.
            FileOutputStream(made, true).use { it.fd.sync() }
            null
        } catch (e: IOException) {
            made.delete()
            (e as? ConvertException)?.why
                ?: if (e.noSpace) ConvertFailure.NoSpace else ConvertFailure.Damaged
        }

    /** Leaves a stopped job paused, keeping the books it converted, or forgets it. */
    private fun settle(id: Long, stop: Stop?) {
        val job = jobs.value.find { it.id == id } ?: return
        if (stop == Stop.Cancel) {
            changeOrForget(job, changed = null)
            clearAway(job)
        } else {
            change(id) { it.copy(status = Job.Status.Paused, progress = Progress()) }
        }
    }

    /**
     * The jobs written down when kendai last ran. One it was converting comes back paused, for the
     * user to carry on with, without any book whose converted file isn't whole; a finished one is
     * kept for a week.
     */
    private fun broughtBack(): List<Job> {
        val now = clock()
        return journal.read().mapNotNull { job ->
            val made = job.made.filterValues { File(it.file).length() == it.size }
            when {
                job.finishedAt != null && !job.active && job.status != Job.Status.Ready ->
                    job.takeIf { now - job.finishedAt < KEPT_MILLIS }
                job.status == Job.Status.Ready && made.size == job.made.size -> job
                else -> job.copy(status = Job.Status.Paused, made = made, finishedAt = null)
            }
        }
    }

    private fun filesOf(id: Long) = File(folder, id.toString())

    /** Saves converted books, one save at a time. */
    private inner class Saver {
        private val one = Mutex()

        /**
         * Saves the books [id] made, each in its place once all the places are known to be fine; a
         * book saved before something went wrong stays saved. Kendai stays alive meanwhile.
         */
        suspend fun save(id: Long, saving: Saving): SaveOutcome = one.withLock {
            loaded.await()
            // Marked as being saved as it's found, so a cancel can't come between the two.
            val job =
                synchronized(lock) {
                    jobs.value
                        .find { it.id == id && it.status == Job.Status.Ready }
                        ?.also { show(id) { it.copy(saving = true) } }
                } ?: return@withLock SaveOutcome.Failed(SaveFailure.Gone)
            try {
                onBusy()
                saveBooks(job, saving)
            } finally {
                show(id) { it.copy(saving = false) }
            }
        }

        private suspend fun saveBooks(job: Job, saving: Saving): SaveOutcome {
            val books = job.books.filter { it.path in job.made }
            val places =
                when (val planned = SavedFiles.plan(books, job.into, saving)) {
                    is Planned.Failed -> return SaveOutcome.Failed(planned.why)
                    is Planned.Ready -> planned.places
                }
            books.zip(places).forEach { (book, place) ->
                saveOne(job, book, place, saving)?.let {
                    return SaveOutcome.Failed(it)
                }
            }
            change(job.id) { it.copy(status = Job.Status.Saved, finishedAt = clock()) }
            onGone(job.id)
            filesOf(job.id).deleteRecursively()
            return SaveOutcome.Saved(places.map { it.path })
        }

        /** Saves [book], one of [job]'s, in its [place]: null if that went well, else why not. */
        // Whatever the library trips over, the book is saved: that's what counts here.
        @Suppress("TooGenericExceptionCaught")
        private suspend fun saveOne(
            job: Job,
            book: JobBook,
            place: File,
            saving: Saving,
        ): SaveFailure? {
            val made = File(job.made.getValue(book.path).file)
            val original = File(book.path).takeIf { saving == Saving.Replace }
            SavedFiles.write(made, place, replacing = original)?.let {
                return it
            }
            change(job.id) { it.copy(made = it.made - book.path, saved = it.saved + place.path) }
            // Written down before its converted file goes, so kendai closing now doesn't make it
            // convert the book again.
            writeDown()
            made.delete()
            try {
                shelf.saved(book, place)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The saved file went before its place could follow it, or the library couldn't
                // take note, as when the device is full: the book is saved all the same, and the
                // library finds it on its next look.
            }
            return null
        }
    }

    private enum class Stop {
        Pause,
        Cancel,
    }

    private class Running(val id: Long, val work: Deferred<Job>)

    private companion object {
        const val JOURNAL = "jobs.json"
        const val KEPT_MILLIS = 7 * 24 * 60 * 60 * 1000L
    }
}

/** What saving a converted book tells the rest of kendai. */
fun interface Shelf {
    /** [book] was converted and saved as [file]. */
    suspend fun saved(book: JobBook, file: File)
}
