package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemCacheTest {
    @Test
    fun onlyConfirmedSuccessReportsClearedCaches() {
        assertEquals(R.string.cleaner_system_cache_done, cacheResultMessage(-1))
        assertEquals(R.string.cleaner_system_cache_cancelled, cacheResultMessage(0))
        assertEquals(R.string.cleaner_cache_failed, cacheResultMessage(5))
        assertEquals(R.string.cleaner_cache_failed, cacheResultMessage(42))
    }
}
