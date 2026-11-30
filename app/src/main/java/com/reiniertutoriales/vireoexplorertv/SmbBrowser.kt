package com.reiniertutoriales.vireoexplorertv

import android.app.Application
import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.*
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.EnumSet
import java.util.Locale

internal class SmbEndpoint(val host: String, val share: String, val user: String, val domain: String, val password: CharArray)
internal data class SmbEntry(val name: String, val directory: Boolean, val bytes: Long)

private suspend fun <T> withSmbShare(session: SmbShareSession, operation: suspend (DiskShare) -> T): T =
    session.executeSuspend(block = operation)

internal fun formatSmbUriAuthority(host: String): String {
    val clean = host.substringBefore('%')
    return if (':' in clean && !clean.startsWith('[')) "[$clean]" else clean
}

private suspend fun listSmb(session: SmbShareSession, path: String): List<SmbEntry> = session.executeSuspend(retryReadOnly = true) { share ->
    share.list(path).asSequence().filter { it.fileName != "." && it.fileName != ".." }
        .take(5001).map { SmbEntry(it.fileName, it.fileAttributes and 16L != 0L, it.endOfFile) }
        .toList().also { check(it.size <= 5000) { "Directory limit exceeded" } }
        .sortedWith(compareByDescending<SmbEntry> { it.directory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name })
}

private suspend fun downloadSmb(
    session: SmbShareSession,
    path: String,
    expected: Long,
    resolver: android.content.ContentResolver,
    target: android.net.Uri,
    progress: (Long) -> Unit = {}
) = withSmbShare(session) { share ->
    require(expected >= 0)
    val source = share.openFile(
        path,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
        SMB2CreateDisposition.FILE_OPEN,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
    ).use { file ->
        file.inputStream.use { input ->
            checkNotNull(resolver.openOutputStream(target, "w")).use { output -> transferDigest(input, output, expected, progress) }
        }
    }
    val verified = checkNotNull(resolver.openInputStream(target)).use { transferDigest(it, expected = expected) }
    check(source.matches(verified)) { "Destination verification failed" }
}

private suspend fun downloadSmbToLocalDownloads(
    session: SmbShareSession,
    path: String,
    entry: SmbEntry,
    progress: (Long) -> Unit = {}
): String = withSmbShare(session) { share ->
    require(entry.bytes >= 0)
    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    check(downloadsDir.isDirectory || downloadsDir.mkdirs()) { "Downloads folder unavailable" }
    val existing = downloadsDir.list().orEmpty().mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    val targetName = checkNotNull(resolveConflictInSet(entry.name, false, existing, ConflictPolicy.KEEP_BOTH))
    val targetFile = File(downloadsDir, targetName)
    var verified = false
    try {
        val source = share.openFile(
            path,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
        ).use { file ->
            file.inputStream.use { input ->
                FileOutputStream(targetFile, false).use { output ->
                    transferDigest(input, output, entry.bytes, progress)
                }
            }
        }
        val destDigest = FileInputStream(targetFile).use { transferDigest(it, expected = entry.bytes) }
        check(source.matches(destDigest)) { "Destination verification failed" }
        verified = true
        targetName
    } finally {
        if (!verified) targetFile.delete()
    }
}

private suspend fun uploadLocalEntryToSmb(
    session: SmbShareSession,
    folder: List<String>,
    storage: Storage,
    entry: Entry,
    progress: (Long) -> Unit = {}
) = withSmbShare(session) { share ->
    require(!entry.directory && validSmbName(entry.name))
    val path = (folder + entry.name).joinToString("\\")
    val expected = entry.size.takeIf { it >= 0L }
    val original = share.openFile(
        path,
        EnumSet.of(AccessMask.GENERIC_WRITE),
        null,
        EnumSet.noneOf(SMB2ShareAccess::class.java),
        SMB2CreateDisposition.FILE_CREATE,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
    ).use { file ->
        storage.openInput(entry.uri).use { input ->
            file.outputStream.use { output -> transferDigest(input, output, expected, progress) }
        }
    }
    val verified = share.openFile(
        path,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
        SMB2CreateDisposition.FILE_OPEN,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
    ).use { file ->
        file.inputStream.use { transferDigest(it, expected = original.bytes) }
    }
    check(original.matches(verified)) { "Remote verification failed" }
}

private suspend fun uploadSmb(
    session: SmbShareSession,
    folder: List<String>,
    resolver: android.content.ContentResolver,
    source: android.net.Uri,
    progress: (Long) -> Unit = {}
) = withSmbShare(session) { share ->
    val name = checkNotNull(resolver.query(source, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)).use {
        check(it.moveToFirst())
        it.getString(0)
    }
    require(validSmbName(name))
    val path = (folder + name).joinToString("\\")
    val original = share.openFile(
        path,
        EnumSet.of(AccessMask.GENERIC_WRITE),
        null,
        EnumSet.noneOf(SMB2ShareAccess::class.java),
        SMB2CreateDisposition.FILE_CREATE,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
    ).use { file ->
        checkNotNull(resolver.openInputStream(source)).use { input ->
            file.outputStream.use { output -> transferDigest(input, output, progress = progress) }
        }
    }
    val verified = share.openFile(
        path,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
        SMB2CreateDisposition.FILE_OPEN,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
    ).use { file ->
        file.inputStream.use { transferDigest(it, expected = original.bytes) }
    }
    check(original.matches(verified)) { "Remote verification failed" }
}

internal fun validSmbName(name: String): Boolean =
    validName(name) && name.none { it in ":*?\"<>|" || it.code < 32 } &&
        !name.endsWith('.') && !name.endsWith(' ')

private suspend fun createSmbFolder(session: SmbShareSession, folder: List<String>, name: String) = withSmbShare(session) { share ->
    require(validSmbName(name))
    share.mkdir((folder + name).joinToString("\\"))
}

private suspend fun renameSmbEntry(session: SmbShareSession, folder: List<String>, entry: SmbEntry, name: String) = withSmbShare(session) { share ->
    require(validSmbName(name) && validSmbName(entry.name))
    val source = (folder + entry.name).joinToString("\\")
    val target = (folder + name).joinToString("\\")
    require(!source.equals(target, ignoreCase = true))
    val options = if (entry.directory) SMB2CreateOptions.FILE_DIRECTORY_FILE else SMB2CreateOptions.FILE_NON_DIRECTORY_FILE
    if (entry.directory) {
        share.openDirectory(
            source,
            EnumSet.of(AccessMask.DELETE),
            null,
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(options)
        ).use { it.rename(target, false) }
    } else {
        share.openFile(
            source,
            EnumSet.of(AccessMask.DELETE),
            null,
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(options)
        ).use { it.rename(target, false) }
    }
}

private suspend fun deleteSmbEntry(session: SmbShareSession, folder: List<String>, entry: SmbEntry) = withSmbShare(session) { share ->
    require(validSmbName(entry.name))
    val parent = folder.joinToString("\\")
    val current = share.list(parent).singleOrNull { it.fileName == entry.name }
        ?: error("Remote item no longer exists")
    check((current.fileAttributes and 16L != 0L) == entry.directory)
    check(entry.directory || current.endOfFile == entry.bytes) { "Remote file changed" }
    val target = (folder + entry.name).joinToString("\\")
    if (entry.directory) {
        check(share.list(target).none { it.fileName != "." && it.fileName != ".." }) { "Directory is not empty" }
        share.rmdir(target, false)
    } else {
        share.rm(target)
    }
}

internal class SmbModel(application: Application) : AndroidViewModel(application) {
    var endpoint by mutableStateOf<SmbEndpoint?>(null)
        private set
    var session by mutableStateOf<SmbShareSession?>(null)
        private set
    var path by mutableStateOf<List<String>>(emptyList())
    var entries by mutableStateOf<List<SmbEntry>>(emptyList())
    var error by mutableStateOf<String?>(null)
    var status by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var refresh by mutableIntStateOf(0)
    var search by mutableStateOf("")
    var transferJob by mutableStateOf<Job?>(null)
    private val mutableProgress = MutableStateFlow(0L)
    val progress = mutableProgress.asStateFlow()

    val credentials = SmbCredentials(application)
    var savedShares by mutableStateOf<List<SavedSmbSummary>>(emptyList())
        private set

    fun refreshSavedShares() {
        viewModelScope.launch {
            savedShares = credentials.listSaved()
        }
    }

    fun connect(newEndpoint: SmbEndpoint) {
        disconnect()
        endpoint = newEndpoint
        session = SmbShareSession(newEndpoint)
        path = emptyList()
        search = ""
        error = null
        status = null
    }

    fun disconnect() {
        transferJob?.cancel()
        transferJob = null
        session?.closeAsync()
        session = null
        endpoint?.password?.fill('\u0000')
        endpoint = null
        path = emptyList()
        entries = emptyList()
        search = ""
        error = null
    }

    fun reportProgress(bytes: Long) {
        mutableProgress.value = bytes
    }

    override fun onCleared() {
        disconnect()
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun SmbBrowser(
    smbModel: SmbModel,
    explorerModel: ExplorerModel,
    settings: ExplorerSettings,
    onToggleGrid: () -> Unit,
    onNextSort: () -> Unit,
    onNavigate: (ExplorerPage) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = smbModel.viewModelScope
    var credentialBusy by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var services by remember { mutableStateOf<List<SmbService>>(emptyList()) }
    var discoveredHost by remember { mutableStateOf("") }
    var resolving by remember { mutableStateOf(false) }

    var showConnectDialog by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var newFolderDialog by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<SmbEntry?>(null) }
    var renameTarget by remember { mutableStateOf<SmbEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<SmbEntry?>(null) }

    var pendingLanAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val lanPermissionDeniedMsg = stringResource(R.string.smb_lan_permission_denied)
    val lanPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val next = pendingLanAction
        pendingLanAction = null
        if (granted) next?.invoke() else smbModel.status = lanPermissionDeniedMsg
    }

    fun withLanPermission(action: () -> Unit) {
        if (hasLocalNetworkAccess(context)) {
            action()
        } else if (Build.VERSION.SDK_INT >= 37) {
            pendingLanAction = action
            lanPermissionLauncher.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            action()
        }
    }

    LaunchedEffect(Unit) { smbModel.refreshSavedShares() }

    LaunchedEffect(discovering) {
        if (discovering) {
            services = emptyList()
            smbModel.status = null
            try {
                withTimeoutOrNull(15000) { discoverSmb(context).collect { services = it } }
                if (services.isEmpty()) smbModel.status = "No SMB servers found automatically. Use Manual SMB connection."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                smbModel.status = "Unable to discover SMB servers"
            } finally {
                discovering = false
            }
        }
    }

    var pending by remember { mutableStateOf<Pair<String, SmbEntry>?>(null) }
    var playback by remember { mutableStateOf<Pair<String, SmbEntry>?>(null) }
    var imageViewing by remember { mutableStateOf<Pair<String, SmbEntry>?>(null) }
    var textViewing by remember { mutableStateOf<Pair<String, SmbEntry>?>(null) }
    val server = smbModel.endpoint
    val activeSession = smbModel.session
    val path = smbModel.path
    val entries = smbModel.entries
    val loading = smbModel.loading
    val transfer = smbModel.transferJob
    val primaryFocus = remember { FocusRequester() }
    val returnFocus = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    var returnName by remember { mutableStateOf<String?>(null) }

    val visibleEntries = remember(entries, smbModel.search, settings.sort, settings.showHidden) {
        filterAndSortItems(
            items = entries,
            directoryOf = SmbEntry::directory,
            nameOf = SmbEntry::name,
            mimeOf = { mediaMime(it.name) },
            sizeOf = SmbEntry::bytes,
            category = null,
            homeSearch = "",
            folderSearch = smbModel.search,
            sortIndex = settings.sort,
            showHidden = settings.showHidden,
            alreadyDefaultSorted = true
        )
    }

    val destination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val request = pending
        pending = null
        if (uri != null && request != null && activeSession != null) {
            smbModel.reportProgress(0L)
            smbModel.transferJob = scope.launch {
                try {
                    downloadSmb(activeSession, request.first, request.second.bytes, context.contentResolver, uri, smbModel::reportProgress)
                    smbModel.status = "Download completed and verified (SHA-256)"
                } catch (e: CancellationException) {
                    smbModel.status = "Download cancelled; destination may contain partial data"
                    throw e
                } catch (_: Exception) {
                    smbModel.status = "Download failed; destination may contain partial data"
                } finally {
                    smbModel.transferJob = null
                }
            }
        }
    }

    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && activeSession != null && smbModel.transferJob == null) {
            val folder = path.toList()
            smbModel.reportProgress(0L)
            smbModel.transferJob = scope.launch {
                try {
                    uploadSmb(activeSession, folder, context.contentResolver, uri, smbModel::reportProgress)
                    smbModel.status = "Upload completed and verified (SHA-256)"
                } catch (e: CancellationException) {
                    smbModel.status = "Upload cancelled; a partial remote file may remain"
                    throw e
                } catch (_: Exception) {
                    smbModel.status = "Upload failed (existing file, access or connection)"
                } finally {
                    smbModel.transferJob = null
                    smbModel.refresh++
                }
            }
        }
    }

    fun back() {
        if (smbModel.transferJob != null) return
        when {
            path.isNotEmpty() -> { returnName = null; smbModel.path = path.dropLast(1) }
            server != null -> { smbModel.disconnect(); smbModel.status = null }
            else -> onClose()
        }
    }
    BackHandler { back() }

    LaunchedEffect(activeSession, path, smbModel.refresh) {
        smbModel.entries = emptyList()
        smbModel.error = null
        if (activeSession != null) {
            smbModel.loading = true
            try {
                smbModel.entries = listSmb(activeSession, path.joinToString("\\"))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                smbModel.error = "SMB connection or access failed"
            } finally {
                smbModel.loading = false
            }
        }
    }

    fun remoteUri(host: String, share: String, remotePath: String) =
        android.net.Uri.Builder().scheme("smb").encodedAuthority(formatSmbUriAuthority(host)).appendPath(share).appendPath(remotePath).build()

    val media = playback
    if (media != null && server != null && activeSession != null) {
        val remotePlayableSiblings = remember(server, visibleEntries, path) {
            visibleEntries.filter { item ->
                !item.directory && validSmbName(item.name) &&
                    mediaMime(item.name).let { it.startsWith("video/") || it.startsWith("audio/") }
            }.map { item ->
                val rPath = (path + item.name).joinToString("\\")
                Entry(remoteUri(server.host, server.share, rPath), item.name, mediaMime(item.name), item.bytes, 0) to rPath
            }
        }
        val remoteSubtitleEntries = remember(server, entries, path) {
            entries.filter { !it.directory && subtitleMimeForName(it.name) != null && validSmbName(it.name) }.map { item ->
                val rPath = (path + item.name).joinToString("\\")
                Entry(remoteUri(server.host, server.share, rPath), item.name, subtitleMimeForName(item.name)!!, item.bytes, 0) to rPath
            }
        }
        val uri = remoteUri(server.host, server.share, media.first)
        val mime = mediaMime(media.second.name)
        val factory = remember(activeSession, uri, media.first, remotePlayableSiblings, remoteSubtitleEntries) {
            val allowed = buildMap {
                put(uri, media.first)
                for ((e, rPath) in remotePlayableSiblings) put(e.uri, rPath)
                for ((e, rPath) in remoteSubtitleEntries) put(e.uri, rPath)
            }
            androidx.media3.datasource.DefaultDataSource.Factory(
                context,
                androidx.media3.datasource.DataSource.Factory { SmbDataSource(activeSession, allowed) }
            )
        }
        MediaViewer(
            entry = Entry(uri, media.second.name, mime, media.second.bytes, 0),
            sourceFactory = factory,
            sidecars = remoteSubtitleEntries.map { it.first },
            siblings = remotePlayableSiblings.map { it.first },
            defaultCaptionSize = settings.captionSize,
            onClose = { returnName = media.second.name; playback = null }
        )
        return
    }

    val imageTarget = imageViewing
    if (imageTarget != null && server != null && activeSession != null) {
        val imageSiblings = remember(server, visibleEntries, path) {
            visibleEntries.filter { !it.directory && mediaMime(it.name).startsWith("image/") && validSmbName(it.name) }
                .map { item ->
                    val remotePath = (path + item.name).joinToString("\\")
                    val uri = remoteUri(server.host, server.share, remotePath)
                    Entry(uri, item.name, mediaMime(item.name), item.bytes, 0) to remotePath
                }
        }
        val siblings = remember(imageSiblings) { imageSiblings.map { it.first } }
        val targetUri = remoteUri(server.host, server.share, imageTarget.first)
        val targetEntry = Entry(targetUri, imageTarget.second.name, mediaMime(imageTarget.second.name), imageTarget.second.bytes, 0)
        val imagePaths = remember(imageSiblings, targetUri, imageTarget.first) {
            imageSiblings.associate { it.first.uri to it.second } + (targetUri to imageTarget.first)
        }
        ImageViewer(
            entry = targetEntry,
            resolver = null,
            siblings = siblings,
            slideshowSeconds = settings.slideshowSeconds,
            openStream = { item ->
                androidx.media3.datasource.DataSourceInputStream(
                    SmbDataSource(activeSession, imagePaths),
                    androidx.media3.datasource.DataSpec(item.uri)
                )
            },
            onClose = { returnName = imageTarget.second.name; imageViewing = null }
        )
        return
    }

    val textTarget = textViewing
    if (textTarget != null && server != null && activeSession != null) {
        val targetUri = remoteUri(server.host, server.share, textTarget.first)
        val targetEntry = Entry(targetUri, textTarget.second.name, inferFileMime(textTarget.second.name), textTarget.second.bytes, 0)
        TextViewer(
            entry = targetEntry,
            openStream = {
                androidx.media3.datasource.DataSourceInputStream(
                    SmbDataSource(activeSession, mapOf(targetUri to textTarget.first)),
                    androidx.media3.datasource.DataSpec(targetUri)
                )
            },
            onClose = { returnName = textTarget.second.name; textViewing = null }
        )
        return
    }

    if (showConnectDialog) {
        SmbConnectDialog(
            initialHost = discoveredHost,
            onConnect = { newEndpoint ->
                showConnectDialog = false
                withLanPermission {
                    returnName = null
                    discovering = false
                    smbModel.connect(newEndpoint)
                }
            },
            onDismiss = { showConnectDialog = false }
        )
    }

    if (showSearchDialog) {
        TvInputDialog(
            title = stringResource(R.string.explorer_search),
            label = stringResource(R.string.explorer_search),
            initial = smbModel.search,
            confirmLabel = stringResource(R.string.explorer_ok),
            onConfirm = { smbModel.search = it.trim() },
            onDismiss = { showSearchDialog = false }
        )
    }

    val invalidSmbMsg = stringResource(R.string.smb_invalid_name)
    if (newFolderDialog && activeSession != null) {
        val folder = path.toList()
        TvInputDialog(
            title = stringResource(R.string.explorer_new_folder),
            label = stringResource(R.string.explorer_folder_name_label),
            initial = "",
            confirmLabel = stringResource(R.string.explorer_ok),
            validate = { if (!validSmbName(it)) invalidSmbMsg else null },
            onConfirm = { name ->
                smbModel.transferJob = scope.launch {
                    try { createSmbFolder(activeSession, folder, name); smbModel.status = "Folder created" }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { smbModel.status = "Operation failed: name conflict, access or connection" }
                    finally { smbModel.transferJob = null; smbModel.refresh++ }
                }
            },
            onDismiss = { newFolderDialog = false }
        )
    }

    val savedToDownloadsTemplate = stringResource(R.string.smb_saved_to_downloads)
    fun saveDirectToDownloads(remotePath: String, entry: SmbEntry) {
        val sess = activeSession ?: return
        smbModel.reportProgress(0L)
        smbModel.transferJob = scope.launch {
            try {
                val savedName = downloadSmbToLocalDownloads(sess, remotePath, entry, smbModel::reportProgress)
                smbModel.status = String.format(savedToDownloadsTemplate, savedName)
                explorerModel.revision++
            } catch (e: CancellationException) {
                smbModel.status = "Download cancelled"
                throw e
            } catch (_: Exception) {
                smbModel.status = "Could not save to Downloads"
            } finally {
                smbModel.transferJob = null
            }
        }
    }

    val selectedSmbItem = actionTarget
    if (selectedSmbItem != null && server != null) {
        val actionFocus = remember { FocusRequester() }
        val remotePath = (path + selectedSmbItem.name).joinToString("\\")
        val mime = mediaMime(selectedSmbItem.name)
        val playable = !selectedSmbItem.directory && (mime.startsWith("video/") || mime.startsWith("audio/"))
        val viewableImage = !selectedSmbItem.directory && mime.startsWith("image/")
        val viewableText = !selectedSmbItem.directory && isTextViewable(selectedSmbItem.name)
        val canDownload = !selectedSmbItem.directory && !loading && transfer == null && pending == null && selectedSmbItem.bytes >= 0
        val directWritable = hasDirectStorageWriteAccess(context)
        LaunchedEffect(selectedSmbItem.name) { actionFocus.requestFocus() }
        Dialog(onDismissRequest = { actionTarget = null }) {
            Surface(
                shape = VireoCardShape,
                colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                border = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
            ) {
                Column(
                    modifier = Modifier.widthIn(min = 400.dp, max = 560.dp).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(selectedSmbItem.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!selectedSmbItem.directory && selectedSmbItem.bytes >= 0) {
                        Text(Formatter.formatFileSize(context, selectedSmbItem.bytes), color = colors.onSurfaceVariant)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            modifier = Modifier.focusRequester(actionFocus),
                            onClick = { actionTarget = null }
                        ) { Text(stringResource(R.string.explorer_back)) }
                        if (selectedSmbItem.directory || playable || viewableImage || viewableText) {
                            Button(onClick = {
                                actionTarget = null
                                when {
                                    selectedSmbItem.directory -> smbModel.path = path + selectedSmbItem.name
                                    playable -> playback = remotePath to selectedSmbItem
                                    viewableImage -> imageViewing = remotePath to selectedSmbItem
                                    viewableText -> textViewing = remotePath to selectedSmbItem
                                }
                            }) { Text(stringResource(R.string.explorer_action_open)) }
                        }
                        if (!selectedSmbItem.directory && directWritable) {
                            VireoButton(
                                text = stringResource(R.string.smb_copy_to_clipboard),
                                icon = R.drawable.symbol_download,
                                enabled = canDownload,
                                onClick = {
                                    actionTarget = null
                                    saveDirectToDownloads(remotePath, selectedSmbItem)
                                }
                            )
                        }
                        if (!selectedSmbItem.directory) {
                            VireoOutlinedButton(
                                text = stringResource(R.string.smb_download),
                                icon = R.drawable.symbol_download,
                                enabled = canDownload,
                                onClick = {
                                    actionTarget = null
                                    pending = remotePath to selectedSmbItem
                                    try { destination.launch(selectedSmbItem.name) }
                                    catch (_: Exception) {
                                        pending = null
                                        if (directWritable) saveDirectToDownloads(remotePath, selectedSmbItem)
                                        else smbModel.status = "System destination picker unavailable"
                                    }
                                }
                            )
                        }
                        VireoOutlinedButton(
                            text = stringResource(R.string.explorer_action_rename),
                            icon = R.drawable.symbol_edit,
                            enabled = transfer == null && !loading,
                            onClick = { actionTarget = null; renameTarget = selectedSmbItem }
                        )
                        VireoOutlinedButton(
                            text = stringResource(R.string.explorer_action_delete),
                            icon = R.drawable.symbol_delete,
                            enabled = transfer == null && !loading,
                            onClick = { actionTarget = null; deleteTarget = selectedSmbItem }
                        )
                    }
                }
            }
        }
    }

    val renaming = renameTarget
    if (renaming != null && activeSession != null) {
        val folder = path.toList()
        TvInputDialog(
            title = stringResource(R.string.explorer_action_rename),
            label = stringResource(R.string.explorer_new_name_label),
            initial = renaming.name,
            confirmLabel = stringResource(R.string.explorer_ok),
            validate = { if (!validSmbName(it)) invalidSmbMsg else null },
            onConfirm = { name ->
                smbModel.transferJob = scope.launch {
                    try { renameSmbEntry(activeSession, folder, renaming, name); smbModel.status = "Renamed" }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { smbModel.status = "Operation failed: name conflict, access or connection" }
                    finally { smbModel.transferJob = null; smbModel.refresh++ }
                }
            },
            onDismiss = { renameTarget = null }
        )
    }

    val deleting = deleteTarget
    if (deleting != null && activeSession != null) {
        val folder = path.toList()
        TvConfirmDialog(
            title = stringResource(R.string.smb_confirm_delete_title),
            message = deleting.name + if (deleting.directory) "\nOnly empty folders can be deleted." else "\nThis cannot be undone.",
            confirmLabel = stringResource(R.string.explorer_action_delete),
            onConfirm = {
                smbModel.transferJob = scope.launch {
                    try {
                        deleteSmbEntry(activeSession, folder, deleting)
                        smbModel.status = "Remote item deleted"
                        primaryFocus.requestFocus()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        smbModel.status = "Delete failed: item changed, folder not empty, access or connection"
                    } finally {
                        smbModel.transferJob = null
                        smbModel.refresh++
                    }
                }
            },
            onDismiss = { deleteTarget = null }
        )
    }

    val restingBorder = Border(BorderStroke(1.dp, colors.borderVariant), shape = VireoCardShape)
    val focusBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
    val sortLabels = listOf(
        stringResource(R.string.explorer_sort_name_ascending),
        stringResource(R.string.explorer_sort_name_descending),
        stringResource(R.string.explorer_sort_largest),
        stringResource(R.string.explorer_sort_smallest)
    )

    LaunchedEffect(server, path, visibleEntries, returnName, loading, transfer, settings.grid) {
        if (server == null) {
            returnName = null
            primaryFocus.requestFocus()
        } else if (!loading && transfer == null) {
            val index = visibleEntries.indexOfFirst { it.name == returnName }
            if (index >= 0) {
                if (settings.grid) gridState.scrollToItem(index) else listState.scrollToItem(index)
            } else {
                returnName = null
                primaryFocus.requestFocus()
            }
        }
    }

    ExplorerNavigation(
        page = ExplorerPage.NETWORK,
        enabled = transfer == null,
        onNavigate = { dest ->
            if (dest != ExplorerPage.NETWORK) {
                onClose()
                onNavigate(dest)
            }
        }
    ) {
        Column(
            Modifier.fillMaxSize().padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VireoOutlinedButton(
                    text = if (server != null && path.isEmpty()) stringResource(R.string.smb_disconnect) else stringResource(R.string.explorer_back),
                    icon = R.drawable.symbol_arrow_back,
                    modifier = if (server != null) Modifier.focusRequester(primaryFocus) else Modifier,
                    enabled = transfer == null,
                    onClick = ::back
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        server?.let { path.lastOrNull() ?: "${it.host} / ${it.share}" }
                            ?: stringResource(R.string.smb_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        server?.let { (listOf(it.host, it.share) + path).joinToString(" / ") }
                            ?: stringResource(R.string.smb_subtitle_disconnected),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (server != null) {
                    IconButton(enabled = !loading, onClick = { showSearchDialog = true }) {
                        ExplorerIcon(R.drawable.symbol_search, description = stringResource(R.string.explorer_search))
                    }
                } else if (smbModel.savedShares.isNotEmpty()) {
                    ExplorerOption(
                        selected = false,
                        enabled = !credentialBusy && transfer == null,
                        onClick = {
                            credentialBusy = true
                            scope.launch {
                                try {
                                    smbModel.credentials.forget()
                                    smbModel.refreshSavedShares()
                                    smbModel.status = "Saved connections removed"
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { smbModel.status = "Could not remove saved connections" }
                                finally { credentialBusy = false }
                            }
                        }
                    ) {
                        Text(stringResource(R.string.smb_forget))
                    }
                }
            }

            if (server != null && activeSession != null) {
                val localClipboardFiles = explorerModel.clipboard?.first?.filter { !it.directory }.orEmpty()
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (localClipboardFiles.isNotEmpty()) {
                        ExplorerOption(
                            selected = true,
                            enabled = !loading && transfer == null,
                            onClick = {
                                val folder = path.toList()
                                smbModel.reportProgress(0L)
                                smbModel.transferJob = scope.launch {
                                    try {
                                        var uploaded = 0
                                        for (item in localClipboardFiles) {
                                            smbModel.reportProgress(0L)
                                            uploadLocalEntryToSmb(activeSession, folder, explorerModel.storage, item, smbModel::reportProgress)
                                            uploaded++
                                        }
                                        explorerModel.clipboard = null
                                        smbModel.status = "Uploaded $uploaded file(s) and verified (SHA-256)"
                                    } catch (e: CancellationException) {
                                        smbModel.status = "Upload cancelled"
                                        throw e
                                    } catch (_: Exception) {
                                        smbModel.status = "Upload failed (existing file, access or connection)"
                                    } finally {
                                        smbModel.transferJob = null
                                        smbModel.refresh++
                                    }
                                }
                            },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_content_paste) }
                        ) {
                            Text(stringResource(R.string.smb_paste_local, localClipboardFiles.size))
                        }
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !loading && transfer == null,
                        onClick = { newFolderDialog = true },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_create_new_folder) }
                    ) {
                        Text(stringResource(R.string.explorer_new_folder))
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !loading && transfer == null && pending == null,
                        onClick = {
                            try { upload.launch(arrayOf("*/*")) }
                            catch (_: Exception) { smbModel.status = "Copy local files in Files, then choose Paste from clipboard here." }
                        },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_upload) }
                    ) {
                        Text(stringResource(R.string.smb_upload))
                    }
                    ExplorerOption(
                        selected = settings.grid,
                        enabled = !loading,
                        onClick = onToggleGrid,
                        leadingIcon = { ExplorerIcon(if (settings.grid) R.drawable.symbol_grid_view else R.drawable.symbol_view_list) }
                    ) {
                        Text(stringResource(if (settings.grid) R.string.explorer_grid else R.string.explorer_list))
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !loading,
                        onClick = onNextSort,
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_sort) }
                    ) {
                        Text(sortLabels[settings.sort])
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !loading && transfer == null && !credentialBusy,
                        onClick = {
                            val snapshot = SmbEndpoint(server.host, server.share, server.user, server.domain, server.password.copyOf())
                            credentialBusy = true
                            scope.launch {
                                try {
                                    smbModel.credentials.save(snapshot)
                                    smbModel.refreshSavedShares()
                                    smbModel.status = "Connection saved encrypted"
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { smbModel.status = "Could not save credentials" }
                                finally { snapshot.password.fill('\u0000'); credentialBusy = false }
                            }
                        },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_star) }
                    ) {
                        Text(stringResource(R.string.smb_remember))
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !loading && transfer == null,
                        onClick = { smbModel.refresh++ },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_refresh) }
                    ) {
                        Text(stringResource(R.string.explorer_refresh))
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !loading && transfer == null,
                        onClick = { showConnectDialog = true },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_lan) }
                    ) {
                        Text(stringResource(R.string.smb_connect_card_title))
                    }
                }
                if (smbModel.search.isNotEmpty()) {
                    ExplorerOption(
                        selected = true,
                        onClick = { smbModel.search = "" }
                    ) {
                        Text(stringResource(R.string.explorer_clear_filter, smbModel.search))
                    }
                }
            }

            smbModel.status?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodyMedium) }
            smbModel.error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
            if (transfer != null) {
                val transferredBytes by smbModel.progress.collectAsStateWithLifecycle()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.explorer_transfer_progress, Formatter.formatFileSize(context, transferredBytes)),
                        color = colors.primary
                    )
                    ExplorerOption(selected = false, onClick = { transfer.cancel() }) {
                        Text(stringResource(R.string.explorer_cancel_transfer))
                    }
                }
            }
            if (loading) Text(stringResource(R.string.explorer_working), color = colors.onSurfaceVariant)

            if (server == null) {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Card(
                                onClick = { showConnectDialog = true },
                                modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                                shape = CardDefaults.shape(VireoCardShape),
                                colors = CardDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.primaryContainer,
                                    focusedContentColor = colors.onPrimaryContainer
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
                                scale = CardDefaults.scale(focusedScale = 1.02f)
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
                                        ExplorerIcon(R.drawable.symbol_lan)
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(stringResource(R.string.smb_connect_card_title), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(stringResource(R.string.smb_connect_card_subtitle), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }

                            Card(
                                onClick = {
                                    if (!credentialBusy && transfer == null) {
                                        withLanPermission {
                                            credentialBusy = true
                                            scope.launch {
                                                try {
                                                    val saved = smbModel.credentials.load()
                                                    if (saved == null) smbModel.status = "No saved SMB connection found"
                                                    else { discovering = false; smbModel.connect(saved) }
                                                } catch (e: CancellationException) { throw e }
                                                catch (_: Exception) { smbModel.status = "Saved credentials unavailable; forget and reconnect" }
                                                finally { credentialBusy = false }
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = CardDefaults.shape(VireoCardShape),
                                colors = CardDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.primaryContainer,
                                    focusedContentColor = colors.onPrimaryContainer
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
                                scale = CardDefaults.scale(focusedScale = 1.02f)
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
                                        ExplorerIcon(R.drawable.symbol_star)
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(stringResource(R.string.smb_saved_card_title), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(stringResource(R.string.smb_saved_card_subtitle), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= 37) {
                        item {
                            Card(
                                onClick = {
                                    if (!resolving && transfer == null) {
                                        resolving = true
                                        scope.launch {
                                            try {
                                                discoveredHost = pickSmbServerViaSystem(context)
                                                showConnectDialog = true
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                smbModel.status = "System server picker closed or unavailable"
                                            } finally {
                                                resolving = false
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = CardDefaults.shape(VireoCardShape),
                                colors = CardDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.primaryContainer,
                                    focusedContentColor = colors.onPrimaryContainer
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
                                scale = CardDefaults.scale(focusedScale = 1.01f)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(Modifier.size(48.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                        ExplorerIcon(R.drawable.symbol_lan)
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(stringResource(R.string.smb_system_picker_title), style = MaterialTheme.typography.titleMedium)
                                        Text(stringResource(R.string.smb_system_picker_subtitle), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Card(
                            onClick = {
                                if (transfer == null && !resolving) {
                                    if (discovering) discovering = false
                                    else withLanPermission { discovering = true }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = CardDefaults.shape(VireoCardShape),
                            colors = CardDefaults.colors(
                                containerColor = colors.surface,
                                contentColor = colors.onSurface,
                                focusedContainerColor = colors.primaryContainer,
                                focusedContentColor = colors.onPrimaryContainer
                            ),
                            border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
                            scale = CardDefaults.scale(focusedScale = 1.01f)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(20.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.size(48.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                    ExplorerIcon(R.drawable.symbol_search)
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        if (discovering) stringResource(R.string.smb_discover_stop) else stringResource(R.string.smb_discover_card_title),
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(stringResource(R.string.smb_discover_card_subtitle), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    if (smbModel.savedShares.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.smb_saved_servers_section, smbModel.savedShares.size),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        items(smbModel.savedShares, key = { "saved:" + it.id }) { item ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ListItem(
                                    selected = false,
                                    enabled = !credentialBusy && transfer == null,
                                    onClick = {
                                        withLanPermission {
                                            credentialBusy = true
                                            scope.launch {
                                                try {
                                                    val loaded = smbModel.credentials.load(item.id)
                                                    if (loaded != null) { discovering = false; smbModel.connect(loaded) }
                                                } catch (e: CancellationException) { throw e }
                                                catch (_: Exception) { smbModel.status = "Saved connection unavailable" }
                                                finally { credentialBusy = false }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    leadingContent = {
                                        Box(Modifier.size(40.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                            ExplorerIcon(R.drawable.symbol_star)
                                        }
                                    },
                                    headlineContent = { Text("${item.host} / ${item.share}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = if (item.user.isNotBlank()) {{ Text(item.user, color = colors.onSurfaceVariant) }} else null,
                                    shape = ListItemDefaults.shape(VireoCardShape),
                                    border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                )
                                ExplorerOption(
                                    selected = false,
                                    enabled = !credentialBusy,
                                    onClick = {
                                        credentialBusy = true
                                        scope.launch {
                                            try { smbModel.credentials.remove(item.id); smbModel.refreshSavedShares() }
                                            finally { credentialBusy = false }
                                        }
                                    },
                                    leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
                                ) {
                                    Text(stringResource(R.string.explorer_action_delete))
                                }
                            }
                        }
                    }

                    if (services.isNotEmpty()) {
                        item {
                            Text(stringResource(R.string.smb_discovered_servers, services.size), style = MaterialTheme.typography.titleMedium)
                        }
                        items(services, key = { it.name }) { service ->
                            ListItem(
                                selected = discoveredHost.isNotEmpty() && service.name.contains(discoveredHost, ignoreCase = true),
                                enabled = !resolving && transfer == null,
                                onClick = {
                                    resolving = true
                                    scope.launch {
                                        try {
                                            discoveredHost = withTimeout(10000) { resolveSmb(context, service) }
                                            showConnectDialog = true
                                        } catch (_: TimeoutCancellationException) {
                                            smbModel.status = "Server resolution timed out"
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            smbModel.status = "Server resolution failed"
                                        } finally {
                                            resolving = false
                                        }
                                    }
                                },
                                leadingContent = {
                                    Box(Modifier.size(44.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                        ExplorerIcon(R.drawable.symbol_lan)
                                    }
                                },
                                headlineContent = { Text(service.name, style = MaterialTheme.typography.titleMedium) },
                                supportingContent = { Text("SMB2 / SMB3 (_smb._tcp)", color = colors.onSurfaceVariant) },
                                shape = ListItemDefaults.shape(VireoCardShape),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                            )
                        }
                    }
                }
            } else {
                if (!loading && smbModel.error == null && visibleEntries.isEmpty()) {
                    Text(
                        stringResource(if (smbModel.search.isNotEmpty()) R.string.explorer_no_search_results else R.string.smb_empty_share),
                        color = colors.onSurfaceVariant
                    )
                }
                val renderSmbEntry: @Composable (SmbEntry) -> Unit = { entry ->
                    val mime = mediaMime(entry.name)
                    val video = mime.startsWith("video/")
                    val audio = mime.startsWith("audio/")
                    val image = mime.startsWith("image/")
                    val text = isTextViewable(entry.name)
                    val playable = !entry.directory && (video || audio)
                    val viewableImage = !entry.directory && image
                    val viewableText = !entry.directory && text
                    val remotePath = (path + entry.name).joinToString("\\")
                    val entryAvailable = !loading && transfer == null
                    val canDownload = entryAvailable && pending == null && entry.bytes >= 0
                    val extLabel = entry.name.substringAfterLast('.', "").uppercase(Locale.ROOT)
                        .takeIf { !entry.directory && it.length in 1..8 }.orEmpty()

                    fun downloadFallback() {
                        if (hasDirectStorageWriteAccess(context)) {
                            saveDirectToDownloads(remotePath, entry)
                        } else {
                            pending = remotePath to entry
                            try { destination.launch(entry.name) }
                            catch (_: Exception) { pending = null; smbModel.status = "System destination picker unavailable" }
                        }
                    }

                    val restoring = entry.name == returnName && entryAvailable
                    LaunchedEffect(restoring) {
                        if (restoring) returnFocus.requestFocus()
                    }
                    ExplorerFileItem(
                        name = entry.name,
                        directory = entry.directory,
                        bytes = entry.bytes,
                        typeLabel = extLabel,
                        grid = settings.grid,
                        selected = false,
                        enabled = entryAvailable && (entry.directory || playable || viewableImage || viewableText || canDownload),
                        modifier = Modifier.fillMaxWidth().then(if (restoring) Modifier.focusRequester(returnFocus) else Modifier),
                        onClick = {
                            when {
                                entry.directory -> { returnName = null; smbModel.path = path + entry.name }
                                playable -> playback = remotePath to entry
                                viewableImage -> imageViewing = remotePath to entry
                                viewableText -> textViewing = remotePath to entry
                                else -> downloadFallback()
                            }
                        },
                        onLongClick = if (entryAvailable) ({ actionTarget = entry }) else null,
                        tone = vireoEntryTone(entry.directory, entry.name, mime)
                    ) { artworkModifier ->
                        val tone = vireoEntryTone(entry.directory, entry.name, mime)
                        Box(artworkModifier, contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(
                                    when {
                                        video -> R.drawable.symbol_movie
                                        audio -> R.drawable.symbol_music_note
                                        image -> R.drawable.symbol_image
                                        entry.name.endsWith(".zip", true) -> R.drawable.symbol_folder_zip
                                        entry.name.endsWith(".apk", true) -> R.drawable.symbol_android
                                        else -> R.drawable.symbol_description
                                    }
                                ),
                                contentDescription = null,
                                modifier = Modifier.size(if (settings.grid) 46.dp else 24.dp),
                                tint = tone.icon
                            )
                        }
                    }
                }

                if (settings.grid) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(ExplorerGridWidth),
                        modifier = Modifier.weight(1f).focusRestorer(),
                        state = gridState,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                    ) {
                        items(visibleEntries, key = { it.name }, contentType = { if (it.directory) "folder" else "file" }) { renderSmbEntry(it) }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).focusRestorer(),
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                    ) {
                        items(visibleEntries, key = { it.name }, contentType = { if (it.directory) "folder" else "file" }) { renderSmbEntry(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmbConnectDialog(
    initialHost: String,
    onConnect: (SmbEndpoint) -> Unit,
    onDismiss: () -> Unit
) {
    val hostState = rememberTextFieldState(initialHost)
    val shareState = rememberTextFieldState()
    val userState = rememberTextFieldState()
    val domainState = rememberTextFieldState()
    val passwordState = rememberTextFieldState()
    var error by remember { mutableStateOf<String?>(null) }
    val hostFocus = remember { FocusRequester() }
    val connectFocus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val invalidHostMsg = stringResource(R.string.smb_invalid_host)
    val invalidShareMsg = stringResource(R.string.smb_invalid_share)
    LaunchedEffect(Unit) { hostFocus.requestFocus() }
    LaunchedEffect(hostState, shareState) {
        snapshotFlow { hostState.text.toString() to shareState.text.toString() }.collect { error = null }
    }

    fun submit() {
        val cleanHost = hostState.text.toString().trim()
        val cleanShare = shareState.text.toString().trim()
        when {
            cleanHost.isBlank() || cleanHost.contains('/') || cleanHost.contains('\\') -> {
                error = invalidHostMsg
            }
            !validSmbName(cleanShare) -> {
                error = invalidShareMsg
            }
            else -> {
                val pwdSeq = passwordState.text
                val chars = CharArray(pwdSeq.length) { pwdSeq[it] }
                passwordState.clearText()
                onConnect(
                    SmbEndpoint(
                        cleanHost,
                        cleanShare,
                        userState.text.toString(),
                        domainState.text.toString(),
                        chars
                    )
                )
            }
        }
    }

    Dialog(onDismissRequest = { passwordState.clearText(); onDismiss() }) {
        Surface(
            shape = VireoCardShape,
            colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
            border = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 420.dp, max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.smb_connect_card_title), style = MaterialTheme.typography.titleLarge)
                TvTextField(
                    state = hostState,
                    label = stringResource(R.string.smb_host_label),
                    inputFocusRequester = hostFocus
                )
                TvTextField(
                    state = shareState,
                    label = stringResource(R.string.smb_share_label)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvTextField(
                        state = userState,
                        label = stringResource(R.string.smb_user_label),
                        modifier = Modifier.weight(1f)
                    )
                    TvTextField(
                        state = domainState,
                        label = stringResource(R.string.smb_domain_label),
                        modifier = Modifier.weight(1f)
                    )
                }
                TvTextField(
                    state = passwordState,
                    label = stringResource(R.string.smb_password_label),
                    password = true,
                    imeAction = ImeAction.Done,
                    onDone = ::submit,
                    downFocusRequester = connectFocus
                )
                error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
                ) {
                    OutlinedButton(onClick = { passwordState.clearText(); onDismiss() }) {
                        Text(stringResource(R.string.explorer_back))
                    }
                    Button(onClick = ::submit, modifier = Modifier.focusRequester(connectFocus)) {
                        Text(stringResource(R.string.smb_connect_action))
                    }
                }
            }
        }
    }
}
