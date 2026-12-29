package com.reiniertutoriales.vireoexplorertv

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal val entryNameComparator: Comparator<Entry> =
    compareBy<Entry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name }

internal val defaultEntryComparator: Comparator<Entry> =
    compareBy<Entry> { !it.directory }.then(entryNameComparator)

internal fun <T> filterAndSortItems(
    items: List<T>,
    directoryOf: (T) -> Boolean,
    nameOf: (T) -> String,
    mimeOf: (T) -> String,
    sizeOf: (T) -> Long,
    modifiedOf: (T) -> Long = { 0L },
    category: FileCategory?,
    homeSearch: String,
    folderSearch: String,
    sortIndex: Int,
    showHidden: Boolean = true,
    alreadyDefaultSorted: Boolean = true,
    checkActive: () -> Unit = {}
): List<T> {
    if (items.isEmpty()) return emptyList()
    val hasCategory = category != null
    val hasHomeSearch = homeSearch.isNotEmpty()
    val hasFolderSearch = folderSearch.isNotEmpty()
    var steps = 0
    val filtered = if (!hasCategory && !hasHomeSearch && !hasFolderSearch && showHidden) {
        if (sortIndex == 0 && alreadyDefaultSorted) return items
        ArrayList(items)
    } else {
        val out = ArrayList<T>(items.size)
        for (i in items.indices) {
            if ((++steps and 0xFF) == 0) checkActive()
            val item = items[i]
            val dir = directoryOf(item)
            val name = nameOf(item)
            if ((showHidden || !name.startsWith('.')) &&
                (!hasCategory || category.matches(dir, name, mimeOf(item))) &&
                (!hasHomeSearch || dir || name.contains(homeSearch, ignoreCase = true)) &&
                (!hasFolderSearch || name.contains(folderSearch, ignoreCase = true))
            ) {
                out.add(item)
            }
        }
        out
    }
    if (filtered.size <= 1 || (sortIndex == 0 && alreadyDefaultSorted)) return filtered
    val names = compareBy<T, String>(String.CASE_INSENSITIVE_ORDER, nameOf).thenBy(nameOf)
    val order = when (sortIndex) {
        1 -> names.reversed()
        2 -> compareByDescending(sizeOf).then(names)
        3 -> compareBy<T> { val sz = sizeOf(it); if (sz < 0) Long.MAX_VALUE else sz }.then(names)
        4 -> compareByDescending(modifiedOf).then(names)
        5 -> compareBy<T> { val time = modifiedOf(it); if (time <= 0) Long.MAX_VALUE else time }.then(names)
        else -> names
    }
    val comparator = compareBy<T> { !directoryOf(it) }.then(order)
    filtered.sortWith { left, right ->
        if ((++steps and 0xFF) == 0) checkActive()
        comparator.compare(left, right)
    }
    return filtered
}

internal fun filterAndSortEntries(
    entries: List<Entry>,
    category: FileCategory?,
    homeSearch: String,
    folderSearch: String,
    sortIndex: Int,
    showHidden: Boolean = true,
    alreadyDefaultSorted: Boolean = true,
    checkActive: () -> Unit = {}
): List<Entry> = filterAndSortItems(
    items = entries,
    directoryOf = Entry::directory,
    nameOf = Entry::name,
    mimeOf = Entry::mime,
    sizeOf = Entry::size,
    modifiedOf = Entry::modified,
    category = category,
    homeSearch = homeSearch,
    folderSearch = folderSearch,
    sortIndex = sortIndex,
    showHidden = showHidden,
    alreadyDefaultSorted = alreadyDefaultSorted,
    checkActive = checkActive
)

/** Sort orders offered by the explorer, persisted by index. */
internal const val EXPLORER_SORT_COUNT = 6

private val LISTING_RECHECK_MS = longArrayOf(1_000L, 2_000L, 4_000L)

internal fun transferTotal(sizes: List<Long>): Long {
    var total = 0L
    for (size in sizes) {
        if (size < 0 || size > Long.MAX_VALUE - total) return -1L
        total += size
    }
    return total
}

/** Only completed items contribute to the next item's starting byte count. */
internal class TransferTotals(sizes: List<Long>) {
    var total = transferTotal(sizes)
        private set
    var completed = 0L
        private set

    fun finish(planned: Long, written: Long?) {
        if (written == null) {
            if (total >= 0) total -= planned
        } else {
            completed = Math.addExact(completed, written)
            if (written != planned) total = -1L
        }
    }
}

/** Progress of the running long operation. Unknown totals are negative. */
internal data class TransferProgress(
    val bytes: Long = 0L,
    val totalBytes: Long = -1L,
    val item: Int = 0,
    val itemCount: Int = 0
) {
    val percent: Int?
        get() = if (totalBytes > 0) (bytes.coerceIn(0L, totalBytes) * 100.0 / totalBytes).toInt() else null
}

/** The key that should take focus once [removed] disappear: the next survivor, else the previous one. */
internal fun <T, K> focusAfterRemoval(items: List<T>, removed: Set<K>, keyOf: (T) -> K): K? {
    val first = items.indexOfFirst { keyOf(it) in removed }
    if (first < 0) return null
    for (i in first + 1 until items.size) keyOf(items[i]).let { if (it !in removed) return it }
    for (i in first - 1 downTo 0) keyOf(items[i]).let { if (it !in removed) return it }
    return null
}

private class ListingSpec(
    val parent: Uri,
    val entries: List<Entry>,
    val category: FileCategory?,
    val homeSearch: String,
    val folderSearch: String,
    val sortIndex: Int,
    val showHidden: Boolean
) {
    fun matches(
        otherParent: Uri,
        otherEntries: List<Entry>,
        otherCategory: FileCategory?,
        otherHomeSearch: String,
        otherFolderSearch: String,
        otherSortIndex: Int,
        otherShowHidden: Boolean
    ): Boolean =
        parent == otherParent &&
            entries === otherEntries &&
            category == otherCategory &&
            homeSearch == otherHomeSearch &&
            folderSearch == otherFolderSearch &&
            sortIndex == otherSortIndex &&
            showHidden == otherShowHidden
}

internal class ExplorerModel(application: Application, private val savedState: SavedStateHandle) : AndroidViewModel(application) {
    private var currentPath by mutableStateOf(restorePath(application))
    var path: List<Pair<Uri, String>>
        get() = currentPath
        set(value) {
            if (currentPath.lastOrNull()?.first != value.lastOrNull()?.first) error = null
            currentPath = value
            savedState["pathUris"] = ArrayList(value.map { it.first.toString() })
            savedState["pathLabels"] = ArrayList(value.map { it.second })
        }

    private fun restorePath(application: Application): List<Pair<Uri, String>> {
        val uris = savedState.get<ArrayList<String>>("pathUris") ?: return emptyList()
        val labels = savedState.get<ArrayList<String>>("pathLabels") ?: return emptyList()
        if (uris.isEmpty() || uris.size != labels.size || uris.size > 128) return emptyList()
        return try {
            val restored = uris.map(Uri::parse)
            val root = restored.first()
            if (root.scheme == "file") {
                if (!hasDirectStorageAccess(application)) return emptyList()
                val rootPath = root.path ?: return emptyList()
                if (restored.any { it.scheme != "file" || it.path.isNullOrBlank() }) {
                    return emptyList()
                }
                val rootFile = java.io.File(rootPath)
                if (!rootFile.isDirectory || restored.any { !java.io.File(it.path!!).isDirectory }) {
                    return emptyList()
                }
                return restored.zip(labels)
            }
            val grants = application.contentResolver.persistedUriPermissions
            val storage = Storage(application.contentResolver)
            if (grants.none { it.isReadPermission && storage.root(it.uri) == root }) return emptyList()
            if (restored.any { it.authority != root.authority || android.provider.DocumentsContract.getTreeDocumentId(it) != android.provider.DocumentsContract.getTreeDocumentId(root) }) return emptyList()
            restored.zip(labels)
        } catch (_: IllegalArgumentException) { emptyList() }
        catch (_: SecurityException) { emptyList() }
    }

    var roots by mutableStateOf(application.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri })
    var entries by mutableStateOf<List<Entry>>(emptyList())
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    /** The open folder is listed with the rows its provider has loaded so far. */
    var loadingMore by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
    // External changes in the open folder reload its listing only; [revision] also invalidates
    // thumbnails, capacity and search, which an unrelated writer must not churn.
    var folderChanges by mutableIntStateOf(0)
    var selected by mutableStateOf<Entry?>(null)
    var viewing by mutableStateOf<Entry?>(null)
    var textViewing by mutableStateOf<Entry?>(null)
    var clipboard by mutableStateOf<Pair<List<Entry>, Boolean>?>(null)
    var conflictPolicy by mutableStateOf(ConflictPolicy.STOP)
    var clipboardParent by mutableStateOf<Uri?>(null)
    var multi by mutableStateOf(false)
    var marked by mutableStateOf<Set<Uri>>(emptySet())
    var transferJob by mutableStateOf<Job?>(null)
    private val mutableProgress = MutableStateFlow(TransferProgress())
    val progress = mutableProgress.asStateFlow()
    /** An entry the folder view should focus once it is listed, such as a renamed item or a deletion's neighbour. */
    var focusRequest by mutableStateOf<Uri?>(null)
    var search by mutableStateOf("")
    var scanOpen by mutableStateOf(false)
    var networkOpen by mutableStateOf(false)
    var appsOpen by mutableStateOf(false)
    var mutating by mutableStateOf(false)

    val storage = Storage(application.contentResolver)
    val preferences = ExplorerPreferences(application)

    var freeBytes by mutableStateOf<Long?>(null)
        private set
    private var loadedParent by mutableStateOf<Uri?>(null)
    private var loadedRevision = -1
    private var loadedFolderChanges = -1
    private var loadGeneration = 0L
    private var loadJob: Job? = null
    /** The last message in [error] that came from listing a folder; a later successful listing clears it. */
    private var listingError: String? = null

    private var visibleParent by mutableStateOf<Uri?>(null)
    var visibleEntries by mutableStateOf<List<Entry>>(emptyList())
        private set
    var listingPending by mutableStateOf(false)
        private set
    private var completedListing: ListingSpec? = null
    private var activeListing: ListingSpec? = null
    private var listingGeneration = 0L
    private var listingJob: Job? = null

    fun entriesFor(parent: Uri): List<Entry> = if (loadedParent == parent) entries else emptyList()

    fun visibleFor(parent: Uri): List<Entry> = if (visibleParent == parent) visibleEntries else emptyList()

    fun syncListing(
        parent: Uri?,
        category: FileCategory?,
        homeSearch: String,
        sortIndex: Int,
        showHidden: Boolean = true
    ) {
        if (parent == null) {
            listingGeneration++
            listingJob?.cancel()
            listingJob = null
            activeListing = null
            completedListing = null
            visibleParent = null
            visibleEntries = emptyList()
            listingPending = false
            return
        }
        val source = entriesFor(parent)
        val folderSearch = search
        if (visibleParent != parent) {
            listingGeneration++
            listingJob?.cancel()
            listingJob = null
            activeListing = null
            completedListing = null
            visibleParent = parent
            visibleEntries = emptyList()
        }
        if (completedListing?.matches(parent, source, category, homeSearch, folderSearch, sortIndex, showHidden) == true) {
            listingGeneration++
            listingJob?.cancel()
            listingJob = null
            activeListing = null
            listingPending = false
            return
        }
        if (activeListing?.matches(parent, source, category, homeSearch, folderSearch, sortIndex, showHidden) == true) {
            return
        }
        if (source.isEmpty() || (category == null && homeSearch.isEmpty() && folderSearch.isEmpty() && sortIndex == 0 && (showHidden || source.none { it.name.startsWith('.') }))) {
            listingGeneration++
            listingJob?.cancel()
            listingJob = null
            activeListing = null
            val spec = ListingSpec(parent, source, category, homeSearch, folderSearch, sortIndex, showHidden)
            completedListing = spec
            visibleEntries = source
            listingPending = false
            return
        }
        val spec = ListingSpec(parent, source, category, homeSearch, folderSearch, sortIndex, showHidden)
        activeListing = spec
        listingPending = true
        val generation = ++listingGeneration
        listingJob?.cancel()
        listingJob = viewModelScope.launch {
            try {
                val computed = withContext(Dispatchers.Default) {
                    val ctx = coroutineContext
                    filterAndSortEntries(
                        entries = source,
                        category = category,
                        homeSearch = homeSearch,
                        folderSearch = folderSearch,
                        sortIndex = sortIndex,
                        showHidden = showHidden,
                        alreadyDefaultSorted = true,
                        checkActive = { ctx.ensureActive() }
                    )
                }
                if (generation == listingGeneration && visibleParent == parent) {
                    visibleEntries = computed
                    completedListing = spec
                    activeListing = null
                    listingPending = false
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun load(parent: Uri?) {
        if (loadedParent == parent && loadedRevision == revision && loadedFolderChanges == folderChanges) return
        val generation = ++loadGeneration
        loadJob?.cancel()
        val changed = loadedParent != parent
        loadedParent = parent
        loadedRevision = revision
        loadedFolderChanges = folderChanges
        if (changed) {
            freeBytes = null
            loadingMore = false
            search = ""
            multi = false
            marked = emptySet()
            entries = emptyList()
            selected = null
            listingJob?.cancel()
            listingJob = null
            activeListing = null
            completedListing = null
            visibleParent = parent
            visibleEntries = emptyList()
            listingPending = false
        }
        busy = parent != null
        if (parent == null) return
        loadJob = viewModelScope.launch {
            try {
                var listing = storage.browse(parent)
                if (generation != loadGeneration) return@launch
                show(listing)
                // The provider normally announces the rest through the folder observer, which starts a new load.
                // These few checks cover an announcement sent before that observer was registered.
                for (wait in LISTING_RECHECK_MS) {
                    if (!listing.loading) break
                    busy = false
                    delay(wait)
                    if (mutating) break
                    listing = storage.browse(parent)
                    if (generation != loadGeneration) return@launch
                    show(listing)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == loadGeneration) {
                    listingGeneration++
                    listingJob?.cancel()
                    listingJob = null
                    entries = emptyList()
                    visibleEntries = emptyList()
                    completedListing = null
                    activeListing = null
                    listingPending = false
                    marked = emptySet()
                    multi = false
                    selected = null
                    freeBytes = null
                    loadingMore = false
                    listingError = failureMessage(e, R.string.explorer_read_folder_failed)
                    error = listingError
                }
            }
            finally { if (generation == loadGeneration) busy = false }
        }
    }

    private fun show(listing: FolderListing) {
        val result = listing.entries
        entries = result
        loadingMore = listing.loading
        if (listingError != null && error == listingError) error = null
        listingError = listing.error
        listing.error?.let { error = it }
        // Items missing from a partial listing may still arrive.
        if (listing.loading) return
        focusRequest?.let { wanted -> if (result.none { it.uri == wanted }) focusRequest = null }
        if (marked.isNotEmpty()) {
            marked = result.mapNotNullTo(mutableSetOf()) { if (it.uri in marked) it.uri else null }
        }
        selected = selected?.let { saved -> result.firstOrNull { it.uri == saved.uri } }
    }

    private fun failureMessage(e: Exception, fallback: Int): String {
        val app = getApplication<Application>()
        return when (e) {
            is IncompleteListingException -> app.getString(R.string.explorer_listing_incomplete)
            is NameConflictException -> app.getString(R.string.explorer_destination_exists, e.itemName)
            else -> e.localizedMessage ?: app.getString(fallback)
        }
    }

    suspend fun loadAvailableSpace(parent: Uri) {
        freeBytes = null
        val available = try {
            storage.availableBytes(parent)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (path.lastOrNull()?.first == parent) freeBytes = available
    }

    fun mutate(action: suspend () -> Unit) {
        if (mutating) return
        error = null
        mutating = true
        viewModelScope.launch {
            try { action(); selected = null; revision++ }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = failureMessage(e, R.string.explorer_operation_failed) }
            finally { mutating = false }
        }
    }

    fun archive(action: suspend ((Long) -> Unit) -> Unit) {
        if (mutating) return
        mutating = true
        mutableProgress.value = TransferProgress(item = 1, itemCount = 1)
        error = null
        transferJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val keepAlive = TransferKeepAlive.start(getApplication(), viewModelScope)
            try { action { mutableProgress.value = mutableProgress.value.copy(bytes = it) }; selected = null }
            catch (e: CancellationException) {
                error = getApplication<Application>().getString(R.string.explorer_archive_cancelled)
                throw e
            }
            catch (e: Exception) { error = failureMessage(e, R.string.explorer_archive_failed) }
            finally { keepAlive.stop(); mutating = false; transferJob = null; revision++ }
        }
        transferJob?.start()
    }

    /**
     * Deletes [items] one by one so a failure does not stop the rest. The job is cancellable between items and
     * reports how many were processed.
     */
    fun delete(items: List<Entry>, reviews: Map<Uri, TreeSummary>, focusAfter: Uri?) {
        if (mutating || items.isEmpty()) return
        val app = getApplication<Application>()
        mutating = true
        error = null
        mutableProgress.value = TransferProgress(item = 0, itemCount = items.size)
        transferJob = viewModelScope.launch {
            val keepAlive = TransferKeepAlive.start(app, viewModelScope)
            val failed = ArrayList<String>()
            try {
                items.forEachIndexed { index, item ->
                    mutableProgress.value = TransferProgress(item = index + 1, itemCount = items.size)
                    try {
                        val review = if (item.directory) reviews.getValue(item.uri) else null
                        val recursive = review != null && review.files + review.folders > 0
                        storage.delete(item, recursive, review)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += item.name
                    }
                }
                if (failed.isNotEmpty()) {
                    error = app.getString(R.string.explorer_delete_partial, failed.size, items.size, failedNames(failed))
                }
            } catch (e: CancellationException) {
                error = app.getString(R.string.explorer_delete_cancelled)
                throw e
            } finally {
                keepAlive.stop()
                if (failed.isEmpty()) focusRequest = focusAfter
                selected = null
                mutating = false
                transferJob = null
                revision++
            }
        }
    }

    fun paste(destination: Uri) {
        if (mutating) return
        val pending = clipboard ?: return
        val policy = conflictPolicy
        val sourceParent = clipboardParent
        val move = pending.second
        val items = pending.first
        val app = getApplication<Application>()
        mutating = true
        error = null
        mutableProgress.value = TransferProgress(item = 0, itemCount = items.size)
        transferJob = viewModelScope.launch {
            val keepAlive = TransferKeepAlive.start(app, viewModelScope)
            val failed = ArrayList<Pair<Entry, String>>()
            var nextIndex = 0
            try {
                // Folder copies stream every file, so their size is measured up front for the progress total.
                // Folder moves are renames or provider moves and contribute no streamed bytes.
                val sizes = items.map { entry ->
                    when {
                        !entry.directory -> entry.size
                        move -> 0L
                        else -> try {
                            storage.inspectTree(entry).transferBytes
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            -1L
                        }
                    }
                }
                val totals = TransferTotals(sizes)
                var skipped = 0
                val occupied = storage.childNames(destination).mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
                for ((index, entry) in items.withIndex()) {
                    nextIndex = index
                    val base = totals.completed
                    mutableProgress.value = TransferProgress(base, totals.total, index + 1, items.size)
                    var completed = false
                    var written = 0L
                    val report: (Long) -> Unit = { bytes ->
                        written = bytes
                        mutableProgress.value = TransferProgress(Math.addExact(base, bytes), totals.total, index + 1, items.size)
                    }
                    try {
                        val name = resolveConflictInSet(entry.name, entry.directory, occupied, policy)
                        if (name == null) {
                            skipped++
                        } else {
                            if (entry.directory && move) {
                                check(name == entry.name) { app.getString(R.string.explorer_move_folder_conflict) }
                                storage.moveDirectory(entry, checkNotNull(sourceParent), destination)
                            } else if (entry.directory) storage.copyDirectory(entry, destination, name, report)
                            else storage.transfer(entry, destination, move, name, sourceParent = sourceParent.takeIf { move }, progress = report)
                            completed = true
                            occupied.add(name.lowercase(Locale.ROOT))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += entry to failureMessage(e, R.string.explorer_transfer_failed)
                    }
                    totals.finish(sizes[index], written.takeIf { completed })
                    mutableProgress.value = TransferProgress(totals.completed, totals.total, index + 1, items.size)
                    nextIndex = index + 1
                    clipboard = (failed.map { it.first } + items.drop(index + 1)).takeIf { it.isNotEmpty() }?.let { it to move }
                }
                clipboard = failed.map { it.first }.takeIf { it.isNotEmpty() }?.let { it to move }
                error = when {
                    failed.isNotEmpty() -> app.getString(
                        R.string.explorer_transfer_failed_items,
                        failed.size,
                        items.size,
                        failedNames(failed.map { it.first.name }) + if (failed.size == 1) " · " + failed.first().second else ""
                    )
                    skipped > 0 -> app.resources.getQuantityString(R.plurals.explorer_transfer_skipped, skipped, skipped)
                    else -> null
                }
            } catch (e: CancellationException) {
                clipboard = (failed.map { it.first } + items.drop(nextIndex)).takeIf { it.isNotEmpty() }?.let { it to move }
                throw e
            } catch (e: Exception) {
                error = failureMessage(e, R.string.explorer_transfer_failed)
            } finally {
                keepAlive.stop()
                mutating = false
                transferJob = null
                revision++
            }
        }
    }

    private fun failedNames(names: List<String>): String =
        names.take(3).joinToString(", ") + if (names.size > 3) ", …" else ""
}
