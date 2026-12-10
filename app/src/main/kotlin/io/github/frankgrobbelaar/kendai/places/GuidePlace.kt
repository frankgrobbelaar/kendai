package io.github.frankgrobbelaar.kendai.places

import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType

/**
 * Where a plain-text guide was left: the line at the top of the screen, counting from 0, how far
 * [down] it the screen's top edge is, in rows of text, as a line that wraps has more than one, the
 * [size] of type, in sp, the reader zoomed the guide to, null while it fits the screen, and how far
 * [across] the guide the screen's left edge is, in its columns, as it pans while it's zoomed in.
 */
data class GuidePlace(
    val line: Int,
    val down: Float = 0f,
    val size: Float? = null,
    val across: Float = 0f,
)

/**
 * The place as Readium's locator, in a guide of [lines] lines, saying it's [through] that share of
 * the guide, from 0 to 1: as far as the screen shows, so the end of a guide is all of it.
 */
fun GuidePlace.toLocator(lines: Int, through: Double = (line + 1.0) / lines.coerceAtLeast(1)) =
    Locator(
        href = GUIDE,
        mediaType = MediaType.TEXT,
        locations =
            Locator.Locations(
                fragments = listOf("$LINE${line + 1}"),
                position = line + 1,
                totalProgression = through.coerceIn(0.0, 1.0),
                otherLocations =
                    listOfNotNull(
                            DOWN to down.toDouble(),
                            size?.let { SIZE to it.toDouble() },
                            across.takeIf { it > 0f }?.let { ACROSS to it.toDouble() },
                        )
                        .toMap(),
            ),
    )

/** The guide place a locator saved by [toLocator] holds, or null if it holds none. */
fun Locator.toGuidePlace(): GuidePlace? {
    if (href != GUIDE) return null
    val line =
        locations.position
            ?: locations.fragments.firstNotNullOfOrNull { it.removePrefix(LINE).toIntOrNull() }
            ?: return null
    fun number(key: String) =
        (locations.otherLocations[key] as? Number)?.toFloat()?.takeIf { it.isFinite() }
    return GuidePlace(
        line = (line - 1).coerceAtLeast(0),
        down = number(DOWN)?.coerceAtLeast(0f) ?: 0f,
        size = number(SIZE)?.takeIf { it > 0f },
        across = number(ACROSS)?.coerceAtLeast(0f) ?: 0f,
    )
}

private val GUIDE = checkNotNull(Url("guide"))
private const val LINE = "line="
private const val DOWN = "down"
private const val SIZE = "size"
private const val ACROSS = "across"
