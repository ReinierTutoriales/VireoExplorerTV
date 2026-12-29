package com.reiniertutoriales.vireoexplorertv

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class TransferReviewTest {
    @Test fun listingMustMatchRegardlessOfOrder() {
        val reviewed = folderReview(listOf("a", "b"))
        assertEquals(reviewed, folderReview(listOf("b", "a")))
        assertNotEquals(reviewed, folderReview(listOf("a", "c")))
        assertNotEquals(reviewed, folderReview(listOf("a")))
        assertNotEquals(reviewed, folderReview(listOf("a", "b", "c")))
        assertNotEquals(folderReview(listOf("ab", "c")), folderReview(listOf("a", "bc")))
        assertThrows(IllegalStateException::class.java) { folderReview(listOf("a", "a")) }
    }

    @Test fun foldersAboveTheOldReviewLimitAreStillCompared() {
        val rows = List(25_000) { "file-$it" }
        val reviewed = folderReview(rows)
        assertEquals(25_000, reviewed.count)
        assertEquals(reviewed, folderReview(rows.reversed()))
        assertNotEquals(reviewed, folderReview(rows.dropLast(1) + "replaced"))
    }

    @Test fun changedNestedFolderStopsBeforeRemovingItsContents() {
        val root = Files.createTempDirectory("delete-review").toFile()
        try {
            val nested = root.resolve("nested").apply { mkdir() }
            val old = nested.resolve("old").apply { writeText("keep") }
            val reviewed = mapOf(root to folderReview(listOf(nested.path)), nested to folderReview(listOf(old.path)))
            val added = nested.resolve("new").apply { writeText("new") }
            assertThrows(IllegalStateException::class.java) {
                deleteFileTreeBounded(root, 0, verify = { folder, children ->
                    check(folderReview(children.map { it.path }) == reviewed.getValue(folder))
                })
            }
            assertTrue(old.exists())
            assertTrue(added.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun skippedAndFailedItemsDoNotCountAsTransferredBytes() {
        val totals = TransferTotals(listOf(50L, 10L, 15L, 25L))
        totals.finish(50L, 50L)
        totals.finish(10L, null)
        totals.finish(15L, null)
        assertEquals(50L, totals.completed)
        assertEquals(75L, totals.total)
        totals.finish(25L, 25L)
        assertEquals(totals.total, totals.completed)
    }

    @Test fun unknownSizeUsesActualBytesAcrossItems() {
        val totals = TransferTotals(listOf(-1L, 50L))
        totals.finish(-1L, 125L)
        totals.finish(50L, 50L)
        assertEquals(175L, totals.completed)
        assertEquals(-1L, totals.total)
    }

    @Test fun incompleteTotalsStayIndeterminate() {
        val tree = TreeSummary(2, 0, 80L, limited = false)
        assertEquals(100L, transferTotal(listOf(tree.transferBytes, 20L)))
        assertEquals(-1L, transferTotal(listOf(tree.copy(unknownSize = true).transferBytes, 20L)))
        assertEquals(-1L, tree.copy(limited = true).transferBytes)
        assertEquals(-1L, transferTotal(listOf(Long.MAX_VALUE, 1L)))
        assertEquals(100, TransferProgress(Long.MAX_VALUE, Long.MAX_VALUE).percent)
    }
}
