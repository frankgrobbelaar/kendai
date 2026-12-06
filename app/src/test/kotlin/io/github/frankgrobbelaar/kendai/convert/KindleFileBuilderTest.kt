package io.github.frankgrobbelaar.kendai.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KindleFileBuilderTest {
    @Test
    fun `fragments go in where their places say, in order or not`() {
        val builder = KindleFileBuilder("<b></b>".toByteArray())

        builder.insert(0, 3, "<i></i>".toByteArray())
        builder.insert(1, 6, "x".toByteArray())
        builder.insert(2, 3, "y".toByteArray())
        builder.insert(3, 1, "z".toByteArray())
        val file = builder.build()

        assertEquals("<zb>y<i>x</i></b>", file.withIds())
        assertEquals(mapOf(0 to 5, 1 to 8, 2 to 4, 3 to 1), file.starts)
    }

    @Test
    fun `a fragment can't go outside its file`() {
        val builder = KindleFileBuilder("<b></b>".toByteArray())

        assertThrows(IllegalArgumentException::class.java) {
            builder.insert(0, 8, "x".toByteArray())
        }
    }
}
