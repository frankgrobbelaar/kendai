package io.github.frankgrobbelaar.kendai

import android.app.Activity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Whether a kendai screen is in front, where a job's ending shows without a notification; and when
 * kendai comes back into the front, as against its screen being made anew, as when the phone turns,
 * which a screen stopping says ([remade]).
 */
class Front(
    private val remade: (LifecycleOwner) -> Boolean = {
        (it as? Activity)?.isChangingConfigurations == true
    }
) : DefaultLifecycleObserver {
    // Counted on the main thread, but asked anywhere.
    @Volatile private var started = 0

    /** Whether the screen that stopped last is being made anew. */
    private var remaking = false

    /** Whether kendai went into the background, so starting again is coming back. */
    private var hidden = false

    private val back =
        MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** How many times kendai's screen has been made anew, as when the phone turns. */
    @Volatile
    var turns = 0
        private set

    /** Each time kendai comes back into the front from the background, not as the phone turns. */
    val cameBack: Flow<Unit> = back.asSharedFlow()

    val shown: Boolean
        get() = started > 0

    override fun onStart(owner: LifecycleOwner) {
        started++
        if (remaking) {
            remaking = false
            turns++
        } else if (hidden) {
            hidden = false
            back.tryEmit(Unit)
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        started--
        if (remade(owner)) remaking = true else hidden = started == 0
    }
}
