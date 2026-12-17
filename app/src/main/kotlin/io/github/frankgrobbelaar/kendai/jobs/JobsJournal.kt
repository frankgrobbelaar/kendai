package io.github.frankgrobbelaar.kendai.jobs

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The jobs, written down in [file] so they outlive kendai being closed. */
internal class JobsJournal(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * What's written down: the [jobs], and the [leftovers], change jobs forgotten before what they
     * were in the middle of could be undone, kept until it is.
     */
    @Serializable
    data class Written(val jobs: List<Job> = emptyList(), val leftovers: List<Job> = emptyList())

    /** What was written down last, or nothing. */
    fun read(): Written {
        if (!file.isFile) return Written()
        return try {
            val text = file.readText()
            // An older kendai wrote the jobs down on their own.
            if (text.trimStart().startsWith('[')) Written(json.decodeFromString<List<Job>>(text))
            else json.decodeFromString<Written>(text)
        } catch (_: IllegalArgumentException) {
            // Kept differently by an older kendai, or cut short: the jobs start afresh.
            Written()
        } catch (_: IOException) {
            Written()
        }
    }

    /**
     * Writes [written] down whole, in place of what was there, so being stopped half way, even by
     * the power going, leaves one or the other.
     */
    fun write(written: Written) {
        file.parentFile?.mkdirs()
        val part = File(file.parentFile, "${file.name}.part")
        FileOutputStream(part).use { out ->
            out.write(json.encodeToString(written).toByteArray())
            out.fd.sync()
        }
        if (!part.renameTo(file)) throw IOException("Couldn't write ${file.name}")
    }
}
