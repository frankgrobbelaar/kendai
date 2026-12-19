package io.github.frankgrobbelaar.kendai.jobs

import java.io.File
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The jobs written down, and read again as kendai starts. */
class JobsJournalTest {
    @get:Rule val folder = TemporaryFolder()

    private val kokoro = JobBook("/Books/Kokoro.epub", "Kokoro", "k")

    @Test
    fun `a job that can't be read is left out, and the others are read`() {
        val file = File(folder.root, "jobs.json")
        val journal = JobsJournal(file)
        val jobs = listOf(Job(1, null, listOf(kokoro)), Job(2, null, listOf(kokoro)))
        journal.write(JobsJournal.Written(jobs, leftovers = jobs.map { it.copy(id = it.id + 2) }))
        // As a later kendai might write them, with a status this one doesn't know.
        file.writeText(
            file
                .readText()
                .replace(""""id":1,""", """"id":1,"status":"Dreaming",""")
                .replace(""""id":4,""", """"id":4,"status":"Dreaming",""")
        )

        val read = journal.read()

        assertEquals(listOf(2L), read.jobs.map { it.id })
        assertEquals(listOf(3L), read.leftovers.map { it.id })
    }

    @Test
    fun `jobs an older kendai wrote down on their own are read`() {
        val file = File(folder.root, "jobs.json")
        JobsJournal(file).write(JobsJournal.Written(listOf(Job(1, null, listOf(kokoro)))))
        file.writeText(file.readText().substringAfter(""""jobs":""").substringBeforeLast('}'))

        assertEquals(listOf(1L), JobsJournal(file).read().jobs.map { it.id })
    }

    @Test
    fun `a journal that isn't one reads as no jobs`() {
        val file = File(folder.root, "jobs.json")
        file.writeText("""{"jobs":[{"id":1,""")

        assertEquals(JobsJournal.Written(), JobsJournal(file).read())
    }

    @Test
    fun `the names the journal has written enums and kinds of change by are still read`() {
        val names = namesIn(JobsJournal.Written.serializer().descriptor)

        // Renaming or removing one loses the jobs written down with it: one renamed keeps its old
        // name with @SerialName. One added can go in WRITTEN, to be kept as it is too.
        val lost = WRITTEN.mapValues { (type, written) -> written - names[type].orEmpty().toSet() }
        assertEquals(emptyMap<String, List<String>>(), lost.filterValues { it.isNotEmpty() })
    }

    /**
     * The names each enum's entries, and each sealed class's kinds, are written by, within
     * [descriptor], by the enum's or the class's own name.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private fun namesIn(
        descriptor: SerialDescriptor,
        names: MutableMap<String, List<String>> = sortedMapOf(),
        seen: MutableSet<String> = mutableSetOf(),
    ): Map<String, List<String>> {
        val name = descriptor.serialName.removeSuffix("?")
        // Every list or map is gone through, as they share their names whatever they hold.
        val holder = descriptor.kind == StructureKind.LIST || descriptor.kind == StructureKind.MAP
        if (!holder && !seen.add(descriptor.serialName)) return names
        when (descriptor.kind) {
            SerialKind.ENUM -> names[name] = descriptor.elementNames.toList()
            PolymorphicKind.SEALED ->
                names[name] = descriptor.getElementDescriptor(1).elementNames.toList()
            else -> Unit
        }
        descriptor.elementDescriptors.forEach { namesIn(it, names, seen) }
        return names
    }

    private companion object {
        const val KENDAI = "io.github.frankgrobbelaar.kendai"

        /** The names jobs are written down with, as kendai has written them. */
        val WRITTEN =
            mapOf(
                "$KENDAI.books.FetchFailure" to
                    listOf(
                        "OutOfReach",
                        "Gone",
                        "ServerGone",
                        "LoginRefused",
                        "GuestRefused",
                        "BadKey",
                        "SecurityKey",
                        "Incompatible",
                        "ShareMissing",
                        "KeyChanged",
                        "KeyUnknown",
                        "Locked",
                        "Unreadable",
                        "NoRoom",
                    ),
                "$KENDAI.cleanup.Half" to listOf("Left", "Right"),
                "$KENDAI.cleanup.NewCover" to listOf("page", "picture"),
                "$KENDAI.convert.ConvertFailure" to
                    listOf(
                        "Missing",
                        "Damaged",
                        "NoSpace",
                        "TooBig",
                        "Locked",
                        "Password",
                        "NoText",
                        "Blank",
                        "NotSmaller",
                        "NoLanguage",
                        "NoRecogniser",
                        "NotSaved",
                        "NotFetched",
                    ),
                "$KENDAI.convert.TextEncoding" to
                    listOf(
                        "Utf8",
                        "Dos",
                        "ShiftJis",
                        "EucJp",
                        "Windows1250",
                        "Windows1251",
                        "Koi8R",
                        "Gb18030",
                        "Big5",
                        "EucKr",
                        "Utf16Le",
                        "Utf16Be",
                        "Windows1252",
                    ),
                "$KENDAI.jobs.ChangeFailure" to
                    listOf(
                        "Gone",
                        "Locked",
                        "ReadOnly",
                        "NoSpace",
                        "OutOfReach",
                        "Refused",
                        "Failed",
                        "Changed",
                        "Unchecked",
                    ),
                "$KENDAI.jobs.FileChange" to listOf("delete", "move", "rename"),
                "$KENDAI.jobs.Job.Status" to
                    listOf("Queued", "Running", "Paused", "Ready", "Stopped", "Saved"),
                "$KENDAI.library.BookFormat" to
                    listOf(
                        "Epub",
                        "Fb2",
                        "Mobi",
                        "Azw",
                        "Azw3",
                        "Pdf",
                        "Cbz",
                        "Cbr",
                        "Cb7",
                        "Cbt",
                        "Txt",
                        "Markdown",
                        "Html",
                    ),
            )
    }
}
