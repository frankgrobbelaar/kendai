package io.github.frankgrobbelaar.kendai.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlin.reflect.KClass
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll

/**
 * The readers a test opens, each held as its screen holds it, until the test leaves them all
 * ([leave]).
 */
class Readers {
    private val store = ViewModelStore()
    private val work = mutableListOf<Job>()

    /** The reader of [kind] held under [key]: made by [factory], unless it's held already. */
    fun <T : ViewModel> open(key: String, factory: ViewModelProvider.Factory, kind: KClass<T>): T =
        ViewModelProvider.create(store, factory)[key, kind].also {
            work += it.viewModelScope.coroutineContext.job
        }

    /**
     * Leaves every reader, as its screen does, so each saves its place and closes its book, and
     * waits until they're done with the database, which the test closes next: a query a reader's
     * coroutine started runs on the database's own thread to its end, though the coroutine is
     * cancelled.
     */
    suspend fun leave() {
        store.clear()
        work.joinAll()
    }
}
