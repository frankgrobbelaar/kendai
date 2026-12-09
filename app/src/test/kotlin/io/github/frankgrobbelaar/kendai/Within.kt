package io.github.frankgrobbelaar.kendai

import org.junit.Assert.assertFalse

/**
 * What [work] gives, which has to come within [seconds]. It runs in a thread of its own, so a test
 * of something that could take far longer fails rather than hangs: Robolectric doesn't stop a test
 * that runs past its timeout.
 */
fun <T> within(seconds: Long, work: () -> T): T {
    var result: Result<T>? = null
    val thread = Thread {
        result = runCatching(work)
    }
        .apply {
            isDaemon = true
            start()
        }
    thread.join(seconds * MILLIS_PER_SECOND)
    assertFalse("Took longer than $seconds s", thread.isAlive)
    return checkNotNull(result).getOrThrow()
}

private const val MILLIS_PER_SECOND = 1000L
