package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.*
import org.junit.Test

class SmbListingTest {
    @Test fun leavesFirstPageUsableAndStopsReadingTheServerAtTheLimit() {
        var read = 0
        val server = generateSequence(1) { it + 1 }.map { read++; it }.iterator()
        val page = readSmbListing(server, limit = 3) { it.takeUnless { value -> value == 1 } }
        assertEquals(listOf(2, 3, 4), page.items)
        assertTrue(page.truncated)
        assertEquals(5, read)
    }

    @Test fun doesNotReportTruncationAtAnExactLimit() {
        val page = readSmbListing(listOf("A", "B").iterator(), limit = 2) { it }
        assertFalse(page.truncated)
        assertEquals(listOf("A", "B"), page.items)
    }
}
