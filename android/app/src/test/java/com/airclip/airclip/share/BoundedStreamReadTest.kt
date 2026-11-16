package com.airclip.airclip.share

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class BoundedStreamReadTest {
    @Test
    fun `a shared text file is only read up to the accepted text limit`() {
        val source = ByteArrayInputStream(ByteArray(1024 * 1024) { 'a'.code.toByte() })

        val result = readAtMost(source, 256 * 1024)

        assertEquals(256 * 1024, result.size)
        assertEquals(768 * 1024, source.available())
    }
}
