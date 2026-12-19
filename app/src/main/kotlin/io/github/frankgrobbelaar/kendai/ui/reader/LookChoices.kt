package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The look of every reflowed book, which the reader's Appearance sheet and Settings › Reading
 * defaults both set: each choice is saved in [scope] as it's made.
 */
class LookChoices(private val settings: KendaiSettings, private val scope: CoroutineScope) {
    fun setTheme(theme: ReadingTheme) = change { settings.setReadingTheme(theme) }

    /** Night, or back from it to the day theme. */
    fun toggleNight() = change { settings.toggleNight() }

    fun setFont(font: ReadingFont) = change { settings.setReadingFont(font) }

    /** The text a size larger, or smaller for a negative [steps]. */
    fun stepSize(steps: Int) = change { settings.stepReadingSize(steps) }

    fun setSpacing(spacing: Spacing) = change { settings.setReadingSpacing(spacing) }

    fun setMargins(margins: Margins) = change { settings.setReadingMargins(margins) }

    fun setJustify(justify: Boolean) = change { settings.setReadingJustify(justify) }

    /** What the look's controls do, for a screen that shows them. */
    val actions =
        LookActions(
            setTheme = ::setTheme,
            setFont = ::setFont,
            stepSize = ::stepSize,
            setSpacing = ::setSpacing,
            setMargins = ::setMargins,
            setJustify = ::setJustify,
        )

    private fun change(choose: suspend () -> Unit) {
        scope.launch { choose() }
    }
}

/** What the look's controls change: the look of every reflowed book. */
@Immutable
class LookActions(
    val setTheme: (ReadingTheme) -> Unit,
    val setFont: (ReadingFont) -> Unit,
    /** The text a size larger, or smaller for a negative step. */
    val stepSize: (Int) -> Unit,
    val setSpacing: (Spacing) -> Unit,
    val setMargins: (Margins) -> Unit,
    val setJustify: (Boolean) -> Unit,
)
