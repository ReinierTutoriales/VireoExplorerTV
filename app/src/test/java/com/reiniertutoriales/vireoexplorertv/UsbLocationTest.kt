package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbLocationTest {
    private val drive = UsbLocation("ABCD-1234", "/storage/ABCD-1234")
    private val other = UsbLocation("EF01-4321", "/storage/EF01-4321")

    @Test fun removingOneDriveInvalidatesOnlyItsDirectPaths() {
        val removed = UsbRemoval(listOf(drive, other), listOf(other))
        assertTrue(removed.containsFile("/storage/ABCD-1234"))
        assertTrue(removed.containsFile("/storage/ABCD-1234/Films/clip.mkv"))
        assertFalse(removed.containsFile("/storage/ABCD-12345/Films"))
        assertFalse(removed.containsFile("/storage/ABCD-1234/../emulated/0"))
        assertFalse(removed.containsFile("/storage/EF01-4321/Films"))
        assertFalse(removed.containsFile("/storage/emulated/0/Movies"))
    }

    @Test fun scopesDocumentTreeToTheAndroidExternalStorageProviderAndVolume() {
        val removed = UsbRemoval(listOf(drive, other), listOf(other))
        val provider = "com.android.externalstorage.documents"
        assertTrue(removed.containsTree(provider, "abcd-1234:Films"))
        assertTrue(removed.containsTree(provider, "ABCD-1234:"))
        assertFalse(removed.containsTree(provider, "primary:Films"))
        assertFalse(removed.containsTree(provider, "EF01-4321:Films"))
        assertFalse(removed.containsTree(provider, "ABCD-1234"))
        assertFalse(removed.containsTree("other.provider", "ABCD-1234:Films"))
    }

    @Test fun initialObservationAndRemountDoNotFalselyReportRemoval() {
        assertFalse(UsbRemoval(emptyList(), emptyList()).containsFile("/storage/ABCD-1234"))
        val remounted = UsbRemoval(listOf(drive), listOf(drive.copy(directory = "/storage/new-mount")))
        assertTrue(remounted.containsFile("/storage/ABCD-1234/Films"))
        assertFalse(remounted.containsTree("com.android.externalstorage.documents", "ABCD-1234:Films"))
        val stayedMounted = UsbRemoval(listOf(drive), listOf(drive))
        assertFalse(stayedMounted.containsFile("/storage/ABCD-1234"))
    }
}
