package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekStepTest {
    @Test fun singlePressesMoveTenSeconds() {
        assertEquals(10_000L, seekStepMs(0))
        assertEquals(10_000L, seekStepMs(3))
    }

    @Test fun heldKeyAcceleratesAfterFourRepeats() {
        assertEquals(30_000L, seekStepMs(4))
        assertEquals(30_000L, seekStepMs(40))
    }
}
