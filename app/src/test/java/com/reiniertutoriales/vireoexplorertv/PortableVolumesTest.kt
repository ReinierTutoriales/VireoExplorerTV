package com.reiniertutoriales.vireoexplorertv

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PortableVolumesTest {
    @Test fun physicalSecondaryDriveDoesNotRequireRemovableFlag() {
        assertTrue(isPortableVolume(primary = false, removable = false, emulated = false))
        assertTrue(isPortableVolume(primary = false, removable = true, emulated = true))
        assertFalse(isPortableVolume(primary = true, removable = false, emulated = false))
        assertFalse(isPortableVolume(primary = false, removable = false, emulated = true))
    }

    @Test fun acceptReadOnlyMountsButNeverUnreadyMedia() {
        assertTrue(isMountedState("mounted"))
        assertTrue(isMountedState("mounted_ro"))
        for (state in listOf("checking", "removed", "bad_removal", "unmountable", "unmounted", "nofs")) {
            assertFalse(isMountedState(state))
        }
    }

    @Test fun partitionsThatNeedAttentionStayVisibleUntilRemoval() {
        for (state in listOf("checking", "unmountable", "unmounted", "nofs")) assertTrue(isPendingPartition(state))
        for (state in listOf("bad_removal", "removed", "mounted", "mounted_ro")) assertFalse(isPendingPartition(state))
    }

    @Test fun grantSurvivesMissingVolumeUuidButInternalFoldersStayOut() {
        val provider = "com.android.externalstorage.documents"
        assertTrue(isPortableTree(provider, "USB1:Videos"))
        assertTrue(isPortableTree(provider, "1234-5678:"))
        assertFalse(isPortableTree(provider, "primary:Download"))
        assertFalse(isPortableTree(provider, "home:"))
        assertFalse(isPortableTree(provider, "missing-separator"))
        assertFalse(isPortableTree("other.provider", "USB1:Videos"))
    }

    @Test fun legacyMountUsesOnlyExactSystemAppDirectory() {
        val root = File("/mnt/usb_disk1")
        assertEquals(root, legacyVolumeRoot(File(root, "Android/data/app/files"), "app"))
        for (path in listOf("/Android/data/app/files", "/mnt/../Android/data/app/files",
            "disk/Android/data/app/files", "/mnt/Android/data/another/files", "/mnt/files")) {
            assertNull(legacyVolumeRoot(File(path), "app"))
        }
    }
}
