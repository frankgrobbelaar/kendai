package io.github.frankgrobbelaar.kendai.sync

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * When kendai syncs of its own accord, besides as it starts and on pulling down the library, by
 * [syncSoon]: as a book opens, so what's been read elsewhere comes in, and as one closes, its last
 * place saved ([open], the books open, by fingerprint), and as kendai comes back into the front
 * with a book open ([cameBack]), which opens it again; and once a reader has kept no place for
 * [SETTLE] ([placesKept]), so a device put down mid-chapter has sent where it got to.
 *
 * A place waits that long out of sight too, while a book is read aloud there ([readingAloud]), as
 * one is kept as the voice reads on to each page. It goes at once as kendai goes into the
 * background ([backgrounded]), as reading aloud stops out of sight, and when it's kept out of sight
 * otherwise, as it then was as kendai went there: the device may be put down. A sync of any kind
 * that starts after a place is kept takes it, so it doesn't wait for another ([syncsStarted]).
 */
class SyncMoments(
    private val syncSoon: () -> Unit,
    /** How many syncs have started since kendai started. */
    private val syncsStarted: () -> Int,
    open: Flow<Set<String>>,
    placesKept: Flow<Unit>,
    private val inFront: () -> Boolean,
    scope: CoroutineScope,
    readingAloud: Flow<Boolean> = flowOf(false),
    cameBack: Flow<Unit> = emptyFlow(),
) {
    /** How many syncs had started as the place waiting to sync was kept; [NONE] if none waits. */
    private val keptAfter = AtomicInteger(NONE)

    /** Whether a book is being read aloud. */
    @Volatile private var aloud = false

    /** The books open now. */
    @Volatile private var openNow = emptySet<String>()

    init {
        scope.launch { open.collect { openNow = it } }
        scope.launch { open.distinctUntilChanged().drop(1).collect { syncSoon() } }
        scope.launch { cameBack.collect { if (openNow.isNotEmpty()) syncSoon() } }
        scope.launch {
            readingAloud.collect { reading ->
                aloud = reading
                if (!reading && !inFront()) syncWaiting()
            }
        }
        scope.launch {
            placesKept.collectLatest {
                keptAfter.set(syncsStarted())
                if (inFront() || aloud) delay(SETTLE)
                syncWaiting()
            }
        }
    }

    /**
     * Kendai has gone into the background, as the screen went off or another app came up: a place
     * waiting to sync goes now, as the device may be put down.
     */
    fun backgrounded() = syncWaiting()

    /** Syncs the place waiting, if one is, unless a sync that started since has taken it. */
    private fun syncWaiting() {
        val after = keptAfter.getAndSet(NONE)
        if (after != NONE && syncsStarted() == after) syncSoon()
    }

    companion object {
        /** How long after the last place was kept it's synced, in ms: two minutes. */
        const val SETTLE = 120_000L

        private const val NONE = -1
    }
}
