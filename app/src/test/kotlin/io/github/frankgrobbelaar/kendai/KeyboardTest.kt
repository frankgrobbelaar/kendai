package io.github.frankgrobbelaar.kendai

import android.content.ComponentName
import android.view.WindowManager.LayoutParams
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KeyboardTest {
    @Test
    fun `the keyboard makes room for itself, rather than pushing the whole window up`() {
        val app = RuntimeEnvironment.getApplication()
        val activity =
            app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)

        assertEquals(ADJUST_RESIZE, activity.softInputMode and LayoutParams.SOFT_INPUT_MASK_ADJUST)
    }

    private companion object {
        /**
         * `adjustResize`, whose constant Java deprecates for windows drawn edge to edge, as
         * kendai's is. The manifest still names it, so the window doesn't pan over the keyboard's
         * insets.
         */
        const val ADJUST_RESIZE = 0x10
    }
}
