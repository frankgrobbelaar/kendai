package io.github.frankgrobbelaar.kendai.library

import java.text.Normalizer
import java.util.Locale

/**
 * The authors the database's migrations write, parted as kendai parted them when each migration was
 * made, and kept so: a database migrates the same however kendai comes to part authors later.
 */
internal object MigratedAuthors {
    /**
     * The authors a book's one line of them names, as version 10 parts them
     * ([LibraryDatabase.ReadDetailsAgain]): a comic's parted by commas, a PDF's by semicolons, any
     * other book's line one author. [format] is as the database names it.
     */
    fun ofVersion10(line: String, format: String): List<String> =
        once(
            when (format) {
                "Cbz",
                "Cbr",
                "Cb7",
                "Cbt" -> line.split(',')
                "Pdf" -> line.split(';')
                else -> listOf(line)
            }
        )

    /**
     * The authors a PDF's Author without a semicolon names, as version 15 parts them
     * ([LibraryDatabase.PartPdfAuthors]): those it lists with commas or "and" (or "&"), where each
     * name they part is a person's whole name, two words or more, each starting with a capital, the
     * last no initial, and it isn't two parted by a comma alone, one name's; else its whole line.
     */
    fun ofVersion15(line: String): List<String> {
        val names = line.split(LISTED).map(::tidy).filter { it.isNotEmpty() }
        val listed =
            LISTED.findAll(line).singleOrNull()?.value?.trim() != "," &&
                names.size > 1 &&
                names.all(::wholeName)
        return once(if (listed) names else listOf(line))
    }

    private fun wholeName(name: String): Boolean {
        val words = name.split(' ')
        return words.size > 1 &&
            words.all { it.first().isUpperCase() } &&
            !INITIAL.matches(words.last())
    }

    /** [names] with their spaces tidied, each once however it's spaced or cased, none empty. */
    private fun once(names: List<String>): List<String> =
        names
            .map(::tidy)
            .filter { it.isNotEmpty() }
            .distinctBy { Normalizer.normalize(it, Normalizer.Form.NFC).lowercase(Locale.ROOT) }

    private fun tidy(name: String): String = name.trim().replace(SPACES, " ")

    private val LISTED =
        Regex("""\s*,\s*(?:(?:and|&)\s+)?|\s+(?:and|&)\s+""", RegexOption.IGNORE_CASE)
    private val INITIAL = Regex("""\p{L}\.?""")
    private val SPACES = Regex("\\s+")
}
