package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemCacheTest {
    @Test
    fun reclaimableIsAllocatableAboveFreeSpace() {
        assertEquals(300L, reclaimableBytes(allocatable = 1300L, free = 1000L))
        assertEquals(0L, reclaimableBytes(allocatable = 900L, free = 1000L))
    }
}
