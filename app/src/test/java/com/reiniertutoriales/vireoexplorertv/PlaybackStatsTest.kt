package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackStatsTest {
    @Test
    fun throughputCountsOnlyActiveReading() {
        val meter = ActiveThroughput(idleGapNanos = 250_000_000L)
        meter.record(1000, 0L)
        meter.record(1_000_000, 100_000_000L) // 1 MB in 100 ms
        meter.record(1000, 5_000_000_000L)    // buffer was full: idle gap ignored
        meter.record(1_000_000, 5_100_000_000L)
        assertEquals(10_000_000L, meter.bytesPerSecond())
    }

    @Test
    fun throughputDoesNotOverflowOnLargeMovies() {
        val meter = ActiveThroughput()
        meter.record(1, 0L)
        for (i in 1..1000) meter.record(10_000_000, i * 100_000_000L)
        assertEquals(100_000_000L, meter.bytesPerSecond())
    }

    @Test
    fun throughputIsZeroWithoutActiveIntervals() {
        val meter = ActiveThroughput()
        meter.record(4096, 0L)
        meter.record(0, 1L)
        assertEquals(0L, meter.bytesPerSecond())
    }

    @Test
    fun unsupportedAudioOnlyWhenNoTrackPlays() {
        assertNull(unsupportedAudioCodecs(emptyList()))
        assertNull(unsupportedAudioCodecs(listOf(false to "audio/ac3", true to "audio/mp4a-latm")))
        assertEquals("audio/ac3, audio/vnd.dts", unsupportedAudioCodecs(listOf(false to "audio/ac3", false to "audio/vnd.dts", false to "audio/ac3")))
    }
}
