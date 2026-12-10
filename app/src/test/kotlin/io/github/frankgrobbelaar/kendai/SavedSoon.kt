package io.github.frankgrobbelaar.kendai

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope

/** Waits for a save the app's scope makes on the database's own threads. */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun TestScope.savedSoon(saved: suspend () -> Boolean) {
    repeat(SAVE_TRIES) {
        if (saved()) return
        testScheduler.advanceUntilIdle()
        Thread.sleep(SAVE_PAUSE_MILLIS)
    }
    throw AssertionError("It was never saved")
}

private const val SAVE_TRIES = 100
private const val SAVE_PAUSE_MILLIS = 10L
