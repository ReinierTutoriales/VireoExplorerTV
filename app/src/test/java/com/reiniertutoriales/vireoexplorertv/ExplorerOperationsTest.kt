package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExplorerOperationsTest {
    private data class Item(val name: String, val dir: Boolean, val size: Long, val modified: Long)

    private fun sorted(items: List<Item>, sortIndex: Int) = filterAndSortItems(
        items = items,
        directoryOf = Item::dir,
        nameOf = Item::name,
        mimeOf = { "application/octet-stream" },
        sizeOf = Item::size,
        modifiedOf = Item::modified,
        category = null,
        homeSearch = "",
        folderSearch = "",
        sortIndex = sortIndex,
        alreadyDefaultSorted = false
    ).map { it.name }

    @Test fun dateSortsKeepFoldersFirstAndUnknownTimesLast() {
        val items = listOf(
            Item("old.mkv", false, 1, 1_000),
            Item("Series", true, -1, 5_000),
            Item("new.mkv", false, 1, 9_000),
            Item("unknown.mkv", false, 1, 0),
            Item("Archive", true, -1, 2_000)
        )
        assertEquals(listOf("Series", "Archive", "new.mkv", "old.mkv", "unknown.mkv"), sorted(items, 4))
        assertEquals(listOf("Archive", "Series", "old.mkv", "new.mkv", "unknown.mkv"), sorted(items, 5))
    }

    @Test fun dateSortBreaksTiesByName() {
        val items = listOf(Item("b", false, 1, 7), Item("A", false, 1, 7))
        assertEquals(listOf("A", "b"), sorted(items, 4))
        assertEquals(listOf("A", "b"), sorted(items, 5))
    }

    @Test fun everyPersistedSortIndexIsHandled() {
        val items = listOf(Item("b", false, 2, 2), Item("a", false, 1, 1))
        for (index in 0 until EXPLORER_SORT_COUNT) assertEquals(2, sorted(items, index).size)
    }

    @Test fun focusMovesToNextSurvivorThenPrevious() {
        val keys = listOf("a", "b", "c", "d", "e")
        assertEquals("c", focusAfterRemoval(keys, setOf("b")) { it })
        assertEquals("e", focusAfterRemoval(keys, setOf("b", "c", "d")) { it })
        assertEquals("d", focusAfterRemoval(keys, setOf("e")) { it })
        assertEquals("a", focusAfterRemoval(keys, setOf("b", "e", "c", "d")) { it })
        assertEquals("c", focusAfterRemoval(keys, setOf("a", "b", "d")) { it })
        assertNull(focusAfterRemoval(keys, keys.toSet()) { it })
        assertNull(focusAfterRemoval(keys, setOf("z")) { it })
        assertNull(focusAfterRemoval(emptyList<String>(), setOf("a")) { it })
    }

    @Test fun progressPercentNeedsAKnownTotalAndIsClamped() {
        assertNull(TransferProgress(bytes = 10).percent)
        assertNull(TransferProgress(bytes = 10, totalBytes = 0).percent)
        assertEquals(25, TransferProgress(bytes = 25, totalBytes = 100).percent)
        assertEquals(100, TransferProgress(bytes = 150, totalBytes = 100).percent)
        assertEquals(0, TransferProgress(bytes = -1, totalBytes = 100).percent)
        assertEquals(50, TransferProgress(bytes = 4L shl 30, totalBytes = 8L shl 30).percent)
    }
}
