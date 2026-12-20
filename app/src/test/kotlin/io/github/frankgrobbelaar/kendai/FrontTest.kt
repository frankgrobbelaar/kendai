package io.github.frankgrobbelaar.kendai

import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kendai's screen comes back into the front, or is made anew as the phone turns. */
@OptIn(ExperimentalCoroutinesApi::class)
class FrontTest {
    private var turning = false
    private val front = Front(remade = { turning })
    private val screen = screen()

    @Test
    fun `turning the phone makes the screen anew, and coming back from the background comes back`() =
        runTest {
            var cameBack = 0
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                front.cameBack.collect { cameBack++ }
            }
            front.onStart(screen)

            assertTrue(front.shown)
            assertEquals(0 to 0, front.turns to cameBack)

            turning = true
            front.onStop(screen)
            assertFalse(front.shown)
            front.onStart(screen)

            assertEquals(1 to 0, front.turns to cameBack)

            turning = false
            front.onStop(screen)
            front.onStart(screen)

            assertEquals(1 to 1, front.turns to cameBack)
            assertTrue(front.shown)
        }

    @Test
    fun `a screen made anew as kendai comes back, as the phone turned meanwhile, is both`() =
        runTest {
            var cameBack = 0
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                front.cameBack.collect { cameBack++ }
            }
            front.onStart(screen)
            front.onStop(screen)

            // Android makes the screen anew for the phone turned only as kendai comes back.
            front.onStart(screen())

            assertEquals(1 to 1, front.turns to cameBack)
            assertTrue(front.shown)
        }

    @Test
    fun `kendai stays in front as the phone turns, till it goes into the background`() {
        front.onStart(screen)
        assertTrue(front.inFront.value)

        turning = true
        front.onStop(screen)
        assertTrue(front.inFront.value)
        front.onStart(screen)
        turning = false
        front.onStop(screen)

        assertFalse(front.inFront.value)
    }

    private fun screen() =
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
}
