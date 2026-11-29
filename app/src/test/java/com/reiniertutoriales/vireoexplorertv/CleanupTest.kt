package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.*
import org.junit.Test

class CleanupTest {
    @Test fun candidatesAreExplicit() {
        assertNotNull(cleanupReason("download.CRDOWNLOAD"))
        assertNotNull(cleanupReason("installer.apk"))
        assertNotNull(cleanupReason("cache.tmp"))
        assertNotNull(cleanupReason("backup.bak"))
        assertNotNull(cleanupReason("debug.log"))
        assertNotNull(cleanupReason(".trashed-1234-video.mp4"))
        assertNull(cleanupReason("family.jpg"))
        assertNull(cleanupReason("temporary"))
    }

    @Test fun protectsStandardAndroidRootDirectories() {
        for (dir in listOf("Download", "Podcasts", "Ringtones", "Alarms", "Notifications", "DCIM", "Movies", "Music")) {
            assertTrue(dir, isProtectedStandardFolder(dir, depth = 1))
            assertFalse("$dir nested", isProtectedStandardFolder(dir, depth = 2))
        }
        assertFalse(isProtectedStandardFolder("EmptyCustomFolder", depth = 1))
    }
}
