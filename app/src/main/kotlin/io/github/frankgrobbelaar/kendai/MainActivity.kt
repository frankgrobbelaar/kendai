package io.github.frankgrobbelaar.kendai

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.frankgrobbelaar.kendai.ui.ChosenTheme
import io.github.frankgrobbelaar.kendai.ui.KendaiRoot
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /**
     * While a book is open, what a key does to it: true when it turned a page, so the key does
     * nothing else, as the volume keys and an e-ink reader's page-turn buttons do.
     */
    var pageKeys: ((KeyEvent) -> Boolean)? = null

    // Activity's dispatchKeyEvent is public; androidx marks its own override of it restricted,
    // which calling through to it trips. Keys go to the open book before anything else sees them.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        pageKeys?.invoke(event) == true || super.dispatchKeyEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as KendaiApplication).container
        lifecycle.addObserver(container.front)
        val updates = container.updates
        // Each time kendai comes up, it asks GitHub for a new version if a day has gone by.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { updates.checkIfDue() }
        }
        setContent { ChosenTheme { KendaiRoot() } }
        // Asked as it's first opened; one made again, as after turning the phone, was asked then.
        if (savedInstanceState == null) {
            container.sync.syncSoon()
            showAsked(intent)
        }
    }

    override fun onStop() {
        super.onStop()
        // A place waiting to sync goes as the device may be put down, not as the phone turns.
        if (!isChangingConfigurations) {
            (application as KendaiApplication).container.syncMoments.backgrounded()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showAsked(intent)
    }

    /** A job's notification opens it in Jobs. */
    private fun showAsked(intent: Intent) {
        // Only through kendai's own way in, which no other app can use, and once: reopened from
        // Recents, it's the old request again.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (intent.component?.className != SHOW_JOB || fromRecents) return
        val id = intent.getLongExtra(EXTRA_JOB, NO_JOB).takeIf { it != NO_JOB }
        (application as KendaiApplication).container.showJob(id)
    }

    companion object {
        /** The manifest's way in to this screen for showing a job, not exported. */
        private const val SHOW_JOB = "io.github.frankgrobbelaar.kendai.ShowJob"
        private const val EXTRA_JOB = "job"
        private const val NO_JOB = -1L

        /** Opens kendai's Jobs, on the job with [id] if there is one. */
        fun showJob(context: Context, id: Long?): Intent =
            Intent()
                .setClassName(context, SHOW_JOB)
                .putExtra(EXTRA_JOB, id ?: NO_JOB)
                // Its own for each job, so a notification opens its job even once others are shown.
                .setIdentifier("job/${id ?: NO_JOB}")
    }
}
