package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Test

class SavedFolderLabelTest {
    private val primary = "/storage/emulated/0"

    @Test
    fun primaryFilePathUsesInternalLabel() {
        assertEquals("Action" to "Internal › Movies", savedFolderLabel("/storage/emulated/0/Movies/Action", primary, "Internal"))
        assertEquals("Internal" to "", savedFolderLabel("/storage/emulated/0", primary, "Internal"))
        assertEquals("Internal" to "", savedFolderLabel("/storage/emulated/0/", primary, "Internal"))
    }

    @Test
    fun primaryPrefixDoesNotMatchSiblingDirectory() {
        assertEquals("x" to "emulated › 01", savedFolderLabel("/storage/emulated/01/x", primary, "Internal"))
    }

    @Test
    fun removableVolumeKeepsVolumeId() {
        assertEquals("Series" to "ABCD-1234", savedFolderLabel("/storage/ABCD-1234/Series", primary, "Internal"))
        assertEquals("ABCD-1234" to "", savedFolderLabel("/storage/ABCD-1234", null, "Internal"))
    }

    @Test
    fun documentIdsMapPrimaryVolume() {
        assertEquals("Music" to "Internal", savedFolderLabel("primary:Music", primary, "Internal"))
        assertEquals("Internal" to "", savedFolderLabel("primary:", primary, "Internal"))
        assertEquals("Photos" to "1A2B-3C4D › DCIM", savedFolderLabel("1A2B-3C4D:DCIM/Photos", primary, "Internal"))
    }
}
