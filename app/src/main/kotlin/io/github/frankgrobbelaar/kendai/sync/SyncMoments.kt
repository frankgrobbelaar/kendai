package io.github.frankgrobbelaar.kendai.sync

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * When kendai syncs of its own accord, besides as it starts and on pulling down the library, by
 * [syncSoon]: as a book opens, so what's been read elsewhere comes in, and as one closes, its last
 * place saved ([open], the books open, by fingerprint); and a while after a reader keeps a place
 * ([placesKept]), once it has stopped turning pages for [SETTLE], or at once with kendai in the
 * background ([inFront]), so a device put down mid-chapter has sent its place.
 */
class SyncMoments(
    private val syncSoon: () -> Unit,
    open: Flow<Set<String>>,
    placesKept: Flow<Unit>,
    private val inFront: () -> Boolean,
    scope: CoroutineScope,
) {
    /** Whether a place kept hasn't been synced, waiting for the reader to settle. */
    private val waiting = AtomicBoolean(false)

    init {
        scope.launch { open.distinctUntilChanged().drop(1).collect { syncSoon() } }
        scope.launch {
            placesKept.collectLatest {
                waiting.set(true)
                if (inFront()) delay(SETTLE)
                if (waiting.getAndSet(false)) syncSoon()
            }
        }
    }

    /**
     * Kendai has gone into the background, as the screen went off or another app came up: a place
     * waiting to sync goes now, as the device may be put down.
     */
    fun backgrounded() {
        if (waiting.getAndSet(false)) syncSoon()
    }

    companion object {
        /** How long after the last place changed it's synced, in ms. */
        const val SETTLE = 30_000L
    }
}
