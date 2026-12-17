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

    @Test fun bulkSelectionDoesNotIncludeBackupsInstallersOrDownloads() {
        for (name in listOf("backup.bak", "installer.apk", "active.part", "session.tmp", "diagnostic.log")) {
            assertFalse(name, isConservativeCleanupCandidate(name, false))
        }
        assertTrue(isConservativeCleanupCandidate("Thumbs.db", false))
        assertTrue(isConservativeCleanupCandidate("empty-custom-folder", true))
    }

    @Test fun equalSizeIsNotEnoughToReuseDeletionConsent() {
        val reviewed = CleanupStamp(5000, "1:2", 8)
        assertNotEquals(reviewed, reviewed.copy(modifiedMs = 6000))
        assertNotEquals(reviewed, reviewed.copy(identity = "1:3"))
        assertNotEquals(reviewed, reviewed.copy(changeSeconds = 9))
    }

    @Test fun legacyFuseInodeDoesNotInvalidateContentReview() {
        assertEquals("1", cleanupIdentity(1, 2, api = 26))
        assertEquals(cleanupIdentity(1, 2, api = 24), cleanupIdentity(1, 3, api = 24))
        assertNotEquals(cleanupIdentity(1, 2, api = 24), cleanupIdentity(4, 2, api = 24))
        assertNotEquals(cleanupIdentity(1, 2, api = 27), cleanupIdentity(1, 3, api = 27))
    }

    @Test fun nanosecondChangesInvalidateDeletionConsent() {
        val reviewed = CleanupStamp(5000, "1:2", 8, changeNanos = 1, modifiedNanos = 1)
        assertNotEquals(reviewed, reviewed.copy(changeNanos = 2))
        assertNotEquals(reviewed, reviewed.copy(modifiedNanos = 2))
        assertNotEquals(reviewed, reviewed.copy(contentSha256 = "different"))
    }

    @Test fun duplicateBudgetMustCoverAtLeastTwoWholeFiles() {
        val mib = 1024L * 1024
        assertFalse(fitsDuplicatePair(300 * mib, 512 * mib))
        assertTrue(fitsDuplicatePair(300 * mib, 1024 * mib))
        assertTrue(fitsDuplicatePair(256 * mib, 512 * mib))
        assertFalse(fitsDuplicatePair(Long.MAX_VALUE, 1024 * mib))
    }

    @Test fun protectsStandardAndroidRootDirectories() {
        for (dir in listOf("Download", "Podcasts", "Ringtones", "Alarms", "Notifications", "DCIM", "Movies", "Music")) {
            assertTrue(dir, isProtectedStandardFolder(dir, depth = 1))
            assertFalse("$dir nested", isProtectedStandardFolder(dir, depth = 2))
        }
        assertFalse(isProtectedStandardFolder("EmptyCustomFolder", depth = 1))
    }
}
