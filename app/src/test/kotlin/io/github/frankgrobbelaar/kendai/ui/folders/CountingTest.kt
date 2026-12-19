package io.github.frankgrobbelaar.kendai.ui.folders

import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.library.BookCount
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Counting the folders a chooser shows, a few at once. */
@OptIn(ExperimentalCoroutinesApi::class)
class CountingTest {
    private var folders = (1..8).map { FolderChoice("/Books/$it", "$it", Holding.Counting) }

    /** Shows [holding] for the folders [which] picks, as the choosers do. */
    private fun show(holding: Holding, which: (FolderChoice) -> Boolean) {
        folders = folders.map { if (which(it)) it.copy(holding = holding) else it }
    }

    @Test
    fun `four folders are counted at once, each shown as it's known`() = runTest {
        var counting = 0
        var most = 0

        countEach(
            folders,
            count = {
                most = maxOf(most, ++counting)
                delay(1_000)
                counting--
                BookCount(it.name.toInt())
            },
            shows = ::show,
        )

        assertEquals(4, most)
        assertEquals(2_000, currentTime)
        assertEquals(
            (1..8).map { Holding.Books(BookCount(it)) },
            folders.map { it.holding },
        )
    }

    @Test
    fun `once the server stops answering, no more folders are asked about`() = runTest {
        val asked = mutableListOf<String>()

        countEach(
            folders,
            count = {
                asked += it.name
                if (it.name == "2") {
                    delay(500)
                    throw FileSystemException.Unreachable("nas")
                }
                delay(1_000)
                BookCount(1)
            },
            shows = ::show,
        )

        // Those asked about already are still shown as they come.
        assertEquals(listOf("1", "2", "3", "4"), asked)
        assertEquals(
            listOf(Holding.Books(BookCount(1)), Holding.Unknown) +
                List(2) { Holding.Books(BookCount(1)) } +
                List(4) { Holding.Unknown },
            folders.map { it.holding },
        )
    }

    @Test
    fun `a folder that can't be looked in shows that, and the rest are counted`() = runTest {
        countEach(
            folders,
            count = {
                if (it.name == "3") throw FileSystemException.AccessDenied(it.location)
                BookCount(1)
            },
            shows = ::show,
        )

        assertEquals(Holding.Unknown, folders[2].holding)
        assertEquals(7, folders.count { it.holding == Holding.Books(BookCount(1)) })
    }
}
