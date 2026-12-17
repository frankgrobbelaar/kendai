package io.github.frankgrobbelaar.kendai.files

import java.text.BreakIterator

/**
 * The longest name a file can have, in bytes: Android's own storage takes 255 UTF-8 bytes, and FAT,
 * exFAT and SMB 255 characters, which is never fewer.
 */
private const val LONGEST_NAME = 255

/** What FAT and exFAT, as on an SD card, and SMB servers won't take in a name, nor Linux '/'. */
private const val NOT_IN_NAMES = "\\/:*?\"<>|"

/** The characters [name] has that no file's name may, as FAT, exFAT and SMB say. */
fun badCharactersIn(name: String): Set<Char> =
    name.filter { it in NOT_IN_NAMES || it.isISOControl() }.toSet()

/**
 * [base], made a name any storage takes: what FAT, exFAT and SMB won't have becomes what's nearest,
 * as "Holmes: The Hound" becomes "Holmes - The Hound", and spaces and dots at its ends go, as
 * Windows drops those at the end and a dot at the start hides a file.
 */
fun cleanName(base: String): String =
    base
        .map {
            when {
                it == ':' -> " -"
                it == '/' || it == '\\' || it == '|' -> "-"
                it == '"' -> "'"
                it in NOT_IN_NAMES -> ""
                it.isISOControl() -> " "
                else -> it.toString()
            }
        }
        .joinToString("")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '.')

/**
 * [name] made one any storage takes, as a file moved from a server that takes more needs: "Holmes:
 * The Hound.epub" becomes "Holmes - The Hound.epub". One with nothing left to it stays as it is.
 */
fun portableName(name: String): String {
    val base = baseOf(name)
    return fittedName(cleanName(base).ifEmpty { base }, extensionOf(name))
}

/**
 * The file name from [base] and [extension], [base] cut short if the two are longer than a name can
 * be ([cutToBytes]), keeping [suffix], as a number, at its end.
 */
fun fittedName(base: String, extension: String, suffix: String = ""): String {
    val end = suffix + if (extension.isEmpty()) "" else ".$extension"
    return base.cutToBytes(LONGEST_NAME - end.toByteArray().size).trimEnd(' ', '.') + end
}

/**
 * As much of the start of this as takes no more than [bytes] in UTF-8, cut between characters as
 * they're seen ([BreakIterator]'s), never inside one, so a letter keeps its accent, and a flag or
 * an emoji made of several, as a family is, stays whole.
 */
fun String.cutToBytes(bytes: Int): String {
    if (toByteArray().size <= bytes) return this
    val characters = BreakIterator.getCharacterInstance().apply { setText(this@cutToBytes) }
    var end = 0
    var used = 0
    var next = characters.next()
    while (next != BreakIterator.DONE) {
        used += substring(end, next).toByteArray().size
        if (used > bytes) break
        end = next
        next = characters.next()
    }
    return substring(0, end)
}

/**
 * [name], or the first of "Kokoro (1).epub", "Kokoro (2).epub" and on that isn't [taken]: names in
 * lower case, as storage that doesn't tell cases apart would take one for the other.
 */
fun freeName(name: String, taken: Set<String>): String {
    if (name.lowercase() !in taken) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 }
    val base = if (dot == null) name else name.substring(0, dot)
    val extension = if (dot == null) "" else name.substring(dot + 1)
    return generateSequence(1) { it + 1 }
        .map { fittedName(base, extension, " ($it)") }
        .first { it.lowercase() !in taken }
}

/** The extension of the file called [name], as "epub", or "" for none. */
fun extensionOf(name: String): String =
    name
        .substringAfterLast('.', "")
        .takeIf {
            name.lastIndexOf('.') > 0
        }
        .orEmpty()

/** [name] without its extension. */
fun baseOf(name: String): String =
    if (name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name
