package io.github.frankgrobbelaar.kendai.ui.jobs

import android.content.res.Resources
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.jobs.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/**
 * Has TalkBack say how each job that ends while kendai is on the screen ended, once and briefly:
 * "Converted Kokoro to EPUB", or "Converting Kokoro to EPUB stopped". It's a polite live region
 * that's always there, as TalkBack hears a region only as it changes, and Android 16 deprecated
 * announcing any other way: a dot that draws nothing, over the screens, as TalkBack leaves out a
 * node with no size or one under another. The words go after a few seconds, so TalkBack doesn't
 * come on them later. A job that ends while kendai is away is told of by its notification instead,
 * so what ended then isn't said as kendai comes back.
 */
@Composable
internal fun JobEndings(jobs: Flow<List<Job>>, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(jobs, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // What the jobs were as kendai came into sight: they've ended since, if they end.
            var before: List<Job>? = null
            jobs.collect { now ->
                val ended = before?.let { endedBetween(it, now) }.orEmpty()
                if (ended.isNotEmpty()) said = ended.joinToString(". ") { endingOf(it, resources) }
                before = now
            }
        }
    }
    LaunchedEffect(said) {
        if (said != null) {
            delay(SAID_FOR_MILLIS)
            said = null
        }
    }
    Box(
        modifier.size(1.dp).clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            said?.let { contentDescription = it }
        }
    )
}

/**
 * The jobs in [now] that were running, waiting or paused in [before] and have ended since:
 * converted, saved, kept or stopped. One cancelled is gone, and isn't among them.
 */
internal fun endedBetween(before: List<Job>, now: List<Job>): List<Job> {
    val going = before.filter { it.active }.mapTo(HashSet()) { it.id }
    return now.filter { it.id in going && !it.active }
}

/**
 * How [job] ended, in a few words: "Converted Kokoro to EPUB", or "Converting Kokoro to EPUB
 * stopped".
 */
internal fun endingOf(job: Job, resources: Resources): String {
    val title = JobWords.title(job, resources)
    return if (job.status == Job.Status.Stopped) {
        resources.getString(R.string.job_ended_stopped, title)
    } else {
        title
    }
}

/** How long how a job ended stays for TalkBack to say, after which it goes. */
private const val SAID_FOR_MILLIS = 5_000L
