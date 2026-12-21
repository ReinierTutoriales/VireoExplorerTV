package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePositionTest {
    @Test fun keepsPositionBeforeTheEnd() {
        assertEquals(60_000L, resumePositionToSave(60_000L, 3_600_000L))
        assertEquals(3_419_999L, resumePositionToSave(3_419_999L, 3_600_000L))
    }

    @Test fun nearlyFinishedFileRestarts() {
        assertEquals(0L, resumePositionToSave(3_420_000L, 3_600_000L))
        assertEquals(0L, resumePositionToSave(3_600_000L, 3_600_000L))
    }

    @Test fun unknownDurationKeepsPositionAndNegativeIsZero() {
        assertEquals(5_000L, resumePositionToSave(5_000L, androidx.media3.common.C.TIME_UNSET))
        assertEquals(0L, resumePositionToSave(-1L, 10_000L))
    }
}
