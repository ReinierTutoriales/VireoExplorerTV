package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.*
import org.junit.Test

class ResourceCleanupTest {
    @Test fun failedCleanupDoesNotBlockOtherResources() {
        var released = false
        releaseQuietly { throw IllegalArgumentException("Already unregistered") }
        releaseQuietly { released = true }
        assertTrue(released)
        assertThrows(AssertionError::class.java) { releaseQuietly { throw AssertionError() } }
    }

    @Test fun interruptedCleanupPreservesInterruptStatus() {
        try {
            releaseQuietly { throw InterruptedException() }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }
}
