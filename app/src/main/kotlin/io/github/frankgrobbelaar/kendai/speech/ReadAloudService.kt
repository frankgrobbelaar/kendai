package io.github.frankgrobbelaar.kendai.speech

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.MainActivity
import io.github.frankgrobbelaar.kendai.R
import kotlinx.coroutines.launch

/**
 * Keeps a book being read aloud going while kendai is out of sight, with its controls in a
 * notification, on the lock screen and on headphones: Media3's session service around the speech
 * reader, which Android lets play on in the foreground. It stops once nothing is read aloud.
 */
class ReadAloudService : MediaSessionService() {
    private val readAloud by lazy { (application as KendaiApplication).container.readAloud }
    private var session: MediaSession? = null

    // The notification's own channel and icon are Media3's to change, it says.
    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(CHANNEL)
                .setChannelName(R.string.notification_channel_read_aloud)
                .setNotificationId(NOTIFICATION_ID)
                .build()
                .apply { setSmallIcon(R.drawable.ic_notification_read_aloud) }
        )
        lifecycleScope.launch { readAloud.speech.collect(::show) }
    }

    /** Shows [speech] in a media session of its own, or stops the service if there's none. */
    private fun show(speech: Speech?) {
        session?.let {
            removeSession(it)
            it.release()
        }
        session = speech?.let {
            MediaSession.Builder(this, it.player).setSessionActivity(openKendai()).build()
        }
        session?.let(::addSession) ?: stopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }

    /** The notification opens kendai, on the book being read. */
    private fun openKendai(): PendingIntent =
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private const val TAG = "ReadAloudService"
        private const val CHANNEL = "read_aloud"

        /** Its own, apart from the jobs' notifications. */
        private const val NOTIFICATION_ID = 3

        /**
         * Starts the service for a book that's just started being read aloud. Android doesn't let
         * it start once kendai has left the screen; the book is read regardless, without the
         * notification, for as long as Android lets kendai run.
         */
        fun start(context: Context) {
            try {
                context.startService(Intent(context, ReadAloudService::class.java))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Couldn't show the book being read aloud", e)
            }
        }
    }
}
