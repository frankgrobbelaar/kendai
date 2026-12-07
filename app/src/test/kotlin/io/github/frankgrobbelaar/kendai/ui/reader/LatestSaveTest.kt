package io.github.frankgrobbelaar.kendai.ui.reader

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LatestSaveTest {
    private val saved = mutableListOf<Int>()

    /** A save that takes longer for the first choice, as a write to storage now and then does. */
    private suspend fun slowFirst(choice: Int) {
        delay(if (choice == 1) 100 else 10)
        saved += choice
    }

    @Test
    fun `a choice made while an earlier one is being saved is saved after it`() = runTest {
        val save = LatestSave<Int>(this) { slowFirst(it) }

        save(1)
        runCurrent()
        save(2)
        advanceUntilIdle()

        assertEquals(listOf(1, 2), saved)
    }

    @Test
    fun `choices made before any is saved are saved as the last of them`() = runTest {
        val save = LatestSave<Int>(this) { slowFirst(it) }

        save(1)
        save(2)
        advanceUntilIdle()

        assertEquals(listOf(2, 2), saved)
    }
}
