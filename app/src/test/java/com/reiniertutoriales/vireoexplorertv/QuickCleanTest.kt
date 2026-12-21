package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickCleanTest {
    private val now = 10L * 24 * 60 * 60 * 1000
    private val old = now - QUICK_CLEAN_MIN_AGE_MS
    private val root = "/storage/emulated/0"

    private fun kind(path: String, directory: Boolean = false, modified: Long = old) =
        quickJunkKind(path, path.substringAfterLast('/'), directory, modified, now)

    @Test fun recognizesDisposableItemsUntouchedForADay() {
        assertEquals(QuickJunkKind.TEMPORARY, kind("$root/session.TMP"))
        assertEquals(QuickJunkKind.TEMPORARY, kind("$root/Movies/Thumbs.db"))
        assertEquals(QuickJunkKind.TEMPORARY, kind("$root/Music/desktop.ini"))
        assertEquals(QuickJunkKind.TEMPORARY, kind("$root/Movies/._film.mkv"))
        assertEquals(QuickJunkKind.TEMPORARY, kind("$root/LOST.DIR/1234"))
        assertEquals(QuickJunkKind.LOG, kind("$root/player.log"))
        assertEquals(QuickJunkKind.LOG, kind("$root/app.dmp"))
        assertEquals(QuickJunkKind.TRASH, kind("$root/DCIM/.trashed-1700000000-video.mp4"))
        assertEquals(QuickJunkKind.THUMBNAILS, kind("$root/DCIM/.thumbnails/1234.jpg"))
        assertEquals(QuickJunkKind.EMPTY_FOLDER, kind("$root/Leftovers", directory = true))
    }

    @Test fun recentOrUndatedItemsAreLeftAlone() {
        assertNull(kind("$root/session.tmp", modified = old + 1))
        assertNull(kind("$root/Leftovers", directory = true, modified = now))
        assertNull(kind("$root/session.tmp", modified = 0L))
    }

    @Test fun reviewOnlyItemsNeverEnterOneTapCleanup() {
        for (name in listOf("backup.bak", "notes.old", "installer.apk", "movie.part", "file.crdownload", "photo.jpg")) {
            assertNull(name, kind("$root/Download/$name"))
        }
        // A folder merely named like a cache location is not itself regenerable content.
        assertNull(kind("$root/.thumbnails"))
        assertFalse(isRegenerableJunkPath("$root/Pictures/thumbnails/a.jpg"))
        assertTrue(isRegenerableJunkPath("$root/Pictures/.thumbnails/a.jpg"))
    }

    @Test fun onlyInstallersOfInstalledAppsAreObsolete() {
        assertTrue(isObsoleteInstaller(archiveVersion = 7, installedVersion = 7))
        assertTrue(isObsoleteInstaller(archiveVersion = 7, installedVersion = 8))
        assertFalse(isObsoleteInstaller(archiveVersion = 8, installedVersion = 7))
        assertFalse(isObsoleteInstaller(archiveVersion = 7, installedVersion = null))
    }
}
