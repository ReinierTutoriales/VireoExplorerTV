package com.reiniertutoriales.vireoexplorertv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbClipboardTest {
    private data class Item(val name: String, val directory: Boolean = false)
    private val first = Item("first.txt")
    private val second = Item("second.txt")
    private val folder = Item("folder", directory = true)

    @Test fun doesNotUploadMoveOrDirectoryOnlySelections() = runBlocking {
        for (selection in listOf(listOf(first) to true, listOf(folder) to false)) {
            var current: Pair<List<Item>, Boolean>? = selection
            assertTrue(smbClipboardFiles(selection, Item::directory).isEmpty())
            copySmbClipboardFiles(selection, Item::directory, { current }, { current = it }) {
                error("Unsupported selection reached upload")
            }
            assertSame(selection, current)
        }
    }

    @Test fun uploadsFilesButLeavesFoldersInOrder() = runBlocking {
        val otherFolder = Item("other", directory = true)
        val selection = listOf(folder, first, otherFolder, second) to false
        var current: Pair<List<Item>, Boolean>? = selection
        val uploaded = mutableListOf<Item>()
        copySmbClipboardFiles(selection, Item::directory, { current }, { current = it }) {
            uploaded.add(it)
        }
        assertEquals(listOf(first, second), uploaded)
        assertEquals(listOf(folder, otherFolder) to false, current)
    }

    @Test fun failedOrCancelledUploadRetainsCurrentAndUnstartedFiles() = runBlocking {
        val last = Item("last.txt")
        for (fault in listOf(IllegalStateException("Remote conflict"), CancellationException("Cancelled"))) {
            val selection = listOf(first, folder, second, last) to false
            var current: Pair<List<Item>, Boolean>? = selection
            val attempted = mutableListOf<Item>()
            val failure = runCatching {
                copySmbClipboardFiles(selection, Item::directory, { current }, { current = it }) {
                    attempted.add(it)
                    if (it == second) throw fault
                }
            }.exceptionOrNull()
            assertSame(fault, failure)
            assertEquals(listOf(first, second), attempted)
            assertEquals(listOf(folder, second, last) to false, current)
        }
    }

    @Test fun clearsFullyVerifiedCopyButDoesNotReplaceNewerClipboard() = runBlocking {
        val selection = listOf(first, second) to false
        var current: Pair<List<Item>, Boolean>? = selection
        copySmbClipboardFiles(selection, Item::directory, { current }, { current = it }) {}
        assertEquals(null, current)

        val newSelection = listOf(second) to true
        current = selection
        copySmbClipboardFiles(selection, Item::directory, { current }, { current = it }) {
            current = newSelection
        }
        assertSame(newSelection, current)
    }

    @Test fun replacedSelectionReportsThatNothingStarted() = runBlocking {
        val selection = listOf(first) to false
        val newer = listOf(second) to false
        var current: Pair<List<Item>, Boolean>? = newer
        val started = copySmbClipboardFiles(selection, Item::directory, { current }, { current = it }) {
            error("A replaced selection must not upload")
        }
        assertFalse(started)
        assertSame(newer, current)
    }
}
