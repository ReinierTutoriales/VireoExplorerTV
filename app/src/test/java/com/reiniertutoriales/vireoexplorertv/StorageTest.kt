package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.*
import org.junit.Test

class StorageTest {
    private data class Item(val name: String, val dir: Boolean, val mime: String, val size: Long)

    @Test fun names() {
        assertTrue(validName("Movies"))
        listOf("", " ", ".", "..", "a/b", "a\\b", "a\u0000b").forEach { assertFalse(validName(it)) }
    }

    @Test fun filterAndSortKeepsFoldersFirstAndHandlesUnknownSizesAndCancellation() {
        val dirZ = Item("Zeta", true, "vnd.android.document/directory", -1L)
        val dirA = Item("alpha", true, "vnd.android.document/directory", -1L)
        val vidSmall = Item("clip.mkv", false, "video/x-matroska", 100L)
        val vidLarge = Item("Feature.MP4", false, "video/mp4", 9000L)
        val vidUnknown = Item("stream.ts", false, "video/mp2t", -1L)
        val doc = Item("notes.txt", false, "text/plain", 50L)

        val defaultOrder = compareBy<Item> { !it.dir }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.name }
        val preSorted = listOf(dirZ, vidLarge, vidSmall, doc, vidUnknown, dirA).sortedWith(defaultOrder)

        fun runFilter(
            items: List<Item>,
            category: FileCategory?,
            folderSearch: String,
            sortIndex: Int,
            alreadySorted: Boolean = true,
            checkActive: () -> Unit = {}
        ) = filterAndSortItems(
            items = items,
            directoryOf = Item::dir,
            nameOf = Item::name,
            mimeOf = Item::mime,
            sizeOf = Item::size,
            category = category,
            homeSearch = "",
            folderSearch = folderSearch,
            sortIndex = sortIndex,
            alreadyDefaultSorted = alreadySorted,
            checkActive = checkActive
        )

        // Fast-path default sort with no filters returns exact same list instance
        assertSame(preSorted, runFilter(preSorted, null, "", 0))

        // Smallest first: folders A-Z first, then known sizes ascending, unknown (-1) last
        val smallest = runFilter(preSorted, FileCategory.VIDEO, "", 3)
        assertEquals(listOf("alpha", "Zeta", "clip.mkv", "Feature.MP4", "stream.ts"), smallest.map { it.name })

        // Largest first: folders A-Z first, then sizes descending
        val largest = runFilter(preSorted, FileCategory.VIDEO, "", 2)
        assertEquals(listOf("alpha", "Zeta", "Feature.MP4", "clip.mkv", "stream.ts"), largest.map { it.name })

        // Cooperative cancellation check triggers on large batches
        val largeBatch = List(600) { idx -> Item("file_$idx.mkv", false, "video/mp4", idx.toLong()) }
        assertTrue(
            runCatching {
                runFilter(largeBatch, null, "file", 2, alreadySorted = false) {
                    throw java.util.concurrent.CancellationException("cancelled")
                }
            }.isFailure
        )

        // Hidden files filter hides leading-dot entries when showHidden is false
        val withHidden = listOf(
            Item(".hidden_dir", true, "vnd.android.document/directory", -1L),
            Item("Visible", true, "vnd.android.document/directory", -1L),
            Item(".nomedia", false, "application/octet-stream", 0L),
            Item("video.mp4", false, "video/mp4", 100L)
        )
        val visibleOnly = filterAndSortItems(
            items = withHidden,
            directoryOf = Item::dir,
            nameOf = Item::name,
            mimeOf = Item::mime,
            sizeOf = Item::size,
            category = null,
            homeSearch = "",
            folderSearch = "",
            sortIndex = 0,
            showHidden = false,
            alreadyDefaultSorted = false
        )
        assertEquals(listOf("Visible", "video.mp4"), visibleOnly.map { it.name })
    }

    @Test fun inspectZipStreamReadsEntriesEnforcesTruncationAndRejectsTraversal() {
        val validBytes = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("Movies/"))
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("Movies/trailer.mp4"))
                zip.write(ByteArray(25))
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("notes.txt"))
                zip.write("hello".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        val full = inspectZipStream(validBytes.inputStream(), maxEntries = 10)
        assertEquals(3, full.items.size)
        assertFalse(full.truncated)
        assertEquals(listOf("Movies", "Movies/trailer.mp4", "notes.txt"), full.items.map { it.path })
        assertTrue(full.items[0].directory)
        assertFalse(full.items[1].directory)

        val truncated = inspectZipStream(validBytes.inputStream(), maxEntries = 2)
        assertEquals(2, truncated.items.size)
        assertTrue(truncated.truncated)

        val traversalBytes = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("../outside.txt"))
                zip.write(1)
                zip.closeEntry()
            }
        }.toByteArray()
        assertTrue(runCatching { inspectZipStream(traversalBytes.inputStream()) }.isFailure)
        assertTrue(runCatching { inspectZipStream(ByteArray(0).inputStream()) }.isFailure)
    }

    @Test fun deleteFileTreeBoundedRemovesTreeWithoutFollowingDirectorySymlinks() {
        val tempRoot = java.nio.file.Files.createTempDirectory("vireo_delete_test").toFile()
        try {
            val externalTarget = java.io.File(tempRoot, "external_keep").apply { mkdirs() }
            val protectedFile = java.io.File(externalTarget, "important.mkv").apply { writeText("do-not-delete") }

            val realRoot = java.io.File(tempRoot, "real_parent").apply { mkdirs() }
            val symlinkedParent = java.nio.file.Files.createSymbolicLink(
                java.io.File(tempRoot, "parent_alias").toPath(),
                realRoot.toPath()
            ).toFile()

            val victimDir = java.io.File(symlinkedParent, "victim").apply { mkdirs() }
            java.io.File(victimDir, "nested").apply { mkdirs() }.let {
                java.io.File(it, "child.txt").writeText("remove-me")
            }
            java.nio.file.Files.createSymbolicLink(
                java.io.File(victimDir, "linked_external").toPath(),
                externalTarget.toPath()
            )

            deleteFileTreeBounded(victimDir, depth = 0, verify = { folder, _ -> assertFalse(isSymbolicLinkFile(folder)) })
            assertFalse(victimDir.exists())
            assertTrue(externalTarget.exists())
            assertTrue(protectedFile.exists())
            assertEquals("do-not-delete", protectedFile.readText())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test fun cacheCleanupDoesNotTraverseLinks() {
        val root = java.nio.file.Files.createTempDirectory("vireo_cache_link").toFile()
        try {
            val cache = java.io.File(root, "cache").apply { mkdirs() }
            val outside = java.io.File(root, "outside").apply { mkdirs() }
            val keep = java.io.File(outside, "keep.txt").apply {
                writeText("untouched")
                setLastModified(1000L)
            }
            java.nio.file.Files.createSymbolicLink(java.io.File(cache, "linked").toPath(), outside.toPath())
            assertEquals(0L, measureInactiveCacheDir(cache, 2000L))
            assertEquals(CacheCleanupResult(0L, 0), cleanInactiveCacheDir(cache, 2000L))
            assertEquals("untouched", keep.readText())
        } finally {
            java.nio.file.Files.deleteIfExists(java.io.File(root, "cache/linked").toPath())
            root.deleteRecursively()
        }
    }

    @Test fun inactiveCacheCleanupLeavesSharedAndStagedFilesToTheirOwners() {
        val cacheRoot = java.nio.file.Files.createTempDirectory("vireo_cache_test").toFile()
        try {
            val now = 1_700_000_000_000L
            val cutoff = now - 5L * 60 * 1000
            val thumb = java.io.File(cacheRoot, "thumb.bin").apply {
                writeBytes(ByteArray(120))
                setLastModified(cutoff - 10_000L)
            }
            val recent = java.io.File(cacheRoot, "recent.bin").apply {
                writeBytes(ByteArray(100))
                setLastModified(now)
            }
            val managed = listOf("external-files", "remote-images").map { name ->
                val folder = java.io.File(cacheRoot, name).apply { mkdirs() }
                java.io.File(folder, "in-use").apply {
                    writeBytes(ByteArray(200))
                    setLastModified(cutoff - 10_000L)
                }
            }
            assertEquals(120L, measureInactiveCacheDir(cacheRoot, cutoff))
            assertEquals(CacheCleanupResult(120L, 0), cleanInactiveCacheDir(cacheRoot, cutoff))
            assertFalse(thumb.exists())
            assertTrue(recent.exists())
            assertTrue(managed.all { it.exists() })
            assertTrue(cacheRoot.exists())
        } finally {
            cacheRoot.deleteRecursively()
        }
    }
    @Test fun inactiveCacheReportsUnreadableListingInsteadOfEmptySuccess() {
        val missing = java.nio.file.Files.createTempDirectory("missing-cache").toFile()
        assertTrue(missing.delete())
        assertEquals(CacheCleanupResult(0L, 1), cleanInactiveCacheDir(missing, 2000L))
    }
}
