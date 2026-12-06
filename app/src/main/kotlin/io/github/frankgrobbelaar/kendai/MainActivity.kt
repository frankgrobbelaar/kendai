package io.github.frankgrobbelaar.kendai

import android.annotation.SuppressLint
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
        val updates = (application as KendaiApplication).container.updates
        // Each time kendai comes up, it asks GitHub for a new version if a day has gone by.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { updates.checkIfDue() }
        }
        setContent { ChosenTheme { KendaiRoot() } }
    }
}
