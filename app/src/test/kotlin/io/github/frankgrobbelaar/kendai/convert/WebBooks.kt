package io.github.frankgrobbelaar.kendai.convert

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory

/** The book's style sheets in the order its chapters link them: kendai's, then the page's own. */
internal val WebBook.styles: String
    get() = (listOf(style) + sheets).joinToString("\n")

/** How many bytes [work] takes from the heap on this thread, as it goes. */
internal fun allocatedBy(work: () -> Unit): Long {
    val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
    val before = threads.currentThreadAllocatedBytes
    work()
    return threads.currentThreadAllocatedBytes - before
}
