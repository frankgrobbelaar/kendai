package io.github.frankgrobbelaar.kendai.jobs

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A lock for each book's file, by its path, so two jobs never change the same file at once: one
 * moving it, say, while Edit details saves a new one in its place.
 */
internal class PathLocks {
    private class Held(val mutex: Mutex = Mutex(), var users: Int = 0)

    private val held = HashMap<String, Held>()

    /** Does [block] holding the lock on [path], once whatever holds it now lets it go. */
    suspend fun <T> withLock(path: String, block: suspend () -> T): T {
        val lock = synchronized(held) { held.getOrPut(path) { Held() }.also { it.users++ } }
        try {
            return lock.mutex.withLock { block() }
        } finally {
            synchronized(held) { if (--lock.users == 0) held.remove(path) }
        }
    }
}
