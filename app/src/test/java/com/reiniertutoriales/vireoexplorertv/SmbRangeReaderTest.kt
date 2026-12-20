package com.reiniertutoriales.vireoexplorertv

import androidx.media3.common.C
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class SmbRangeReaderTest {
    @Test fun smallExtractorReadsStopAtTheRequestedRange() {
        val reader = SmbRangeReader(ByteArrayInputStream(ByteArray(64) { it.toByte() }), 5)
        val target = ByteArray(8)
        assertEquals(3, reader.read(target, 0, 3))
        assertEquals(2, reader.read(target, 3, 8))
        assertEquals(C.RESULT_END_OF_INPUT, reader.read(target, 0, 8))
        assertArrayEquals(byteArrayOf(0, 1, 2, 3, 4), target.copyOf(5))
    }

    @Test fun zeroLengthReadDoesNotConsume() {
        val reader = SmbRangeReader(ByteArrayInputStream(byteArrayOf(7)), 1)
        assertEquals(0, reader.read(ByteArray(1), 0, 0))
        assertEquals(1, reader.read(ByteArray(1), 0, 1))
    }

    @Test fun truncatedRemoteFileIsAnErrorNotEndOfInput() {
        val reader = SmbRangeReader(ByteArrayInputStream(byteArrayOf(1, 2)), 4)
        assertEquals(2, reader.read(ByteArray(4), 0, 4))
        assertThrows(IOException::class.java) { reader.read(ByteArray(4), 0, 4) }
    }

    @Test fun skipFullyHandlesPartialAndZeroReturns() {
        val base = ByteArrayInputStream(ByteArray(10) { it.toByte() })
        val flaky = object : java.io.FilterInputStream(base) {
            private var call = 0
            override fun skip(n: Long): Long = when (call++) {
                0 -> super.skip(minOf(n, 2L))
                1 -> 0L
                else -> super.skip(minOf(n, 1L))
            }
        }
        skipFully(flaky, 5L)
        assertEquals(5, flaky.read())
    }

    @Test fun skipFullyThrowsOnPrematureEof() {
        val short = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        assertThrows(IOException::class.java) { skipFully(short, 5L) }
    }
}
