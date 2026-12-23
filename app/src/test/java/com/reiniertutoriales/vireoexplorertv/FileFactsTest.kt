package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileFactsTest {
    private fun assertSameFacts(file: File) {
        val single = singleStatFileFacts(file) ?: legacyFileFacts(file)
        val legacy = legacyFileFacts(file)
        assertEquals(legacy.directory, single.directory)
        if (!legacy.directory) assertEquals(legacy.size, single.size)
        assertEquals(legacy.modified, single.modified)
    }

    @Test
    fun singleStatMatchesFilePropertiesForFilesFoldersAndMissingPaths() {
        val root = Files.createTempDirectory("facts").toFile()
        try {
            val file = File(root, "clip.mkv").apply { writeBytes(ByteArray(4097)); setLastModified(1_700_000_000_000L) }
            val folder = File(root, "Series").apply { mkdir(); setLastModified(1_600_000_000_000L) }
            val missing = File(root, "gone.mp4")

            assertSameFacts(file)
            assertSameFacts(folder)
            assertSameFacts(missing)

            val facts = checkNotNull(singleStatFileFacts(file))
            assertFalse(facts.directory)
            assertEquals(4097L, facts.size)
            assertEquals(1_700_000_000_000L, facts.modified)
            assertTrue(checkNotNull(singleStatFileFacts(folder)).directory)
            assertNull(singleStatFileFacts(missing))
        } finally {
            root.deleteRecursively()
        }
    }
}
