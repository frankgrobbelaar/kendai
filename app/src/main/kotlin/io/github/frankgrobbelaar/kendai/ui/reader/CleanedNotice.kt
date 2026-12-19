package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.res.Resources
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSnackbar
import io.github.frankgrobbelaar.kendai.ui.library.shownSmaller
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

/**
 * What cleaning a book up did, said as the cleaned book opens in the reader: whether its text can
 * be searched now, it being [searchable], and how much smaller it is, if it was [shrunk].
 */
@Serializable data class Cleaned(val searchable: Boolean, val shrunk: Shrunk? = null)

/** A book shrunk [from] bytes [to] bytes. */
@Serializable data class Shrunk(val from: Long, val to: Long)

/**
 * What cleaning up [job]'s book did, to say as the book it saved opens in the reader, as the
 * design's Clean up board 9.5 has it: its text recognised, or it shrunk smaller. Null for any other
 * job, which the board has no word for, and whose book doesn't open.
 */
internal fun cleanedBy(job: Job): Cleaned? {
    val fixes = job.cleanup?.fixes ?: return null
    val shrunk =
        Shrunk(job.bytes, job.savedBytes).takeIf { fixes.shrink && shownSmaller(it.from, it.to) }
    return Cleaned(fixes.recognise, shrunk).takeIf { it.searchable || it.shrunk != null }
}

/**
 * What cleaning the book called [title] up did, as the board words it: "Router manual is searchable
 * now" or "is smaller now", and, if it was shrunk, by how much, "18 MB to 4.1 MB".
 */
internal fun Cleaned.words(title: String, resources: Resources): List<String> = buildList {
    val now = if (searchable) R.string.cleaned_searchable else R.string.cleaned_smaller
    add(resources.getString(now, title))
    shrunk?.let {
        add(resources.getString(R.string.job_size_change, sizeLabel(it.from), sizeLabel(it.to)))
    }
}

/**
 * Says what cleaning up [title] did ([cleaned]), over the cleaned book as it opens, above the bar
 * under its page, as on the design's Clean up board 9.5. It goes after a while, longer if the
 * phone's accessibility settings ask for more time to read. It's shown once: not again, nor said
 * again, as the screen turns or the reader comes back.
 */
@Composable
internal fun CleanedNotice(title: String, cleaned: Cleaned, modifier: Modifier = Modifier) {
    // Kept as said once it's shown, so turning the screen or coming back doesn't show it again.
    var said by rememberSaveable { mutableStateOf(false) }
    var shown by remember { mutableStateOf(!said) }
    SideEffect { said = true }
    if (!shown) return
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(Unit) {
        delay(
            accessibility?.calculateRecommendedTimeoutMillis(
                NOTICE_MILLIS,
                containsIcons = false,
                containsText = true,
            ) ?: NOTICE_MILLIS
        )
        shown = false
    }
    val words = cleaned.words(title, LocalResources.current)
    KendaiSnackbar(
        text = words.joinToString(" · "),
        said = words.joinToString(", "),
        modifier =
            modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .padding(bottom = ABOVE_PAGE_BAR),
    )
}

/** How long the notice stays, unless accessibility settings ask for longer. */
private const val NOTICE_MILLIS = 10_000L

/**
 * How far up from the foot of the screen the notice sits, past its own margin: above the bar under
 * the page, as on the board.
 */
private val ABOVE_PAGE_BAR = 96.dp
