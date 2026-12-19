package io.github.frankgrobbelaar.kendai.ui.folders

import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.library.BookCount
import io.github.frankgrobbelaar.kendai.library.meansOutOfReach
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/**
 * Counts the books in [folders] as [count] counts each, a few at once, and [shows] each as it's
 * known: as many at once as a server's asked things at once (`KeptListings`), so a folder of many
 * small folders doesn't wait for each answer in turn. Once one finds the server's stopped
 * answering, every folder still counting shows that its books are unknown, and none not yet asked
 * about is, as each would wait out the timeout.
 */
internal suspend fun countEach(
    folders: List<FolderChoice>,
    count: suspend (FolderChoice) -> BookCount,
    shows: (Holding, which: (FolderChoice) -> Boolean) -> Unit,
) = coroutineScope {
    val turns = Semaphore(AT_ONCE)
    val answering = AtomicBoolean(true)
    for (folder in folders) {
        turns.acquire()
        if (!answering.get()) break
        launch {
            try {
                val holding =
                    try {
                        Holding.Books(count(folder))
                    } catch (e: FileSystemException) {
                        if (e.meansOutOfReach) {
                            answering.set(false)
                            shows(Holding.Unknown) { it.holding == Holding.Counting }
                            return@launch
                        }
                        Holding.Unknown
                    }
                shows(holding) { it.location == folder.location }
            } finally {
                turns.release()
            }
        }
    }
}

/** How many folders are counted at once. */
private const val AT_ONCE = 4
