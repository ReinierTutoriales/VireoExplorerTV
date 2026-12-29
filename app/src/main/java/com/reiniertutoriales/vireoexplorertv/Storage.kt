package com.reiniertutoriales.vireoexplorertv

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import android.provider.DocumentsContract as D
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class Entry(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val flags: Int,
    val cleanupStamp: CleanupStamp? = null,
    /** Last modification in epoch milliseconds, or 0 when the provider does not report it. */
    val modified: Long = 0L
) {
    val directory get() = mime == D.Document.MIME_TYPE_DIR
}

data class CleanupStamp(
    val modifiedMs: Long,
    val identity: String?,
    val changeSeconds: Long? = null,
    val changeNanos: Long? = null,
    val modifiedNanos: Long? = null,
    val contentSha256: String? = null
)

internal const val CLEANUP_CONTENT_LIMIT = 64 * 1024
private const val CONTENT_REVIEW_FILE_LIMIT = 128

// Android 7.0–8.1 emulated storage served by the sdcard FUSE daemon reports a counter-assigned
// inode that is regenerated after the kernel forgets the node, so only the device is stable there.
// Those API levels already require a full SHA-256 of the reviewed content before deletion.
internal fun cleanupIdentity(device: Long, inode: Long, api: Int): String =
    if (api >= 27) "$device:$inode" else "$device"

internal fun Entry.hasDeletionReview(api: Int): Boolean = cleanupStamp?.let {
    directory || (uri.scheme == "file" && api >= 27) || it.contentSha256 != null
} == true

private val LOW_RISK_CACHE_NAMES = setOf("thumbs.db", ".ds_store")

internal fun isConservativeCleanupCandidate(name: String, directory: Boolean): Boolean =
    directory || name.lowercase(Locale.ROOT) in LOW_RISK_CACHE_NAMES

internal data class EntryMetadata(
    val lastModifiedMs: Long?,
    val location: String,
    val writable: Boolean
)

internal data class TreeSummary(
    val files: Int,
    val folders: Int,
    val totalBytes: Long,
    val limited: Boolean,
    val unknownSize: Boolean = false,
    val reviewed: Map<Uri, FolderReview> = emptyMap()
) {
    val transferBytes get() = if (limited || unknownSize) -1L else totalBytes
}

/** Contents of one folder at review time. A digest keeps the memory cost per folder, not per file. */
internal data class FolderReview(val count: Int, val digest: String)

/** Order does not matter, because providers may list the same folder in a different order. */
internal fun folderReview(rows: List<String>): FolderReview {
    val sorted = rows.sorted()
    val digest = MessageDigest.getInstance("SHA-256")
    for ((index, row) in sorted.withIndex()) {
        check(index == 0 || sorted[index - 1] != row) { "Folder lists the same item twice" }
        val bytes = row.toByteArray()
        digest.update("${bytes.size}:".toByteArray())
        digest.update(bytes)
    }
    return FolderReview(rows.size, bytesToHex(digest.digest()))
}

private fun reviewEntries(entries: List<Entry>): FolderReview =
    folderReview(entries.map { "${it.uri}\u0000${it.name}\u0000${it.mime}\u0000${it.size}\u0000${it.flags}\u0000${it.modified}" })

/** A provider is still loading a folder, or failed to read all of it. */
internal class IncompleteListingException : IllegalStateException("Folder listing incomplete. Try again.")

/** What a folder shows while browsing. [loading] and [error] come from the document provider. */
internal class FolderListing(val entries: List<Entry>, val loading: Boolean = false, val error: String? = null)

private fun Cursor.requireCompleteListing() {
    val status = extras
    if (status.getBoolean(D.EXTRA_LOADING) || status.getString(D.EXTRA_ERROR) != null) throw IncompleteListingException()
}

internal data class ZipEntryItem(
    val path: String,
    val directory: Boolean,
    val size: Long
)

internal data class ZipSummary(
    val items: List<ZipEntryItem>,
    val totalBytes: Long,
    val truncated: Boolean
)

private val STANDARD_ANDROID_ROOT_FOLDERS = setOf(
    "alarms", "audiobooks", "dcim", "documents", "download", "downloads",
    "movies", "music", "notifications", "pictures", "podcasts", "recordings", "ringtones"
)

internal fun isProtectedStandardFolder(name: String, depth: Int): Boolean =
    depth <= 1 && name.lowercase(Locale.ROOT) in STANDARD_ANDROID_ROOT_FOLDERS

internal class FileFacts(val directory: Boolean, val size: Long, val modified: Long)

/**
 * Type, size and modification time of [file] from one stat on API 26+, where java.io.File issues one per property.
 * A file that vanished or cannot be stat'ed falls back to java.io.File and its defaults.
 */
internal fun fileFacts(file: File): FileFacts =
    (if (Build.VERSION.SDK_INT >= 26) singleStatFileFacts(file) else null) ?: legacyFileFacts(file)

@RequiresApi(26)
internal fun singleStatFileFacts(file: File): FileFacts? = try {
    val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
    FileFacts(attributes.isDirectory, attributes.size(), attributes.lastModifiedTime().toMillis())
} catch (_: IOException) {
    null
} catch (_: InvalidPathException) {
    null
} catch (_: SecurityException) {
    null
}

internal fun legacyFileFacts(file: File): FileFacts {
    val directory = file.isDirectory
    return FileFacts(directory, if (directory) 0L else file.length(), file.lastModified())
}

class Storage(private val resolver: ContentResolver) {
    internal fun isFileUri(uri: Uri): Boolean = uri.scheme == "file"

    internal fun toFile(uri: Uri): File = File(requireNotNull(uri.path) { "Missing file path" })

    internal fun entryFromFile(file: File): Entry =
        entryFromFile(file, file.parentFile?.canWrite() == true)

    private fun entryFromFile(file: File, parentWritable: Boolean, includeWriteFlags: Boolean = true): Entry {
        val facts = fileFacts(file)
        val isDirectory = facts.directory
        val mime = if (isDirectory) D.Document.MIME_TYPE_DIR else inferFileMime(file.name)
        val size = if (isDirectory) -1L else facts.size
        var flags = if (parentWritable) {
            D.Document.FLAG_SUPPORTS_RENAME or D.Document.FLAG_SUPPORTS_DELETE or D.Document.FLAG_SUPPORTS_MOVE
        } else 0
        if (includeWriteFlags && file.canWrite()) {
            flags = flags or if (isDirectory) D.Document.FLAG_DIR_SUPPORTS_CREATE else D.Document.FLAG_SUPPORTS_WRITE
        }
        if (mime.startsWith("image/") || mime.startsWith("video/")) {
            flags = flags or D.Document.FLAG_SUPPORTS_THUMBNAIL
        }
        return Entry(Uri.fromFile(file), file.name.ifEmpty { file.path }, mime, size, flags, modified = facts.modified)
    }

    private fun requireGrant(uri: Uri, write: Boolean = false) {
        if (isFileUri(uri)) {
            val f = toFile(uri)
            check(f.exists()) { "Storage path unavailable" }
            if (write) check(f.canWrite() || f.parentFile?.canWrite() == true) { "Storage write permission unavailable" }
            else check(f.canRead()) { "Storage read permission unavailable" }
            return
        }
        val treeId = D.getTreeDocumentId(uri)
        check(resolver.persistedUriPermissions.any {
            it.uri.authority == uri.authority && D.getTreeDocumentId(it.uri) == treeId &&
                it.isReadPermission && (!write || it.isWritePermission)
        }) { "Storage permission unavailable" }
    }

    internal suspend fun canCreateChildren(parent: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            requireGrant(parent, write = true)
            if (isFileUri(parent)) {
                val folder = toFile(parent)
                return@withContext folder.isDirectory && folder.canWrite()
            }
            val cursor = resolver.query(parent, arrayOf(D.Document.COLUMN_FLAGS), null, null, null)
            cursor?.use { it.moveToFirst() && (it.getInt(0) and D.Document.FLAG_DIR_SUPPORTS_CREATE != 0) } == true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun root(tree: Uri): Uri = if (isFileUri(tree)) tree else D.buildDocumentUriUsingTree(tree, D.getTreeDocumentId(tree))

    internal fun openInput(uri: Uri): InputStream =
        if (isFileUri(uri)) FileInputStream(toFile(uri))
        else checkNotNull(resolver.openInputStream(uri)) { "Cannot open input stream" }

    private fun openOutput(uri: Uri): OutputStream =
        if (isFileUri(uri)) FileOutputStream(toFile(uri), false)
        else checkNotNull(resolver.openOutputStream(uri, "w")) { "Cannot open output stream" }

    private fun createChildDocument(parent: Uri, mime: String, name: String): Uri {
        require(validName(name))
        if (isFileUri(parent)) {
            val dir = toFile(parent)
            check(dir.isDirectory && dir.canWrite()) { "Parent directory is not writable" }
            val target = File(dir, name)
            if (target.exists()) throw NameConflictException(target.name)
            if (mime == D.Document.MIME_TYPE_DIR) {
                check(target.mkdir()) { "Could not create folder" }
            } else {
                check(target.createNewFile()) { "Could not create file" }
            }
            return Uri.fromFile(target)
        }
        return checkNotNull(D.createDocument(resolver, parent, mime, name))
    }

    private fun deleteDocumentRaw(uri: Uri): Boolean =
        if (isFileUri(uri)) toFile(uri).delete()
        else D.deleteDocument(resolver, uri)

    suspend fun children(parent: Uri): List<Entry> = listChildren(parent, sorted = true)

    /** Lists a folder for display. Unlike [children], it accepts the rows a provider has loaded so far. */
    internal suspend fun browse(parent: Uri): FolderListing {
        var loading = false
        var error: String? = null
        val entries = listChildren(parent, sorted = true, onStatus = { status ->
            loading = status.getBoolean(D.EXTRA_LOADING)
            error = status.getString(D.EXTRA_ERROR)
        })
        return FolderListing(entries, loading, error)
    }

    private suspend fun listChildren(
        parent: Uri,
        sorted: Boolean,
        includeWriteFlags: Boolean = true,
        reviewCleanup: Boolean = false,
        limit: Int = Int.MAX_VALUE,
        onStatus: ((Bundle) -> Unit)? = null
    ): List<Entry> = withContext(Dispatchers.IO) {
        requireGrant(parent)
        if (isFileUri(parent)) {
            val dir = toFile(parent)
            val parentWritable = includeWriteFlags && dir.canWrite()
            val jobContext = coroutineContext
            fun collect(list: Sequence<File>): List<Entry> = buildList {
                for (f in list.take(limit)) {
                    jobContext.ensureActive()
                    val entry = entryFromFile(f, parentWritable, includeWriteFlags)
                    add(if (reviewCleanup) entry.copy(cleanupStamp = directCleanupStamp(f)) else entry)
                }
            }
            val entries = if (reviewCleanup && Build.VERSION.SDK_INT >= 26) {
                Files.newDirectoryStream(dir.toPath()).use { stream ->
                    collect(stream.asSequence().map { it.toFile() })
                }
            } else if (reviewCleanup) {
                val names = dir.list() ?: error("Cannot read folder")
                collect(names.asSequence().map { File(dir, it) })
            } else {
                val list = dir.listFiles() ?: error("Cannot read folder")
                collect(list.asSequence())
            }
            return@withContext if (sorted) entries.sortedWith(defaultEntryComparator) else entries
        }
        val uri = D.buildChildDocumentsUriUsingTree(parent, D.getDocumentId(parent))
        val columns = arrayOf(
            D.Document.COLUMN_DOCUMENT_ID,
            D.Document.COLUMN_DISPLAY_NAME,
            D.Document.COLUMN_MIME_TYPE,
            D.Document.COLUMN_SIZE,
            D.Document.COLUMN_FLAGS,
            D.Document.COLUMN_LAST_MODIFIED
        )
        val cursor = resolver.query(uri, columns, null, null, null) ?: error("Storage unavailable")
        cursor.use { c ->
            if (onStatus != null) onStatus(c.extras) else c.requireCompleteListing()
            val modifiedColumn = c.getColumnIndex(D.Document.COLUMN_LAST_MODIFIED)
            buildList {
                while (size < limit && c.moveToNext()) {
                    coroutineContext.ensureActive()
                    val modified = if (modifiedColumn >= 0 && !c.isNull(modifiedColumn)) {
                        c.getLong(modifiedColumn).coerceAtLeast(0L)
                    } else 0L
                    add(
                        Entry(
                            D.buildDocumentUriUsingTree(parent, c.getString(0)),
                            c.getString(1) ?: "Unnamed",
                            c.getString(2) ?: "application/octet-stream",
                            if (c.isNull(3)) -1 else c.getLong(3),
                            c.getInt(4),
                            if (reviewCleanup && modified > 0) CleanupStamp(modified, null) else null,
                            modified
                        )
                    )
                }
            }.let { if (sorted) it.sortedWith(defaultEntryComparator) else it }
        }
    }

    private inline fun <T> queryChildNames(parent: Uri, read: (Cursor, Int) -> T): T {
        requireGrant(parent)
        val uri = D.buildChildDocumentsUriUsingTree(parent, D.getDocumentId(parent))
        val projection = arrayOf(D.Document.COLUMN_DISPLAY_NAME)
        val cursor = resolver.query(uri, projection, null, null, null) ?: error("Storage unavailable")
        return cursor.use {
            it.requireCompleteListing()
            read(it, it.getColumnIndexOrThrow(D.Document.COLUMN_DISPLAY_NAME))
        }
    }

    internal suspend fun childNames(parent: Uri): List<String> = withContext(Dispatchers.IO) {
        if (isFileUri(parent)) {
            requireGrant(parent)
            return@withContext toFile(parent).list()?.toList() ?: error("Cannot read folder")
        }
        queryChildNames(parent) { rows, displayName ->
            buildList {
                while (rows.moveToNext()) {
                    coroutineContext.ensureActive()
                    rows.getString(displayName)?.let { add(it) }
                }
            }
        }
    }

    internal suspend fun hasChildNamed(parent: Uri, name: String): Boolean = withContext(Dispatchers.IO) {
        if (isFileUri(parent)) {
            requireGrant(parent)
            val dir = toFile(parent)
            if (File(dir, name).exists()) return@withContext true
            val names = dir.list() ?: return@withContext false
            for (existing in names) {
                coroutineContext.ensureActive()
                if (existing.equals(name, ignoreCase = true)) return@withContext true
            }
            return@withContext false
        }
        queryChildNames(parent) { rows, displayName ->
            while (rows.moveToNext()) {
                coroutineContext.ensureActive()
                if (rows.getString(displayName)?.equals(name, ignoreCase = true) == true) {
                    return@queryChildNames true
                }
            }
            false
        }
    }

    internal fun categorySearch(roots: List<Entry>, category: FileCategory?, query: String): SearchTraversal<Entry> =
        SearchTraversal(
            roots = roots,
            identity = { item ->
                if (isFileUri(item.uri)) {
                    runCatching { toFile(item.uri).canonicalPath }.getOrElse { item.uri.toString() }
                } else {
                    "${item.uri.authority}:${D.getDocumentId(item.uri)}"
                }
            },
            children = { listChildren(it.uri, sorted = false, includeWriteFlags = false) },
            matches = { item ->
                val queryMatch = query.isEmpty() || item.name.contains(query, ignoreCase = true)
                queryMatch && if (item.directory) category == null && query.isNotEmpty()
                else category == null || category.matches(item)
            },
            descend = { it.directory && !it.name.startsWith('.') && !it.name.equals("Android", ignoreCase = true) }
        )

    suspend fun createZip(entry: Entry, parent: Uri, progress: (Long) -> Unit) =
        createZipBatch(listOf(entry), parent, entry.name, progress)

    suspend fun createZipBatch(
        entries: List<Entry>,
        parent: Uri,
        archiveBaseName: String,
        progress: (Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(entries.isNotEmpty())
        requireGrant(parent, true)
        val base = archiveBaseName.removeSuffix(".zip").ifBlank { "Archive" }
        val name = "$base.zip"
        require(validName(name))
        if (hasChildNamed(parent, name)) throw NameConflictException(name)
        val plan = mutableListOf<Pair<Entry, String>>()
        val seen = HashSet<Uri>()
        val topNames = HashSet<String>()
        suspend fun visit(item: Entry, path: String, depth: Int) {
            coroutineContext.ensureActive()
            check(depth <= 32 && plan.size < 10000 && seen.add(item.uri)) { "Archive traversal limit or repeated document" }
            zipPath(path)
            plan.add(item to path)
            if (item.directory) for (child in children(item.uri)) visit(child, "$path/${child.name}", depth + 1)
        }
        for (item in entries) {
            requireGrant(item.uri)
            revalidate(item)
            check(topNames.add(item.name.lowercase(Locale.ROOT))) { "Duplicate entry name in selection" }
            visit(item, item.name, 1)
        }
        val target = createChildDocument(parent, "application/zip", name)
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        try {
            java.util.zip.ZipOutputStream(openOutput(target).buffered()).use { zip ->
                for ((item, path) in plan) {
                    coroutineContext.ensureActive()
                    revalidate(item)
                    zip.putNextEntry(java.util.zip.ZipEntry(if (item.directory) "$path/" else path))
                    if (!item.directory) {
                        var bytes = 0L
                        openInput(item.uri).use { input ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                bytes += n
                                total += n
                                check(total <= 4L * 1024 * 1024 * 1024) { "Archive input limit exceeded" }
                                zip.write(buffer, 0, n)
                                progress(total)
                            }
                        }
                        check(item.size < 0 || bytes == item.size) { "Source size changed" }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            withContext(NonCancellable) { runCatching { deleteDocumentRaw(target) } }
            throw e
        }
    }

    internal suspend fun inspectZip(entry: Entry, maxEntries: Int = 2000): ZipSummary = withContext(Dispatchers.IO) {
        requireGrant(entry.uri)
        openInput(entry.uri).use { input ->
            inspectZipStream(input, maxEntries) { coroutineContext.ensureActive() }
        }
    }

    suspend fun extractZip(entry: Entry, parent: Uri, progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        requireGrant(entry.uri)
        requireGrant(parent, true)
        revalidate(entry)
        val rawStem = if (entry.name.endsWith(".zip", ignoreCase = true)) entry.name.dropLast(4) else entry.name
        val name = rawStem.ifBlank { "Extracted" }
        require(validName(name))
        if (hasChildNamed(parent, name)) throw NameConflictException(name)
        val root = createChildDocument(parent, D.Document.MIME_TYPE_DIR, name)
        val folders = mutableMapOf<List<String>, Uri>(emptyList<String>() to root)
        val paths = HashSet<List<String>>()
        // The destination root is created empty here, so every name inside it comes from this archive and is
        // tracked in memory instead of listing the destination again before each entry (quadratic on large ZIPs).
        val created = ExtractedNames()
        var total = 0L
        var count = 0
        val buffer = ByteArray(64 * 1024)
        suspend fun folder(parts: List<String>): Uri {
            var current = root
            for (i in parts.indices) {
                coroutineContext.ensureActive()
                val key = parts.take(i + 1)
                current = folders[key] ?: run {
                    check(folders.size < 10000) { "Too many directories" }
                    check(created.claim(parts.take(i), parts[i])) { "Archive name conflict" }
                    createChildDocument(current, D.Document.MIME_TYPE_DIR, parts[i]).also { folders[key] = it }
                }
            }
            return current
        }
        try {
            java.util.zip.ZipInputStream(openInput(entry.uri).buffered()).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val item = zip.nextEntry ?: break
                    check(++count <= 10000) { "Too many archive entries" }
                    val parts = zipPath(item.name)
                    check(paths.add(parts.map { it.lowercase(Locale.ROOT) })) { "Duplicate archive path" }
                    if (item.isDirectory) {
                        folder(parts)
                        check(zip.read() == -1) { "Invalid directory entry" }
                    } else {
                        val target = folder(parts.dropLast(1))
                        check(created.claim(parts.dropLast(1), parts.last())) { "Archive name conflict" }
                        val file = createChildDocument(target, "application/octet-stream", parts.last())
                        try {
                            openOutput(file).use { output ->
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = zip.read(buffer)
                                    if (n < 0) break
                                    total += n
                                    check(total <= 4L * 1024 * 1024 * 1024) { "Extraction size limit exceeded" }
                                    output.write(buffer, 0, n)
                                    progress(total)
                                }
                            }
                        } catch (e: Exception) {
                            withContext(NonCancellable) { runCatching { deleteDocumentRaw(file) } }
                            throw e
                        }
                    }
                    zip.closeEntry()
                }
                check(count > 0) { "Empty or invalid ZIP archive" }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw java.io.IOException("Extraction incomplete; completed files may remain: " + e.localizedMessage, e) }
    }

    internal suspend fun inspectMetadata(entry: Entry): EntryMetadata = withContext(Dispatchers.IO) {
        requireGrant(entry.uri)
        if (isFileUri(entry.uri)) {
            val f = toFile(entry.uri)
            return@withContext EntryMetadata(
                lastModifiedMs = f.lastModified().takeIf { it > 0L },
                location = f.absolutePath,
                writable = f.canWrite() || f.parentFile?.canWrite() == true
            )
        }
        val lastModified = runCatching {
            resolver.query(entry.uri, arrayOf(D.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0).takeIf { it > 0L } else null
            }
        }.getOrNull()
        val writable = entry.flags and (D.Document.FLAG_SUPPORTS_WRITE or D.Document.FLAG_SUPPORTS_DELETE or D.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
        EntryMetadata(
            lastModifiedMs = lastModified,
            location = runCatching { D.getDocumentId(entry.uri) }.getOrElse { entry.uri.toString() },
            writable = writable
        )
    }

    internal suspend fun inspectTree(entry: Entry, reviewDelete: Boolean = false): TreeSummary = withContext(Dispatchers.IO) {
        require(entry.directory)
        requireGrant(entry.uri)
        val queue = ArrayDeque<Pair<Uri, Int>>()
        val seen = HashSet<String>()
        queue.add(entry.uri to 0)
        var filesCount = 0
        var foldersCount = 0
        var unknownSize = false
        val reviewed = mutableMapOf<Uri, FolderReview>()
        var totalBytes = 0L
        var limited = false
        while (queue.isNotEmpty() && !(reviewDelete && limited)) {
            coroutineContext.ensureActive()
            val (folder, depth) = queue.removeFirst()
            if (reviewDelete && isFileUri(folder) && isSymbolicLinkFile(toFile(folder))) continue
            if (!seen.add(documentIdentity(folder))) {
                limited = true
                continue
            }
            // A delete review covers the whole tree: it stores one digest per folder and can be cancelled.
            if (!reviewDelete && (seen.size > 2000 || filesCount + foldersCount >= 20000)) {
                limited = true
                break
            }
            val children = try {
                val limit = if (reviewDelete) Int.MAX_VALUE else 20001 - filesCount - foldersCount
                listChildren(folder, sorted = false, includeWriteFlags = false, limit = limit).also {
                    if (reviewDelete) reviewed[folder] = reviewEntries(it)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                limited = true
                continue
            }
            if (!reviewDelete && children.size > 20000 - filesCount - foldersCount) {
                limited = true
                break
            }
            for (child in children) {
                coroutineContext.ensureActive()
                if (child.directory) {
                    foldersCount++
                    if (depth < 32) queue.add(child.uri to depth + 1) else limited = true
                } else {
                    filesCount++
                    if (child.size < 0L) unknownSize = true else totalBytes = Math.addExact(totalBytes, child.size)
                }
            }
        }
        TreeSummary(filesCount, foldersCount, totalBytes, limited, unknownSize, reviewed)
    }

    internal suspend fun computeSha256(entry: Entry): String = withContext(Dispatchers.IO) {
        require(!entry.directory)
        requireGrant(entry.uri)
        openInput(entry.uri).use { bytesToHex(transferDigest(it).hash) }
    }

    internal suspend fun scan(root: Uri): ScanResult = withContext(Dispatchers.IO) {
        val queue = ArrayDeque<Pair<Uri, Int>>()
        val seen = HashSet<String>()
        val files = ArrayList<Entry>()
        val emptyFolders = ArrayList<Entry>()
        val folders = HashMap<Uri, Entry>()
        queue.add(root to 0)
        var limited = false
        var failures = 0
        var contentReviews = 0
        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (folder, depth) = queue.removeFirst()
            val seenKey = if (isFileUri(folder)) {
                runCatching { toFile(folder).canonicalPath }.getOrElse { folder.toString() }
            } else folder.toString()
            if (!seen.add(seenKey)) continue
            if (seen.size > 2000 || files.size >= 20000) { limited = true; break }
            // Peek at one extra row so a capped folder is never mistaken for a complete listing.
            val remaining = (20000 - files.size) + (2000 - folders.size)
            val entries = try { listChildren(folder, sorted = false, reviewCleanup = true, limit = remaining + 1) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failures++; continue }
            if (entries.size > remaining) limited = true
            if (entries.isEmpty()) {
                folders[folder]?.takeIf { !isProtectedStandardFolder(it.name, depth) }?.let { emptyFolders.add(it) }
            }
            for ((index, entry) in entries.withIndex()) {
                if (index == remaining) break
                coroutineContext.ensureActive()
                if (isFileUri(entry.uri) && entry.cleanupStamp == null) {
                    failures++
                    continue
                }
                if (entry.directory) {
                    if (entry.name.equals("Android", ignoreCase = true) && depth == 0) continue
                    if (depth < 32 && folders.size < 2000) {
                        folders[entry.uri] = entry
                        queue.add(entry.uri to depth + 1)
                    } else limited = true
                } else if (files.size < 20000) {
                    val stamp = entry.cleanupStamp
                    if ((Build.VERSION.SDK_INT < 27 || !isFileUri(entry.uri)) && stamp != null &&
                        cleanupReason(entry.name) != null && entry.size in 0L..CLEANUP_CONTENT_LIMIT.toLong() &&
                        entry.flags and D.Document.FLAG_SUPPORTS_DELETE != 0 &&
                        contentReviews < CONTENT_REVIEW_FILE_LIMIT) {
                        contentReviews++
                        val digest = try {
                            if (isFileUri(entry.uri)) directCleanupDigest(toFile(entry.uri), entry.size, stamp)
                            else safCleanupDigest(entry).also { currentSafCleanup(entry, stamp) }
                        }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { failures++; null }
                        files.add(entry.copy(cleanupStamp = stamp.copy(contentSha256 = digest)))
                    } else {
                        files.add(entry)
                    }
                } else limited = true
            }
        }
        ScanResult(
            files.size, files.filter { it.size >= 0 }.sumOf { it.size },
            files.sortedByDescending { it.size }.take(100), limited, failures,
            (files.filter { cleanupReason(it.name) != null } + emptyFolders).distinctBy { it.uri },
            files
        )
    }

    internal suspend fun scanDuplicates(files: List<Entry>, extended: Boolean = false): DuplicateScan = withContext(Dispatchers.IO) {
        var skipped = 0
        var failures = 0
        val duplicates = ArrayList<List<Entry>>()
        val buffer = ByteArray(128 * 1024)
        var sampleBudget = 64L * 1024 * 1024
        var budget = (if (extended) 1024L else 512L) * 1024 * 1024
        for ((size, group) in files.filter { it.size > 0 }.distinctBy { it.uri }.groupBy { it.size }.toSortedMap()) {
            if (group.size < 2) continue
            val candidateGroups = if (size > 128 * 1024L) {
                val sampleGroups = mutableMapOf<String, MutableList<Entry>>()
                val sampleSize = 64 * 1024
                for (entry in group) {
                    coroutineContext.ensureActive()
                    if (sampleSize > sampleBudget) { skipped++; continue }
                    sampleBudget -= sampleSize
                    try {
                        val (prefixHash, sampledBytes) = openInput(entry.uri).use { input ->
                            sampledPrefixSha256(input, sampleSize, buffer) { coroutineContext.ensureActive() }
                        }
                        check(sampledBytes == sampleSize) { "File changed during scan" }
                        sampleGroups.getOrPut(prefixHash) { mutableListOf() }.add(entry)
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { failures++ }
                }
                sampleGroups.values.filter { it.size > 1 }
            } else {
                listOf(group)
            }
            for (candidates in candidateGroups) {
                // Don't spend the rest of the budget on one entry that cannot form a pair.
                if (!fitsDuplicatePair(size, budget)) {
                    skipped += candidates.size
                    continue
                }
                val hashes = mutableMapOf<String, MutableList<Entry>>()
                for (entry in candidates) {
                    coroutineContext.ensureActive()
                    if (size > budget) { skipped++; continue }
                    try {
                        val md = MessageDigest.getInstance("SHA-256")
                        var read = 0L
                        openInput(entry.uri).use { input ->
                            while (true) {
                                coroutineContext.ensureActive()
                                if (read == size) {
                                    check(input.read() == -1) { "File changed during scan" }
                                    break
                                }
                                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), size - read).toInt())
                                if (n < 0) break
                                check(n > 0) { "File could not be read" }
                                read += n
                                budget -= n
                                md.update(buffer, 0, n)
                            }
                        }
                        check(read == size)
                        val hash = bytesToHex(md.digest())
                        hashes.getOrPut(hash) { mutableListOf() }.add(entry)
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { failures++ }
                }
                duplicates.addAll(hashes.values.filter { it.size > 1 })
            }
        }
        DuplicateScan(duplicates, skipped, failures)
    }

    private fun directCleanupStamp(file: File): CleanupStamp? = try {
        val stat = Os.lstat(file.absolutePath)
        if (!OsConstants.S_ISREG(stat.st_mode) && !OsConstants.S_ISDIR(stat.st_mode)) null
        else file.lastModified().takeIf { it > 0 }?.let {
            CleanupStamp(
                it, cleanupIdentity(stat.st_dev, stat.st_ino, Build.VERSION.SDK_INT), stat.st_ctime,
                if (Build.VERSION.SDK_INT >= 27) stat.st_ctim.tv_nsec else null,
                if (Build.VERSION.SDK_INT >= 27) stat.st_mtim.tv_nsec else null
            )
        }
    } catch (_: Exception) {
        null
    }

    private suspend fun directCleanupDigest(file: File, size: Long, stamp: CleanupStamp): String {
        require(size in 0L..CLEANUP_CONTENT_LIMIT.toLong())
        val fd = Os.open(file.absolutePath, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
        try {
            val stat = Os.fstat(fd)
            check(OsConstants.S_ISREG(stat.st_mode) && stat.st_size == size &&
                cleanupIdentity(stat.st_dev, stat.st_ino, Build.VERSION.SDK_INT) == stamp.identity) { "Opened file differs from the reviewed file; scan again" }
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            var read = 0L
            while (true) {
                coroutineContext.ensureActive()
                // One lookahead byte catches growth without an unbounded read.
                val count = Os.read(fd, buffer, 0, minOf(buffer.size.toLong(), size - read + 1).toInt())
                if (count == 0) break
                read += count
                check(read <= size) { "File changed; scan again" }
                digest.update(buffer, 0, count)
            }
            check(read == size && directCleanupStamp(file) == stamp) { "File changed while being read; scan again" }
            return bytesToHex(digest.digest())
        } finally {
            Os.close(fd)
        }
    }

    private suspend fun safCleanupDigest(entry: Entry): String {
        require(entry.size in 0L..CLEANUP_CONTENT_LIMIT.toLong())
        val jobContext = coroutineContext
        return openInput(entry.uri).use {
            val (digest, read) = sampledPrefixSha256(it, entry.size.toInt() + 1) { jobContext.ensureActive() }
            check(read.toLong() == entry.size) { "File changed; scan again" }
            digest
        }
    }

    private suspend fun revalidateCleanup(entry: Entry): Entry {
        val expected = checkNotNull(entry.cleanupStamp) { "Cannot verify reviewed file; scan again" }
        requireGrant(entry.uri, write = false)
        if (isFileUri(entry.uri)) {
            val file = toFile(entry.uri)
            val metadata = expected.copy(contentSha256 = null)
            check(directCleanupStamp(file) == metadata) { "File metadata changed; scan again" }
            expected.contentSha256?.let {
                check(directCleanupDigest(file, entry.size, metadata) == it) { "File contents changed; scan again" }
            }
            return revalidate(entry)
        }
        val current = currentSafCleanup(entry, expected)
        expected.contentSha256?.let {
            check(safCleanupDigest(entry) == it) { "File changed; scan again" }
            return currentSafCleanup(entry, expected)
        }
        return current
    }

    private fun currentSafCleanup(entry: Entry, expected: CleanupStamp): Entry {
        val columns = arrayOf(D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_SIZE, D.Document.COLUMN_FLAGS,
            D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_LAST_MODIFIED)
        return checkNotNull(resolver.query(entry.uri, columns, null, null, null)).use { c ->
            check(c.moveToFirst() && !c.isNull(4) && c.getLong(4) == expected.modifiedMs) { "File changed; scan again" }
            val current = Entry(entry.uri, c.getString(0), c.getString(3), if (c.isNull(1)) -1 else c.getLong(1), c.getInt(2), expected)
            check(current.name == entry.name && current.size == entry.size && current.mime == entry.mime) { "File changed; scan again" }
            current
        }
    }

    private suspend fun deleteReviewed(entry: Entry) {
        requireGrant(entry.uri, write = true)
        val current = revalidateCleanup(entry)
        check(current.flags and D.Document.FLAG_SUPPORTS_DELETE != 0)
        // SAF cannot promise an atomic non-recursive directory deletion. File.delete can.
        check(if (current.directory) isFileUri(current.uri) else current.size >= 0) {
            "Could not reliably verify the reviewed item"
        }
        if (current.directory) check(listChildren(current.uri, sorted = false, reviewCleanup = true, limit = 1).isEmpty()) {
            "Folder is no longer empty"
        }
        coroutineContext.ensureActive()
        check(deleteDocumentRaw(current.uri)) { "Could not delete reviewed item" }
    }

    internal suspend fun deleteReviewedLargeFile(entry: Entry) = withContext(Dispatchers.IO) {
        require(!entry.directory && entry.hasDeletionReview(Build.VERSION.SDK_INT)) {
            "Cannot verify reviewed file; use Files instead"
        }
        deleteReviewed(entry)
    }

    private fun revalidate(entry: Entry): Entry {
        if (isFileUri(entry.uri)) {
            val file = toFile(entry.uri)
            check(file.exists()) { "File unavailable" }
            val current = entryFromFile(file)
            check(current.name == entry.name && current.size == entry.size && current.directory == entry.directory) {
                "File changed; scan again"
            }
            return current
        }
        val columns = arrayOf(
            D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_SIZE, D.Document.COLUMN_FLAGS,
            D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_LAST_MODIFIED
        )
        val current = checkNotNull(resolver.query(entry.uri, columns, null, null, null)).use { c ->
            check(c.moveToFirst()) { "File unavailable" }
            Entry(
                entry.uri, c.getString(0), c.getString(3), if (c.isNull(1)) -1 else c.getLong(1), c.getInt(2),
                modified = if (c.isNull(4)) 0L else c.getLong(4).coerceAtLeast(0L)
            )
        }
        check(current.name == entry.name && current.size == entry.size && current.mime == entry.mime) { "File changed; scan again" }
        return current
    }

    private fun documentIdentity(uri: Uri): String =
        if (isFileUri(uri)) runCatching { toFile(uri).canonicalPath }.getOrElse { toFile(uri).absolutePath }
        else D.getDocumentId(uri)

    suspend fun removeDuplicate(entry: Entry, keep: Entry) = withContext(Dispatchers.IO) {
        require(entry.uri != keep.uri && entry.uri.scheme == keep.uri.scheme)
        require(documentIdentity(entry.uri) != documentIdentity(keep.uri))
        require(!entry.directory && !keep.directory && entry.size > 0 && entry.size == keep.size)
        val target = revalidateCleanup(entry)
        revalidateCleanup(keep)
        openInput(target.uri).buffered().use { first ->
            openInput(keep.uri).buffered().use { second ->
                check(equalStreams(first, second, entry.size) { coroutineContext.ensureActive() }) { "Files differ; scan again" }
            }
        }
        revalidateCleanup(keep)
        deleteReviewed(target.copy(cleanupStamp = entry.cleanupStamp))
    }

    suspend fun cleanCandidate(entry: Entry) = withContext(Dispatchers.IO) {
        check(entry.directory || cleanupReason(entry.name) != null || isRegenerableJunkPath(entry.uri.path))
        check(entry.hasDeletionReview(Build.VERSION.SDK_INT)) { "Cannot verify reviewed file; use Files instead" }
        deleteReviewed(entry)
    }

    private fun isSameOrDescendantFile(ancestor: File, candidate: File): Boolean {
        val ancestorPath = ancestor.canonicalPath
        val candidatePath = candidate.canonicalPath
        if (candidatePath == ancestorPath) return true
        val prefix = if (ancestorPath.endsWith(File.separatorChar)) ancestorPath else ancestorPath + File.separatorChar
        return candidatePath.startsWith(prefix)
    }

    private suspend fun containsDirectory(root: Uri, target: Uri): Boolean {
        if (isFileUri(root) && isFileUri(target)) {
            return isSameOrDescendantFile(toFile(root), toFile(target))
        }
        val queue = ArrayDeque<Uri>()
        val seen = HashSet<String>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val folder = queue.removeFirst()
            val id = documentIdentity(folder)
            if (id == documentIdentity(target)) return true
            if (!seen.add(id)) continue
            check(seen.size <= 10000) { "Cannot safely verify destination ancestry" }
            for (child in children(folder)) {
                if (child.directory) {
                    check(queue.size < 10000) { "Cannot safely verify destination ancestry" }
                    queue.add(child.uri)
                }
            }
        }
        return false
    }

    suspend fun moveDirectory(entry: Entry, sourceParent: Uri, destination: Uri): Uri = withContext(Dispatchers.IO) {
        require(entry.directory)
        requireGrant(entry.uri, true)
        requireGrant(sourceParent, true)
        requireGrant(destination, true)
        if (isFileUri(entry.uri) && isFileUri(destination)) {
            val current = revalidate(entry)
            check(current.flags and D.Document.FLAG_SUPPORTS_MOVE != 0) { "Folder move permission unavailable" }
            val srcFile = toFile(entry.uri)
            check(srcFile.parentFile?.canonicalFile == toFile(sourceParent).canonicalFile) { "Source folder changed" }
            val dstDir = toFile(destination)
            check(srcFile.parentFile?.canonicalFile != dstDir.canonicalFile) { "Already in destination" }
            check(!isSameOrDescendantFile(srcFile, dstDir)) { "Cannot move into itself or descendant" }
            val target = File(dstDir, entry.name)
            if (target.exists()) throw NameConflictException(target.name)
            coroutineContext.ensureActive()
            check(srcFile.renameTo(target)) {
                "This folder cannot be moved directly. Copy it to the destination and review the copy before removing the original."
            }
            return@withContext Uri.fromFile(target)
        }
        check(entry.uri.authority == destination.authority && D.getTreeDocumentId(entry.uri) == D.getTreeDocumentId(destination)) { "Folder move requires the same storage grant" }
        check(D.getDocumentId(sourceParent) != D.getDocumentId(destination)) { "Already in destination" }
        check(D.getDocumentId(entry.uri) != D.getDocumentId(destination)) { "Cannot move into itself" }
        val descendant = if (Build.VERSION.SDK_INT >= 29) D.isChildDocument(resolver, entry.uri, destination)
        else containsDirectory(entry.uri, destination)
        check(!descendant) { "Cannot move into a descendant" }
        check(revalidate(entry).flags and D.Document.FLAG_SUPPORTS_MOVE != 0) { "Provider does not support folder move" }
        check(children(sourceParent).any { it.uri == entry.uri }) { "Source folder changed" }
        if (hasChildNamed(destination, entry.name)) throw NameConflictException(entry.name)
        coroutineContext.ensureActive()
        checkNotNull(D.moveDocument(resolver, entry.uri, sourceParent, destination)) { "Provider move failed" }
    }

    suspend fun copyDirectory(entry: Entry, parent: Uri, destinationName: String = entry.name, progress: (Long) -> Unit): Uri = withContext(Dispatchers.IO) {
        require(entry.directory && validName(entry.name) && validName(destinationName))
        requireGrant(entry.uri)
        requireGrant(parent, true)
        val seen = HashSet<String>()
        val queue = ArrayDeque<Pair<Entry, Int>>()
        val plan = LinkedHashMap<Entry, List<Entry>>()
        queue.add(entry to 0)
        var count = 0
        val parentId = documentIdentity(parent)
        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (folder, depth) = queue.removeFirst()
            check(depth <= 32 && ++count <= 10000) { "Directory copy limit exceeded" }
            val folderId = documentIdentity(folder.uri)
            check(seen.add(folderId)) { "Directory cycle detected" }
            check(folder.uri.scheme != parent.scheme || folder.uri.authority != parent.authority || folderId != parentId) { "Cannot copy into source directory" }
            val items = listChildren(folder.uri, sorted = false, includeWriteFlags = false)
            check(items.size <= 10000 - count) { "Directory copy limit exceeded" }
            count += items.count { !it.directory }
            plan[folder] = items
            items.filter { it.directory }.forEach { queue.add(it to depth + 1) }
            check(queue.size <= 10000 - count) { "Directory copy limit exceeded" }
        }
        if (hasChildNamed(parent, destinationName)) throw NameConflictException(destinationName)
        val target = create(parent, destinationName)
        val destinations = HashMap<Uri, Uri>()
        destinations[entry.uri] = target
        var total = 0L
        try {
            for ((folder, items) in plan) {
                coroutineContext.ensureActive()
                val destination = checkNotNull(destinations[folder.uri])
                // Every destination folder is created empty by this copy, so its names are tracked here
                // instead of listing it again before each child (quadratic on document providers).
                val occupied = HashSet<String>(items.size * 2)
                for (item in items) {
                    coroutineContext.ensureActive()
                    if (!occupied.add(item.name.lowercase(Locale.ROOT))) throw NameConflictException(item.name)
                    if (item.directory) {
                        revalidate(item)
                        destinations[item.uri] = create(destination, item.name)
                    } else {
                        var written = 0L
                        transfer(item, destination, false, checkDestination = false) {
                            written = it
                            progress(Math.addExact(total, written))
                        }
                        total = Math.addExact(total, written)
                    }
                }
            }
            target
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            throw IllegalStateException("Directory copy incomplete; destination may contain copied files", e)
        }
    }

    suspend fun transfer(
        entry: Entry,
        parent: Uri,
        move: Boolean,
        destinationName: String = entry.name,
        sourceParent: Uri? = null,
        checkDestination: Boolean = true,
        progress: (Long) -> Unit
    ): Uri = withContext(Dispatchers.IO) {
        requireGrant(entry.uri, move)
        requireGrant(parent, true)
        require(!entry.directory && validName(entry.name) && validName(destinationName))
        val current = revalidate(entry)
        if (move) check(current.flags and D.Document.FLAG_SUPPORTS_DELETE != 0)
        if (checkDestination && hasChildNamed(parent, destinationName)) throw NameConflictException(destinationName)
        coroutineContext.ensureActive()
        if (destinationName == entry.name) {
            nativeDocumentTransfer(entry, current, sourceParent, parent, move, destinationName)?.let { moved ->
                progress(entry.size.coerceAtLeast(0L))
                return@withContext moved
            }
        }
        if (move && isFileUri(entry.uri) && isFileUri(parent)) {
            val src = toFile(entry.uri)
            val dst = File(toFile(parent), destinationName)
            if (dst.exists()) throw NameConflictException(dst.name)
            if (src.renameTo(dst)) {
                progress(dst.length())
                return@withContext Uri.fromFile(dst)
            }
        }
        val target = createChildDocument(parent, entry.mime, destinationName)
        var verified = false
        try {
            check(target != entry.uri) { "Destination equals source" }
            val expectedSize = entry.size.takeIf { it >= 0 }
            val original = openInput(entry.uri).use { input ->
                openOutput(target).use { output ->
                    transferDigest(input, output, expectedSize, progress)
                }
            }
            val copied = openInput(target).use { transferDigest(it, expected = original.bytes) }
            check(original.matches(copied)) { "Destination verification failed" }
            // The destination is reread in full. The source is only checked for name, size and modification
            // time before it is deleted, which avoids a third full read of large files.
            if (move) check(revalidate(entry).modified == current.modified) { "Source changed during transfer" }
            coroutineContext.ensureActive()
            verified = true
            // [current] carries the date checked above. [entry] may predate a change made after it was cut.
            if (move) delete(current)
            target
        } finally {
            if (!verified && target != entry.uri) withContext(NonCancellable) {
                check(deleteDocumentRaw(target)) { "Incomplete destination could not be removed" }
            }
        }
    }

    /**
     * Uses the provider's own move or copy when it advertises one inside the same tree grant, so a file on
     * the same volume is not streamed through the app. Returns null to fall back to the verified stream copy.
     */
    private suspend fun nativeDocumentTransfer(
        entry: Entry,
        current: Entry,
        sourceParent: Uri?,
        parent: Uri,
        move: Boolean,
        destinationName: String
    ): Uri? {
        if (isFileUri(entry.uri) || isFileUri(parent) || !sameDocumentTree(entry.uri, parent)) return null
        val supported = if (move) {
            sourceParent != null && !isFileUri(sourceParent) && sameDocumentTree(sourceParent, parent) &&
                current.flags and D.Document.FLAG_SUPPORTS_MOVE != 0
        } else current.flags and D.Document.FLAG_SUPPORTS_COPY != 0
        if (!supported) return null
        if (move && D.getDocumentId(checkNotNull(sourceParent)) == D.getDocumentId(parent)) return null
        val result = try {
            if (move) D.moveDocument(resolver, entry.uri, sourceParent!!, parent)
            else D.copyDocument(resolver, entry.uri, parent)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (result != null) return result
        // Fall back only when the failed call left nothing behind.
        check(!hasChildNamed(parent, destinationName)) { "Provider transfer failed after creating the destination" }
        if (move) revalidate(entry)
        return null
    }

    private fun sameDocumentTree(first: Uri, second: Uri): Boolean =
        first.authority == second.authority &&
            D.isTreeUri(first) && D.isTreeUri(second) &&
            D.getTreeDocumentId(first) == D.getTreeDocumentId(second)

    suspend fun availableBytes(parent: Uri): Long? = withContext(Dispatchers.IO) {
        requireGrant(parent)
        if (isFileUri(parent)) {
            return@withContext try {
                StatFs(toFile(parent).absolutePath).availableBytes.takeIf { it >= 0 }
            } catch (_: Exception) {
                null
            }
        }
        val rootsUri = D.buildRootsUri(checkNotNull(parent.authority))
        val treeId = D.getTreeDocumentId(parent)
        val columns = arrayOf(D.Root.COLUMN_DOCUMENT_ID, D.Root.COLUMN_AVAILABLE_BYTES)
        try {
            resolver.query(rootsUri, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(0) == treeId && !cursor.isNull(1)) return@withContext cursor.getLong(1).takeIf { it >= 0 }
                }
                null
            }
        } catch (_: SecurityException) { null }
        catch (_: IllegalArgumentException) { null }
        catch (_: UnsupportedOperationException) { null }
    }

    suspend fun create(parent: Uri, name: String): Uri = withContext(Dispatchers.IO) {
        requireGrant(parent, true)
        require(validName(name))
        createChildDocument(parent, D.Document.MIME_TYPE_DIR, name)
    }

    suspend fun rename(entry: Entry, name: String): Uri = withContext(Dispatchers.IO) {
        requireGrant(entry.uri, true)
        require(validName(name))
        check(revalidate(entry).flags and D.Document.FLAG_SUPPORTS_RENAME != 0)
        if (isFileUri(entry.uri)) {
            val src = toFile(entry.uri)
            val parent = checkNotNull(src.parentFile) { "Cannot rename root directory" }
            val dst = File(parent, name)
            if (dst.exists()) throw NameConflictException(dst.name)
            check(src.renameTo(dst)) { "Rename failed" }
            return@withContext Uri.fromFile(dst)
        }
        checkNotNull(D.renameDocument(resolver, entry.uri, name))
    }

    internal suspend fun delete(entry: Entry, recursive: Boolean = false, review: TreeSummary? = null): Unit = withContext(Dispatchers.IO) {
        requireGrant(entry.uri, true)
        val current = revalidate(entry)
        check(current.flags and D.Document.FLAG_SUPPORTS_DELETE != 0)
        check(current.modified == entry.modified) { "Item changed since review" }
        val link = isFileUri(entry.uri) && isSymbolicLinkFile(toFile(entry.uri))
        if (current.directory && !recursive && !link) {
            check(children(current.uri).isEmpty()) { "Only empty folders can be deleted" }
        }
        coroutineContext.ensureActive()
        if (current.directory && recursive) {
            val snapshot = checkNotNull(review)
            check(!snapshot.limited)
            if (isFileUri(entry.uri)) {
                deleteFileTreeBounded(toFile(entry.uri), depth = 0, verify = { folder, children ->
                    val expected = snapshot.reviewed.getValue(Uri.fromFile(folder))
                    val actual = children.map {
                        this@withContext.ensureActive()
                        entryFromFile(it, parentWritable = false, includeWriteFlags = false)
                    }
                    check(reviewEntries(actual) == expected) { "Folder changed since review" }
                }) { this@withContext.ensureActive() }
            } else {
                deleteSafTreeBounded(current.uri, snapshot.reviewed, depth = 0)
            }
            return@withContext
        }
        check(deleteDocumentRaw(entry.uri))
    }

    private suspend fun deleteSafTreeBounded(folderUri: Uri, reviewed: Map<Uri, FolderReview>, depth: Int) {
        check(depth <= 32) { "Folder depth limit exceeded" }
        coroutineContext.ensureActive()
        val expected = reviewed.getValue(folderUri)
        val current = listChildren(folderUri, sorted = false, limit = expected.count + 1)
        check(reviewEntries(current) == expected) { "Folder changed since review" }
        for (child in current) {
            coroutineContext.ensureActive()
            if (child.directory) {
                deleteSafTreeBounded(child.uri, reviewed, depth + 1)
                continue
            }
            // The tree grant was checked once by the caller; a revoked grant makes the provider refuse.
            val latest = revalidate(child)
            check(latest.modified == child.modified) { "Item changed since review" }
            check(latest.flags and D.Document.FLAG_SUPPORTS_DELETE != 0) { "Could not delete ${child.name}" }
            check(deleteDocumentRaw(child.uri)) { "Could not delete ${child.name}" }
        }
        // Providers may recursively remove a non-empty directory in a single call.
        check(listChildren(folderUri, sorted = false, limit = 1).isEmpty()) { "Folder changed since review" }
        coroutineContext.ensureActive()
        check(deleteDocumentRaw(folderUri)) { "Could not delete folder" }
    }
}

internal inline fun inspectZipStream(
    input: InputStream,
    maxEntries: Int = 2000,
    checkCancellation: () -> Unit = {}
): ZipSummary {
    val items = ArrayList<ZipEntryItem>()
    var totalBytes = 0L
    var truncated = false
    java.util.zip.ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            checkCancellation()
            val zEntry = zip.nextEntry ?: break
            val parts = zipPath(zEntry.name)
            if (items.size >= maxEntries) {
                truncated = true
                break
            }
            val reportedSize = zEntry.size.takeIf { it >= 0L } ?: 0L
            totalBytes = (totalBytes + reportedSize).coerceAtLeast(totalBytes)
            items.add(ZipEntryItem(parts.joinToString("/"), zEntry.isDirectory, zEntry.size))
            zip.closeEntry()
        }
    }
    check(items.isNotEmpty()) { "Empty or invalid ZIP archive" }
    return ZipSummary(items, totalBytes, truncated)
}

internal fun isSymbolicLinkFile(target: File): Boolean {
    if (Build.VERSION.SDK_INT >= 26) {
        return runCatching { Files.isSymbolicLink(target.toPath()) }.getOrDefault(false)
    }
    val parent = target.parentFile?.canonicalFile
    val fileInCanonicalParent = if (parent != null) File(parent, target.name) else target
    return fileInCanonicalParent.canonicalFile != fileInCanonicalParent.absoluteFile
}

internal fun deleteFileTreeBounded(
    target: File,
    depth: Int,
    verify: (File, Array<File>) -> Unit,
    checkCancellation: () -> Unit = {}
) {
    check(depth <= 32) { "Folder depth limit exceeded" }
    checkCancellation()
    val isSymlink = isSymbolicLinkFile(target)
    if (target.isDirectory && !isSymlink) {
        val children = target.listFiles() ?: error("Cannot read folder ${target.name}")
        verify(target, children)
        for (child in children) {
            deleteFileTreeBounded(child, depth + 1, verify, checkCancellation)
        }
    }
    check(target.delete()) { "Could not delete ${target.name}" }
}

private val MANAGED_CACHE_DIRECTORIES = setOf("external-files", "remote-images")
private const val CACHE_IDLE_MS = 5L * 60 * 1000

internal suspend fun measureOwnInactiveCache(context: Context): Long = withContext(Dispatchers.IO) {
    measureInactiveCacheDir(context.cacheDir, System.currentTimeMillis() - CACHE_IDLE_MS) { ensureActive() }
}

internal fun measureInactiveCacheDir(cacheRoot: File, activeCutoffMs: Long, checkCancelled: () -> Unit = {}): Long =
    visitInactiveCache(cacheRoot, activeCutoffMs, false, checkCancelled).logicalBytes

internal suspend fun cleanOwnInactiveCache(context: Context): CacheCleanupResult = withContext(Dispatchers.IO) {
    cleanInactiveCacheDir(context.cacheDir, System.currentTimeMillis() - CACHE_IDLE_MS) { ensureActive() }
}

internal fun cleanInactiveCacheDir(cacheRoot: File, activeCutoffMs: Long, checkCancelled: () -> Unit = {}): CacheCleanupResult =
    visitInactiveCache(cacheRoot, activeCutoffMs, true, checkCancelled)

internal data class CacheCleanupResult(val logicalBytes: Long, val failures: Int)

private fun visitInactiveCache(root: File, cutoff: Long, delete: Boolean, checkCancelled: () -> Unit): CacheCleanupResult {
    var failures = 0
    var bytes = 0L
    fun visit(dir: File, depth: Int) {
        checkCancelled()
        if (depth > 32) {
            failures++
            return
        }
        val files = dir.listFiles()
        if (files == null) {
            failures++
            return
        }
        for (file in files) {
            checkCancelled()
            // The producer manages image staging and FileProvider exports, which may still be in use.
            if (depth == 0 && file.name in MANAGED_CACHE_DIRECTORIES) continue
            if (isSymbolicLinkFile(file)) continue
            if (file.isDirectory) {
                visit(file, depth + 1)
            } else {
                val modified = file.lastModified()
                if (modified in 1 until cutoff && file.isFile) {
                    val size = file.length()
                    if (!delete) {
                        bytes += size
                    } else if (file.lastModified() != modified || file.length() != size || isSymbolicLinkFile(file) || !file.delete()) {
                        failures++
                    } else {
                        bytes += size
                    }
                }
            }
        }
    }
    visit(root, 0)
    return CacheCleanupResult(bytes, failures)
}

fun validName(name: String) = name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == '\u0000' }

internal data class ScanResult(
    val count: Int, val bytes: Long, val largest: List<Entry>, val limited: Boolean,
    val failures: Int, val candidates: List<Entry>, val files: List<Entry>
)
internal fun fitsDuplicatePair(fileBytes: Long, budgetBytes: Long): Boolean =
    fileBytes > 0 && fileBytes <= budgetBytes / 2

internal data class DuplicateScan(val groups: List<List<Entry>>, val skipped: Int, val failures: Int) {
    val limited: Boolean get() = skipped > 0
}

internal fun cleanupReason(name: String): String? {
    val lower = name.lowercase(Locale.ROOT)
    if (lower.startsWith(".trashed-") || lower.startsWith("~$") || lower.startsWith("._") ||
        lower == "thumbs.db" || lower == ".ds_store" || lower == "desktop.ini") {
        return "Temporary or trash file"
    }
    return when (lower.substringAfterLast('.', "")) {
        "tmp", "temp", "cache", "bak", "old", "orig" -> "Possible temporary file"
        "log", "dmp", "crash" -> "Diagnostic or log file"
        "part", "partial", "crdownload", "download" -> "Possible incomplete download"
        "apk", "apks", "xapk" -> "APK installer"
        else -> null
    }
}

private val HEX_CHARS = "0123456789abcdef".toCharArray()

internal fun bytesToHex(bytes: ByteArray): String {
    val out = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        out[i * 2] = HEX_CHARS[v ushr 4]
        out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
    }
    return String(out)
}

internal inline fun sampledPrefixSha256(
    input: InputStream,
    maxBytes: Int = 64 * 1024,
    buffer: ByteArray = ByteArray(16 * 1024),
    checkCancellation: () -> Unit
): Pair<String, Int> {
    require(maxBytes > 0 && buffer.isNotEmpty())
    val md = MessageDigest.getInstance("SHA-256")
    var remaining = maxBytes
    var totalRead = 0
    while (remaining > 0) {
        checkCancellation()
        val n = input.read(buffer, 0, minOf(buffer.size, remaining))
        if (n <= 0) break
        md.update(buffer, 0, n)
        remaining -= n
        totalRead += n
    }
    return bytesToHex(md.digest()) to totalRead
}

internal inline fun equalStreams(a: InputStream, b: InputStream, expected: Long, checkCancellation: () -> Unit): Boolean {
    var remaining = expected
    val left = ByteArray(32768)
    val right = ByteArray(32768)
    while (remaining > 0) {
        checkCancellation()
        val count = minOf(remaining, left.size.toLong()).toInt()
        var offset = 0
        while (offset < count) {
            val n = a.read(left, offset, count - offset)
            if (n <= 0) return false
            offset += n
        }
        offset = 0
        while (offset < count) {
            val n = b.read(right, offset, count - offset)
            if (n <= 0) return false
            offset += n
        }
        for (i in 0 until count) if (left[i] != right[i]) return false
        remaining -= count
    }
    return a.read() == -1 && b.read() == -1
}
