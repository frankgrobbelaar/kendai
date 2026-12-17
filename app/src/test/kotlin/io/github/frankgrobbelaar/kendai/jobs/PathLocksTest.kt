package io.github.frankgrobbelaar.kendai.jobs

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

// The test scheduler's advanceUntilIdle, to run what's launched to where it waits.
@OptIn(ExperimentalCoroutinesApi::class)
class PathLocksTest {
    @Test
    fun `one book's file is changed by one thing at a time, and another's meanwhile`() = runTest {
        val locks = PathLocks()
        val done = CompletableDeferred<Unit>()
        val steps = mutableListOf<String>()

        launch {
            locks.withLock("Kokoro.epub") {
                steps += "moving Kokoro"
                done.await()
                steps += "moved Kokoro"
            }
        }
        launch { locks.withLock("Kokoro.epub") { steps += "saving Kokoro" } }
        launch { locks.withLock("Emma.epub") { steps += "saving Emma" } }
        advanceUntilIdle()

        assertEquals(listOf("moving Kokoro", "saving Emma"), steps)

        done.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf("moving Kokoro", "saving Emma", "moved Kokoro", "saving Kokoro"),
            steps,
        )
    }
}
