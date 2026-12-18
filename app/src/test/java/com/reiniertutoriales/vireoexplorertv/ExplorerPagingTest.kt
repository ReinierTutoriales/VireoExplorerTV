package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Test

class ExplorerPagingTest {
    @Test fun pagesPreserveColumnsAndClampToRealFiles() {
        assertEquals(10, explorerPageIndex(2, 17, 4, 2, true))
        assertEquals(2, explorerPageIndex(10, 17, 4, 2, false))
        assertEquals(16, explorerPageIndex(10, 17, 4, 2, true))
        assertEquals(0, explorerPageIndex(0, 1, 4, 2, false))
        assertEquals(-1, explorerPageIndex(0, 0, 0, 0, true))
        assertEquals(3, explorerPageIndex(2, 4, 1, 0, true))
    }

    @Test fun longPathsKeepRootAndNearestAncestors() {
        assertEquals("", compactFolderPath(emptyList()))
        assertEquals("USB  /  Film", compactFolderPath(listOf("USB", "Film")))
        assertEquals("USB  /  …  /  Film  /  2026", compactFolderPath(listOf("USB", "Media", "Film", "2026")))
    }
}
