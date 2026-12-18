package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRateMatchTest {
    @Test
    fun filmNeedsA24HzFamilyMode() {
        assertFalse(refreshFits(60f, 23.976f))
        assertFalse(refreshFits(59.94f, 23.976f))
        assertTrue(refreshFits(23.976f, 23.976f))
        assertTrue(refreshFits(47.952f, 23.976f))
        assertTrue(refreshFits(59.94f, 29.97f))
        assertTrue(refreshFits(50f, 25f))
        assertFalse(refreshFits(0f, 24f))
    }

    @Test
    fun nonSeamlessOnlyForLongVideosWhenTheUserAllowsIt() {
        val long = LONG_VIDEO_MS
        assertEquals(FrameRateSwitch.ALWAYS, frameRateSwitch(31, 2, long, 23.976f))
        assertEquals(FrameRateSwitch.SEAMLESS, frameRateSwitch(31, 2, long - 1, 23.976f))
        assertEquals(FrameRateSwitch.SEAMLESS, frameRateSwitch(31, 1, long, 23.976f))
        assertEquals(FrameRateSwitch.SEAMLESS, frameRateSwitch(30, -1, long, 23.976f))
        assertEquals(FrameRateSwitch.NONE, frameRateSwitch(29, 2, long, 23.976f))
        assertEquals(FrameRateSwitch.NONE, frameRateSwitch(31, 2, long, 0f))
    }
}
