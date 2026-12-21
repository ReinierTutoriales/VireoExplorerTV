package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickCleanTest {
    private val now = 10L * 24 * 60 * 60 * 1000
    private val old = now - QUICK_CLEAN_MIN_AGE_MS

    @Test fun recognizesDisposableItemsUntouchedForADay() {
        assertEquals(QuickJunkKind.TEMPORARY, quickJunkKind("session.TMP", false, old, now))
        assertEquals(QuickJunkKind.TEMPORARY, quickJunkKind("Thumbs.db", false, old, now))
        assertEquals(QuickJunkKind.LOG, quickJunkKind("player.log", false, old, now))
        assertEquals(QuickJunkKind.LOG, quickJunkKind("app.dmp", false, old, now))
        assertEquals(QuickJunkKind.TRASH, quickJunkKind(".trashed-1700000000-video.mp4", false, old, now))
        assertEquals(QuickJunkKind.EMPTY_FOLDER, quickJunkKind("Leftovers", true, old, now))
    }

    @Test fun recentOrUndatedItemsAreLeftAlone() {
        assertNull(quickJunkKind("session.tmp", false, old + 1, now))
        assertNull(quickJunkKind("Leftovers", true, now, now))
        assertNull(quickJunkKind("session.tmp", false, 0L, now))
    }

    @Test fun reviewOnlyItemsNeverEnterOneTapCleanup() {
        for (name in listOf("backup.bak", "notes.old", "installer.apk", "movie.part", "file.crdownload", "photo.jpg")) {
            assertNull(name, quickJunkKind(name, false, old, now))
        }
    }
}
