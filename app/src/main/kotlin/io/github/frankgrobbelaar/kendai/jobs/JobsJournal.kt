package io.github.frankgrobbelaar.kendai.jobs

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The jobs, written down in [file] so they outlive kendai being closed. */
internal class JobsJournal(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * What's written down: the [jobs], and the [leftovers], change jobs forgotten before what they
     * were in the middle of could be undone, kept until it is.
     */
    @Serializable
    data class Written(val jobs: List<Job> = emptyList(), val leftovers: List<Job> = emptyList())

    /**
     * What was written down last, or nothing. Each job is read on its own, so one this kendai can't
     * read, as one kept differently by an older kendai, is left out, rather than all of them.
     */
    fun read(): Written {
        if (!file.isFile) return Written()
        return try {
            when (val written = json.parseToJsonElement(file.readText())) {
                // An older kendai wrote the jobs down on their own.
                is JsonArray -> Written(jobsIn(written))
                is JsonObject -> Written(jobsIn(written["jobs"]), jobsIn(written["leftovers"]))
                else -> Written()
            }
        } catch (_: IllegalArgumentException) {
            // Cut short: the jobs start afresh.
            Written()
        } catch (_: IOException) {
            Written()
        }
    }

    /** The jobs in [list] that can be read. */
    private fun jobsIn(list: JsonElement?): List<Job> =
        (list as? JsonArray).orEmpty().mapNotNull { job ->
            try {
                json.decodeFromJsonElement(Job.serializer(), job)
            } catch (_: IllegalArgumentException) {
                null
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
