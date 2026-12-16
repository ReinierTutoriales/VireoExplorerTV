package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.*
import org.junit.Test

class BoundedImageInputTest {
    @Test fun rejectsOversizedKnownSizeBeforeAnyRead() {
        val stream = byteArrayOf(1, 2, 3).inputStream()
        assertTrue(runCatching { readBoundedImageBytes(stream, maxBytes = 2, expectedBytes = 3) }.isFailure)
        assertEquals(3, stream.available())
    }

    @Test fun readsExactKnownSizeAndRejectsChangedLength() {
        val bytes = byteArrayOf(1, 2, 3)
        assertArrayEquals(bytes, readBoundedImageBytes(bytes.inputStream(), maxBytes = 4, expectedBytes = 3))
        assertTrue(runCatching {
            readBoundedImageBytes(bytes.inputStream(), maxBytes = 4, expectedBytes = 2)
        }.isFailure)
        assertTrue(runCatching {
            readBoundedImageBytes(bytes.inputStream(), maxBytes = 4, expectedBytes = 4)
        }.isFailure)
    }
}
