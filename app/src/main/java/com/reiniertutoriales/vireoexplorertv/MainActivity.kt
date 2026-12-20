package com.reiniertutoriales.vireoexplorertv

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[ExplorerModel::class.java] }
    private val smbModel by lazy { ViewModelProvider(this)[SmbModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addOnTrimMemoryListener { level -> trimThumbnailCache(level) }
        setContent { VireoTheme { Explorer() } }
    }

    @Composable
    private fun Explorer() {
        val storage = model.storage
        val preferences = model.preferences
        val colors = MaterialTheme.colorScheme
        val settings by preferences.settings.collectAsStateWithLifecycle(initialValue = ExplorerSettings())
        val gridView = settings.grid
        val sortIndex = settings.sort
        val showHidden = settings.showHidden
        val settingsScope = rememberCoroutineScope()

        fun updateSettings(change: suspend () -> Unit) {
            settingsScope.launch {
                try { change() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { model.error = getString(R.string.explorer_prefs_save_failed) }
            }
        }

        val sortLabels = explorerSortLabels()
        var page by rememberSaveable { mutableStateOf(ExplorerPage.HOME) }
        var category by rememberSaveable { mutableStateOf<FileCategory?>(null) }
        var homeSearch by rememberSaveable { mutableStateOf("") }
        var usbOnly by rememberSaveable { mutableStateOf(false) }
        var folderPickerNotice by rememberSaveable { mutableStateOf<String?>(null) }
        var resumeRevision by remember { mutableIntStateOf(0) }

        fun readDirectStorageState(previous: StorageAccessState = StorageAccessState.NEEDS_CONSENT) =
            StorageAccessState.fromPermissions(
                hasDirectStorageAccess(this@MainActivity), hasDirectStorageWriteAccess(this@MainActivity), previous
            )

        var directAccess by remember { mutableStateOf(readDirectStorageState()) }
        val directStorageGranted = directAccess.canRead
        val directStorageWritable = directAccess.canWrite
        var showStorageDiagnostics by rememberSaveable { mutableStateOf(false) }
        var pendingActionAfterGrant by remember { mutableStateOf<(() -> Unit)?>(null) }

        var showHomeSearchDialog by remember { mutableStateOf(false) }
        var showFolderSearchDialog by remember { mutableStateOf(false) }
        var showNewFolderDialog by remember { mutableStateOf(false) }
        var renameItemDialog by remember { mutableStateOf<Entry?>(null) }
        var deleteItemDialog by remember { mutableStateOf<Pair<Entry, TreeSummary?>?>(null) }
        var confirmBatchDeleteDialog by remember { mutableStateOf<List<Entry>?>(null) }
        var createZipItemDialog by remember { mutableStateOf<Entry?>(null) }
        var createZipBatchDialog by remember { mutableStateOf<List<Entry>?>(null) }
        var extractZipItemDialog by remember { mutableStateOf<Entry?>(null) }
        var browseZipItemDialog by remember { mutableStateOf<Entry?>(null) }
        var propertiesItemDialog by remember { mutableStateOf<Entry?>(null) }
        var installApkConsentDialog by remember { mutableStateOf<Entry?>(null) }
        var apkAwaitingSettings by remember { mutableStateOf<Entry?>(null) }

        fun finishDirectStorageRequest() {
            directAccess = readDirectStorageState(directAccess)
            val action = pendingActionAfterGrant
            pendingActionAfterGrant = null
            if (directAccess.canRead) {
                folderPickerNotice = null
                action?.invoke()
            }
        }

        val storageSettingsLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { finishDirectStorageRequest() }
        val legacyPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { finishDirectStorageRequest() }

        fun requestDirectStoragePermission(requireWrite: Boolean = false, onGranted: (() -> Unit)? = null) {
            directAccess = readDirectStorageState(directAccess)
            if (if (requireWrite) directAccess.canWrite else directAccess.canRead) {
                onGranted?.invoke()
                return
            }
            model.error = null
            folderPickerNotice = null
            pendingActionAfterGrant = onGranted
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    storageSettingsLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                    )
                } catch (_: RuntimeException) {
                    try {
                        storageSettingsLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    } catch (_: RuntimeException) {
                        pendingActionAfterGrant = null
                        directAccess = StorageAccessState.UNAVAILABLE
                        folderPickerNotice = getString(R.string.explorer_storage_settings_unavailable)
                        showStorageDiagnostics = true
                    }
                }
            } else {
                legacyPermissionLauncher.launch(
                    arrayOf(
                        android.Manifest.permission.READ_EXTERNAL_STORAGE,
                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                )
            }
        }

        fun readFolderGrants() = contentResolver.persistedUriPermissions.associate {
            it.uri to StorageAccessState.fromPermissions(it.isReadPermission, it.isWritePermission)
        }

        var folderGrants by remember { mutableStateOf(readFolderGrants()) }

        fun refreshFolderGrants() {
            folderGrants = readFolderGrants()
            model.roots = folderGrants.filterValues { it.canRead }.keys.toList()
        }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != android.app.Activity.RESULT_OK) {
                folderPickerNotice = getString(R.string.explorer_picker_closed)
                return@rememberLauncherForActivityResult
            }
            try {
                val data = checkNotNull(result.data)
                val uri = checkNotNull(data.data)
                check(data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
                val grants = if (data.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) {
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                } else {
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                }
                contentResolver.takePersistableUriPermission(uri, grants)
                refreshFolderGrants()
                folderPickerNotice = null
                model.path = listOf(storage.root(uri) to DocumentsContract.getTreeDocumentId(uri))
            } catch (_: RuntimeException) {
                folderPickerNotice = getString(R.string.explorer_folder_grant_failed)
            }
        }

        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            directAccess = readDirectStorageState(directAccess)
            refreshFolderGrants()
            resumeRevision++
            val rootUri = model.path.firstOrNull()?.first ?: return@LifecycleEventEffect
            if (rootUri.scheme == "file") {
                if (!directAccess.canRead) {
                    model.path = emptyList()
                    model.selected = null
                    model.viewing = null
                    model.textViewing = null
                    model.scanOpen = false
                    model.error = getString(R.string.explorer_storage_access_lost)
                } else {
                    settingsScope.launch {
                        val exists = withContext(Dispatchers.IO) {
                            File(rootUri.path.orEmpty()).isDirectory
                        }
                        if (model.path.firstOrNull()?.first != rootUri) return@launch
                        if (!exists) {
                            model.path = emptyList()
                            model.selected = null
                            model.viewing = null
                            model.textViewing = null
                            model.scanOpen = false
                            model.error = getString(R.string.explorer_storage_access_lost)
                        } else {
                            // FileObserver is stopped in the background; reload listing only without churning thumbnails/capacity.
                            model.folderChanges++
                        }
                    }
                }
            } else if (model.roots.none { storage.root(it) == rootUri }) {
                model.path = emptyList()
                model.selected = null
                model.viewing = null
                model.textViewing = null
                model.scanOpen = false
                model.error = getString(R.string.explorer_storage_access_lost)
            }
        }

        var volumeRefresh by remember { mutableIntStateOf(0) }
        val volumeFlow = remember(volumeRefresh) {
            observeVolumes(applicationContext)
        }
        val snapshot by volumeFlow.collectAsStateWithLifecycle(initialValue = null)
        val observedVolumes = snapshot?.takeUnless { it.failed }?.volumes
        val volumes = observedVolumes.orEmpty()

        val internalCapacity by produceState<Pair<Long, Long>?>(null, directStorageGranted, model.revision, resumeRevision) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val target = if (directStorageGranted) primaryDirectStorageDir()?.absolutePath ?: filesDir.absolutePath
                    else filesDir.absolutePath
                    val stat = StatFs(target)
                    stat.totalBytes to stat.availableBytes
                }.getOrNull()
            }
        }

        val resumeEntries by produceState<List<Entry>>(emptyList(), directStorageGranted, model.roots, model.viewing, resumeRevision) {
            value = withContext(Dispatchers.IO) {
                loadRecentResumeUris(this@MainActivity, limit = 4).mapNotNull { (uri, _) ->
                    when (uri.scheme) {
                        "file" -> if (directStorageGranted) {
                            val f = File(uri.path ?: return@mapNotNull null)
                            if (f.isFile && f.canRead()) storage.entryFromFile(f) else null
                        } else null
                        "content" -> if (model.roots.any { grant -> uri.authority == grant.authority }) {
                            runCatching {
                                contentResolver.query(
                                    uri,
                                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE),
                                    null, null, null
                                )?.use { c ->
                                    if (c.moveToFirst()) Entry(uri, c.getString(0) ?: "Media", c.getString(1) ?: "video/*", if (c.isNull(2)) -1L else c.getLong(2), 0)
                                    else null
                                }
                            }.getOrNull()
                        } else null
                        else -> null
                    }
                }
            }
        }

        fun openDirectDirectory(dir: File, label: String) {
            folderPickerNotice = null
            model.error = null
            model.path = listOf(Uri.fromFile(dir) to label)
        }

        fun openInternalStorageDirectly(): Boolean {
            if (directStorageGranted) {
                val primaryVol = volumes.firstOrNull { it.volume.isPrimary && it.directUri != null }
                val dir = primaryVol?.directory ?: primaryDirectStorageDir()
                if (dir != null && dir.exists()) {
                    openDirectDirectory(dir, getString(R.string.explorer_internal))
                    return true
                }
            }
            val safRoot = model.roots.firstOrNull { uri ->
                isPrimaryStorageTree(uri.authority, DocumentsContract.getTreeDocumentId(uri))
            } ?: return false
            model.path = listOf(storage.root(safRoot) to getString(R.string.explorer_internal))
            return true
        }

        fun pickFolder(volume: VolumeInfo? = null) {
            folderPickerNotice = null
            model.error = null
            if (volume != null && volume.isMounted) {
                if (directStorageGranted && volume.readable && volume.directory != null) {
                    openDirectDirectory(volume.directory, volume.label)
                    return
                }
                val uuid = volume.volume.uuid
                val root = model.roots.firstOrNull {
                    uuid != null && it.authority == "com.android.externalstorage.documents" &&
                        DocumentsContract.getTreeDocumentId(it).equals("$uuid:", ignoreCase = true)
                }
                if (root != null) {
                    model.path = listOf(storage.root(root) to volume.label)
                    return
                }
            }
            try {
                val intent = if (volume != null && Build.VERSION.SDK_INT >= 29) {
                    try { volume.volume.createOpenDocumentTreeIntent() }
                    catch (_: RuntimeException) { Intent(Intent.ACTION_OPEN_DOCUMENT_TREE) }
                } else Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                picker.launch(
                    intent.addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    )
                )
            } catch (_: android.content.ActivityNotFoundException) {
                folderPickerNotice = getString(R.string.explorer_picker_unavailable)
            } catch (_: SecurityException) {
                folderPickerNotice = getString(R.string.explorer_picker_unavailable)
            }
        }

        fun openRoot(uri: Uri, customLabel: String? = null) {
            if (uri.scheme == "file") {
                val file = File(uri.path.orEmpty())
                model.path = listOf(uri to (customLabel ?: file.name.ifEmpty { getString(R.string.explorer_internal) }))
            } else {
                model.path = listOf(storage.root(uri) to (customLabel ?: DocumentsContract.getTreeDocumentId(uri)))
            }
        }

        var lastDrawerFolder by remember { mutableStateOf<List<Pair<Uri, String>>>(emptyList()) }
        val parent = model.path.lastOrNull()?.first
        LaunchedEffect(parent) { if (parent != null) updateSettings { preferences.recordFolder(parent.toString()) } }

        fun openSavedFolder(value: String) {
            try {
                val uri = Uri.parse(value)
                if (uri.scheme == "file") {
                    if (!directStorageGranted) {
                        requestDirectStoragePermission { openSavedFolder(value) }
                        return
                    }
                    val targetFile = File(uri.path ?: return)
                    if (!targetFile.exists()) { model.error = getString(R.string.explorer_saved_folder_unavailable); return }
                    val rootDir = primaryDirectStorageDir()
                    model.path = if (rootDir != null && targetFile.canonicalPath.startsWith(rootDir.canonicalPath.trimEnd(File.separatorChar) + File.separator) && targetFile.canonicalPath != rootDir.canonicalPath) {
                        listOf(
                            Uri.fromFile(rootDir) to getString(R.string.explorer_internal),
                            Uri.fromFile(targetFile) to targetFile.name
                        )
                    } else {
                        listOf(Uri.fromFile(targetFile) to targetFile.name.ifEmpty { getString(R.string.explorer_internal) })
                    }
                    return
                }
                val root = model.roots.map { storage.root(it) }.firstOrNull {
                    it.authority == uri.authority && DocumentsContract.getTreeDocumentId(it) == DocumentsContract.getTreeDocumentId(uri)
                }
                if (root == null) { model.error = getString(R.string.explorer_folder_access_revoked); return }
                model.path = if (root == uri) listOf(root to DocumentsContract.getDocumentId(root))
                else listOf(root to DocumentsContract.getDocumentId(root), uri to DocumentsContract.getDocumentId(uri))
            } catch (_: Exception) { model.error = getString(R.string.explorer_saved_folder_unavailable) }
        }

        val rootUriInPath = model.path.firstOrNull()?.first
        val folderAccess = when {
            rootUriInPath == null -> StorageAccessState.NEEDS_CONSENT
            rootUriInPath.scheme == "file" -> directAccess
            else -> folderGrants.entries.firstOrNull { storage.root(it.key) == rootUriInPath }?.value
                ?: StorageAccessState.REVOKED
        }
        val readOnlyVolume = volumes.any { drive ->
            drive.readOnly && when (rootUriInPath?.scheme) {
                "file" -> rootUriInPath.path?.let(drive.location::containsFile) == true
                "content" -> rootUriInPath.authority == "com.android.externalstorage.documents" &&
                    drive.location.containsDocumentId(DocumentsContract.getTreeDocumentId(rootUriInPath))
                else -> false
            }
        }
        val writeGrant = folderAccess.canWrite && !readOnlyVolume
        val canCreateChildren by produceState(false, parent, writeGrant, model.revision) {
            value = false
            value = parent != null && writeGrant && storage.canCreateChildren(parent)
        }
        val writable = writeGrant && (rootUriInPath?.scheme != "file" || canCreateChildren)

        LaunchedEffect(parent, model.revision, model.folderChanges) { model.load(parent) }
        LaunchedEffect(parent, folderAccess.canRead) {
            if (!folderAccess.canRead || parent == null) return@LaunchedEffect
            val changes = when (parent.scheme) {
                "file" -> observeLocalFolderChanges(File(parent.path ?: return@LaunchedEffect))
                "content" -> observeDocumentFolderChanges(contentResolver, parent)
                else -> return@LaunchedEffect
            }
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                changes.collectLatest {
                    // Settle bursts from one writer into a single listing reload.
                    delay(FOLDER_CHANGE_SETTLE_MS)
                    // Mutations by the explorer already refresh through the model.
                    if (!model.mutating && model.path.lastOrNull()?.first == parent) model.folderChanges++
                }
            }
        }
        val activeParentEntries = if (parent != null) model.entriesFor(parent) else emptyList()
        LaunchedEffect(parent, activeParentEntries, model.search, category, homeSearch, sortIndex, showHidden) {
            model.syncListing(parent, category, homeSearch, sortIndex, showHidden)
        }

        var cleanupRoot by remember { mutableStateOf<Uri?>(null) }
        val listState = rememberLazyListState()
        val gridState = rememberLazyGridState()
        val returnEntries = remember { mutableMapOf<Uri, Uri>() }

        var externalOpenJob by remember { mutableStateOf<Job?>(null) }
        val openingExternalFile = externalOpenJob != null
        var previousUsb by remember { mutableStateOf(emptyList<UsbLocation>()) }

        LaunchedEffect(observedVolumes) {
            val currentVolumes = observedVolumes ?: return@LaunchedEffect
            val mounted = currentVolumes.filter { it.removable && it.isMounted }.map { it.location }
            val previous = previousUsb
            previousUsb = mounted
            if (usbOnly && mounted.isNotEmpty() && previous != mounted) folderPickerNotice = null
            if (previous.isEmpty() || previous == mounted) return@LaunchedEffect

            val removed = UsbRemoval(previous, mounted)
            fun onRemovedUsb(uri: Uri?): Boolean = when (uri?.scheme) {
                "file" -> uri.path?.let(removed::containsFile) == true
                "content" -> DocumentsContract.isTreeUri(uri) &&
                    removed.containsTree(uri.authority, DocumentsContract.getTreeDocumentId(uri))
                else -> false
            }
            if (onRemovedUsb(lastDrawerFolder.firstOrNull()?.first)) lastDrawerFolder = emptyList()

            val lostFolder = onRemovedUsb(model.path.firstOrNull()?.first)
            val lostMedia = onRemovedUsb(model.viewing?.uri)
            val lostText = onRemovedUsb(model.textViewing?.uri)
            val lostCleanup = onRemovedUsb(cleanupRoot)
            if (onRemovedUsb(propertiesItemDialog?.uri)) propertiesItemDialog = null
            if (onRemovedUsb(browseZipItemDialog?.uri)) browseZipItemDialog = null
            if (onRemovedUsb(installApkConsentDialog?.uri)) installApkConsentDialog = null
            if (onRemovedUsb(apkAwaitingSettings?.uri)) apkAwaitingSettings = null

            if (lostFolder) {
                model.transferJob?.cancel()
                externalOpenJob?.cancel()
                showFolderSearchDialog = false
                showNewFolderDialog = false
                renameItemDialog = null
                deleteItemDialog = null
                confirmBatchDeleteDialog = null
                createZipItemDialog = null
                createZipBatchDialog = null
                extractZipItemDialog = null
                model.scanOpen = false
                model.path = emptyList()
                model.load(null)
            }
            if (lostMedia || lostFolder) model.viewing = null
            if (lostText || lostFolder) model.textViewing = null
            if (lostCleanup) {
                cleanupRoot = null
                model.appsOpen = false
            }
            if (lostFolder || lostMedia || lostText || lostCleanup) {
                category = null
                homeSearch = ""
                page = ExplorerPage.FILES
                usbOnly = true
                folderPickerNotice = getString(R.string.explorer_usb_removed)
            }
        }

        fun navigate(destination: ExplorerPage) {
            if (model.mutating || openingExternalFile) return
            category = null
            homeSearch = ""
            usbOnly = false
            folderPickerNotice = null
            model.error = null
            model.networkOpen = destination == ExplorerPage.NETWORK
            model.appsOpen = destination == ExplorerPage.CLEANER
            if (destination != ExplorerPage.CLEANER) cleanupRoot = null
            if (destination != ExplorerPage.NETWORK && destination != ExplorerPage.CLEANER) {
                page = destination
            }
        }

        fun navigateFromDrawer(destination: ExplorerPage) {
            if (model.mutating || openingExternalFile) return
            if (destination == ExplorerPage.FILES && parent != null && !model.networkOpen && !model.appsOpen) return
            if (parent != null && destination != ExplorerPage.FILES) {
                lastDrawerFolder = model.path
                model.path = emptyList()
            }
            navigate(destination)
            if (destination == ExplorerPage.FILES && model.path.isEmpty()) {
                model.path = lastDrawerFolder
            }
        }

        val selectedCleanupRoot = cleanupRoot
        if (model.appsOpen && selectedCleanupRoot != null) {
            val isFileCleanup = selectedCleanupRoot.scheme == "file"
            val canAnalyze = if (isFileCleanup) directStorageGranted else selectedCleanupRoot in model.roots
            if (canAnalyze) {
                val targetUri = if (isFileCleanup) selectedCleanupRoot else storage.root(selectedCleanupRoot)
                val canWriteCleanup = if (isFileCleanup) directStorageWritable else folderGrants[selectedCleanupRoot]?.canWrite == true
                StorageAnalysis(
                    storage = storage,
                    root = targetUri,
                    writable = canWriteCleanup,
                    onNavigate = ::navigateFromDrawer,
                    onClose = { cleanupRoot = null }
                )
                return
            }
        }
        if (model.scanOpen && parent != null) {
            StorageAnalysis(
                storage = storage,
                root = parent,
                writable = writable,
                onNavigate = { dest ->
                    model.scanOpen = false
                    navigateFromDrawer(dest)
                },
                onClose = { model.scanOpen = false }
            )
            return
        }
        if (model.networkOpen) {
            SmbBrowser(
                smbModel = smbModel,
                explorerModel = model,
                settings = settings,
                onToggleGrid = { updateSettings { preferences.toggleGrid() } },
                onNextSort = { updateSettings { preferences.nextSort() } },
                onNavigate = ::navigateFromDrawer,
                onClose = { model.networkOpen = false }
            )
            return
        }
        if (model.appsOpen) {
            AppManager(
                onNavigate = ::navigateFromDrawer,
                onClose = { cleanupRoot = null; model.appsOpen = false },
                onAnalyze = { cleanupRoot = it },
                onRequestStorageAccess = { requestDirectStoragePermission(requireWrite = true) }
            )
            return
        }

        fun openExternally(entry: Entry, apk: Boolean) {
            if (externalOpenJob?.isActive == true) return
            if (apk && Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                installApkConsentDialog = entry
                return
            }
            externalOpenJob = settingsScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                var prepared: ExternalFile? = null
                var launched = false
                try {
                    val directRoots = volumes.filter { it.isMounted }.mapNotNull { it.directory }
                    val file = prepareExternalFile(this@MainActivity, entry, directRoots)
                    prepared = file
                    startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(
                                file.uri,
                                if (apk) "application/vnd.android.package-archive" else externalFileMime(entry.name, entry.mime)
                            )
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                    launched = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: android.content.ActivityNotFoundException) {
                    model.error = getString(if (apk) R.string.explorer_installer_unavailable else R.string.explorer_viewer_unavailable)
                } catch (_: SecurityException) {
                    model.error = getString(R.string.explorer_external_access_denied)
                } catch (e: Exception) {
                    model.error = e.localizedMessage ?: getString(R.string.explorer_export_failed)
                } finally {
                    if (!launched) withContext(NonCancellable) { prepared?.discard() }
                    externalOpenJob = null
                }
            }.also { it.start() }
        }

        val orderedSiblings = if (parent != null) model.visibleFor(parent).ifEmpty { activeParentEntries } else model.entries

        val video = model.viewing?.let { it.copy(mime = mediaMime(it.name, it.mime)) }
            ?.takeIf { it.mime.startsWith("video/") || it.mime.startsWith("audio/") }
        if (video != null) {
            MediaViewer(
                entry = video,
                sidecars = activeParentEntries,
                siblings = orderedSiblings,
                defaultCaptionSize = settings.captionSize,
                onClose = { model.viewing = null; resumeRevision++ }
            )
            return
        }
        val image = model.viewing
        if (image != null) {
            ImageViewer(
                entry = image,
                resolver = contentResolver,
                siblings = orderedSiblings,
                slideshowSeconds = settings.slideshowSeconds,
                onClose = { model.viewing = null }
            )
            return
        }
        val textEntry = model.textViewing
        if (textEntry != null) {
            TextViewer(
                entry = textEntry,
                openStream = { storage.openInput(textEntry.uri) },
                onOpenExternal = {
                    model.textViewing = null
                    openExternally(textEntry, apk = false)
                },
                onClose = { model.textViewing = null }
            )
            return
        }

        val apkSettingsLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            val entry = apkAwaitingSettings
            apkAwaitingSettings = null
            if (entry != null && Build.VERSION.SDK_INT >= 26 && packageManager.canRequestPackageInstalls()) {
                openExternally(entry, apk = true)
            }
        }

        fun openEntry(entry: Entry, searchParents: List<Entry>? = null) {
            val mime = mediaMime(entry.name, entry.mime)
            val isApk = FileCategory.APK.matches(entry) && !entry.directory
            val isZip = !entry.directory && entry.name.endsWith(".zip", ignoreCase = true)
            val internalMedia = mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")
            val internalText = !entry.directory && !internalMedia && !isApk && !isZip && isTextViewable(entry.name, entry.mime)
            if (parent != null && (entry.directory || internalMedia || internalText)) returnEntries[parent] = entry.uri
            model.selected = null
            model.error = null
            when {
                entry.directory -> {
                    val base = searchParents?.map { it.uri to it.name } ?: model.path
                    model.path = base + (entry.uri to entry.name)
                }
                internalMedia -> model.viewing = entry
                internalText -> model.textViewing = entry
                isZip -> browseZipItemDialog = entry
                else -> openExternally(entry, isApk)
            }
        }

        var inspectDeleteJob by remember { mutableStateOf<Job?>(null) }
        fun requestDeleteEntry(target: Entry) {
            if (!target.directory) {
                deleteItemDialog = target to null
            } else {
                if (inspectDeleteJob?.isActive == true) return
                val requestParent = parent
                inspectDeleteJob = settingsScope.launch {
                    try {
                        val tree = runCatching { storage.inspectTree(target) }.getOrNull()
                        if (model.path.lastOrNull()?.first == requestParent) {
                            deleteItemDialog = target to tree
                        }
                    } finally {
                        inspectDeleteJob = null
                    }
                }
            }
        }

        propertiesItemDialog?.let { propEntry ->
            PropertiesDialog(
                entry = propEntry,
                storage = storage,
                onDismiss = { propertiesItemDialog = null }
            )
        }

        browseZipItemDialog?.let { zipEntry ->
            ZipBrowserDialog(
                entry = zipEntry,
                storage = storage,
                canExtract = canCreateChildren,
                onExtract = { extractZipItemDialog = zipEntry },
                onDismiss = { browseZipItemDialog = null }
            )
        }

        if (showHomeSearchDialog) {
            TvInputDialog(
                title = stringResource(R.string.explorer_search),
                label = stringResource(R.string.explorer_search),
                initial = homeSearch,
                confirmLabel = stringResource(R.string.explorer_ok),
                onConfirm = { value ->
                    val clean = value.trim()
                    if (clean.isNotEmpty()) {
                        navigate(ExplorerPage.FILES)
                        homeSearch = clean
                    }
                },
                onDismiss = { showHomeSearchDialog = false }
            )
        }

        if (showStorageDiagnostics) {
            val command = "adb shell appops set --uid $packageName MANAGE_EXTERNAL_STORAGE allow"
            val label = stringResource(R.string.explorer_storage_diagnostics)
            TvConfirmDialog(
                title = label,
                message = stringResource(R.string.explorer_storage_diagnostics_steps, command),
                confirmLabel = stringResource(R.string.explorer_storage_copy_command),
                cancelLabel = stringResource(R.string.explorer_back),
                onConfirm = {
                    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, command))
                },
                onDismiss = { showStorageDiagnostics = false }
            )
        }

        val apkCandidate = installApkConsentDialog
        if (apkCandidate != null) {
            TvConfirmDialog(
                title = stringResource(R.string.explorer_apk_consent_title),
                message = stringResource(R.string.explorer_apk_consent_msg, apkCandidate.name),
                confirmLabel = stringResource(R.string.explorer_open_settings),
                onConfirm = {
                    if (Build.VERSION.SDK_INT >= 26) {
                        try {
                            apkAwaitingSettings = apkCandidate
                            apkSettingsLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                            )
                        } catch (_: RuntimeException) {
                            apkAwaitingSettings = null
                            model.error = getString(R.string.explorer_apk_settings_unavailable)
                        }
                    }
                },
                onDismiss = { installApkConsentDialog = null }
            )
        }

        val restingBorder = Border(BorderStroke(1.dp, colors.borderVariant), shape = VireoCardShape)
        val focusBorder = Border(BorderStroke(3.dp, colors.primary), shape = VireoCardShape)

        if (parent == null) {
            BackHandler(openingExternalFile || (page != ExplorerPage.HOME && !model.mutating)) {
                if (openingExternalFile) externalOpenJob?.cancel() else navigate(ExplorerPage.HOME)
            }
            val devices = snapshot?.devices.orEmpty()
            var directDevice by remember(usbOnly) { mutableStateOf<android.hardware.usb.UsbDevice?>(null) }
            val connected = directDevice?.let { target -> devices.firstOrNull { it == target } }
            LaunchedEffect(connected) {
                if (connected == null && directDevice != null) {
                    directDevice = null
                    folderPickerNotice = getString(R.string.explorer_usb_removed)
                }
            }
            if (usbOnly && connected != null) {
                DirectUsbScreen(
                    device = connected,
                    onPicker = { directDevice = null; pickFolder() },
                    onClose = { directDevice = null; volumeRefresh++ }
                )
                return
            }
            val portable = volumes.filter { it.removable }
            val mountedUsb = portable.filter { it.isMounted }
            val partitions = portable.filter { it.isMounted || isPendingPartition(it.state) }
            val usbStatus = when {
                snapshot == null -> R.string.explorer_working
                snapshot?.failed == true -> R.string.usb_query_failed
                mountedUsb.isNotEmpty() -> null
                portable.any { it.state == Environment.MEDIA_CHECKING } -> R.string.usb_checking
                devices.isNotEmpty() || portable.any {
                    it.state != Environment.MEDIA_REMOVED && it.state != Environment.MEDIA_BAD_REMOVAL
                } -> R.string.usb_not_mounted
                else -> R.string.explorer_usb_unavailable
            }
            val authorizedFolders = model.roots.filter { uri ->
                !usbOnly || isPortableTree(uri.authority, DocumentsContract.getTreeDocumentId(uri))
            }

            val searching = page == ExplorerPage.FILES && (category != null || homeSearch.isNotEmpty())
            val search = if (searching) {
                rememberExplorerSearch(storage, category, homeSearch, volumes, directStorageGranted, model.roots, model.revision)
            } else null

            val internalSummaryText = internalCapacity?.let { (total, free) ->
                if (total > 0L) {
                    val used = (total - free).coerceAtLeast(0L)
                    stringResource(
                        R.string.cleaner_storage_summary,
                        Formatter.formatFileSize(this@MainActivity, used),
                        Formatter.formatFileSize(this@MainActivity, total),
                        Formatter.formatFileSize(this@MainActivity, free)
                    )
                } else null
            }
            val internalUsedFraction = internalCapacity?.let { (total, free) ->
                if (total > 0L) ((total - free).coerceAtLeast(0L).toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                else null
            }
            val usbSummaryText = when {
                mountedUsb.size == 1 -> mountedUsb.first().label
                mountedUsb.size > 1 -> stringResource(R.string.explorer_usb_connected_count, mountedUsb.size)
                else -> null
            }
            val resumeClearedMsg = stringResource(R.string.settings_resume_cleared)

            ExplorerHome(
                page = page,
                notice = when {
                    openingExternalFile -> stringResource(R.string.explorer_exporting)
                    usbOnly && mountedUsb.isEmpty() && usbStatus != null ->
                        model.error ?: folderPickerNotice ?: stringResource(usbStatus)
                    else -> model.error ?: folderPickerNotice
                },
                internalSummary = internalSummaryText,
                internalFraction = internalUsedFraction,
                usbSummary = usbSummaryText,
                onPage = ::navigateFromDrawer,
                onSearch = { showHomeSearchDialog = true },
                onInternal = {
                    if (!openingExternalFile && !openInternalStorageDirectly()) {
                        navigate(ExplorerPage.FILES)
                        folderPickerNotice = getString(R.string.explorer_choose_storage_access)
                    }
                },
                onUsb = {
                    if (!openingExternalFile) {
                        navigate(ExplorerPage.FILES)
                        usbOnly = true
                        volumeRefresh++
                        val drive = mountedUsb.singleOrNull()
                        if (devices.isEmpty() && partitions.size == 1 && snapshot?.recent.isNullOrEmpty() && directStorageGranted && drive?.readable == true) pickFolder(drive)
                    }
                },
                onFolders = { navigate(ExplorerPage.FILES) },
                onCategory = { selectedCategory ->
                    navigate(ExplorerPage.FILES)
                    category = selectedCategory
                },
                searchPage = search?.pageNumber,
                searchHeader = search?.let { searchState ->
                    { ExplorerSearchHeader(searchState, enabled = !openingExternalFile) }
                },
                homeExtra = if (resumeEntries.isNotEmpty()) {
                    {
                        item {
                            Text(stringResource(R.string.explorer_continue_watching), style = MaterialTheme.typography.titleLarge)
                        }
                        items(resumeEntries, key = { "resume:" + it.uri }) { mediaEntry ->
                            FolderEntry(
                                entry = mediaEntry,
                                grid = false,
                                selected = false,
                                enabled = !openingExternalFile,
                                onClick = { model.viewing = mediaEntry },
                                onLongClick = null,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                } else null
            ) {
                when (page) {
                    ExplorerPage.FILES -> {
                        if (usbOnly) {
                            item(key = "usb-actions") {
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    VireoOutlinedButton(
                                        text = stringResource(R.string.explorer_refresh),
                                        icon = R.drawable.symbol_refresh,
                                        onClick = {
                                            folderPickerNotice = null
                                            model.error = null
                                            refreshFolderGrants()
                                            directAccess = readDirectStorageState(directAccess)
                                            volumeRefresh++
                                        }
                                    )
                                    VireoOutlinedButton(
                                        text = stringResource(R.string.cleaner_system_storage),
                                        icon = R.drawable.symbol_settings,
                                        onClick = {
                                            try { startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
                                            catch (_: RuntimeException) {
                                                folderPickerNotice = getString(R.string.explorer_storage_settings_unavailable)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        if (!searching) {
                            val availableVolumes = if (usbOnly) partitions else volumes.filter { volume ->
                                volume.isMounted && (volume.removable || (directStorageGranted && volume.readable))
                            }
                            val labels = availableVolumes.groupingBy { it.label }.eachCount()
                            items(availableVolumes, key = { it.key }) { volume ->
                                val label = if ((labels[volume.label] ?: 0) > 1) {
                                    val number = availableVolumes.indexOf(volume) + 1
                                    "${volume.label} · $number"
                                } else volume.label
                                ListItem(
                                    selected = false,
                                    enabled = !openingExternalFile && volume.isMounted,
                                    onClick = { pickFolder(volume) },
                                    leadingContent = {
                                        Box(
                                            Modifier.size(44.dp).background(colors.surfaceVariant, VireoPillShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            ExplorerIcon(if (volume.removable) R.drawable.symbol_usb else R.drawable.symbol_hard_drive)
                                        }
                                    },
                                    headlineContent = { Text(label, style = MaterialTheme.typography.titleMedium) },
                                    supportingContent = {
                                        val path = if (directStorageGranted && volume.readable) volume.directory?.absolutePath else null
                                        val hint = when {
                                            volume.state == Environment.MEDIA_CHECKING -> stringResource(R.string.usb_checking)
                                            !volume.isMounted -> stringResource(R.string.usb_not_mounted)
                                            path != null -> path
                                            else -> stringResource(R.string.usb_choose_folder)
                                        }
                                        val capacity = volume.capacity?.let {
                                            stringResource(
                                                R.string.usb_space,
                                                Formatter.formatFileSize(this@MainActivity, it.available),
                                                Formatter.formatFileSize(this@MainActivity, it.total)
                                            )
                                        }
                                        val access = if (volume.readOnly) stringResource(R.string.explorer_storage_read_only) else null
                                        Text(
                                            listOfNotNull(access, capacity, hint).joinToString(" · "),
                                            color = colors.onSurfaceVariant
                                        )
                                    },
                                    shape = ListItemDefaults.shape(VireoCardShape),
                                    border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                )
                            }
                        }
                        if (usbOnly) {
                            // Android exposes no reliable mapping between an SD/USB volume and its host device.
                            val bulkDevices = devices.filter { it.bulkStorage() != null }
                            items(bulkDevices, key = { "host:" + it.deviceName }) { device ->
                                ListItem(
                                    selected = false,
                                    onClick = { directDevice = device },
                                    leadingContent = { ExplorerIcon(R.drawable.symbol_usb) },
                                    headlineContent = { Text(stringResource(R.string.usb_direct) + " · " + device.deviceId) },
                                    supportingContent = { Text(stringResource(R.string.usb_direct_hint)) }
                                )
                            }
                            val recentFolders = settings.recent.filter { value ->
                                val uri = value.toUri()
                                mountedUsb.any { drive ->
                                    when (uri.scheme) {
                                        "file" -> drive.readable && uri.path?.let(drive.location::containsFile) == true &&
                                            uri.path != drive.directory?.absolutePath
                                        "content" -> uri.authority == "com.android.externalstorage.documents" &&
                                            DocumentsContract.isTreeUri(uri) &&
                                            drive.location.containsDocumentId(DocumentsContract.getTreeDocumentId(uri)) &&
                                            authorizedFolders.any { DocumentsContract.getTreeDocumentId(it) == DocumentsContract.getTreeDocumentId(uri) }
                                        else -> false
                                    }
                                }
                            }.distinct().take(5)
                            items(recentFolders, key = { "usb-recent:$it" }) { value ->
                                ListItem(
                                    selected = false,
                                    onClick = { openSavedFolder(value) },
                                    headlineContent = { Text(stringResource(R.string.explorer_recent)) },
                                    supportingContent = { Text(value.toUri().lastPathSegment.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                            items(snapshot?.recent.orEmpty(), key = { "offline:" + it.uuid }) { drive ->
                                ListItem(
                                    selected = false,
                                    onClick = { volumeRefresh++ },
                                    headlineContent = { Text(drive.label + " · " + drive.uuid) },
                                    supportingContent = { Text(stringResource(R.string.usb_reconnect)) }
                                )
                            }
                        }
                        item(key = "add-folder") {
                            VireoOutlinedButton(
                                text = stringResource(R.string.explorer_add_folder),
                                icon = R.drawable.symbol_create_new_folder,
                                enabled = !openingExternalFile,
                                onClick = { pickFolder() }
                            )
                        }
                        if (!directStorageWritable) {
                            item {
                                Card(
                                    onClick = { requestDirectStoragePermission(requireWrite = true) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = CardDefaults.shape(VireoCardShape),
                                    colors = CardDefaults.colors(
                                        containerColor = colors.surface,
                                        contentColor = colors.onSurface,
                                        focusedContainerColor = colors.primaryContainer,
                                        focusedContentColor = colors.onPrimaryContainer
                                    ),
                                    border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
                                    scale = CardDefaults.scale(focusedScale = 1.04f)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(20.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            Modifier.size(48.dp).background(colors.surfaceVariant, VireoPillShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            ExplorerIcon(R.drawable.symbol_hard_drive)
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                stringResource(R.string.explorer_grant_storage_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = colors.primary
                                            )
                                            Text(
                                                stringResource(R.string.explorer_grant_storage_subtitle),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            stringResource(R.string.explorer_grant_storage_action),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.primary
                                        )
                                    }
                                }
                            }
                        }

                        if (category != null || homeSearch.isNotEmpty()) {
                            item {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    category?.let { activeCat ->
                                        ClearFilterButton(stringResource(activeCat.label), activeCat.icon, enabled = true) {
                                            category = null
                                        }
                                    }
                                    if (homeSearch.isNotEmpty()) {
                                        ClearFilterButton(homeSearch, R.drawable.symbol_search, enabled = true) {
                                            homeSearch = ""
                                        }
                                    }
                                }
                            }
                            if (search != null) {
                                explorerSearchResults(
                                    search = search,
                                    searchingByName = homeSearch.isNotEmpty(),
                                    enabled = !openingExternalFile,
                                    onOpen = { openEntry(it.item, it.parents) },
                                    onShowFolder = { hit ->
                                        val path = hit.parents.map { it.uri to it.name }
                                        path.lastOrNull()?.first?.let { returnEntries[it] = hit.item.uri }
                                        model.path = path
                                    }
                                )
                            }
                        } else {
                            if (authorizedFolders.isNotEmpty()) {
                                item {
                                    Text(stringResource(R.string.explorer_authorized), style = MaterialTheme.typography.titleMedium)
                                }
                                items(authorizedFolders, key = { it.toString() }) { uri ->
                                    ListItem(
                                        selected = false,
                                        onClick = { openRoot(uri) },
                                        leadingContent = {
                                            Box(
                                                Modifier.size(44.dp).background(colors.surfaceVariant, VireoPillShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                ExplorerIcon(R.drawable.symbol_folder)
                                            }
                                        },
                                        headlineContent = { Text(DocumentsContract.getTreeDocumentId(uri)) },
                                        shape = ListItemDefaults.shape(VireoCardShape),
                                        border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                    )
                                }
                            }

                            if (!usbOnly && settings.recent.isNotEmpty()) {
                                item {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(stringResource(R.string.explorer_recent), style = MaterialTheme.typography.titleMedium)
                                        ExplorerOption(
                                            selected = false,
                                            onClick = { updateSettings { preferences.clearRecent() } },
                                            leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
                                        ) {
                                            Text(stringResource(R.string.explorer_clear_recent))
                                        }
                                    }
                                }
                                items(settings.recent, key = { "recent:$it" }) { value ->
                                    val parsed = Uri.parse(value)
                                    val title = parsed.lastPathSegment?.substringAfterLast(':') ?: value
                                    ListItem(
                                        selected = false,
                                        onClick = { openSavedFolder(value) },
                                        leadingContent = {
                                            Box(
                                                Modifier.size(40.dp).background(colors.surfaceVariant, VireoPillShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                ExplorerIcon(R.drawable.symbol_folder)
                                            }
                                        },
                                        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        supportingContent = {
                                            Text(parsed.path ?: value, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                                        },
                                        shape = ListItemDefaults.shape(VireoCardShape),
                                        border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                    )
                                }
                            }
                        }
                    }
                    ExplorerPage.FAVORITES -> {
                        if (settings.favorites.isEmpty()) {
                            item {
                                Text(stringResource(R.string.explorer_no_favorites), color = colors.onSurfaceVariant)
                            }
                        }
                        items(settings.favorites, key = { it }) { value ->
                            val parsed = Uri.parse(value)
                            val title = parsed.lastPathSegment?.substringAfterLast(':') ?: value
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ListItem(
                                    selected = false,
                                    onClick = { openSavedFolder(value) },
                                    modifier = Modifier.weight(1f),
                                    leadingContent = {
                                        Box(
                                            Modifier.size(40.dp).background(colors.surfaceVariant, VireoPillShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            ExplorerIcon(R.drawable.symbol_star)
                                        }
                                    },
                                    headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = {
                                        Text(parsed.path ?: value, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                                    },
                                    shape = ListItemDefaults.shape(VireoCardShape),
                                    border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                )
                                ExplorerOption(
                                    selected = false,
                                    onClick = { updateSettings { preferences.toggleFavorite(value) } },
                                    leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
                                ) {
                                    Text(stringResource(R.string.explorer_remove_favorite))
                                }
                            }
                        }
                    }
                    ExplorerPage.TRANSFERS -> {
                        val pending = model.clipboard
                        val smbJob = smbModel.transferJob
                        if (pending == null && model.transferJob == null && smbJob == null) {
                            item {
                                Text(stringResource(R.string.explorer_no_transfer), color = colors.onSurfaceVariant)
                            }
                        }
                        if (pending != null) {
                            item {
                                Surface(
                                    shape = VireoCardShape,
                                    colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                                    border = restingBorder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(20.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val label = if (pending.second) R.plurals.explorer_move_queue else R.plurals.explorer_copy_queue
                                        Text(
                                            pluralStringResource(label, pending.first.size, pending.first.size),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        ExplorerOption(
                                            selected = false,
                                            enabled = !model.mutating,
                                            onClick = { model.clipboard = null }
                                        ) {
                                            Text(stringResource(R.string.explorer_clear_queue))
                                        }
                                    }
                                }
                            }
                        }
                        if (model.transferJob != null) {
                            item {
                                val progress by model.progress.collectAsStateWithLifecycle()
                                Surface(
                                    shape = VireoCardShape,
                                    colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                                    border = restingBorder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(20.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            transferProgressLabel(progress),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.primary
                                        )
                                        ExplorerOption(
                                            selected = false,
                                            onClick = { model.transferJob?.cancel() }
                                        ) {
                                            Text(stringResource(R.string.explorer_cancel))
                                        }
                                    }
                                }
                            }
                        }
                        if (smbJob != null) {
                            item {
                                val smbBytes by smbModel.progress.collectAsStateWithLifecycle()
                                Surface(
                                    shape = VireoCardShape,
                                    colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                                    border = restingBorder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(20.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "SMB · " + stringResource(R.string.explorer_transfer_progress, Formatter.formatFileSize(this@MainActivity, smbBytes)),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.primary
                                        )
                                        ExplorerOption(
                                            selected = false,
                                            onClick = { smbJob.cancel() }
                                        ) {
                                            Text(stringResource(R.string.explorer_cancel_transfer))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ExplorerPage.SETTINGS -> {
                        item {
                            ListItem(
                                selected = gridView,
                                onClick = { updateSettings { preferences.setGrid(!gridView) } },
                                leadingContent = { ExplorerIcon(if (gridView) R.drawable.symbol_grid_view else R.drawable.symbol_view_list) },
                                headlineContent = { Text(stringResource(R.string.explorer_grid)) },
                                supportingContent = {
                                    Text(stringResource(if (gridView) R.string.explorer_grid_active else R.string.explorer_list_active))
                                },
                                trailingContent = { Switch(checked = gridView, onCheckedChange = null) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = ListItemDefaults.shape(VireoCardShape),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                            )
                        }
                        item {
                            ListItem(
                                selected = showHidden,
                                onClick = { updateSettings { preferences.setShowHidden(!showHidden) } },
                                leadingContent = { ExplorerIcon(R.drawable.symbol_visibility) },
                                headlineContent = { Text(stringResource(R.string.explorer_show_hidden)) },
                                supportingContent = { Text(stringResource(R.string.explorer_show_hidden_subtitle)) },
                                trailingContent = { Switch(checked = showHidden, onCheckedChange = null) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = ListItemDefaults.shape(VireoCardShape),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                            )
                        }
                        item {
                            Text(stringResource(R.string.explorer_sort_by), style = MaterialTheme.typography.titleMedium)
                        }
                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                sortLabels.forEachIndexed { index, label ->
                                    ExplorerOption(
                                        selected = sortIndex == index,
                                        onClick = { updateSettings { preferences.setSort(index) } }
                                    ) { Text(label) }
                                }
                            }
                        }
                        item {
                            Text(stringResource(R.string.settings_subtitle_size), style = MaterialTheme.typography.titleMedium)
                        }
                        item {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                listOf("S", "M", "L").forEachIndexed { idx, label ->
                                    ExplorerOption(
                                        selected = settings.captionSize == idx,
                                        onClick = { updateSettings { preferences.setCaptionSize(idx) } }
                                    ) { Text("CC $label") }
                                }
                            }
                        }
                        item {
                            Text(stringResource(R.string.settings_slideshow_interval), style = MaterialTheme.typography.titleMedium)
                        }
                        item {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                listOf(3, 5, 10).forEach { seconds ->
                                    ExplorerOption(
                                        selected = settings.slideshowSeconds == seconds,
                                        onClick = { updateSettings { preferences.setSlideshowSeconds(seconds) } }
                                    ) { Text("${seconds}s") }
                                }
                            }
                        }
                        item {
                            ExplorerOption(
                                selected = false,
                                onClick = {
                                    clearAllResumePositions(this@MainActivity)
                                    resumeRevision++
                                    folderPickerNotice = resumeClearedMsg
                                },
                                leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
                            ) {
                                Text(stringResource(R.string.settings_clear_resume))
                            }
                        }
                        item {
                            val abi = remember { Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "unknown" } }
                            ListItem(
                                selected = false,
                                onClick = { navigateFromDrawer(ExplorerPage.SUPPORT) },
                                leadingContent = {
                                    Box(
                                        Modifier.size(42.dp).background(VireoInternalTone.container, VireoThumbnailShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.symbol_info),
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                            tint = VireoInternalTone.icon
                                        )
                                    }
                                },
                                headlineContent = { Text(stringResource(R.string.settings_about_title)) },
                                supportingContent = {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            stringResource(
                                                R.string.settings_about_details,
                                                BuildConfig.VERSION_NAME,
                                                BuildConfig.VERSION_CODE,
                                                Build.VERSION.RELEASE,
                                                Build.VERSION.SDK_INT,
                                                abi
                                            ),
                                            color = colors.onSurfaceVariant
                                        )
                                        Text(
                                            stringResource(R.string.settings_about_open_support),
                                            color = colors.primary
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = ListItemDefaults.shape(VireoCardShape),
                                colors = ListItemDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.surfaceVariant,
                                    focusedContentColor = colors.onSurface
                                ),
                                border = ListItemDefaults.border(
                                    border = Border.None,
                                    focusedBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
                                ),
                                scale = ListItemDefaults.scale(focusedScale = 1.015f)
                            )
                        }
                    }
                    else -> Unit
                }
            }
            return
        }

        val folderEntries = model.entriesFor(parent)
        val visible = model.visibleFor(parent)
        val listingPending = model.listingPending
        val invalidNameMsg = stringResource(R.string.explorer_invalid_name)

        if (showFolderSearchDialog) {
            TvInputDialog(
                title = stringResource(R.string.explorer_search),
                label = stringResource(R.string.explorer_search),
                initial = model.search,
                confirmLabel = stringResource(R.string.explorer_ok),
                onConfirm = { model.search = it.trim() },
                onDismiss = { showFolderSearchDialog = false }
            )
        }

        if (showNewFolderDialog) {
            TvInputDialog(
                title = stringResource(R.string.explorer_new_folder),
                label = stringResource(R.string.explorer_folder_name_label),
                initial = "",
                confirmLabel = stringResource(R.string.explorer_ok),
                validate = { if (!validName(it)) invalidNameMsg else null },
                onConfirm = { name -> model.mutate { model.focusRequest = storage.create(parent, name) } },
                onDismiss = { showNewFolderDialog = false }
            )
        }

        val renaming = renameItemDialog
        if (renaming != null) {
            TvInputDialog(
                title = stringResource(R.string.explorer_action_rename),
                label = stringResource(R.string.explorer_new_name_label),
                initial = renaming.name,
                confirmLabel = stringResource(R.string.explorer_ok),
                validate = { if (!validName(it)) invalidNameMsg else null },
                onConfirm = { name -> model.mutate { model.focusRequest = storage.rename(renaming, name) } },
                onDismiss = { renameItemDialog = null }
            )
        }

        val primaryFocus = remember { FocusRequester() }
        val toolsFocus = remember { FocusRequester() }
        var showFolderTools by remember(parent) { mutableStateOf(false) }
        val deletingPair = deleteItemDialog
        if (deletingPair != null) {
            val (deleting, tree) = deletingPair
            val nonEmptyDir = deleting.directory && tree != null && (tree.files + tree.folders) > 0
            val title = when {
                !deleting.directory -> stringResource(R.string.explorer_confirm_delete_file)
                nonEmptyDir -> stringResource(R.string.explorer_confirm_delete_folder_recursive)
                else -> stringResource(R.string.explorer_confirm_delete_empty_folder)
            }
            val message = if (nonEmptyDir) {
                stringResource(
                    R.string.explorer_confirm_delete_folder_recursive_msg,
                    deleting.name,
                    tree.files + tree.folders,
                    Formatter.formatFileSize(this@MainActivity, tree.totalBytes)
                )
            } else deleting.name
            TvConfirmDialog(
                title = title,
                message = message,
                confirmLabel = stringResource(R.string.explorer_action_delete),
                onConfirm = {
                    returnEntries.remove(parent)
                    model.delete(
                        listOf(deleting),
                        recursive = { nonEmptyDir },
                        focusAfter = focusAfterRemoval(visible, setOf(deleting.uri), Entry::uri)
                    )
                },
                onDismiss = { deleteItemDialog = null }
            )
        }

        val batchDeleting = confirmBatchDeleteDialog
        if (batchDeleting != null && batchDeleting.isNotEmpty()) {
            TvConfirmDialog(
                title = stringResource(R.string.explorer_confirm_delete_batch, batchDeleting.size),
                message = stringResource(R.string.explorer_confirm_delete_batch_msg),
                confirmLabel = stringResource(R.string.explorer_action_delete),
                onConfirm = {
                    returnEntries.remove(parent)
                    model.multi = false
                    model.marked = emptySet()
                    model.delete(
                        batchDeleting,
                        recursive = { it.directory },
                        focusAfter = focusAfterRemoval(visible, batchDeleting.mapTo(HashSet()) { it.uri }, Entry::uri)
                    )
                },
                onDismiss = { confirmBatchDeleteDialog = null }
            )
        }

        val creatingZip = createZipItemDialog
        if (creatingZip != null) {
            TvConfirmDialog(
                title = stringResource(R.string.explorer_confirm_create_zip),
                message = creatingZip.name + ".zip",
                confirmLabel = stringResource(R.string.explorer_confirm_create_Action),
                onConfirm = { model.archive { progress -> storage.createZip(creatingZip, parent, progress) } },
                onDismiss = { createZipItemDialog = null }
            )
        }

        val creatingBatchZip = createZipBatchDialog
        if (creatingBatchZip != null && creatingBatchZip.isNotEmpty()) {
            TvInputDialog(
                title = stringResource(R.string.explorer_action_create_zip),
                label = stringResource(R.string.explorer_new_name_label),
                initial = model.path.last().second,
                confirmLabel = stringResource(R.string.explorer_confirm_create_Action),
                validate = { if (!validName(it)) invalidNameMsg else null },
                onConfirm = { baseName ->
                    model.multi = false
                    model.marked = emptySet()
                    model.archive { progress -> storage.createZipBatch(creatingBatchZip, parent, baseName, progress) }
                },
                onDismiss = { createZipBatchDialog = null }
            )
        }

        val extractingZip = extractZipItemDialog
        if (extractingZip != null) {
            TvConfirmDialog(
                title = stringResource(R.string.explorer_confirm_extract_zip),
                message = stringResource(R.string.explorer_confirm_extract_msg),
                confirmLabel = stringResource(R.string.explorer_confirm_extract_action),
                onConfirm = { model.archive { progress -> storage.extractZip(extractingZip, parent, progress) } },
                onDismiss = { extractZipItemDialog = null }
            )
        }

        val actionsOpen = model.selected != null
        LaunchedEffect(parent, model.revision) {
            model.loadAvailableSpace(parent)
        }

        fun backFromFolder() {
            if (model.mutating) return
            when {
                openingExternalFile -> externalOpenJob?.cancel()
                actionsOpen -> model.selected = null
                model.multi -> { model.multi = false; model.marked = emptySet() }
                showFolderTools -> {
                    showFolderTools = false
                    toolsFocus.requestFocus()
                }
                model.search.isNotEmpty() -> model.search = ""
                else -> model.path = model.path.dropLast(1)
            }
        }
        LaunchedEffect(parent, model.busy, listingPending, visible.isEmpty()) {
            if (!model.busy && !listingPending && visible.isEmpty()) {
                primaryFocus.requestFocus()
            }
        }
        BackHandler { backFromFolder() }

        val item = model.selected
        if (item != null) {
            val actionFocus = remember { FocusRequester() }
            val isZip = !item.directory && item.name.endsWith(".zip", ignoreCase = true)
            androidx.compose.ui.window.Dialog(onDismissRequest = { model.selected = null }) {
                LaunchedEffect(item.uri) { actionFocus.requestFocus() }
                var confirmedKeyDown by remember { mutableStateOf(false) }
                Surface(
                    modifier = Modifier.onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        when (key.keyCode) {
                            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
                            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                                if (key.action == android.view.KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                                    confirmedKeyDown = true
                                    false
                                } else if (key.action == android.view.KeyEvent.ACTION_UP) {
                                    val suppress = !confirmedKeyDown
                                    confirmedKeyDown = false
                                    suppress
                                } else !confirmedKeyDown
                            }
                            else -> false
                        }
                    },
                    shape = VireoCardShape,
                    colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                    border = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
                ) {
                    Column(
                        modifier = Modifier.widthIn(min = 420.dp, max = 580.dp).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(item.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (item.size >= 0) Formatter.formatFileSize(this@MainActivity, item.size) else item.mime,
                            color = colors.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            VireoOutlinedButton(
                                text = stringResource(R.string.explorer_back),
                                icon = R.drawable.symbol_arrow_back,
                                modifier = Modifier.focusRequester(actionFocus),
                                enabled = !model.mutating,
                                onClick = { model.selected = null }
                            )
                            VireoButton(
                                text = stringResource(
                                    when {
                                        !item.directory && FileCategory.APK.matches(item) -> R.string.explorer_action_install_apk
                                        isZip -> R.string.explorer_action_browse_zip
                                        else -> R.string.explorer_action_open
                                    }
                                ),
                                enabled = !model.mutating,
                                onClick = { model.selected = null; openEntry(item) }
                            )
                            if (writable && item.flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0) {
                                VireoButton(
                                    text = stringResource(R.string.explorer_action_rename),
                                    icon = R.drawable.symbol_edit,
                                    enabled = !model.mutating,
                                    onClick = { model.selected = null; renameItemDialog = item }
                                )
                            }
                            if (writable && item.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0) {
                                VireoButton(
                                    text = stringResource(R.string.explorer_action_delete),
                                    icon = R.drawable.symbol_delete,
                                    enabled = !model.mutating,
                                    onClick = { model.selected = null; requestDeleteEntry(item) }
                                )
                            }
                            if (canCreateChildren) {
                                VireoButton(
                                    text = stringResource(R.string.explorer_action_create_zip),
                                    icon = R.drawable.symbol_folder_zip,
                                    enabled = !model.mutating,
                                    onClick = { model.selected = null; createZipItemDialog = item }
                                )
                            }
                            if (canCreateChildren && isZip) {
                                VireoButton(
                                    text = stringResource(R.string.explorer_action_extract_zip),
                                    icon = R.drawable.symbol_folder_zip,
                                    enabled = !model.mutating,
                                    onClick = { model.selected = null; extractZipItemDialog = item }
                                )
                            }
                            VireoButton(
                                text = stringResource(R.string.explorer_action_copy),
                                icon = R.drawable.symbol_content_copy,
                                enabled = !model.mutating,
                                onClick = { model.clipboard = listOf(item) to false; model.selected = null }
                            )
                            if (writable && (if (item.directory) item.flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0 else item.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0)) {
                                VireoButton(
                                    text = stringResource(R.string.explorer_action_move),
                                    icon = R.drawable.symbol_drive_file_move,
                                    enabled = !model.mutating && (!item.directory || item.flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0),
                                    onClick = { model.clipboardParent = parent; model.clipboard = listOf(item) to true; model.selected = null }
                                )
                            }
                            VireoOutlinedButton(
                                text = stringResource(R.string.explorer_action_properties),
                                icon = R.drawable.symbol_info,
                                enabled = !model.mutating,
                                onClick = { model.selected = null; propertiesItemDialog = item }
                            )
                        }
                    }
                }
            }
        }

        val isFavorite = parent.toString() in settings.favorites
        var focusedUri by remember(parent) { mutableStateOf<Uri?>(null) }
        var showDetailsPanel by remember(parent) { mutableStateOf(false) }
        val detailsToggleFocus = remember { FocusRequester() }
        fun closeFolderDetails() {
            showDetailsPanel = false
            detailsToggleFocus.requestFocus()
        }
        val detailsReady = !model.mutating && !model.busy && !listingPending && !model.multi && !openingExternalFile
        val focusedEntry = remember(visible, focusedUri) {
            visible.firstOrNull { it.uri == focusedUri } ?: visible.firstOrNull()
        }

        FolderWorkspace(
            enabled = !model.mutating,
            showDetails = showDetailsPanel,
            onCloseDetails = ::closeFolderDetails,
            onNavigate = { destination ->
                if (destination != ExplorerPage.FILES && !model.mutating && !openingExternalFile) {
                    model.selected = null
                    model.multi = false
                    model.marked = emptySet()
                    navigateFromDrawer(destination)
                }
            },
            details = {
                val moveSupported = focusedEntry?.let {
                    writable && it.flags and (if (it.directory) DocumentsContract.Document.FLAG_SUPPORTS_MOVE
                    else DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0
                } == true
                FolderDetails(
                    entry = focusedEntry,
                    enabled = detailsReady,
                    canMove = moveSupported,
                    onOpen = { focusedEntry?.let { openEntry(it) } },
                    onCopy = { focusedEntry?.let { model.clipboard = listOf(it) to false } },
                    onMove = {
                        focusedEntry?.let {
                            model.clipboardParent = parent
                            model.clipboard = listOf(it) to true
                        }
                    },
                    onProperties = { focusedEntry?.let { propertiesItemDialog = it } },
                    onMore = { focusedEntry?.let { model.selected = it } }
                )
            }
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Menu -> {
                                if (detailsReady && focusedEntry != null) {
                                    returnEntries[parent] = focusedEntry.uri
                                    model.selected = focusedEntry
                                    true
                                } else false
                            }
                            Key.Info -> {
                                if (detailsReady && focusedEntry != null) {
                                    propertiesItemDialog = focusedEntry
                                    true
                                } else false
                            }
                            else -> false
                        }
                    },
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    VireoOutlinedButton(
                        text = stringResource(R.string.explorer_back),
                        icon = R.drawable.symbol_arrow_back,
                        modifier = Modifier.focusRequester(primaryFocus),
                        enabled = !model.mutating,
                        onClick = ::backFromFolder
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            model.path.last().second,
                            style = MaterialTheme.typography.headlineSmall,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val freeFormatted = model.freeBytes?.let { free ->
                            stringResource(R.string.explorer_free_space, Formatter.formatFileSize(this@MainActivity, free))
                        }
                        val breadcrumb = listOfNotNull(
                            compactFolderPath(model.path.dropLast(1).map { it.second }).ifEmpty { null },
                            freeFormatted
                        ).joinToString("  ·  ")
                        if (breadcrumb.isNotEmpty()) {
                            Text(
                                breadcrumb,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        enabled = !model.mutating,
                        onClick = { showFolderSearchDialog = true }
                    ) {
                        ExplorerIcon(R.drawable.symbol_search, description = stringResource(R.string.explorer_search))
                    }
                    IconButton(modifier = Modifier.focusRequester(toolsFocus), enabled = !model.mutating,
                        onClick = { showFolderTools = !showFolderTools }) {
                        ExplorerIcon(R.drawable.symbol_tune, description = stringResource(R.string.explorer_folder_tools))
                    }
                    ExplorerLayoutButton(gridView, !model.mutating) {
                        focusedUri?.let { returnEntries[parent] = it }
                        updateSettings { preferences.toggleGrid() }
                    }
                    IconButton(
                        enabled = !model.mutating,
                        modifier = Modifier.focusRequester(detailsToggleFocus),
                        onClick = { if (showDetailsPanel) closeFolderDetails() else showDetailsPanel = true }
                    ) {
                        ExplorerIcon(R.drawable.symbol_info, description = stringResource(R.string.properties_title))
                    }
                }

                if (showFolderTools) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating,
                            onClick = { updateSettings { preferences.nextSort() } },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_sort) }
                        ) {
                            Text(sortLabels[sortIndex])
                        }
                        ExplorerOption(
                            selected = showHidden,
                            enabled = !model.mutating,
                            onClick = { updateSettings { preferences.toggleShowHidden() } },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_visibility) }
                        ) {
                            Text(stringResource(R.string.explorer_show_hidden))
                        }
                        if (canCreateChildren) {
                            ExplorerOption(
                                selected = false,
                                enabled = !model.mutating && !model.busy,
                                onClick = { showNewFolderDialog = true },
                                leadingIcon = { ExplorerIcon(R.drawable.symbol_create_new_folder) }
                            ) {
                                Text(stringResource(R.string.explorer_new_folder))
                            }
                        }
                        ExplorerOption(
                            selected = model.multi,
                            enabled = !model.mutating && !model.busy,
                            onClick = {
                                model.multi = !model.multi
                                model.marked = emptySet()
                            },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_checklist) }
                        ) {
                            Text(stringResource(if (model.multi) R.string.explorer_cancel_selection else R.string.explorer_select_multiple))
                        }
                        ExplorerOption(
                            selected = isFavorite,
                            enabled = !model.mutating,
                            onClick = { updateSettings { preferences.toggleFavorite(parent.toString()) } },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_star) }
                        ) {
                            Text(stringResource(R.string.explorer_favorites))
                        }
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating && !model.busy,
                            onClick = { model.scanOpen = true },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_cleaning_services) }
                        ) {
                            Text(stringResource(R.string.explorer_analyze_folder))
                        }
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating,
                            onClick = { model.error = null; model.revision++ },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_refresh) }
                        ) {
                            Text(stringResource(R.string.explorer_refresh))
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExplorerOption(
                            selected = category == null,
                            enabled = !model.mutating,
                            onClick = { category = null }
                        ) { Text(stringResource(R.string.explorer_filter_all)) }
                        listOf(FileCategory.VIDEO, FileCategory.AUDIO, FileCategory.IMAGE, FileCategory.DOCUMENT, FileCategory.ZIP, FileCategory.APK).forEach { filter ->
                            ExplorerOption(
                                selected = category == filter,
                                enabled = !model.mutating,
                                onClick = { category = if (category == filter) null else filter },
                                leadingIcon = { ExplorerIcon(filter.icon) }
                            ) {
                                Text(stringResource(filter.label))
                            }
                        }
                    }
                }

                if (category != null || homeSearch.isNotEmpty() || model.search.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        category?.let { active ->
                            ClearFilterButton(stringResource(active.label), active.icon, enabled = !model.mutating) {
                                category = null
                                primaryFocus.requestFocus()
                            }
                        }
                        if (homeSearch.isNotEmpty()) {
                            ClearFilterButton(homeSearch, R.drawable.symbol_search, enabled = !model.mutating) {
                                homeSearch = ""
                                primaryFocus.requestFocus()
                            }
                        }
                        if (model.search.isNotEmpty()) {
                            ClearFilterButton(model.search, R.drawable.symbol_search, enabled = !model.mutating) {
                                model.search = ""
                                primaryFocus.requestFocus()
                            }
                        }
                    }
                }

                if (openingExternalFile) Text(stringResource(R.string.explorer_exporting))
                model.error?.let { Text(it, color = colors.error) }
                if (readOnlyVolume || folderAccess == StorageAccessState.READ_ONLY) {
                    Text(stringResource(R.string.explorer_storage_read_only), color = colors.onSurfaceVariant)
                }
                if (model.busy) Text(stringResource(R.string.explorer_reading_storage), color = colors.onSurfaceVariant)
                if (model.mutating) Text(stringResource(R.string.explorer_working), color = colors.primary)

                val pending = model.clipboard
                if (pending != null) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val namesSummary = pending.first.joinToString(limit = 2) { it.name }
                        Text(
                            stringResource(
                                if (pending.second) R.string.explorer_clipboard_move_prefix else R.string.explorer_clipboard_copy_prefix,
                                namesSummary
                            ),
                            color = colors.primary,
                            style = MaterialTheme.typography.titleSmall
                        )
                        VireoButton(
                            text = stringResource(R.string.explorer_action_paste_here),
                            icon = R.drawable.symbol_content_paste,
                            enabled = canCreateChildren && !model.mutating && !model.busy,
                            onClick = { model.paste(parent) }
                        )
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating,
                            onClick = {
                                model.conflictPolicy = ConflictPolicy.entries[(model.conflictPolicy.ordinal + 1) % ConflictPolicy.entries.size]
                            }
                        ) { Text(model.conflictPolicy.label) }
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating,
                            onClick = { model.clipboard = null }
                        ) { Text(stringResource(R.string.explorer_action_clear)) }
                    }
                }

                if (model.transferJob != null) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val progress by model.progress.collectAsStateWithLifecycle()
                        Text(transferProgressLabel(progress), color = colors.primary)
                        ExplorerOption(selected = false, onClick = { model.transferJob?.cancel() }) {
                            Text(stringResource(R.string.explorer_cancel))
                        }
                    }
                }

                if (model.multi) {
                    val batch = remember(folderEntries, model.marked) {
                        folderEntries.filter { it.uri in model.marked }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.explorer_selected_count, batch.size),
                            color = colors.primary,
                            style = MaterialTheme.typography.titleSmall
                        )
                        ExplorerOption(
                            selected = batch.size == visible.size && visible.isNotEmpty(),
                            enabled = !model.mutating && !model.busy && !listingPending,
                            onClick = {
                                model.marked = if (batch.size == visible.size) emptySet() else visible.map { it.uri }.toSet()
                            }
                        ) { Text(stringResource(R.string.explorer_select_all_visible, visible.size)) }
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating && batch.isNotEmpty(),
                            onClick = { model.clipboard = batch to false; model.multi = false; model.marked = emptySet() },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_content_copy) }
                        ) { Text(stringResource(R.string.explorer_action_copy)) }
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating && writable && batch.isNotEmpty() &&
                                batch.all { if (it.directory) it.flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0 else it.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0 },
                            onClick = { model.clipboardParent = parent; model.clipboard = batch to true; model.multi = false; model.marked = emptySet() },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_drive_file_move) }
                        ) { Text(stringResource(R.string.explorer_action_move)) }
                        if (canCreateChildren) {
                            ExplorerOption(
                                selected = false,
                                enabled = !model.mutating && batch.isNotEmpty(),
                                onClick = { createZipBatchDialog = batch },
                                leadingIcon = { ExplorerIcon(R.drawable.symbol_folder_zip) }
                            ) { Text(stringResource(R.string.explorer_action_create_zip)) }
                        }
                        if (writable) {
                            ExplorerOption(
                                selected = false,
                                enabled = !model.mutating && batch.isNotEmpty() &&
                                    batch.all { it.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0 },
                                onClick = { confirmBatchDeleteDialog = batch },
                                leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
                            ) { Text(stringResource(R.string.explorer_action_delete)) }
                        }
                    }
                }

                val itemReady = !model.mutating && !model.busy && !listingPending && !openingExternalFile
                val select: (Entry) -> Unit = { entry ->
                    if (itemReady) {
                        if (model.multi) model.marked = if (entry.uri in model.marked) model.marked - entry.uri else model.marked + entry.uri
                        else openEntry(entry)
                    }
                }
                if (!model.busy && !listingPending && visible.isEmpty() && model.error == null) {
                    Text(
                        when {
                            model.search.isNotEmpty() || homeSearch.isNotEmpty() -> stringResource(R.string.explorer_no_search_results)
                            category != null -> stringResource(R.string.explorer_no_category_files)
                            else -> stringResource(R.string.explorer_empty_folder)
                        },
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }

                val entryFocus = remember { FocusRequester() }
                var restoreFocus by remember(parent, gridView, actionsOpen) { mutableStateOf(true) }
                var restoreEntry by remember(parent, gridView, actionsOpen) { mutableStateOf(returnEntries[parent]) }
                // A requested entry (renamed, created, or a deletion's neighbour) waits until the reloaded listing
                // holds it; it falls back to the first item only when the loaded folder hides it.
                val requestedFocus = model.focusRequest
                val wantedEntry = requestedFocus ?: restoreEntry
                val restoreIndex = remember(visible, wantedEntry, requestedFocus, folderEntries, listingPending) {
                    val found = visible.indexOfFirst { it.uri == wantedEntry }
                    when {
                        found >= 0 -> found
                        requestedFocus != null && (listingPending || folderEntries.none { it.uri == requestedFocus }) -> -1
                        else -> 0
                    }
                }
                val focusTarget = visible.getOrNull(restoreIndex)?.uri
                val canRestore = (restoreFocus || requestedFocus != null) && itemReady && !actionsOpen && focusTarget != null
                LaunchedEffect(parent, canRestore, restoreIndex, gridView) {
                    if (!canRestore) return@LaunchedEffect
                    if (gridView) {
                        if (gridState.layoutInfo.visibleItemsInfo.none { it.index == restoreIndex }) gridState.scrollToItem(restoreIndex)
                    } else if (listState.layoutInfo.visibleItemsInfo.none { it.index == restoreIndex }) {
                        listState.scrollToItem(restoreIndex)
                    }
                }
                val contentModifier = Modifier.weight(1f).focusRestorer().explorerPaging(
                    gridView, gridState, listState, visible.size,
                    focusedIndex = { visible.indexOfFirst { it.uri == focusedUri } }
                ) { index ->
                    if (itemReady) {
                        restoreEntry = visible[index].uri
                        restoreFocus = true
                    }
                }
                val renderEntry: @Composable (Entry) -> Unit = { entry ->
                    val restoring = entry.uri == focusTarget
                    if (restoring && canRestore) {
                        LaunchedEffect(entry.uri) {
                            if (entryFocus.requestFocus()) {
                                restoreFocus = false
                                returnEntries.remove(parent)
                                model.focusRequest = null
                            }
                        }
                    }
                    val action = if (model.multi) null else ({
                        if (itemReady) {
                            returnEntries[parent] = entry.uri
                            model.selected = entry
                        }
                    })
                    FolderEntry(
                        entry = entry,
                        grid = gridView,
                        selected = model.multi && entry.uri in model.marked,
                        enabled = !model.mutating,
                        onClick = { select(entry) },
                        onLongClick = action,
                        modifier = Modifier.fillMaxWidth().onFocusChanged {
                            if (it.hasFocus) focusedUri = entry.uri
                        }.then(
                            if (restoring) Modifier.focusRequester(entryFocus) else Modifier
                        )
                    )
                }
                val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                if (gridView) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(ExplorerGridWidth),
                        modifier = contentModifier,
                        contentPadding = padding,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(visible, key = { it.uri.toString() }, contentType = { if (it.directory) "folder" else "file" }) { renderEntry(it) }
                    }
                } else {
                    LazyColumn(
                        contentModifier,
                        state = listState,
                        contentPadding = padding,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(visible, key = { it.uri.toString() }, contentType = { if (it.directory) "folder" else "file" }) { renderEntry(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClearFilterButton(label: String, icon: Int, enabled: Boolean, onClear: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val restingBorder = Border(BorderStroke(1.dp, colors.primary), shape = VireoPillShape)
    val focusBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoPillShape)
    Surface(
        selected = true,
        enabled = enabled,
        onClick = onClear,
        shape = SelectableSurfaceDefaults.shape(VireoPillShape),
        colors = SelectableSurfaceDefaults.colors(
            containerColor = colors.surface,
            contentColor = colors.onSurface,
            selectedContainerColor = colors.primaryContainer,
            selectedContentColor = colors.onPrimaryContainer,
            focusedContainerColor = colors.surfaceVariant,
            focusedContentColor = colors.onSurface,
            focusedSelectedContainerColor = colors.primaryContainer,
            focusedSelectedContentColor = colors.onPrimaryContainer
        ),
        scale = SelectableSurfaceDefaults.scale(focusedScale = 1.02f, focusedSelectedScale = 1.02f),
        border = SelectableSurfaceDefaults.border(
            border = restingBorder,
            selectedBorder = restingBorder,
            focusedBorder = focusBorder,
            focusedSelectedBorder = focusBorder
        )
    ) {
        Row(
            Modifier.heightIn(min = 42.dp).padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                Surface(
                    shape = VireoPillShape,
                    colors = SurfaceDefaults.colors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    ),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(icon),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.onPrimary
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.explorer_clear_filter, label),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge
            )
            Icon(
                painterResource(R.drawable.symbol_close),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = colors.primary
            )
        }
    }
}
