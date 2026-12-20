package io.github.frankgrobbelaar.kendai.jobs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.MainActivity
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.ui.jobs.JobWords
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps kendai running while jobs run or are saved, or a book comes from its server to be opened,
 * with their progress in a notification: Android lets a foreground service carry on after the app
 * leaves the screen. It stops once nothing's left to do, leaving word of how the last job ended
 * unless kendai is in front saying so itself.
 */
class JobService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container by lazy { (application as KendaiApplication).container }
    private val jobs: Jobs by lazy { container.jobs }
    private val fetched by lazy { container.fetched }
    private val opening by lazy { fetched.opening }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var watcher: kotlinx.coroutines.Job? = null

    /** The last start asked for, so the service doesn't stop under one it hasn't seen yet. */
    private var lastStart = 0

    /**
     * When the service was asked to keep kendai going: the jobs that ended since are its to tell.
     */
    private var since = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val id = intent?.getLongExtra(EXTRA_JOB, NO_JOB) ?: NO_JOB
        when (intent?.action) {
            ACTION_PAUSE -> jobs.pause(id)
            ACTION_CANCEL -> jobs.cancel(id)
            ACTION_CALL_OFF -> fetched.cancel(id.toInt())
        }
        channel(this)
        startForeground(
            NOTIFICATION_ID,
            inHand(jobs.all.value)?.let(::progressNotification)
                ?: opening.value.firstOrNull()?.let(::openingNotification)
                ?: quietNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (watcher?.isActive != true) {
            val now = System.currentTimeMillis()
            since = intent?.getLongExtra(EXTRA_SINCE, now) ?: now
            watcher = scope.launch { watch() }
        }
        return START_NOT_STICKY
    }

    /** Android 15 caps a day's data sync: pause what's running and let the user resume it. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        jobs.pauseAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        // Whatever the watcher showed last goes with the service.
        notifications.cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    /**
     * Shows the job in hand, or else the book on its way to be opened, until there's neither, then
     * how the last job ended, and stops.
     */
    private suspend fun watch() {
        // Android limits how often a notification may change. A slow StateFlow collector skips to
        // the latest state.
        val (idle, _) =
            combine(jobs.all, opening, ::Pair).first { (all, books) ->
                val job = inHand(all)
                val book = books.firstOrNull()
                when {
                    job != null -> notifications.notify(NOTIFICATION_ID, progressNotification(job))
                    book != null -> notifications.notify(NOTIFICATION_ID, openingNotification(book))
                    else -> return@first true
                }
                delay(NOTIFY_EVERY_MILLIS)
                false
            }
        endingOf(idle)
            ?.takeUnless { container.front.shown }
            ?.let { notifications.notify(it.id.toString(), ENDING_ID, endingNotification(it)) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        // A job started meanwhile has asked for the service again: that start keeps it going, and
        // watches anew.
        stopSelfResult(lastStart)
    }

    /** The job that ended last, if it ended while the service kept kendai going. */
    private fun endingOf(all: List<Job>): Job? =
        all.maxByOrNull { it.finishedAt ?: 0 }?.takeIf { (it.finishedAt ?: 0) >= since }

    private fun progressNotification(job: Job): Notification {
        val notification =
            base(job)
                .setContentTitle(JobWords.title(job, resources))
                .setContentText(JobWords.detail(job, resources))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
        if (job.saving) {
            // A save can't be stopped halfway, and copying a few books is too quick to measure.
            notification.setProgress(0, 0, true)
        } else {
            notification.setProgress(
                PROGRESS_MAX,
                (job.progress.fraction * PROGRESS_MAX).toInt(),
                false,
            )
            // A file change can only be cancelled, as a pause in the middle of one helps nobody.
            if (job.pauses) {
                notification.addAction(
                    0,
                    getString(R.string.job_pause),
                    action(ACTION_PAUSE, job.id),
                )
            }
            notification.addAction(0, getString(R.string.cancel), action(ACTION_CANCEL, job.id))
        }
        return notification.build()
    }

    /**
     * How a job ended, kept until it's tapped or the job is saved or thrown away. Tapping a
     * converted one opens its save sheet.
     */
    private fun endingNotification(job: Job): Notification =
        base(job)
            .setContentTitle(JobWords.title(job, resources))
            .setContentText(JobWords.detail(job, resources))
            .setAutoCancel(true)
            .build()

    /**
     * A book on its way to be opened, and how far it's got; tapping it goes back to kendai, where
     * the screen waiting for it has Cancel too.
     */
    private fun openingNotification(book: FetchedBooks.Opening): Notification {
        val fraction = if (book.size > 0) book.done.toFloat() / book.size else 0f
        val back =
            Intent.makeMainActivity(ComponentName(this, MainActivity::class.java))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    back,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .setContentTitle(getString(R.string.fetch_opening, book.name))
            .setContentText(
                getString(
                    R.string.fetch_progress,
                    sizeLabel(book.done),
                    sizeLabel(book.size),
                    (fraction * PERCENT).toInt(),
                )
            )
            .setProgress(PROGRESS_MAX, (fraction * PROGRESS_MAX).toInt(), book.size == 0L)
            .addAction(0, getString(R.string.cancel), action(ACTION_CALL_OFF, book.id.toLong()))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun quietNotification(): Notification =
        base(job = null).setContentTitle(getString(R.string.job_getting_ready)).build()

    /** What every job notification shares: opening kendai's Jobs, on [job] if there is one. */
    private fun base(job: Job?) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    MainActivity.showJob(this, job?.id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )

    /** Does [name] to the job, or the book on its way to be opened, with [id]. */
    private fun action(name: String, id: Long): PendingIntent =
        PendingIntent.getService(
            this,
            0,
            Intent(this, JobService::class.java)
                .setAction(name)
                .putExtra(EXTRA_JOB, id)
                // Its own for each, so a tap acts on the one it was shown for.
                .setIdentifier("$name/$id"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    companion object {
        private const val TAG = "JobService"
        private const val CHANNEL = "jobs"
        private const val NOTIFICATION_ID = 1
        private const val ENDING_ID = 2
        private const val PROGRESS_MAX = 1000
        private const val PERCENT = 100
        private const val NOTIFY_EVERY_MILLIS = 1_000L
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_CANCEL = "cancel"
        private const val ACTION_CALL_OFF = "call-off"
        private const val EXTRA_JOB = "job"
        private const val EXTRA_SINCE = "since"
        private const val NO_JOB = -1L

        /**
         * Starts the service, if it isn't running, for jobs just started, resumed or saved. Android
         * doesn't let it start while kendai isn't on the screen; the work carries on regardless,
         * for as long as Android lets kendai run.
         */
        fun start(context: Context) {
            try {
                context.startForegroundService(
                    Intent(context, JobService::class.java)
                        // From now, as a short job can end before the service starts.
                        .putExtra(EXTRA_SINCE, System.currentTimeMillis())
                )
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Couldn't keep kendai going for its jobs", e)
            }
        }

        /** Takes away word of how the job with [id] ended, once it's saved or gone. */
        fun clearEnding(context: Context, id: Long) {
            context
                .getSystemService(NotificationManager::class.java)
                .cancel(id.toString(), ENDING_ID)
        }

        private fun channel(context: Context) {
            val channel =
                NotificationChannel(
                        CHANNEL,
                        context.getString(R.string.notification_channel_jobs),
                        NotificationManager.IMPORTANCE_LOW,
                    )
                    .apply {
                        description = context.getString(R.string.notification_channel_jobs_body)
                    }
            context
                .getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }
}

/**
 * The job a notification is about: one running that waits for a password, as that waits for the
 * user, else the one at work, else one being saved or about to start.
 */
private fun inHand(all: List<Job>): Job? {
    val running = all.filter { it.status == Job.Status.Running }
    return running.firstOrNull { it.progress.locked }
        ?: running.firstOrNull { !it.progress.waitingTurn }
        ?: running.firstOrNull()
        ?: all.firstOrNull { it.busy }
}

/** Running, waiting its turn or being saved: what keeps the service going. */
private val Job.busy: Boolean
    get() = status == Job.Status.Running || status == Job.Status.Queued || saving
