package io.github.frankgrobbelaar.kendai.sync

import android.util.Log
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How sync is going. */
data class SyncState(
    /** The folder sync goes through, as a location, or null while sync is off. */
    val folder: String? = null,
    /** When sync last finished through it, in milliseconds since the epoch, if it has. */
    val lastSynced: Long? = null,
    val syncing: Boolean = false,
    /** How far the sync running has got through the books, once it knows how many there are. */
    val progress: SyncProgress? = null,
    /** What went wrong the last time sync ran, if anything did. */
    val problem: SyncProblem? = null,
    /**
     * When the sync that stopped is tried again, in milliseconds since the epoch, by this device's
     * clock, while one waits to be: then, or as kendai comes back into the front, if it isn't.
     */
    val retryAt: Long? = null,
    /** Whether a sync brought in changes dated more than a day ahead, not said yet. */
    val ahead: Boolean = false,
    /**
     * The user's devices that sync through the folder: this one first, then by name those that have
     * synced in the last 30 days, by this device's clock. None while sync is off.
     */
    val devices: List<UserDevice> = emptyList(),
    /** The others of [devices], by name, with their sync ids, to forget one. */
    val others: List<OtherDevice> = emptyList(),
)

/** A sync that has taken [done] of [total] books. */
data class SyncProgress(val done: Int, val total: Int)

/** What went wrong syncing, in terms the user can act on. */
sealed interface SyncProblem {
    /** What stopped a sync before it finished. */
    sealed interface Stopped : SyncProblem

    /** What a sync that finished left as it is, and why. */
    sealed interface Found : SyncProblem

    /** The server didn't answer, or stopped answering part-way through. */
    data object NoAnswer : Stopped

    /** The folder isn't there any more, or its server isn't in kendai. */
    data object FolderGone : Stopped

    /** The server keeps kendai out of the folder. */
    data object Locked : Stopped

    /** The server lets kendai read the folder, but not write in it. */
    data object ReadOnly : Stopped

    data object Full : Stopped

    /** The server wouldn't let kendai write in the folder, saying no more: read-only, or full. */
    data object FullOrReadOnly : Stopped

    /** The server didn't let kendai in as it's set up: the login, its key, or its share. */
    data object SetUp : Stopped

    /**
     * Something kendai didn't expect, as a bug would make, or the server saying no to a change
     * without saying why, as to a file in use.
     */
    data object Unexpected : Stopped

    /** Files a newer kendai wrote, which this one leaves alone. */
    data class Newer(val files: Int) : Found

    /**
     * Books with more highlights and bookmarks than a sync file holds ([LARGEST]): what changes in
     * them here stays here, though what changes elsewhere still comes.
     */
    data class TooBig(val books: Int) : Found

    /**
     * Groups holding more books than a sync file holds ([LARGEST]): what changes in them here stays
     * here, though what changes elsewhere still comes.
     */
    data object GroupsTooBig : Found

    /**
     * Changes here dated past 2100 ([LATEST_STAMP]), as only a clock set past it makes: no device
     * could read them, so they stay here.
     */
    data object TooLate : Found

    /**
     * Files in the kendai folder left alone: not sync files kendai can read, or ones the server
     * wouldn't let kendai read, or replace once what they held was in another.
     */
    data class Unreadable(val files: Int) : Found
}

/**
 * Keeps this device in step with the user's others through the folder they picked on one of their
 * servers: places, bookmarks, highlights and notes, groups, statuses, favourites, hidden books and
 * edited details. It works quietly, in [scope], one sync at a time: one asked for while another
 * runs follows it. One that stops is tried again while kendai's in front ([tryAgainAfter]): one its
 * server didn't answer, a little later each time it stops in a row, till one goes through; one that
 * may need the user, as one that found its folder locked, hourly, a few times; and not one whose
 * folder has gone, or that its server didn't let in, which only the user can mend. Out of sight,
 * where phones that don't freeze apps there keep kendai running, a try waits till kendai's back,
 * and goes then if its time has come.
 *
 * Sync isn't a job. It's small, it's quick, and it's never asked for by name but on Sync now, so it
 * doesn't wait behind a long Clean up or show a notification for every pull of the library.
 */
class Sync(
    private val settings: SyncSettings,
    private val database: LibraryDatabase,
    private val files: FileSystem,
    /** This device, as it is now, which it says of itself to the others. */
    private val thisDevice: () -> UserDevice,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The books open now, by fingerprint, which a sync takes first. */
    private val openBooks: () -> Set<String> = { emptySet() },
    /** Whether kendai's in front, where a sync that stopped is tried again. */
    inFront: Flow<Boolean> = flowOf(true),
) {
    private val asked = Channel<Unit>(Channel.CONFLATED)
    private val waiting = mutableListOf<CompletableDeferred<Unit>>()
    private val syncing = MutableStateFlow(false)
    private val problem = MutableStateFlow<SyncProblem?>(null)
    private val progress = MutableStateFlow<SyncProgress?>(null)

    /** The next try at a sync that stopped, while one waits. */
    private val retry = MutableStateFlow<Retry?>(null)

    /** How many syncs in a row have stopped, for how long the next try waits ([retryWait]). */
    @Volatile private var stoppedInARow = 0

    /**
     * How many tries an hour apart there have been at syncs that stopped in a way that may need the
     * user, since kendai started, the user synced, or a sync went through ([tryAgainAfter]).
     */
    @Volatile private var hourlyTries = 0

    /** The sync running, to stop if sync is turned off or moves on. */
    @Volatile private var running: Job? = null

    /** How many syncs have started since kendai started: each takes what was changed before it. */
    @Volatile
    var started = 0
        private set

    /** How sync is going, as it changes. */
    val state: Flow<SyncState> =
        combine(settings.folder, settings.lastSynced, syncing, problem, settings.ahead) {
                folder,
                lastSynced,
                syncing,
                problem,
                ahead ->
                SyncState(folder, lastSynced, syncing, problem = problem, ahead = ahead)
            }
            .combine(settings.others) { state, others ->
                if (state.folder == null) {
                    state
                } else {
                    val listed = listed(others)
                    state.copy(
                        devices = listOf(thisDevice()) + listed.map { it.device },
                        others = listed,
                    )
                }
            }
            .combine(progress) { state, shown -> state.copy(progress = shown) }
            .combine(retry) { state, next -> state.copy(retryAt = next?.at) }

    init {
        scope.launch {
            while (true) {
                asked.receive()
                val answered =
                    synchronized(waiting) {
                        // Those asked for since are answered by this one too.
                        asked.tryReceive()
                        waiting.toList().also { waiting.clear() }
                    }
                started++
                launch { syncOnce() }.also { running = it }.join()
                answered.forEach { it.complete(Unit) }
            }
        }
        scope.launch {
            combine(retry, inFront) { next, shown -> next.takeIf { shown } }
                .collectLatest { next ->
                    if (next != null) {
                        // By the clock, as waiting doesn't count the time the phone slept, so one
                        // whose time came out of sight goes at once; but no longer than it was to
                        // wait, should the clock be put back.
                        delay(minOf(next.at - clock(), next.wait))
                        syncSoon()
                    }
                }
        }
    }

    /**
     * Syncs soon, if sync is on: now, or once the sync running has finished. Completes when a sync
     * that started after this call has finished, however it went.
     */
    fun syncSoon(): Deferred<Unit> {
        val answer = CompletableDeferred<Unit>()
        synchronized(waiting) { waiting += answer }
        asked.trySend(Unit)
        return answer
    }

    /**
     * Syncs soon, as the user asked on Sync now: as [syncSoon] does, and one that stops in a way
     * that may need the user is tried again hourly a few times more ([tryAgainAfter]).
     */
    fun syncNow(): Deferred<Unit> {
        hourlyTries = 0
        return syncSoon()
    }

    /** Syncs through [folder] from now on, starting with a sync. */
    suspend fun syncThrough(folder: String) {
        moveOn(folder)
        syncSoon()
    }

    /** Stops syncing. What's on this device stays, and so does what's in the folder. */
    suspend fun stop() = moveOn(null)

    /**
     * Notes that Settings › Sync has said a sync brought in changes dated more than a day ahead,
     * which a clock on one of the user's devices made: this one's or another's.
     */
    suspend fun saidAhead() = settings.saidAhead()

    /**
     * The newest place another of the user's devices left the book with [fingerprint] at, with the
     * device as it last said it is, whenever it was, as sync brings them in; none while sync is
     * off, as what's here of the others then is only what was.
     */
    fun elsewhere(fingerprint: String): Flow<Elsewhere?> =
        combine(
            settings.folder,
            database.places().newestPlaceElsewhere(fingerprint),
            settings.others,
        ) { folder, place, others ->
            if (folder == null || place == null) return@combine null
            val device =
                others
                    .find { it.device == place.device }
                    ?.let { UserDevice(it.name, DeviceKind.of(it.kind)) }
            val alike = device?.kind != null && device.kind == thisDevice().kind
            Elsewhere(place.locator, place.savedAt, device, alike)
        }

    /**
     * Forgets the device with the sync id [device], as one reset, reinstalled or given away, which
     * would be listed till 30 days after it last synced: it's listed no more here, nor on the
     * others once they've synced, but comes back if it syncs again.
     */
    suspend fun forget(device: String) {
        settings.forget(device)
        syncSoon()
    }

    /**
     * The [others] that have synced in the last 30 days by this device's clock, by name. A device
     * that has stopped syncing, as one given away or reset has, drops out of the list, but not out
     * of the folder: were devices taken out there, one whose clock is far ahead would take the rest
     * out. One can be forgotten sooner ([forget]).
     */
    private fun listed(others: List<SyncedDevice>): List<OtherDevice> {
        val since = clock() - SEEN_WITHIN
        return others
            .filter { it.at >= since }
            .map { OtherDevice(it.device, UserDevice(it.name, DeviceKind.of(it.kind)), it.at) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.device.name })
    }

    /** Stops the sync running, and syncs through [folder] from now on, if any. */
    private suspend fun moveOn(folder: String?) {
        // Nothing's tried again through the folder it leaves, even while the rest is done.
        retry.value = null
        stoppedInARow = 0
        hourlyTries = 0
        // Not waited for, as a call to a server that's stopped answering can take a while to give
        // up. What it still writes in its records is safe: they name what's in a file exactly.
        running?.cancel()
        settings.syncThrough(folder)
        database.syncFiles().forget()
        // The places the old folder's devices left, which the next sync brings back from the new
        // folder's files, so a device that syncs through both is back with its own. Stopping
        // keeps them, as what's here stays.
        if (folder != null) database.syncFiles().forgetPlacesElsewhere()
        problem.value = null
    }

    private suspend fun syncOnce() {
        // Under way, it's the try that waited, if one did.
        retry.value = null
        try {
            syncThroughFolder()
        } catch (expected: CancellationException) {
            // Sync was stopped, or kendai is closing: let it. Otherwise something within cut it
            // short.
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "Something cut a sync short", expected)
            problem.value = SyncProblem.Unexpected
        } catch (expected: Throwable) {
            // Whatever else went wrong, its settings unreadable or memory run out too, ends this
            // sync alone: the next one asked for still runs.
            Log.e(TAG, "Couldn't sync", expected)
            problem.value = SyncProblem.Unexpected
        } finally {
            syncing.value = false
            progress.value = null
        }
        tryAgainAfter(problem.value)
    }

    /** Syncs through the folder, if sync is on. */
    private suspend fun syncThroughFolder() {
        val folder = settings.folder.first() ?: return
        syncing.value = true
        val report = runThrough(folder, settings.device()) ?: return
        settings.synced(folder, clock())
        problem.value = report.problem
    }

    /**
     * Has the sync that ended with [problem] tried again, if it stopped, while kendai's in front:
     * one its server didn't answer, a little later each time it stops in a row ([retryWait]). One
     * that found its folder locked, read-only or full, or went wrong in a way nobody foresaw, may
     * need the user, so it's tried an hour later, [HOURLY_TRIES] times at most till kendai starts
     * again or the user syncs ([syncNow]). One whose folder has gone, or that its server didn't let
     * in, isn't, as only the user can mend that, and trying a login again and again can lock an
     * account out.
     */
    private fun tryAgainAfter(problem: SyncProblem?) {
        val stopped = problem as? SyncProblem.Stopped
        stoppedInARow = if (stopped == null) 0 else stoppedInARow + 1
        if (stopped == null) hourlyTries = 0
        val wait =
            when (stopped) {
                null,
                SyncProblem.FolderGone,
                SyncProblem.SetUp -> null
                SyncProblem.NoAnswer -> retryWait(stoppedInARow)
                else -> hourly()
            }
        retry.value = wait?.let { Retry(clock() + it, it) }
    }

    /** An hour, as a try at a sync that may need the user waits, unless it's had its tries. */
    private fun hourly(): Long? {
        if (hourlyTries >= HOURLY_TRIES) return null
        hourlyTries++
        return LAST_RETRY
    }

    /**
     * One sync through [folder], as the device [me]: what it found, or null if the server failed
     * it, which [problem] then says.
     */
    private suspend fun runThrough(folder: String, me: String): SyncReport? =
        try {
            val now = clock()
            // What was seen while the clock was ahead goes before what this sync brings.
            database.syncedBooks().seenBy(now)
            val local = LocalData(database, me, settings, folder, thisDevice(), takenAt = now)
            val run =
                SyncRun(
                    files,
                    folder,
                    local,
                    database.syncFiles(),
                    me,
                    now = now,
                    broughtAhead = settings::broughtAhead,
                    open = openBooks(),
                    onProgress = { progress.value = it },
                )
            withContext(io) { run.run() }
        } catch (e: FileSystemException) {
            Log.w(TAG, "Couldn't sync", e)
            problem.value = problemOf(e)
            null
        } catch (e: IOException) {
            // The connection to the server lost as a file was read.
            Log.w(TAG, "Couldn't sync", e)
            problem.value = SyncProblem.NoAnswer
            null
        }

    /** A try at a sync due [at] then, [wait] after the last. */
    private data class Retry(val at: Long, val wait: Long)

    private companion object {
        const val TAG = "Sync"

        /** How recently another device has to have synced to be listed, in ms: 30 days. */
        const val SEEN_WITHIN = 30L * 24 * 60 * 60 * 1000
    }
}

/**
 * How long to wait before trying a sync again after [stopped] in a row stopped, in ms: two minutes
 * after the first, twice as long after each since, up to an hour.
 */
internal fun retryWait(stopped: Int): Long =
    minOf(FIRST_RETRY shl (stopped - 1).coerceIn(0, MOST_DOUBLINGS), LAST_RETRY)

private const val FIRST_RETRY = 2 * 60_000L
private const val LAST_RETRY = 60 * 60_000L

/**
 * How many times a sync that stopped in a way that may need the user is tried again by itself, an
 * hour apart, till kendai starts again or the user syncs.
 */
private const val HOURLY_TRIES = 3

/** How many times the wait can double, past which it's longer than [LAST_RETRY] anyway. */
private const val MOST_DOUBLINGS = 10

/** What a sync that found [SyncReport] says went wrong, if anything did. */
private val SyncReport.problem: SyncProblem.Found?
    get() =
        when {
            newer > 0 -> SyncProblem.Newer(newer)
            tooLate -> SyncProblem.TooLate
            tooBig > 0 -> SyncProblem.TooBig(tooBig)
            groupsTooBig -> SyncProblem.GroupsTooBig
            unreadable > 0 -> SyncProblem.Unreadable(unreadable)
            else -> null
        }

/** What a sync that failed with [e] says went wrong. */
private fun problemOf(e: FileSystemException): SyncProblem.Stopped =
    when (e) {
        is FileSystemException.Unreachable,
        is FileSystemException.Unreadable -> SyncProblem.NoAnswer
        is FileSystemException.NotFound -> SyncProblem.FolderGone
        is FileSystemException.AccessDenied -> SyncProblem.Locked
        is FileSystemException.Unwritable ->
            when (e.why) {
                FileSystemException.Unwritable.Why.NoSpace -> SyncProblem.Full
                FileSystemException.Unwritable.Why.ReadOnly -> SyncProblem.ReadOnly
                FileSystemException.Unwritable.Why.FullOrReadOnly -> SyncProblem.FullOrReadOnly
                // Not why the server said no: it may not say no next time.
                FileSystemException.Unwritable.Why.NameTaken,
                FileSystemException.Unwritable.Why.Other -> SyncProblem.Unexpected
            }
        is FileSystemException.AuthFailed,
        is FileSystemException.BadKey,
        is FileSystemException.SecurityKeyNeeded,
        is FileSystemException.GuestRefused,
        is FileSystemException.Incompatible,
        is FileSystemException.ShareMissing,
        is FileSystemException.HostKeyUnknown,
        is FileSystemException.HostKeyChanged -> SyncProblem.SetUp
    }
