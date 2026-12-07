package io.github.frankgrobbelaar.kendai.jobs

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.serialization.json.Json

/** The jobs, written down in [file] so they outlive kendai being closed. */
internal class JobsJournal(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The jobs written down last, or none. */
    fun read(): List<Job> {
        if (!file.isFile) return emptyList()
        return try {
            json.decodeFromString<List<Job>>(file.readText())
        } catch (_: IllegalArgumentException) {
            // Kept differently by an older kendai, or cut short: the jobs start afresh.
            emptyList()
        } catch (_: IOException) {
            emptyList()
        }
    }

    /**
     * Writes [jobs] down whole, in place of what was there, so being stopped half way, even by the
     * power going, leaves one or the other.
     */
    fun write(jobs: List<Job>) {
        file.parentFile?.mkdirs()
        val part = File(file.parentFile, "${file.name}.part")
        FileOutputStream(part).use { out ->
            out.write(json.encodeToString(jobs).toByteArray())
            out.fd.sync()
        }
        if (!part.renameTo(file)) throw IOException("Couldn't write ${file.name}")
    }
}
