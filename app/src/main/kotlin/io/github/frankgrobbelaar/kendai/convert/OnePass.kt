package io.github.frankgrobbelaar.kendai.convert

import java.util.regex.Matcher

/**
 * [input] with each match of this replaced by what [replace] makes of it, in one pass, telling
 * [tick] every [REPORT_EVERY] matches, or sooner if they're [TICK_CHARS] apart, so Cancel, which
 * [tick] throws for, stops it soon. The same [input] if nothing matches.
 *
 * One Matcher finds each match after the last. Kotlin's own `replace` with a function, and
 * `findAll`, start a Matcher for each match, and on Android each start copies the whole text, so a
 * pass over a big text with many matches would take time in the square of its length. Android's
 * matcher reads its own copy of the text, too, so a pass can only tell how far it's got between
 * matches.
 */
internal inline fun Regex.replaceIn(
    input: String,
    noinline tick: () -> Unit = {},
    replace: (Matched) -> CharSequence,
): String {
    val matcher = toPattern().matcher(input)
    val ticks = Ticks(tick)
    if (!matcher.find()) {
        ticks.end(input.length)
        return input
    }
    val replaced = StringBuilder(input.length)
    var copied = 0
    do {
        replaced.append(input, copied, matcher.start()).append(replace(Matched(matcher)))
        copied = matcher.end()
        ticks.at(copied)
    } while (matcher.find())
    ticks.end(input.length)
    return replaced.append(input, copied, input.length).toString()
}

/**
 * Does [action] with each match of this in [input], in turn, in one pass, telling [tick] as
 * [replaceIn] does.
 */
internal inline fun Regex.forEachIn(
    input: String,
    noinline tick: () -> Unit = {},
    action: (Matched) -> Unit,
) {
    val matcher = toPattern().matcher(input)
    val ticks = Ticks(tick)
    while (matcher.find()) {
        action(Matched(matcher))
        ticks.at(matcher.end())
    }
    ticks.end(input.length)
}

/**
 * A pattern's part for what's in an element named [name], up to its end tag: anything but a tag of
 * that name, which it stops at, an end tag or another start. Unlike `.*?`, which would look through
 * the rest of the text for an end tag that never comes, again from each of many starts, as in a
 * damaged book, it never reads past the next start, so a pass reads the text about once. [name] is
 * itself a pattern, as `h[1-6]` is.
 */
internal fun inside(name: String): String = """[^<]*+(?:<(?!/?$name\b)[^<]*+)*+"""

/**
 * The first match of this in [input], each of which ends with [close], as an element's end tag ends
 * it: looked for only up to the last [close], so a pattern looking ahead for one doesn't read the
 * rest of the text again from each of many starts after it, as a damaged book's can have.
 */
internal fun Regex.findClosed(input: String, close: String): MatchResult? {
    val last = input.lastIndexOf(close, ignoreCase = true)
    return if (last < 0) null else find(input.substring(0, last + close.length))
}

/** A match a pass is at, which holds only until the pass goes on. */
@JvmInline
internal value class Matched(private val matcher: Matcher) {
    val value: String
        get() = matcher.group()

    val range: IntRange
        get() = matcher.start() until matcher.end()

    /** What the group numbered [group] took, or nothing if it took no part. */
    operator fun get(group: Int): String = matcher.group(group).orEmpty()
}

/**
 * Tells [tick] every [REPORT_EVERY] matches of a pass, or once it has gone [TICK_CHARS] past where
 * it last did, as to its end, which a big text without a match takes a while to get to.
 */
internal class Ticks(private val tick: () -> Unit) {
    private var matches = 0
    private var ticked = 0

    /** Counts a match that ends [at]. */
    fun at(at: Int) {
        if (++matches % REPORT_EVERY == 0 || at - ticked >= TICK_CHARS) {
            ticked = at
            tick()
        }
    }

    /** Counts the end of the text, [at]. */
    fun end(at: Int) {
        if (at - ticked >= TICK_CHARS) tick()
    }
}
