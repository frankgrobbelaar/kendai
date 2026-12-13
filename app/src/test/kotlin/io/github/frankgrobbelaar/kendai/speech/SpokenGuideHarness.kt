@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.speech

import io.github.frankgrobbelaar.kendai.books.Guide
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.Opening
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import java.io.File
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.tokenizer.TextUnit

/**
 * What the tests of reading a guide aloud share: guides of their lines, and what's read of them.
 */
open class SpokenGuideHarness {
    @get:Rule val folder = TemporaryFolder()

    private val guides by lazy { Guides(File(folder.root, "guides")) }
    /** The guides the test opened, in order. */
    protected val opened = mutableListOf<Guide>()

    @After
    fun closeGuides() {
        opened.forEach(Guide::close)
    }

    /** A guide of [lines], closed once the test is done. */
    private suspend fun guideOf(lines: List<String>): Guide {
        val name = "Guide ${opened.size + 1}"
        val file = SampleGuides.write(File(folder.root, "$name.txt"), lines.joinToString("\n"))
        return (guides.open(file.path, name) as Opening.Ready).book.also(opened::add)
    }

    internal suspend fun spokenOf(lines: List<String>) = SpokenGuide(guideOf(lines), "A guide")

    /**
     * A guide of [lines] as read aloud, its lines read through [read], which hears the first line
     * of each part read, and can keep it waiting.
     */
    internal suspend fun spokenOf(lines: List<String>, read: suspend (Int) -> Unit): SpokenGuide {
        val guide = guideOf(lines)
        return SpokenGuide(guide.index, "A guide") { from, to ->
            read(from)
            guide.lines(from, to)
        }
    }

    /**
     * The sentences Readium's speech reader reads in [spoken] from [start], as it reads them: the
     * content of the guide's publication, split into sentences.
     */
    internal suspend fun sentencesFrom(spoken: SpokenGuide, start: Locator): List<Locator> {
        val content = checkNotNull(spoken.publication.content(start)).iterator()
        val sentences = TextContentTokenizer(language = null, unit = TextUnit.Sentence)
        return buildList {
            while (content.hasNext()) {
                for (element in sentences.tokenize(content.next())) {
                    (element as? Content.TextElement)?.segments?.forEach { add(it.locator) }
                }
            }
        }
    }

    /** The sentences read in [spoken] from the top of line [from], if there's any to read. */
    internal suspend fun sentencesOf(spoken: SpokenGuide, from: Int = 0): List<Locator> =
        spoken.startAt(from)?.let { sentencesFrom(spoken, spoken.readFrom(it)) }.orEmpty()

    /** What's read aloud of [spoken], from the top of line [from]. */
    internal suspend fun said(spoken: SpokenGuide, from: Int = 0): List<String?> =
        sentencesOf(spoken, from).map { it.text.highlight }
}
