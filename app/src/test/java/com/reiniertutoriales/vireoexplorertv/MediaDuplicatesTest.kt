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
}
