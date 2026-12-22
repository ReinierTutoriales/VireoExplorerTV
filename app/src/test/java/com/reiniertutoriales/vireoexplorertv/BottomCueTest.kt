package com.reiniertutoriales.vireoexplorertv

import androidx.media3.common.text.Cue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomCueTest {
    private fun cue(line: Float, type: Int) = Cue.Builder().setText("x").setLine(line, type).build()

    @Test fun cuesNearTheControlsMove() {
        // SubRip leaves the line unset, WebVTT counts lines from the bottom, ASS and bitmap cues use a fraction.
        assertTrue(isBottomCue(Cue.Builder().setText("x").build()))
        assertTrue(isBottomCue(cue(-1f, Cue.LINE_TYPE_NUMBER)))
        assertTrue(isBottomCue(cue(0.95f, Cue.LINE_TYPE_FRACTION)))
    }

    @Test fun cuesPlacedHigherStay() {
        assertFalse(isBottomCue(cue(0f, Cue.LINE_TYPE_NUMBER)))
        assertFalse(isBottomCue(cue(0.05f, Cue.LINE_TYPE_FRACTION)))
    }
}
