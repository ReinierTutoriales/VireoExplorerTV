package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportScreenTest {
    @Test fun comparesReleaseComponentsNumerically() {
        assertFalse(newerRelease("0.1.2", "0.1.2"))
        assertFalse(newerRelease("1.0.0", "0.99.99"))
        assertTrue(newerRelease("0.1.2", "v0.1.10"))
        assertTrue(newerRelease("0.9.9", "0.10.0"))
    }

    @Test fun rejectsUnexpectedReleaseTags() {
        for (tag in listOf("", "latest", "1.2", "1.2.3-beta", "1.2.-1", "1.2.999999999999")) {
            assertTrue(runCatching { newerRelease("0.1.2", tag) }.isFailure)
        }
    }
}
