package io.github.frankgrobbelaar.kendai.jobs

import android.util.Log
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.books.failureOf
import io.github.frankgrobbelaar.kendai.cleanup.BookCleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.cleanup.PageMoves
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.Converter
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.convert.noSpace
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import io.github.frankgrobbelaar.kendai.places.PlaceMove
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The jobs: converting books, cleaning up a book with the [cleaner], keeping books on servers
 * [offline], or deleting, renaming, moving or copying books' files with the [changer], one job at a
 * time in the order they were started, but for deleting and renaming files on the device, which run
 * beside the rest ([Lane]). A job can be paused, resumed or cancelled, and one that stopped can be
 * tried again. A converted or cleaned-up job waits for [save]; a book kept offline is kept as it
 * comes, and a file changed is changed as it comes, which [filed] is told. [onBusy] is told
 * whenever there's work, so kendai can stay alive for it, and [onGone] when a job is saved or
 * thrown away. A server's book is converted or cleaned up from its copy on the phone, kept offline
 * or [fetched], and saved on its server through [files], next to it or in its place. A PDF locked
 * with a password opens with its own among the [passwords], given as its job starts or asked for
 * once the job has the PDF on the phone.
 *
 * Jobs are kept in [folder] with the books they made, so a job kendai was closed in the middle of
 * comes back paused, and one waiting to be saved still waits. Finished ones are kept for a week,
 * and a change that left a hidden file until that's undone.
 */
class Jobs(
    private val scope: CoroutineScope,
    private val folder: File,
    private val converter: Converter,
    private val shelf: Shelf,
    /** Where books kept offline go. */
    private val offline: FetchedBooks,
    private val cleaner: Cleaner = BookCleaner(),
    private val onBusy: () -> Unit = {},
    private val onGone: (Long) -> Unit = {},
    private val onChanged: (serverId: String) -> Unit = {},
    /** The books open in the reader, whose places a job made to take one's waits for. */
    private val openBooks: OpenBooks = OpenBooks(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The device's files and the servers', where books are saved and changed. */
    private val files: FileSystem = DeviceFileSystem(io),
    private val changer: FileChanger = FileChanger(files, io),
    private val filed: FileShelf = FileShelf.Nobody,
    /**
     * The books on servers fetched to be read, where a server's book to convert or clean up is
     * found, or fetched to.
     */
    private val fetched: FetchedBooks = offline,
    val passwords: JobPasswords = JobPasswords(),
) {
    private val journal = JobsJournal(File(folder, JOURNAL))
    private val savedFiles = SavedFiles(files)
    private val copies = ServerCopies(offline, fetched, onChanged)
    private val jobs = MutableStateFlow(emptyList<Job>())

    /**
     * Change jobs forgotten before what they were in the middle of could be undone, kept and
     * written down with the jobs until it is.
     */
    private val leftovers = MutableStateFlow(emptyList<Job>())

    /** A lock on each book's file, so a change and a save never touch the same one at once. */
    private val locks = PathLocks()

    /** Done once the jobs written down when kendai last ran are back. */
    private val loaded = CompletableDeferred<Unit>()
    private val ids = AtomicLong()
    private val wakes = Lane.entries.associateWith { Channel<Unit>(Channel.CONFLATED) }
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private val stops = ConcurrentHashMap<Long, Stop>()
    private val saver = Saver()

    private val changes =
        ChangeJobs(
            changer,
            filed,
            openBooks,
            locks,
            clock,
            current = { id -> jobs.value.find { it.id == id } },
            show = ::show,
            change = ::change,
            writeDown = ::writeDown,
        )

    /** Held while a job is started or stopped, so the two never cross. */
    private val lock = Any()

    /** What each job running is doing, by its id: a job in each [Lane] at most. */
    private val running = mutableMapOf<Long, Deferred<Job>>()

    /** Every job, oldest first. */
    val all: StateFlow<List<Job>> = jobs.asStateFlow()

    init {
        scope.launch(io) {
            val written = journal.read()
            val brought = broughtBack(written.jobs, now = clock())
            // Before any job can start, so no new job's files are taken for leftovers.
            clearUnowned(brought)
            jobs.value = brought
            leftovers.value = written.leftovers
            // A leftover keeps its number too, so no new job takes it while it's still undone.
            ids.set((brought + written.leftovers).maxOfOrNull { it.id } ?: 0)
            loaded.complete(Unit)
        }
        scope.launch(io) {
            loaded.await()
            for (signal in writes) writeDown()
        }
        for ((lane, wake) in wakes) {
            scope.launch {
                loaded.await()
                for (signal in wake) work(lane)
            }
        }
        scope.launch(io) {
            loaded.await()
            // What a change was in the middle of as kendai stopped, undone as it starts again, and
            // what one forgotten since left.
            jobs.value.filter { it.writing != null }.forEach { changes.undo(it) }
            leftovers.value.forEach { if (changes.undo(it) == null) forgetLeftover(it.id) }
        }
        scope.launch(io) {
            loaded.await()
            combine(jobs, openBooks.open) { all, open ->
                    all.filter { it.replacesNow(open) }.map { it.id }
                }
                .distinctUntilChanged()
                .collect { replaceWaiting() }
        }
    }

    /** What books in [format] can become, in the order they're offered; none for nothing. */
    fun targetsOf(format: BookFormat): List<BookFormat> = converter.targetsOf(format)

    /** The job with [id], once the jobs kendai had are back, or null if there's none. */
    suspend fun find(id: Long): Job? {
        loaded.await()
        return jobs.value.find { it.id == id }
    }

    /**
     * Converts [books] [into] another format, after the jobs before it, once the jobs kendai had
     * are back, a PDF locked with a password opening with its own among the [passwords].
     */
    suspend fun convert(books: List<JobBook>, into: BookFormat, passwords: Passwords = NONE): Long {
        require(books.isNotEmpty()) { "A job converts at least one book" }
        return add { id -> Job(id, into, books).also { this.passwords.give(id, passwords) } }
    }

    /**
     * Writes the guide [book], written in the older encoding [from], again in UTF-8, after the jobs
     * before it, once the jobs kendai had are back.
     */
    suspend fun convertGuide(book: JobBook, from: TextEncoding): Long = add { id ->
        Job(id, BookFormat.Txt, listOf(book), encoding = from)
    }

    /**
     * Keeps [books], all on the server called [from], offline, after the jobs before it, once the
     * jobs kendai had are back.
     */
    suspend fun keepOffline(books: List<JobBook>, from: String): Long {
        require(books.isNotEmpty()) { "A job keeps at least one book offline" }
        return add { id -> Job(id, into = null, books = books, from = from) }
    }

    /**
     * Cleans up [book] as [cleanup] says, into a new book in [into], after the jobs before it, once
     * the jobs kendai had are back; one that [replaces] its book saves the new book in its place
     * once it's ready, in place of any other such job for the book not done yet. A picture to be
     * its cover is copied into the job's own folder, so it's there however long the job waits.
     */
    suspend fun cleanUp(
        book: JobBook,
        cleanup: Cleanup,
        into: BookFormat,
        replaces: Boolean = false,
    ): Long {
        if (replaces) {
            loaded.await()
            // The new one writes what the other would have, as it's made from all the book's
            // edits, and the other would only leave it finding its book changed under it.
            jobs.value
                .filter { it.replaces && it.books.single().path == book.path }
                .filter { it.active || it.status == Job.Status.Ready }
                .forEach { cancel(it.id) }
        }
        return add { id -> cleanUpJob(id, book, cleanup, into, replaces) }
    }

    /**
     * Changes [books]' files as [change] says, after the jobs before it, once the jobs kendai had
     * are back. [servers] names the servers it reaches, if any, as they were when it began.
     */
    suspend fun changeFiles(books: List<JobBook>, change: FileChange, servers: String = ""): Long {
        require(books.isNotEmpty()) { "A job changes at least one book's file" }
        return add { id -> Job(id, into = null, books = books, change = change, from = servers) }
    }

    /** A job with [id] that cleans up [book], as [cleanUp] adds. */
    private suspend fun cleanUpJob(
        id: Long,
        book: JobBook,
        cleanup: Cleanup,
        into: BookFormat,
        replaces: Boolean,
    ): Job {
        val details = cleanup.details
        val picture = details?.cover as? NewCover.Picture
        val kept =
            if (picture == null) cleanup
            else {
                val from = File(picture.file)
                val copy = File(filesOf(id), "cover.${from.extension}")
                withContext(io) {
                    copy.parentFile?.mkdirs()
                    from.copyTo(copy, overwrite = true)
                }
                cleanup.copy(details = details.copy(cover = NewCover.Picture(copy.path)))
            }
        return Job(id, into, listOf(book), cleanup = kept, replaces = replaces)
    }

    /** Adds the job made with its id after the others, once the jobs kendai had are back. */
    private suspend fun add(job: suspend (id: Long) -> Job): Long {
        loaded.await()
        // Ids follow the clock, so none is given to a second job, even after kendai restarts.
        val added = job(ids.updateAndGet { maxOf(it + 1, clock()) })
        jobs.update { it + added }
        keep()
        nudge()
        return added.id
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
        // The waiting ones first, so none of them starts as one running stops.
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

    /** Converts or keeps a stopped job's books again; a download carries on where it stopped. */
    fun retry(id: Long) {
        change(id) {
            if (it.status == Job.Status.Stopped) {
                it.copy(
                    status = Job.Status.Queued,
                    failures = emptyMap(),
                    notKept = emptyMap(),
                    unchanged = emptyMap(),
                    finishedAt = null,
                )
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
        wakeAll()
    }

    /** Wakes each lane, to start what can start now. */
    private fun wakeAll() = wakes.values.forEach { it.trySend(Unit) }

    /** Writes the jobs down, soon. */
    private fun keep() {
        writes.trySend(Unit)
    }

    /** Writes the jobs down now, as they are: false if they couldn't be, as on a device full. */
    private fun writeDown(): Boolean =
        synchronized(journal) {
            try {
                journal.write(JobsJournal.Written(jobs.value, leftovers.value))
                true
            } catch (_: IOException) {
                // The jobs run all the same, but for a change's hidden files, and the next change
                // tries writing them down again.
                false
            }
        }

    /**
     * Stops the running job with [how]; a job that isn't running changes by [otherwise], or is
     * forgotten, with its files, when that gives null. A job being saved carries on.
     */
    private fun stop(id: Long, how: Stop, otherwise: (Job) -> Job?) {
        val forgotten =
            synchronized(lock) {
                val work = running[id]
                val job = jobs.value.find { it.id == id }
                when {
                    job == null || job.saving -> null
                    work != null && job.status == Job.Status.Running -> {
                        // A pause can't take back a cancel, while the job takes a moment to stop.
                        stops.merge(id, how) { asked, now ->
                            if (asked == Stop.Cancel) asked else now
                        }
                        work.cancel()
                        null
                    }
                    else -> changeOrForget(job, otherwise(job))
                }
            }
        forgotten?.let(::clearAway)
        // A job in the other lane may have been waiting for this one.
        wakeAll()
    }

    /**
     * Puts [changed] in [job]'s place, or forgets the job if it's null: the job forgotten, if so.
     */
    private fun changeOrForget(job: Job, changed: Job?): Job? {
        if (changed != null) {
            change(job.id) { changed }
            return null
        }
        // Kept until what it was in the middle of is undone, so that's never lost.
        if (job.writing != null) leftovers.update { it + job }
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

    /**
     * Lets word of a [forgotten] job go, and deletes its files off the main thread, undoing what a
     * change was in the middle of, if it can now.
     */
    private fun clearAway(forgotten: Job) {
        onGone(forgotten.id)
        passwords.forget(forgotten.id)
        scope.launch(io) {
            if (changes.undo(forgotten) == null) forgetLeftover(forgotten.id)
            filesOf(forgotten.id).deleteRecursively()
        }
    }

    /** Lets the leftover of the job with [id] go, if there is one, now that it's undone. */
    private fun forgetLeftover(id: Long) {
        val before = leftovers.getAndUpdate { left -> left.filterNot { it.id == id } }
        if (before.any { it.id == id }) keep()
    }

    /** Deletes the files none of the [owners] owns: those of jobs gone while kendai was closed. */
    private fun clearUnowned(owners: List<Job>) {
        val owned = owners.map { it.id.toString() }.toSet() + JOURNAL
        folder.listFiles()?.filter { it.name !in owned }?.forEach { it.deleteRecursively() }
    }

    /** Runs the jobs waiting in [lane], each as it can start, one at a time, until none can. */
    private suspend fun work(lane: Lane) {
        while (true) {
            val (job, work) = synchronized(lock) { startNext(lane) } ?: return
            execute(job, work)
        }
    }

    /**
     * Starts the first job waiting in [lane] that can start, with its work, as the lock's held, so
     * one paused or cancelled meanwhile, or one the other lane has started since, can't start too:
     * null if none can.
     */
    private fun startNext(lane: Lane): Pair<Job, Deferred<Job>>? {
        val all = jobs.value
        val next =
            all.firstOrNull {
                it.status == Job.Status.Queued && Lane.of(it) == lane && it.free(all)
            } ?: return null
        val work = scope.async(io, start = CoroutineStart.LAZY) { runOrStop(next) }
        running[next.id] = work
        change(next.id) { it.copy(status = Job.Status.Running, progress = Progress()) }
        return next to work
    }

    private suspend fun execute(job: Job, work: Deferred<Job>) {
        try {
            val done = work.await()
            change(job.id) { done }
        } catch (_: CancellationException) {
            settle(job.id, stops[job.id])
            // Kendai itself is closing: let it.
            currentCoroutineContext().ensureActive()
        } finally {
            // A pause or cancel that came as the job finished came too late.
            stops.remove(job.id)
            synchronized(lock) { running -= job.id }
            // A job waiting for it, in either lane, may start now.
            wakeAll()
        }
    }

    /**
     * [run], or, if it fails in a way nobody foresaw, the job stopped, saying its books couldn't be
     * done, so the jobs after it still run.
     */
    private suspend fun runOrStop(start: Job): Job =
        orElse(start, failed = { stopped(jobs.value.find { it.id == start.id } ?: start, it) }) {
            run(start)
        }

    /**
     * [work] for [job]: running it, or saving it in its book's place. If that fails in a way nobody
     * foresaw, it's what [failed] makes of what it threw, so the job stops, saying so, and the jobs
     * after it go on.
     */
    // A job's books are ones nobody has seen yet, read and written by code that can trip over them
    // in any way, even by running out of stack. Whatever that throws, short of a pause or cancel,
    // stops this job and not the ones after it, which would otherwise wait until kendai starts
    // again.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> orElse(job: Job, failed: (Throwable) -> T, work: suspend () -> T): T =
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "Job ${job.id} stopped", e)
            failed(e)
        }

    /**
     * Saves each job made to take its book's place there, once it can: it's ready, and the reader
     * hasn't the book open, as the reader keeps the book's places, bookmarks and highlights by its
     * old file's fingerprint while it's open.
     */
    private suspend fun replaceWaiting() {
        while (true) {
            val next = jobs.value.firstOrNull { it.replacesNow(openBooks.open.value) } ?: return
            replace(next)
        }
    }

    /**
     * Saves [job], made to take its book's place, there. Once that's been tried, it's like any
     * other job: one that couldn't be saved stays ready, to be saved by hand, and one that failed
     * in a way nobody foresaw stops, saying its book wasn't saved.
     */
    private suspend fun replace(job: Job) {
        val outcome =
            orElse(job, failed = { notSaved(job.id) }) { saver.save(job.id, Saving.Replace) }
        if (outcome is SaveOutcome.Failed) {
            change(job.id) { if (it.status == Job.Status.Ready) it.copy(replaces = false) else it }
        }
    }

    /** Stops the job with [id], saying the books it made weren't saved: nothing, then. */
    private fun notSaved(id: Long): SaveOutcome? {
        change(id) {
            it.copy(
                status = Job.Status.Stopped,
                failures = it.failures + it.made.keys.associateWith { ConvertFailure.NotSaved },
                finishedAt = clock(),
            )
        }
        return null
    }

    /**
     * [job] stopped by [e]: the books it has left count as damaged, or too big for memory, or for a
     * change, as not changed.
     */
    private fun stopped(job: Job, e: Throwable): Job {
        val why = if (e is OutOfMemoryError) ConvertFailure.TooBig else ConvertFailure.Damaged
        val stopped =
            job.copy(status = Job.Status.Stopped, finishedAt = clock(), progress = Progress())
        return if (job.change != null) {
            stopped.copy(
                unchanged = job.unchanged + job.left.associate { it.path to ChangeFailure.Failed }
            )
        } else {
            stopped.copy(failures = job.failures + job.left.associate { it.path to why })
        }
    }

    private suspend fun run(start: Job): Job {
        val into = start.into
        val cleanup = start.cleanup
        val change = start.change
        return when {
            change != null -> changes.run(start, change)
            into == null -> runDownload(start)
            cleanup != null -> runCleanup(start, into, cleanup)
            else -> runConversion(start, into)
        }
    }

    /**
     * Cleans up a job's one book into a new book in [into], as [cleanup] says, from its first page,
     * or from where a paused one reached: Ready to save once it's whole, or Stopped, saying why, as
     * when a server's book changed since its pages were chosen.
     */
    private suspend fun runCleanup(start: Job, into: BookFormat, cleanup: Cleanup): Job {
        val book = start.books.single()
        val made = File(filesOf(start.id).apply { mkdirs() }, "1.${into.extensions.first()}")
        val progress = ProgressClock(start, clock)
        val format = BookFormat.of(book.path) ?: into
        return try {
            val pages =
                onDevice(start, 0, progress, chosen = true) { file, _ ->
                    cleaner.clean(file, format, cleanup, made) { step ->
                        progress.at(0, step.done, step.reading)?.let { now ->
                            show(start.id) { it.copy(progress = now) }
                        }
                    }
                }
            // On the disk before the journal says it's there, so a crash can't leave half a book.
            FileOutputStream(made, true).use { it.fd.sync() }
            start.copy(
                status = Job.Status.Ready,
                made = mapOf(book.path to Made(made.path, made.length())),
                cleanup = cleanup.copy(made = pages),
                finishedAt = clock(),
                progress = Progress(),
            )
        } catch (e: IOException) {
            made.delete()
            start.copy(
                status = Job.Status.Stopped,
                failures = mapOf(book.path to whyConvertingFailed(e)),
                finishedAt = clock(),
                progress = Progress(),
            )
        }
    }

    /** Converts what's [left] of a job [into] its format, book by book, writing down each one. */
    private suspend fun runConversion(start: Job, into: BookFormat): Job {
        var job = start.copy(status = Job.Status.Running)
        val own = filesOf(job.id).apply { mkdirs() }
        val progress = ProgressClock(start, clock)
        for (book in start.left) {
            val index = job.books.indexOf(book)
            val made = File(own, "${index + 1}.${into.extensions.first()}")
            job =
                convertOne(job, index, into, made, progress) { fraction ->
                    progress.at(index, fraction)?.let { now ->
                        show(start.id) { it.copy(progress = now) }
                    }
                }
            val done = job.copy(progress = progress.done(index))
            show(start.id) { done }
            keep()
        }
        val status = if (job.made.isEmpty()) Job.Status.Stopped else Job.Status.Ready
        // Only a stopped job offers Try again, which a failed book's password is kept for.
        if (status == Job.Status.Ready) passwords.forget(start.id)
        return job.copy(status = status, finishedAt = clock(), progress = Progress())
    }

    /**
     * Keeps what's [left] of a job's books offline, book by book, writing down each one kept, and
     * how much of the one on its way is safely on the phone. A book that's gone from the server, or
     * can't be read there, is passed over; any other trouble stops the job, leaving what it got of
     * the book for Try again or a resume to carry on from.
     */
    private suspend fun runDownload(start: Job): Job {
        var job = start.copy(status = Job.Status.Running)
        val own = filesOf(job.id).apply { mkdirs() }
        val progress = ProgressClock(start, clock)
        for (book in start.left) {
            val index = job.books.indexOf(book)
            val partial = File(own, "${index + 1}$PARTIAL")
            val why = fetchFailureOf {
                val made =
                    downloadOne(job, index, partial, progress) { bytes ->
                        job =
                            job.copy(partlyDownloaded = job.partlyDownloaded + (book.path to bytes))
                    }
                job =
                    job.copy(
                        made = job.made + (book.path to made),
                        partlyDownloaded = job.partlyDownloaded - book.path,
                    )
            }
            if (why != null) {
                job = job.copy(notKept = job.notKept + (book.path to why))
                if (!why.aboutTheFile) {
                    return job.copy(
                        status = Job.Status.Stopped,
                        finishedAt = clock(),
                        progress = Progress(),
                    )
                }
                partial.delete()
                job = job.copy(partlyDownloaded = job.partlyDownloaded - book.path)
            }
            val done = job.copy(progress = progress.done(index))
            show(start.id) { done }
            keep()
        }
        val status = if (job.made.isEmpty()) Job.Status.Stopped else Job.Status.Saved
        return job.copy(status = status, finishedAt = clock(), progress = Progress())
    }

    /**
     * Downloads [job]'s book at [index] into [partial] to keep, carrying on from what of it's
     * [Job.partlyDownloaded], and shows how far it's got: what it's kept as. [synced] is told how
     * much is safely on the phone, as is the journal.
     */
    private suspend fun downloadOne(
        job: Job,
        index: Int,
        partial: File,
        progress: ProgressClock,
        synced: (Long) -> Unit,
    ): Made {
        val path = job.books[index].path
        return offline
            .download(
                path,
                partial,
                from = job.partlyDownloaded[path] ?: 0,
                fingerprint = job.books[index].fingerprint,
                size = job.books[index].size,
                modified = job.books[index].modified,
                progress = { done, size ->
                    val fraction = if (size == 0L) 1f else done.toFloat() / size
                    progress.at(index, fraction)?.let { now ->
                        show(job.id) { it.copy(progress = now) }
                    }
                },
                synced = { bytes ->
                    synced(bytes)
                    change(job.id) {
                        it.copy(partlyDownloaded = it.partlyDownloaded + (path to bytes))
                    }
                },
            )
            .use { copy ->
                val book = job.books[index]
                // Changed on the server since the library looked: kept as it is now, which the
                // library finds as it looks again.
                if (copy.fingerprint != book.fingerprint) serverIdOf(book.path)?.let(onChanged)
                Made(copy.file.path, copy.file.length())
            }
    }

    /**
     * Converts [job]'s book at [index] [into] [made], with its password if it's a PDF locked with
     * one, or a guide from the older encoding it was written in, as [clock] goes, telling
     * [converted] how far it's got: [job] with the book made, and known by the fingerprint of the
     * book it was made from, should that have changed since the library looked, so it's that book a
     * save replaces; or with why it couldn't be, as for a server's guide changed since its encoding
     * was chosen.
     */
    private suspend fun convertOne(
        job: Job,
        index: Int,
        into: BookFormat,
        made: File,
        clock: ProgressClock,
        converted: (Float) -> Unit,
    ): Job {
        val book = job.books[index]
        return try {
            val encoding = job.encoding
            val fingerprint =
                onDevice(job, index, clock, chosen = encoding != null) { file, fingerprint ->
                    val password = clock.waiting { passwords.of(job, index, file, ::show) }
                    if (encoding != null) converter.recode(file, encoding, made, converted)
                    else converter.convert(file, into, made, password, converted)
                    fingerprint
                }
            // On the disk before the journal says it's there, so a crash can't leave half a book.
            FileOutputStream(made, true).use { it.fd.sync() }
            passwords.used(job.id, book.path)
            job.copy(
                books =
                    job.books.map { if (it == book) it.copy(fingerprint = fingerprint) else it },
                made = job.made + (book.path to Made(made.path, made.length())),
            )
        } catch (e: IOException) {
            made.delete()
            job.copy(failures = job.failures + (book.path to whyConvertingFailed(e)))
        }
    }

    /**
     * Does [block] with the file of [job]'s book at [index] on the phone, and the fingerprint of
     * the book it holds, a server's book fetched first if it must be, through a partial file in the
     * job's folder, the job saying how far that's got as [progress] goes; unless the job was
     * [chosen] for the book as it was, and it's changed since ([ServerCopies.onDevice]).
     */
    private suspend fun <T> onDevice(
        job: Job,
        index: Int,
        progress: ProgressClock,
        chosen: Boolean = false,
        block: suspend (file: File, fingerprint: String) -> T,
    ): T =
        copies.onDevice(
            job.books[index],
            File(filesOf(job.id), "${index + 1}$PARTIAL"),
            chosen,
            fetching = { fraction ->
                progress.fetching(index, fraction)?.let { now ->
                    show(job.id) { it.copy(progress = now) }
                }
            },
            block,
        )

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
            // Only a conversion or a cleaned-up book waits to be saved.
            val into = checkNotNull(job.into) { "Job ${job.id} has nothing to save" }
            val places =
                when (val planned = savedFiles.plan(books, into, saving, job.replaces)) {
                    is Planned.Failed -> return SaveOutcome.Failed(planned.why)
                    is Planned.Ready -> planned.places
                }
            val asked = (saving as? Saving.NewFiles)?.name != null && books.size == 1
            val saved =
                books.zip(places).flatMap { (book, place) ->
                    // Never while a job changes the book's file, which would lose one or the
                    // other, and an original that job moved or renamed meanwhile isn't brought
                    // back.
                    val outcome =
                        locks.withLock(book.path) {
                            val changed =
                                if (saving != Saving.Replace) null
                                else savedFiles.replaceFailure(book, job.replaces)
                            if (changed != null) SaveOutcome.Failed(changed)
                            else saveOne(job, book, place, saving, asked)
                        }
                    when (outcome) {
                        is SaveOutcome.Failed -> return outcome
                        is SaveOutcome.Saved -> outcome.books
                    }
                }
            change(job.id) { it.copy(status = Job.Status.Saved, finishedAt = clock()) }
            onGone(job.id)
            filesOf(job.id).deleteRecursively()
            return SaveOutcome.Saved(saved)
        }

        /**
         * Saves [book], one of [job]'s, in its [place], a name the user [asked] for or not: where
         * it was saved, or why it couldn't be. One saved on a server is kept on the phone too, so
         * it opens without being fetched back: offline, if its original was kept so, or else with
         * the books fetched to be read. A server's book replaced is gone from its server, as one
         * deleted is, and so is its room offline once no server has it.
         */
        private suspend fun saveOne(
            job: Job,
            book: JobBook,
            place: String,
            saving: Saving,
            asked: Boolean,
        ): SaveOutcome {
            val made = File(job.made.getValue(book.path).file)
            // Known before its converted file goes, as one saved on a server isn't read here.
            val fingerprint =
                try {
                    Fingerprint.of(made)
                } catch (_: IOException) {
                    return SaveOutcome.Failed(SaveFailure.NotAllowed)
                }
            val original = book.takeIf { saving == Saving.Replace }
            // Left beside its original by a try that couldn't remove it.
            val placed = job.placed[book.path]?.takeIf { original != null }
            val written = savedFiles.write(made, place, original, asked, job.replaces, placed)
            val at =
                when (written) {
                    is Written.Failed -> return failed(job, book, written)
                    is Written.At -> written.place
                }
            val size = job.made.getValue(book.path).size
            change(job.id) {
                it.copy(
                    made = it.made - book.path,
                    saved = it.saved + at,
                    savedBytes = it.savedBytes + size,
                    placed = it.placed - book.path,
                )
            }
            // Written down before its converted file goes, so kendai closing now doesn't make it
            // convert the book again.
            writeDown()
            copies.keep(made, at, book)
            val saved = SavedBook(at, fingerprint, replaced = original?.path)
            // The original replaced has gone from its server, or from the device for a file of
            // another name, as one in another format is: said first, so the library doesn't take
            // its book for one deleted outside kendai, even should what follows fail, and the look
            // that follows finds the new book.
            if (original != null && goneFor(original.path, at)) tell { filed.deleted(book) }
            // A book whose pages Clean up doesn't change keeps its places as they are.
            val moves = job.cleanup?.takeIf { it.made.isNotEmpty() }?.let(::PageMoves)
            tell { shelf.saved(book, saved, moves, job.cleanup?.details) }
            return SaveOutcome.Saved(listOf(saved))
        }

        /** Whether the [original] a book was saved [at] in place of is gone: not written over. */
        private fun goneFor(original: String, at: String): Boolean =
            serverIdOf(original) != null || File(original).absoluteFile != File(at).absoluteFile

        /**
         * Tells the rest of kendai of a book saved, as [telling] says. Whatever that trips over, as
         * the saved file gone before its place could follow it, or the device full, the book is
         * saved all the same, and the library finds it on its next look: that's what counts here.
         */
        @Suppress("TooGenericExceptionCaught")
        private suspend fun tell(telling: suspend () -> Unit) {
            try {
                telling()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // As said above.
            }
        }

        /**
         * Why [book], one of [job]'s, wasn't saved, as [written] says, noting down where it was
         * left on its server beside its original, if it was, for the next try to carry on with.
         */
        private fun failed(job: Job, book: JobBook, written: Written.Failed): SaveOutcome {
            written.placed?.let { placed ->
                change(job.id) { it.copy(placed = it.placed + (book.path to placed)) }
                writeDown()
            }
            return SaveOutcome.Failed(written.why)
        }
    }

    private companion object {
        const val TAG = "Jobs"
        const val JOURNAL = "jobs.json"
        const val PARTIAL = ".partial"
    }
}

private enum class Stop {
    Pause,
    Cancel,
}

/** Why converting or cleaning up a book failed with [e]. */
private fun whyConvertingFailed(e: IOException): ConvertFailure =
    (e as? ConvertException)?.why
        ?: if (e.noSpace) ConvertFailure.NoSpace else ConvertFailure.Damaged

/**
 * Where a job runs. Each lane runs one job at a time, in the order they were started, but for one
 * waiting for a job in the other lane: deleting and renaming files on the device, which take a
 * moment, in a lane of their own, so they never wait behind a long job, such as a Clean up; every
 * other job in the main one.
 */
private enum class Lane {
    Main,
    Quick;

    companion object {
        fun of(job: Job): Lane {
            val quick = job.change == FileChange.Delete || job.change is FileChange.Rename
            return if (quick && job.books.none { serverIdOf(it.path) != null }) Quick else Main
        }
    }
}

/**
 * Whether this job can start, with [all] the jobs as they are: not while a job is running on one of
 * its books' files, nor while one started before it is waiting to, so two jobs never change one
 * book's file at once, and take turns with it in the order they were started; nor while one is
 * running that puts files in a folder this one puts files in, as two picking a free name there at
 * once could pick the same one.
 */
private fun Job.free(all: List<Job>): Boolean {
    val paths = books.mapTo(HashSet()) { it.path }
    val folders = placesIn
    val shares = { other: Job -> other.id != id && other.books.any { it.path in paths } }
    val crowds = { other: Job -> other.id != id && other.placesIn.any { it in folders } }
    val before = all.takeWhile { it.id != id }
    return all.none { it.status == Job.Status.Running && (shares(it) || crowds(it)) } &&
        before.none { it.status == Job.Status.Queued && shares(it) }
}

/** The folders this job puts files in: a rename's books' own, or where a move puts them. */
private val Job.placesIn: Set<String>
    get() =
        when (val change = change) {
            is FileChange.Rename -> books.mapTo(HashSet()) { parentOf(it.path) }
            is FileChange.Move -> setOf(change.into.trimEnd('/'))
            else -> emptySet()
        }

/** Whether it's made to take its book's place, and can now, as the books [open] allow. */
private fun Job.replacesNow(open: Map<String, Int>): Boolean =
    replaces && status == Job.Status.Ready && !saving && books.none { it.fingerprint in open }

/** How long a finished job is kept. */
private const val KEPT_MILLIS = 7 * 24 * 60 * 60 * 1000L

/** The passwords of a conversion none of whose books is a PDF locked with one. */
private val NONE: Passwords = emptyMap()

/**
 * The jobs [written] down when kendai last ran. One it was converting comes back paused, for the
 * user to carry on with, without any book whose converted file isn't whole; a finished one is kept
 * for a week, or until what a change was in the middle of is undone.
 */
private fun broughtBack(written: List<Job>, now: Long): List<Job> = written.mapNotNull { job ->
    // A change's files are the books' own, changed as each was done.
    val made =
        if (job.change != null) job.made
        else job.made.filterValues { File(it.file).length() == it.size }
    when {
        job.finishedAt != null && !job.active && job.status != Job.Status.Ready ->
            job.takeIf { now - job.finishedAt < KEPT_MILLIS || job.writing != null }
        job.status == Job.Status.Ready && made.size == job.made.size -> job
        else -> job.copy(status = Job.Status.Paused, made = made, finishedAt = null)
    }
}

/** Why [block], fetching a server's book, failed, or null if it didn't. */
private inline fun fetchFailureOf(block: () -> Unit): FetchFailure? =
    try {
        block()
        null
    } catch (e: FileSystemException) {
        failureOf(e)
    } catch (e: IOException) {
        failureOf(e)
    }

/**
 * Whether this is trouble with the one file, so a job keeping books offline goes on with its
 * others; anything else, as the server out of reach or the phone out of room, would stop them all
 * too.
 */
private val FetchFailure.aboutTheFile: Boolean
    get() =
        this == FetchFailure.Gone || this == FetchFailure.Locked || this == FetchFailure.Unreadable

/** What saving a converted or cleaned-up book tells the rest of kendai. */
fun interface Shelf {
    /**
     * [book] was converted or cleaned up and [saved]; Clean up says where the book's places [move]
     * to, and the details [written] into it, if it wrote any.
     */
    suspend fun saved(book: JobBook, saved: SavedBook, move: PlaceMove?, written: NewDetails?)
}
