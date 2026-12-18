package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaDuplicatesTest {
    @Test
    fun onlyGroupsWithTwoOrMoreMembersRemain() {
        val groups = groupsOfTwoOrMore(listOf("a" to 10, "b" to 20, "c" to 10, "d" to 30, "e" to 10)) { it.second }
        assertEquals(listOf(listOf("a" to 10, "c" to 10, "e" to 10)), groups)
    }

    @Test
    fun mediaPermissionsFollowThePlatformLevel() {
        assertArrayEquals(
            arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO"),
            mediaReadPermissions(33)
        )
        assertArrayEquals(arrayOf("android.permission.READ_EXTERNAL_STORAGE"), mediaReadPermissions(30))
        assertArrayEquals(
            arrayOf("android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"),
            mediaReadPermissions(29)
        )
    }

    @Test
    fun deletionRequiresUnchangedSurvivorAndSelectedCopies() = kotlinx.coroutines.runBlocking {
        val files = listOf(1, 2, 3)
        val checked = mutableListOf<Int>()
        verifyGroup(files, { it != 2 }) { checked.add(it) }
        assertEquals(listOf(2, 1, 3), checked)
        for (changed in files) {
            val failure = runCatching { verifyGroup(files, { it != 2 }) { it != changed } }
            org.junit.Assert.assertTrue(failure.isFailure)
        }
        val allMarked = runCatching { verifyGroup(files, { true }) { true } }
        org.junit.Assert.assertTrue(allMarked.isFailure)
    }

    @Test
    fun onlyCompleteNonEmptyStreamsAreComparable() = kotlinx.coroutines.runBlocking {
        suspend fun hash(size: Long) = hashMediaStream("abc".byteInputStream(), size, ByteArray(2)) {}
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash(3))
        org.junit.Assert.assertNull(hash(4))
        org.junit.Assert.assertNull(hash(2))
        org.junit.Assert.assertNull(hashMediaStream("".byteInputStream(), 0, ByteArray(1)) {})
    }
}
