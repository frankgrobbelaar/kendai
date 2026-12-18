package io.github.frankgrobbelaar.kendai.library

import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel

/** The asks that one look answers: who's waiting for it, and the servers it looks at. */
internal data class Asked(
    val answered: List<CompletableDeferred<Unit>>,
    val servers: Set<String>,
)

/**
 * The asks for a look, which the library's loop answers one look at a time. However often it's
 * asked while a look is under way, one more look is queued: it may have started before a folder was
 * added. It looks at every server any of the asks named.
 */
internal class LookAsks {
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val waiting = mutableListOf<CompletableDeferred<Unit>>()
    private val servers = mutableSetOf<String>()

    /**
     * Asks for a look at the [servers] and the device; completes when a look that started after the
     * ask has finished. The ask and its signal come together, so the loop never takes the one
     * without the other.
     */
    fun ask(servers: Set<String>): CompletableDeferred<Unit> {
        val answer = CompletableDeferred<Unit>()
        synchronized(waiting) {
            waiting += answer
            this.servers += servers
            signal.trySend(Unit)
        }
        return answer
    }

    /** Waits for an ask, then takes every ask made so far. */
    suspend fun next(): Asked {
        signal.receive()
        return take()
    }

    /**
     * Takes every ask made so far, and the signals they sent: one asked after the signal was
     * received but before they were taken is answered by the look they're taken for, so its signal
     * would only bring an extra look that finds nothing new.
     */
    fun take(): Asked =
        synchronized(waiting) {
            signal.tryReceive()
            Asked(waiting.toList(), servers.toSet()).also {
                waiting.clear()
                servers.clear()
            }
        }

    /** Whether a signal is left that nobody took, taking it. For tests. */
    @VisibleForTesting fun signalled(): Boolean = signal.tryReceive().isSuccess
}
