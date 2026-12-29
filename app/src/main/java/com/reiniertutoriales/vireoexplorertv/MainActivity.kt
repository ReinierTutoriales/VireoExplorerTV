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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
    private val updateModel by lazy { ViewModelProvider(this)[UpdateModel::class.java] }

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
        var page by rememberSaveable {
            mutableStateOf(if (updateModel.hasGrantedRequest()) ExplorerPage.SUPPORT else ExplorerPage.HOME)
        }
        // Support opened from Settings goes back there, to the row that opened it.
        var supportFromSettings by rememberSaveable { mutableStateOf(false) }
        var returnToAbout by rememberSaveable { mutableStateOf(false) }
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
        val dialogs = remember { FolderDialogState() }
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
            if (onRemovedUsb(dialogs.properties?.uri)) dialogs.properties = null
            if (onRemovedUsb(dialogs.browseZip?.uri)) dialogs.browseZip = null
            if (onRemovedUsb(installApkConsentDialog?.uri)) installApkConsentDialog = null
            if (onRemovedUsb(apkAwaitingSettings?.uri)) apkAwaitingSettings = null

            if (lostFolder) {
                model.transferJob?.cancel()
                externalOpenJob?.cancel()
                dialogs.closeFolderActions()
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
            supportFromSettings = false
            returnToAbout = false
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
                storage = storage,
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
                isZip -> dialogs.browseZip = entry
                else -> openExternally(entry, isApk)
            }
        }

        dialogs.properties?.let { propEntry ->
            PropertiesDialog(
                entry = propEntry,
                storage = storage,
                onDismiss = { dialogs.properties = null }
            )
        }

        dialogs.browseZip?.let { zipEntry ->
            ZipBrowserDialog(
                entry = zipEntry,
                storage = storage,
                canExtract = canCreateChildren,
                onExtract = { dialogs.extractZip = zipEntry },
                onDismiss = { dialogs.browseZip = null }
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
                when {
                    openingExternalFile -> externalOpenJob?.cancel()
                    page == ExplorerPage.SUPPORT && supportFromSettings -> {
                        navigate(ExplorerPage.SETTINGS)
                        returnToAbout = true
                    }
                    else -> navigate(ExplorerPage.HOME)
                }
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

            val resumeClearedMsg = stringResource(R.string.settings_resume_cleared)
            val internalLabel = stringResource(R.string.explorer_internal)
            val homeDrives = buildList {
                val internalDetail = internalCapacity?.takeIf { it.first > 0L }?.let { (total, free) ->
                    stringResource(
                        R.string.usb_space,
                        Formatter.formatFileSize(this@MainActivity, free),
                        Formatter.formatFileSize(this@MainActivity, total)
                    )
                }
                val internalFraction = internalCapacity?.takeIf { it.first > 0L }?.let { (total, free) ->
                    ((total - free).coerceAtLeast(0L).toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                }
                add(HomeDrive(
                    key = "internal",
                    label = internalLabel,
                    detail = internalDetail ?: stringResource(R.string.explorer_internal_subtitle),
                    fraction = internalFraction,
                    icon = R.drawable.symbol_hard_drive,
                    tone = VireoInternalTone
                ) {
                    if (!openInternalStorageDirectly()) {
                        navigate(ExplorerPage.FILES)
                        folderPickerNotice = getString(R.string.explorer_choose_storage_access)
                    }
                })
                if (mountedUsb.isEmpty()) {
                    add(HomeDrive(
                        key = "usb",
                        label = stringResource(R.string.explorer_usb),
                        detail = stringResource(R.string.explorer_usb_subtitle),
                        fraction = null,
                        icon = R.drawable.symbol_usb,
                        tone = VireoUsbTone
                    ) {
                        navigate(ExplorerPage.FILES)
                        usbOnly = true
                        volumeRefresh++
                    })
                } else {
                    mountedUsb.forEach { drive ->
                        val capacity = drive.capacity
                        add(HomeDrive(
                            key = "usb:" + drive.key,
                            label = drive.label,
                            detail = capacity?.let {
                                stringResource(
                                    R.string.usb_space,
                                    Formatter.formatFileSize(this@MainActivity, it.available),
                                    Formatter.formatFileSize(this@MainActivity, it.total)
                                )
                            } ?: stringResource(R.string.explorer_usb_subtitle),
                            fraction = capacity?.takeIf { it.total > 0L }?.let {
                                ((it.total - it.available).coerceAtLeast(0L).toDouble() / it.total.toDouble()).toFloat().coerceIn(0f, 1f)
                            },
                            icon = R.drawable.symbol_usb,
                            tone = VireoUsbTone
                        ) {
                            navigate(ExplorerPage.FILES)
                            usbOnly = true
                            pickFolder(drive)
                        })
                    }
                }
                add(HomeDrive(
                    key = "network",
                    label = stringResource(R.string.explorer_local_network),
                    detail = stringResource(R.string.explorer_local_network_subtitle),
                    fraction = null,
                    icon = R.drawable.symbol_lan,
                    tone = VireoNetworkTone
                ) { navigateFromDrawer(ExplorerPage.NETWORK) })
                add(HomeDrive(
                    key = "folders",
                    label = stringResource(R.string.explorer_folders),
                    detail = stringResource(R.string.explorer_folders_subtitle),
                    fraction = null,
                    icon = R.drawable.symbol_folder_filled,
                    tone = VireoFolderTone
                ) { navigate(ExplorerPage.FILES) })
            }
            val primaryPath = remember { primaryDirectStorageDir()?.absolutePath }
            val homeFolders = remember(settings.favorites, settings.recent, internalLabel, primaryPath) {
                val saved = settings.favorites.map { it to true } +
                    settings.recent.filterNot { it in settings.favorites }.map { it to false }
                saved.take(12).mapNotNull { (value, favorite) ->
                    val uri = Uri.parse(value)
                    val location = runCatching {
                        when {
                            uri.scheme == "file" -> uri.path
                            DocumentsContract.isDocumentUri(this@MainActivity, uri) -> DocumentsContract.getDocumentId(uri)
                            DocumentsContract.isTreeUri(uri) -> DocumentsContract.getTreeDocumentId(uri)
                            else -> null
                        }
                    }.getOrNull() ?: return@mapNotNull null
                    val (name, parentLabel) = savedFolderLabel(location, primaryPath, internalLabel)
                    HomeFolder("folder:$value", name, parentLabel, favorite) { openSavedFolder(value) }
                }
            }

            ExplorerHome(
                page = page,
                notice = when {
                    openingExternalFile -> stringResource(R.string.explorer_exporting)
                    usbOnly && mountedUsb.isEmpty() && usbStatus != null ->
                        model.error ?: folderPickerNotice ?: stringResource(usbStatus)
                    else -> model.error ?: folderPickerNotice
                },
                onPage = ::navigateFromDrawer,
                onSearch = { showHomeSearchDialog = true },
                onCategory = { selectedCategory ->
                    navigate(ExplorerPage.FILES)
                    category = selectedCategory
                },
                drives = homeDrives,
                folders = homeFolders,
                resume = resumeEntries,
                onResume = { model.viewing = it },
                enabled = !openingExternalFile,
                searchPage = search?.pageNumber,
                searchHeader = search?.let { searchState ->
                    { ExplorerSearchHeader(searchState, enabled = !openingExternalFile) }
                },
                initialItem = if (returnToAbout) SETTINGS_ABOUT_INDEX else null,
                support = { focus -> SupportScreen(updateModel, focus) }
            ) {
                when (page) {
                    ExplorerPage.FILES -> filesPage(
                        settings = settings,
                        preferences = preferences,
                        colors = colors,
                        restingBorder = restingBorder,
                        focusBorder = focusBorder,
                        usbOnly = usbOnly,
                        openingExternalFile = openingExternalFile,
                        directStorageGranted = directStorageGranted,
                        directStorageWritable = directStorageWritable,
                        volumes = volumes,
                        partitions = partitions,
                        mountedUsb = mountedUsb,
                        offlineVolumes = snapshot?.recent.orEmpty(),
                        devices = devices,
                        authorizedFolders = authorizedFolders,
                        category = category,
                        homeSearch = homeSearch,
                        search = search,
                        updateSettings = ::updateSettings,
                        onRefreshStorage = {
                            folderPickerNotice = null
                            model.error = null
                            refreshFolderGrants()
                            directAccess = readDirectStorageState(directAccess)
                            volumeRefresh++
                        },
                        onRefreshVolumes = { volumeRefresh++ },
                        onStorageSettings = {
                            try { startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
                            catch (_: RuntimeException) {
                                folderPickerNotice = getString(R.string.explorer_storage_settings_unavailable)
                            }
                        },
                        onRequestWriteAccess = { requestDirectStoragePermission(requireWrite = true) },
                        onPickFolder = ::pickFolder,
                        onDirectDevice = { directDevice = it },
                        onOpenRoot = { openRoot(it) },
                        onOpenFolder = ::openSavedFolder,
                        onOpenHit = { openEntry(it.item, it.parents) },
                        onShowFolder = { hit ->
                            val path = hit.parents.map { it.uri to it.name }
                            path.lastOrNull()?.first?.let { returnEntries[it] = hit.item.uri }
                            model.path = path
                        },
                        onClearCategory = { category = null },
                        onClearSearch = { homeSearch = "" }
                    )
                    ExplorerPage.FAVORITES -> favoritesPage(
                        settings, preferences, colors, restingBorder, focusBorder, ::updateSettings, ::openSavedFolder
                    )
                    ExplorerPage.TRANSFERS -> transfersPage(model, smbModel, colors, restingBorder)
                    ExplorerPage.SETTINGS -> settingsPage(
                        settings, preferences, sortLabels, colors, restingBorder, focusBorder, ::updateSettings,
                        onClearResume = {
                            clearAllResumePositions(this@MainActivity)
                            resumeRevision++
                            folderPickerNotice = resumeClearedMsg
                        },
                        onOpenSupport = {
                            navigateFromDrawer(ExplorerPage.SUPPORT)
                            supportFromSettings = page == ExplorerPage.SUPPORT
                        },
                        focusAbout = returnToAbout,
                        onAboutFocused = { returnToAbout = false }
                    )
                    else -> Unit
                }
            }
            return
        }

        FolderScreen(
            model = model,
            parent = parent,
            settings = settings,
            dialogs = dialogs,
            folderAccess = folderAccess,
            readOnlyVolume = readOnlyVolume,
            writable = writable,
            canCreateChildren = canCreateChildren,
            category = category,
            homeSearch = homeSearch,
            openingExternalFile = openingExternalFile,
            listState = listState,
            gridState = gridState,
            returnEntries = returnEntries,
            updateSettings = ::updateSettings,
            openEntry = { openEntry(it) },
            onRequestDelete = { dialogs.delete = listOf(it) },
            onCancelExternalOpen = { externalOpenJob?.cancel() },
            onCategory = { category = it },
            onClearHomeSearch = { homeSearch = "" },
            onNavigate = ::navigateFromDrawer
        )
    }
}
