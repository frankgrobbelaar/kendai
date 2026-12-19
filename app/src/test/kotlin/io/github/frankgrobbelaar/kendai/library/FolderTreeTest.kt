package io.github.frankgrobbelaar.kendai.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderTreeTest {
    private val tree =
        FolderTree(
            folders = setOf("server:nas/Books", "server:nas/Books/Comics/Older"),
            leftOut = setOf("server:nas/Books/Comics"),
        )

    @Test
    fun `a folder is looked through with everything in it, but what's left out of it`() {
        assertTrue(tree.includes("server:nas/Books"))
        assertTrue(tree.includes("server:nas/Books/Classics/Melville"))
        assertFalse(tree.includes("server:nas/Books/Comics"))
        assertFalse(tree.includes("server:nas/Books/Comics/Newer"))
        // A folder of the library's inside one left out is looked through, as it was chosen.
        assertTrue(tree.includes("server:nas/Books/Comics/Older/1999"))
        assertFalse(tree.includes("server:nas"))
        // Matched on the path and a slash.
        assertFalse(tree.includes("server:nas/Books 2"))
        assertTrue(tree.includes("server:nas/Books/Comics 2"))
    }

    @Test
    fun `a file is held if the folder it's in is looked through`() {
        assertTrue(tree.holds("server:nas/Books/Moby-Dick.epub"))
        assertFalse(tree.holds("server:nas/Books/Comics/Nemo.cbz"))
        assertTrue(tree.holds("server:nas/Books/Comics/Older/Krazy Kat.cbz"))
    }

    @Test
    fun `a folder is left out with one it's in, unless one between puts it back`() {
        assertTrue(tree.leftOutAbove("server:nas/Books/Comics/Newer"))
        assertFalse(tree.leftOutAbove("server:nas/Books/Comics"))
        assertFalse(tree.leftOutAbove("server:nas/Books/Comics/Older/1999"))
        assertFalse(tree.leftOutAbove("server:nas/Films"))
    }

    @Test
    fun `tidied, what makes no difference goes, and what's looked through stays the same`() {
        val untidy =
            FolderTree(
                folders = setOf("/Books", "/Books/Classics", "/Books/Comics/Older"),
                leftOut = setOf("/Books/Comics", "/Books/Comics/Newer", "/Films/Old", "/Books"),
            )

        val tidy = untidy.tidied()

        assertEquals(setOf("/Books", "/Books/Comics/Older"), tidy.folders)
        assertEquals(setOf("/Books/Comics"), tidy.leftOut)
        for (path in listOf("/Books", "/Books/Classics", "/Books/Comics/Newer", "/Films/Old")) {
            assertEquals(path, untidy.includes(path), tidy.includes(path))
        }
    }

    @Test
    fun `changes take the library's folders out, with what's left out of them`() {
        val changed = tree.with(FolderChanges(takenOut = setOf("server:nas/Books")))

        // Older, inside Comics left out of Books, is one of the library's folders of its own.
        assertEquals(setOf("server:nas/Books/Comics/Older"), changed.folders)
        assertEquals(emptySet<String>(), changed.leftOut)
        assertFalse(changed.includes("server:nas/Books/Classics"))
    }

    @Test
    fun `changes add folders, leave folders out and put them back, tidied`() {
        val changed =
            tree.with(
                FolderChanges(
                    added = setOf("server:nas/Films", "server:nas/Books/Classics"),
                    leftOut = setOf("server:nas/Books/Classics/Old"),
                    putBack = setOf("server:nas/Books/Comics"),
                )
            )

        // Books/Comics put back holds Older, which gives way, and Books holds Classics.
        assertEquals(setOf("server:nas/Books", "server:nas/Films"), changed.folders)
        assertEquals(setOf("server:nas/Books/Classics/Old"), changed.leftOut)
    }
}
