package io.github.frankgrobbelaar.kendai.ui.jobs

import android.content.res.Resources
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.jobs.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

/**
 * Has TalkBack say how each job that ends while kendai is on the screen ended, once and briefly:
 * "Converted Kokoro to EPUB", or "Converting Kokoro to EPUB stopped". It's a polite live region
 * that's always there, as TalkBack hears a region only as it changes, and Android 16 deprecated
 * announcing any other way: a dot that draws nothing, over the screens, as TalkBack leaves out a
 * node with no size or one under another. What it says, and when, is [JobEndingWords]'s.
 */
@Composable
internal fun JobEndings(jobs: Flow<List<Job>>, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val words =
        remember(jobs, resources, scope) { JobEndingWords(jobs, scope) { endingOf(it, resources) } }
    val said by words.said.collectAsStateWithLifecycle()
    Box(
        modifier.size(1.dp).clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            said?.let { contentDescription = it }
        }
    )
}

/**
 * What [JobEndings] says of the [jobs] that end, in the words [wordsOf] gives: for a few seconds,
 * then nothing, so TalkBack doesn't come on them later. Jobs that end close together, the next
 * before the first is said, are said together, in the order they ended. It follows the jobs only
 * while [said] is collected, as it is while kendai is on the screen, and afresh each time, from
 * what they are then: a job that ends while kendai is away is told of by its notification instead,
 * and isn't said as kendai comes back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class JobEndingWords(
    jobs: Flow<List<Job>>,
    scope: CoroutineScope,
    wordsOf: (Job) -> String,
) {
    val said: StateFlow<String?> = flow {
        // The jobs that have ended and haven't been said yet, as another can end first.
        var unsaid = emptyList<Job>()
        endedOf(jobs)
            .transformLatest { ended ->
                unsaid = unsaid.filter { job -> ended.none { it.id == job.id } } + ended
                // Compose tells TalkBack of changes 100 ms at a time, so the words showing
                // go for longer than that first: words the same as those are heard as new.
                emit(null)
                delay(BETWEEN_MILLIS)
                emit(unsaid.joinToString(". ", transform = wordsOf))
                unsaid = emptyList()
                delay(SAID_FOR_MILLIS)
                emit(null)
            }
            .collect(::emit)
    }
        .stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)
}

/** The jobs that end as [jobs] changes, from the first list it gives. */
private fun endedOf(jobs: Flow<List<Job>>): Flow<List<Job>> = flow {
    var before: List<Job>? = null
    jobs.collect { now ->
        val ended = before?.let { endedBetween(it, now) }.orEmpty()
        if (ended.isNotEmpty()) emit(ended)
        before = now
    }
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

/** How long the words are put away before new ones are said. */
private const val BETWEEN_MILLIS = 200L

/** How long how a job ended stays for TalkBack to say, after which it goes. */
private const val SAID_FOR_MILLIS = 5_000L
