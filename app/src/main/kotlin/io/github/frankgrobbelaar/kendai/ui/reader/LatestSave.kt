package io.github.frankgrobbelaar.kendai.ui.reader

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Saves a reader's choice, such as two pages side by side, in [scope], which outlives the screen.
 * The saves are made one at a time, each with the latest choice, so choices made in quick
 * succession can't be saved out of order, the last one lost to an earlier one.
 */
internal class LatestSave<T : Any>(
    private val scope: CoroutineScope,
    private val save: suspend (T) -> Unit,
) {
    private val saving = Mutex()
    private val latest = AtomicReference<T>()

    operator fun invoke(choice: T) {
        latest.set(choice)
        scope.launch { saving.withLock { save(latest.get()) } }
    }
}
