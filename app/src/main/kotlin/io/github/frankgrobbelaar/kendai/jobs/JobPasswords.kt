package io.github.frankgrobbelaar.kendai.jobs

import java.util.concurrent.ConcurrentHashMap

/**
 * The passwords of the PDFs conversions open, by job and by the books' paths: in memory only, never
 * written down, so a job carried on after kendai was closed has none. Each goes once its book is
 * converted, and the rest of a job's once the job is forgotten; a stopped job keeps them for Try
 * again.
 */
internal class JobPasswords {
    private val given = ConcurrentHashMap<Long, Map<String, String>>()

    fun give(job: Long, passwords: Passwords) {
        if (passwords.isNotEmpty()) given[job] = passwords
    }

    /** The password given for [job]'s book at [index], if there's one. */
    fun of(job: Job, index: Int): String? = given[job.id]?.get(job.books[index].path)

    /** Forgets the password of the book at [path] in [job], now it's converted. */
    fun used(job: Long, path: String) {
        given.computeIfPresent(job) { _, kept -> (kept - path).ifEmpty { null } }
    }

    fun forget(job: Long) {
        given -= job
    }
}

/** The passwords given for the PDFs a job converts, by their books' paths. */
typealias Passwords = Map<String, String>
