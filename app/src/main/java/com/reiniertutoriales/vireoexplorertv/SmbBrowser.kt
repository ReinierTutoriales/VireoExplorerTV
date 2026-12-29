package com.reiniertutoriales.vireoexplorertv

import android.app.Application
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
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
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.EnumSet
import java.util.Locale

internal class SmbEndpoint(
    val host: String, val share: String, val user: String, val domain: String, val password: CharArray,
    val port: Int = DEFAULT_SMB_PORT, val network: android.net.Network? = null,
    val service: SmbServiceIdentity? = null,
)
internal data class SmbEntry(val name: String, val directory: Boolean, val bytes: Long, val modified: Long = 0L)

private suspend fun <T> withSmbShare(session: SmbShareSession, operation: suspend (DiskShare) -> T): T =
    session.executeSuspend(block = operation)

private const val SMB_LIST_LIMIT = 5000

private suspend fun listSmb(session: SmbShareSession, path: String): SmbListing<SmbEntry> =
    session.executeSuspend(retryReadOnly = true) { share ->
        val operation = currentCoroutineContext()
        share.openDirectory(path, EnumSet.of(AccessMask.FILE_LIST_DIRECTORY), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { dir ->
            val listing = readSmbListing(dir.iterator(), SMB_LIST_LIMIT, { operation.ensureActive() }) {
                if (it.fileName == "." || it.fileName == "..") null
                else SmbEntry(
                    it.fileName, it.fileAttributes and 16L != 0L, it.endOfFile,
                    it.lastWriteTime.toEpochMillis().coerceAtLeast(0L)
                )
            }
            listing.copy(items = listing.items.sortedWith(compareByDescending<SmbEntry> { it.directory }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name }))
        }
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
    context: android.content.Context,
    progress: (Long) -> Unit,
): String = withSmbShare(session) { share ->
    share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null,
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OPEN,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)).use { file ->
        saveVerifiedDownload(context, entry.name, mediaMime(entry.name), entry.bytes,
            openSource = { file.inputStream }, progress = progress)
    }
}

/** A verified upload becomes visible under its final name in one server-side rename. */
private suspend fun writeSmbFile(
    share: DiskShare,
    folder: List<String>,
    name: String,
    expected: Long?,
    openSource: () -> java.io.InputStream,
    progress: (Long) -> Unit,
) {
    require(validSmbName(name))
    val path = (folder + name).joinToString("\\")
    val temporary = (folder + ".vireo-${java.util.UUID.randomUUID()}.part").joinToString("\\")
    share.openFile(temporary, EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE, AccessMask.DELETE),
        null, EnumSet.noneOf(SMB2ShareAccess::class.java), SMB2CreateDisposition.FILE_CREATE,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)).use { file ->
        var stillTemporary = true
        publishVerifiedTransfer(expected, openSource, { file.outputStream }, { file.inputStream }, progress,
            publish = {
                // A lost rename reply does not prove the file still has its temporary name.
                // Never mark a possibly published file for deletion through its handle.
                stillTemporary = false
                try {
                    file.rename(path, false)
                } catch (rejected: SMBApiException) {
                    stillTemporary = rejected.statusCode == NtStatus.STATUS_OBJECT_NAME_COLLISION.value ||
                        rejected.statusCode == NtStatus.STATUS_ACCESS_DENIED.value
                    throw rejected
                }
            },
            discard = { if (stillTemporary) file.deleteOnClose() })
    }
}

private suspend fun uploadLocalEntryToSmb(
    session: SmbShareSession,
    folder: List<String>,
    storage: Storage,
    entry: Entry,
    progress: (Long) -> Unit = {},
) = withSmbShare(session) { share ->
    require(!entry.directory)
    writeSmbFile(share, folder, entry.name, entry.size.takeIf { it >= 0L }, { storage.openInput(entry.uri) }, progress)
}

private suspend fun uploadSmb(
    session: SmbShareSession,
    folder: List<String>,
    resolver: android.content.ContentResolver,
    source: android.net.Uri,
    progress: (Long) -> Unit = {},
) = withSmbShare(session) { share ->
    val name = checkNotNull(resolver.query(source, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)).use {
        check(it.moveToFirst())
        it.getString(0)
    }
    writeSmbFile(share, folder, name, null, { checkNotNull(resolver.openInputStream(source)) }, progress)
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
    var listingTruncated by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var status by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var refresh by mutableIntStateOf(0)
    var search by mutableStateOf("")
    var transferJob by mutableStateOf<Job?>(null)
        private set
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

    /** Runs one remote operation at a time and keeps the process in the foreground while it is active. */
    fun startTransfer(work: suspend () -> Unit) {
        if (transferJob != null) return
        reportProgress(0L)
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val keepAlive = TransferKeepAlive.start(getApplication(), viewModelScope)
            try {
                work()
            } finally {
                keepAlive.stop()
                // Disconnecting clears the job first, so a later transfer must not be cleared by this one.
                if (transferJob === coroutineContext[Job]) transferJob = null
            }
        }
        transferJob = job
        job.start()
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
    val resources = LocalResources.current
    val colors = MaterialTheme.colorScheme
    val scope = smbModel.viewModelScope
    val pickerScope = rememberCoroutineScope()
    var credentialBusy by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var discoveryPercent by remember { mutableIntStateOf(0) }
    var services by remember { mutableStateOf<List<SmbService>>(emptyList()) }
    var discoveredHost by remember { mutableStateOf("") }
    var pickedService by remember { mutableStateOf<PickedSmbService?>(null) }
    var changedAddressProfile by remember { mutableStateOf<SavedSmbSummary?>(null) }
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

    fun connectSaved(item: SavedSmbSummary?) {
        if (credentialBusy || resolving || pendingLanAction != null || smbModel.transferJob != null) return
        if (item == null) {
            smbModel.status = resources.getString(R.string.smb_saved_missing)
            return
        }
        val service = item.service
        val open = {
            credentialBusy = true
            smbModel.status = null
            pickerScope.launch {
                var unclaimedPassword: CharArray? = null
                try {
                    val route = if (service != null) {
                        if (Build.VERSION.SDK_INT < 37) {
                            smbModel.status = resources.getString(R.string.smb_saved_requires_android17)
                            return@launch
                        }
                        reopenScopedSmb(context, service) ?: return@launch
                    } else null
                    val saved = smbModel.credentials.load(item.id)
                    if (saved == null) {
                        smbModel.status = resources.getString(R.string.smb_saved_missing)
                        return@launch
                    }
                    unclaimedPassword = saved.password
                    // The stored profile may have been changed while the system picker was open.
                    check(saved.service == service)
                    if (route != null && service != null && !canReuseScopedSmbCredentials(
                            service, saved.host, saved.port, route.service, route.host, route.port
                        )
                    ) {
                        pickedService = route
                        discoveredHost = route.host
                        changedAddressProfile = item
                        showConnectDialog = true
                        return@launch
                    }
                    val endpoint = if (route == null) saved else SmbEndpoint(
                        route.host, saved.share, saved.user, saved.domain,
                        saved.password, route.port, route.network, route.service,
                    )
                    discovering = false
                    smbModel.connect(endpoint)
                    unclaimedPassword = null
                } catch (_: TimeoutCancellationException) {
                    smbModel.status = resources.getString(R.string.smb_scoped_reconnect)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    smbModel.status = resources.getString(
                        if (service != null) R.string.smb_scoped_reconnect else R.string.smb_saved_unavailable
                    )
                } finally {
                    unclaimedPassword?.fill('\u0000')
                    credentialBusy = false
                }
            }
            Unit
        }
        // Never fall back to ACCESS_LOCAL_NETWORK for a scoped saved connection.
        if (service == null) withLanPermission(open) else open()
    }

    LaunchedEffect(Unit) { smbModel.refreshSavedShares() }

    LaunchedEffect(discovering) {
        if (discovering) {
            services = emptyList()
            smbModel.status = null
            discoveryPercent = 0
            var failed = false
            try {
                searchSmbServers(context).collect {
                    services = it.services
                    discoveryPercent = it.percent
                    failed = it.failed
                }
                if (services.isEmpty()) smbModel.status = resources.getString(
                    if (failed) R.string.smb_discovery_failed else R.string.smb_discovery_empty
                )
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
    var pendingFocus by remember(server, path, settings.grid) { mutableStateOf<String?>(null) }
    var focusedName by remember(server, path) { mutableStateOf<String?>(null) }
    var listingReady by remember(activeSession, path, smbModel.refresh) { mutableStateOf(false) }
    var showTools by remember(server, path) { mutableStateOf(false) }
    val toolsFocus = remember { FocusRequester() }

    val visibleEntries = remember(entries, smbModel.search, settings.sort, settings.showHidden) {
        filterAndSortItems(
            items = entries,
            directoryOf = SmbEntry::directory,
            nameOf = SmbEntry::name,
            mimeOf = { mediaMime(it.name) },
            sizeOf = SmbEntry::bytes,
            modifiedOf = SmbEntry::modified,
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
            smbModel.startTransfer {
                try {
                    downloadSmb(activeSession, request.first, request.second.bytes, context.contentResolver, uri, smbModel::reportProgress)
                    smbModel.status = resources.getString(R.string.smb_download_verified)
                } catch (e: CancellationException) {
                    smbModel.status = resources.getString(R.string.smb_download_cancelled_partial)
                    throw e
                } catch (_: Exception) {
                    smbModel.status = resources.getString(R.string.smb_download_failed_partial)
                }
            }
        }
    }

    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && activeSession != null && smbModel.transferJob == null) {
            val folder = path.toList()
            smbModel.startTransfer {
                try {
                    uploadSmb(activeSession, folder, context.contentResolver, uri, smbModel::reportProgress)
                    smbModel.status = resources.getString(R.string.smb_upload_verified)
                } catch (e: CancellationException) {
                    smbModel.status = resources.getString(R.string.smb_upload_cancelled)
                    throw e
                } catch (_: Exception) {
                    smbModel.status = resources.getString(R.string.smb_upload_failed)
                } finally {
                    smbModel.refresh++
                }
            }
        }
    }

    fun back() {
        if (smbModel.transferJob != null) return
        when {
            showTools -> {
                showTools = false
                toolsFocus.requestFocus()
            }
            smbModel.search.isNotEmpty() -> smbModel.search = ""
            path.isNotEmpty() -> { returnName = path.last(); smbModel.path = path.dropLast(1) }
            server != null -> { smbModel.disconnect(); smbModel.status = null }
            else -> onClose()
        }
    }
    BackHandler { back() }

    LaunchedEffect(activeSession, path, smbModel.refresh) {
        smbModel.entries = emptyList()
        smbModel.listingTruncated = false
        smbModel.error = null
        if (activeSession != null) {
            smbModel.loading = true
            try {
                val listing = listSmb(activeSession, path.joinToString("\\"))
                smbModel.entries = listing.items
                smbModel.listingTruncated = listing.truncated
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                smbModel.error = resources.getString(
                    smbLogonMessage(e)
                        ?: if (server?.network != null) R.string.smb_scoped_reconnect else R.string.smb_connection_failed
                )
            } finally {
                smbModel.loading = false
                listingReady = true
            }
        }
    }

    fun remoteUri(server: SmbEndpoint, remotePath: String) =
        android.net.Uri.Builder().scheme("smb").encodedAuthority(formatSmbUriAuthority(server.host, server.port))
            .appendPath(server.share).appendPath(remotePath).build()

    val media = playback
    if (media != null && server != null && activeSession != null) {
        val remotePlayableSiblings = remember(server, visibleEntries, path) {
            visibleEntries.filter { item ->
                !item.directory && validSmbName(item.name) &&
                    mediaMime(item.name).let { it.startsWith("video/") || it.startsWith("audio/") }
            }.map { item ->
                val rPath = (path + item.name).joinToString("\\")
                Entry(remoteUri(server, rPath), item.name, mediaMime(item.name), item.bytes, 0) to rPath
            }
        }
        val remoteSubtitleEntries = remember(server, entries, path) {
            entries.filter { !it.directory && subtitleMimeForName(it.name) != null && validSmbName(it.name) }.map { item ->
                val rPath = (path + item.name).joinToString("\\")
                Entry(remoteUri(server, rPath), item.name, subtitleMimeForName(item.name)!!, item.bytes, 0) to rPath
            }
        }
        val uri = remoteUri(server, media.first)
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
                    val uri = remoteUri(server, remotePath)
                    Entry(uri, item.name, mediaMime(item.name), item.bytes, 0) to remotePath
                }
        }
        val siblings = remember(imageSiblings) { imageSiblings.map { it.first } }
        val targetUri = remoteUri(server, imageTarget.first)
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
                activeSession.openReadOnlyStream(checkNotNull(imagePaths[item.uri]))
            },
            onClose = { returnName = imageTarget.second.name; imageViewing = null }
        )
        return
    }

    val textTarget = textViewing
    if (textTarget != null && server != null && activeSession != null) {
        val targetUri = remoteUri(server, textTarget.first)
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
            pickedService = pickedService,
            changedAddressProfile = changedAddressProfile,
            accessStatus = smbModel.status,
            withLanAccess = { action ->
                smbModel.status = null
                withLanPermission(action)
            },
            onConnect = { newEndpoint ->
                showConnectDialog = false
                pickedService = null
                changedAddressProfile = null
                val connect = {
                    returnName = null
                    discovering = false
                    smbModel.connect(newEndpoint)
                }
                if (newEndpoint.network != null) connect() else withLanPermission(connect)
            },
            onDismiss = {
                showConnectDialog = false
                pickedService = null
                changedAddressProfile = null
            }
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
                smbModel.startTransfer {
                    try { createSmbFolder(activeSession, folder, name); smbModel.status = resources.getString(R.string.smb_folder_created) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { smbModel.status = resources.getString(R.string.smb_operation_failed) }
                    finally { smbModel.refresh++ }
                }
            },
            onDismiss = { newFolderDialog = false }
        )
    }

    val savedToDownloadsTemplate = stringResource(R.string.smb_saved_to_downloads)
    fun saveDirectToDownloads(remotePath: String, entry: SmbEntry) {
        val sess = activeSession ?: return
        smbModel.startTransfer {
            try {
                val savedName = downloadSmbToLocalDownloads(sess, remotePath, entry, context, smbModel::reportProgress)
                smbModel.status = String.format(savedToDownloadsTemplate, savedName)
                explorerModel.revision++
            } catch (e: CancellationException) {
                smbModel.status = resources.getString(R.string.smb_download_cancelled)
                throw e
            } catch (_: Exception) {
                smbModel.status = resources.getString(R.string.smb_downloads_failed)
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
        val downloadsAvailable = canSaveToDownloads(context)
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
                        Text(Formatter.formatFileSize(context, selectedSmbItem.bytes), color = vireoMutedContent())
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
                                    selectedSmbItem.directory -> {
                                        returnName = null
                                        smbModel.path = path + selectedSmbItem.name
                                    }
                                    playable -> playback = remotePath to selectedSmbItem
                                    viewableImage -> imageViewing = remotePath to selectedSmbItem
                                    viewableText -> textViewing = remotePath to selectedSmbItem
                                }
                            }) { Text(stringResource(R.string.explorer_action_open)) }
                        }
                        if (!selectedSmbItem.directory && downloadsAvailable) {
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
                                        if (downloadsAvailable) saveDirectToDownloads(remotePath, selectedSmbItem)
                                        else smbModel.status = resources.getString(R.string.smb_destination_picker_unavailable)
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
                smbModel.startTransfer {
                    try { renameSmbEntry(activeSession, folder, renaming, name); smbModel.status = resources.getString(R.string.smb_renamed) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { smbModel.status = resources.getString(R.string.smb_operation_failed) }
                    finally { smbModel.refresh++ }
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
            message = deleting.name + "\n" + stringResource(
                if (deleting.directory) R.string.smb_delete_folder_hint else R.string.smb_delete_file_hint
            ),
            confirmLabel = stringResource(R.string.explorer_action_delete),
            onConfirm = {
                smbModel.startTransfer {
                    try {
                        deleteSmbEntry(activeSession, folder, deleting)
                        smbModel.status = resources.getString(R.string.smb_deleted)
                        primaryFocus.requestFocus()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        smbModel.status = resources.getString(R.string.smb_delete_failed)
                    } finally {
                        smbModel.refresh++
                    }
                }
            },
            onDismiss = { deleteTarget = null }
        )
    }

    val restingBorder = Border(BorderStroke(1.dp, colors.borderVariant), shape = VireoCardShape)
    val focusBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
    val sortLabels = explorerSortLabels()

    LaunchedEffect(server, path, visibleEntries, listingReady, loading, transfer, settings.grid) {
        if (server == null) {
            returnName = null
            primaryFocus.requestFocus()
        } else if (listingReady && !loading && transfer == null) {
            if (visibleEntries.isEmpty()) {
                primaryFocus.requestFocus()
            } else {
                val target = returnName ?: focusedName
                val index = visibleEntries.indexOfFirst { it.name == target }.coerceAtLeast(0)
                pendingFocus = visibleEntries[index].name
                returnName = null
                if (settings.grid) {
                    if (gridState.layoutInfo.visibleItemsInfo.none { it.index == index }) gridState.scrollToItem(index)
                } else if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                    listState.scrollToItem(index)
                }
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
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (server == null || path.isNotEmpty()) {
                        Text(
                            server?.let { compactFolderPath(listOf(it.host, it.share) + path.dropLast(1)) }
                                ?: stringResource(R.string.smb_subtitle_disconnected),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (server != null) {
                    IconButton(enabled = !loading, onClick = { showSearchDialog = true }) {
                        ExplorerIcon(R.drawable.symbol_search, description = stringResource(R.string.explorer_search))
                    }
                    IconButton(
                        modifier = Modifier.focusRequester(toolsFocus),
                        enabled = !loading && transfer == null,
                        onClick = { showTools = !showTools }
                    ) {
                        ExplorerIcon(R.drawable.symbol_tune, description = stringResource(R.string.explorer_folder_tools))
                    }
                    ExplorerLayoutButton(settings.grid, !loading && transfer == null) {
                        returnName = focusedName
                        onToggleGrid()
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
                                    smbModel.status = resources.getString(R.string.smb_saved_removed)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { smbModel.status = resources.getString(R.string.smb_saved_remove_failed) }
                                finally { credentialBusy = false }
                            }
                        }
                    ) {
                        Text(stringResource(R.string.smb_forget))
                    }
                }
            }

            if (server != null && activeSession != null) {
                val localClipboard = explorerModel.clipboard
                val localClipboardFiles = remember(localClipboard) {
                    smbClipboardFiles(localClipboard, Entry::directory)
                }
                if (showTools || (localClipboard != null && localClipboardFiles.isNotEmpty())) Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (localClipboard != null && localClipboardFiles.isNotEmpty()) {
                        ExplorerOption(
                            selected = true,
                            enabled = !loading && transfer == null,
                            onClick = paste@{
                                if (smbModel.transferJob != null || explorerModel.clipboard !== localClipboard) return@paste
                                val folder = path.toList()
                                smbModel.startTransfer {
                                    var uploaded = 0
                                    try {
                                        val started = copySmbClipboardFiles(
                                            localClipboard,
                                            Entry::directory,
                                            { explorerModel.clipboard },
                                            { explorerModel.clipboard = it },
                                        ) { item ->
                                            smbModel.reportProgress(0L)
                                            uploadLocalEntryToSmb(activeSession, folder, explorerModel.storage, item, smbModel::reportProgress)
                                            uploaded++
                                        }
                                        smbModel.status = if (started) {
                                            resources.getQuantityString(R.plurals.smb_clipboard_verified, uploaded, uploaded)
                                        } else null
                                    } catch (e: CancellationException) {
                                        smbModel.status = resources.getString(R.string.smb_clipboard_cancelled, uploaded)
                                        throw e
                                    } catch (_: Exception) {
                                        smbModel.status = if (uploaded == 0) resources.getString(R.string.smb_upload_failed)
                                        else resources.getString(R.string.smb_clipboard_partial, uploaded)
                                    } finally {
                                        smbModel.refresh++
                                    }
                                }
                            },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_content_paste) }
                        ) {
                            Text(stringResource(R.string.smb_paste_local, localClipboardFiles.size))
                        }
                    }
                    if (showTools) {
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
                                catch (_: Exception) { smbModel.status = resources.getString(R.string.smb_paste_local_hint) }
                            },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_upload) }
                        ) {
                            Text(stringResource(R.string.smb_upload))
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
                                val snapshot = SmbEndpoint(server.host, server.share, server.user, server.domain,
                                    server.password.copyOf(), server.port, service = server.service)
                                credentialBusy = true
                                scope.launch {
                                    try {
                                        smbModel.credentials.save(snapshot)
                                        smbModel.refreshSavedShares()
                                        smbModel.status = resources.getString(R.string.smb_saved_encrypted)
                                    } catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { smbModel.status = resources.getString(R.string.smb_save_credentials_failed) }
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
                }
                val clipboardHint = when {
                    localClipboard?.second == true -> R.string.smb_clipboard_move_unsupported
                    localClipboard != null && localClipboardFiles.size < localClipboard.first.size ->
                        R.string.smb_clipboard_folders_unsupported
                    else -> null
                }
                clipboardHint?.let {
                    Text(stringResource(it), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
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
            if (smbModel.listingTruncated) {
                Text(pluralStringResource(R.plurals.smb_listing_truncated, SMB_LIST_LIMIT, SMB_LIST_LIMIT),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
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
            if (loading || credentialBusy || resolving) Text(stringResource(R.string.explorer_working), color = colors.onSurfaceVariant)

            if (server == null) {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Card(
                                onClick = { if (!credentialBusy && !resolving) showConnectDialog = true },
                                modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                                shape = CardDefaults.shape(VireoCardShape),
                                colors = CardDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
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
                                        Text(stringResource(R.string.smb_connect_card_subtitle), style = MaterialTheme.typography.bodySmall, color = vireoMutedContent(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }

                            Card(
                                onClick = { connectSaved(smbModel.savedShares.firstOrNull()) },
                                modifier = Modifier.weight(1f),
                                shape = CardDefaults.shape(VireoCardShape),
                                colors = CardDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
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
                                        Text(stringResource(R.string.smb_saved_card_subtitle), style = MaterialTheme.typography.bodySmall, color = vireoMutedContent(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= 37) {
                        item {
                            Card(
                                onClick = {
                                    if (!resolving && !credentialBusy && transfer == null) {
                                        resolving = true
                                        smbModel.status = null
                                        pickerScope.launch {
                                            try {
                                                withTimeout(120_000) { pickSmbServerViaSystem(context) }?.let { selection ->
                                                    pickedService = selection
                                                    discoveredHost = selection.host
                                                    showConnectDialog = true
                                                }
                                            } catch (_: TimeoutCancellationException) {
                                                smbModel.status = resources.getString(R.string.smb_picker_unavailable)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                smbModel.status = resources.getString(R.string.smb_picker_unavailable)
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
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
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
                                        Text(stringResource(R.string.smb_system_picker_subtitle), style = MaterialTheme.typography.bodySmall, color = vireoMutedContent())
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
                            ),
                            border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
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
                                    Text(
                                        if (discovering) stringResource(R.string.smb_discover_progress, discoveryPercent)
                                        else stringResource(R.string.smb_discover_card_subtitle),
                                        style = MaterialTheme.typography.bodySmall, color = vireoMutedContent())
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
                                    enabled = !credentialBusy && !resolving && transfer == null,
                                    onClick = { connectSaved(item) },
                                    modifier = Modifier.weight(1f),
                                    leadingContent = {
                                        Box(Modifier.size(40.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                            ExplorerIcon(R.drawable.symbol_star)
                                        }
                                    },
                                    headlineContent = { Text("${item.host} / ${item.share}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = if (item.user.isNotBlank()) {{ Text(item.user, color = vireoMutedContent()) }} else null,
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
                                            catch (e: CancellationException) { throw e }
                                            catch (_: Exception) {
                                                smbModel.status = resources.getString(R.string.smb_saved_remove_failed)
                                            }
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
                        items(services, key = { "found:" + it.key }) { service ->
                            ListItem(
                                selected = discoveredHost.isNotEmpty() && discoveredHost == service.address,
                                enabled = !resolving && transfer == null,
                                onClick = {
                                    resolving = true
                                    scope.launch {
                                        try {
                                            discoveredHost = service.address ?: withTimeout(10000) { resolveSmb(context, service) }
                                            showConnectDialog = true
                                        } catch (_: TimeoutCancellationException) {
                                            smbModel.status = resources.getString(R.string.smb_resolve_timeout)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            smbModel.status = resources.getString(R.string.smb_resolve_failed)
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
                                supportingContent = {
                                    Text(
                                        service.address?.takeIf { it != service.name }
                                            ?: if (service.address == null) "SMB · mDNS" else "SMB",
                                        color = vireoMutedContent()
                                    )
                                },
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
                val pagingScope = rememberCoroutineScope()
                val contentModifier = Modifier.weight(1f).focusRestorer().explorerPaging(
                    settings.grid, gridState, listState, visibleEntries.size,
                    focusedIndex = { visibleEntries.indexOfFirst { it.name == focusedName } }
                ) { index ->
                    pendingFocus = visibleEntries[index].name
                    pagingScope.launch {
                        if (settings.grid) gridState.scrollToItem(index) else listState.scrollToItem(index)
                    }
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
                    val entryAvailable = listingReady && !loading && transfer == null
                    val canDownload = entryAvailable && pending == null && entry.bytes >= 0
                    val extLabel = entry.name.substringAfterLast('.', "").uppercase(Locale.ROOT)
                        .takeIf { !entry.directory && it.length in 1..8 }.orEmpty()

                    fun downloadFallback() {
                        if (canSaveToDownloads(context)) {
                            saveDirectToDownloads(remotePath, entry)
                        } else {
                            pending = remotePath to entry
                            try { destination.launch(entry.name) }
                            catch (_: Exception) { pending = null; smbModel.status = resources.getString(R.string.smb_destination_picker_unavailable) }
                        }
                    }

                    val restoring = entry.name == pendingFocus && entryAvailable
                    if (restoring) {
                        LaunchedEffect(entry.name) {
                            if (returnFocus.requestFocus()) pendingFocus = null
                        }
                    }
                    ExplorerFileItem(
                        name = entry.name,
                        directory = entry.directory,
                        bytes = entry.bytes,
                        typeLabel = extLabel,
                        grid = settings.grid,
                        selected = false,
                        enabled = entryAvailable && (entry.directory || playable || viewableImage || viewableText || canDownload),
                        modifier = Modifier.fillMaxWidth().onFocusChanged {
                            if (it.hasFocus) focusedName = entry.name
                        }.then(if (restoring) Modifier.focusRequester(returnFocus) else Modifier),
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
                        modifier = contentModifier,
                        state = gridState,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(8.dp)
                    ) {
                        items(visibleEntries, key = { it.name }, contentType = { if (it.directory) "folder" else "file" }) { renderSmbEntry(it) }
                    }
                } else {
                    LazyColumn(
                        modifier = contentModifier,
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(8.dp)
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
    pickedService: PickedSmbService?,
    changedAddressProfile: SavedSmbSummary?,
    accessStatus: String?,
    withLanAccess: (() -> Unit) -> Unit,
    onConnect: (SmbEndpoint) -> Unit,
    onDismiss: () -> Unit
) {
    val hostState = rememberTextFieldState(initialHost)
    val shareState = rememberTextFieldState(changedAddressProfile?.share.orEmpty())
    val userState = rememberTextFieldState(changedAddressProfile?.user.orEmpty())
    val domainState = rememberTextFieldState(changedAddressProfile?.domain.orEmpty())
    val passwordState = rememberTextFieldState()
    var error by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }
    val connectFocus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val invalidHostMsg = stringResource(R.string.smb_invalid_host)
    val invalidShareMsg = stringResource(R.string.smb_invalid_share)
    val scopedAddressMsg = stringResource(R.string.smb_scoped_fixed_address)
    val sharesEmptyMsg = stringResource(R.string.smb_shares_empty)
    val sharesFailedMsg = stringResource(R.string.smb_shares_failed)
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var listing by remember { mutableStateOf<Job?>(null) }
    var waitingForAccess by remember { mutableStateOf(false) }
    var shares by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(hostState, shareState) {
        snapshotFlow { hostState.text.toString() to shareState.text.toString() }.collect { error = null }
    }

    fun endpoint(share: String): SmbEndpoint {
        val typed = passwordState.text
        return SmbEndpoint(
            hostState.text.toString().trim(),
            share,
            userState.text.toString(),
            domainState.text.toString(),
            CharArray(typed.length) { typed[it] },
            port = pickedService?.port ?: DEFAULT_SMB_PORT,
            network = pickedService?.network,
            service = pickedService?.service,
        )
    }

    fun findShares() {
        waitingForAccess = false
        if (listing != null) return
        val server = endpoint(share = "")
        listing = scope.launch {
            try {
                val found = listSmbShares(server)
                if (found.isEmpty()) error = sharesEmptyMsg else shares = found
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = smbLogonMessage(e)?.let(resources::getString) ?: sharesFailedMsg
            } finally {
                server.password.fill('\u0000')
                listing = null
            }
        }
    }

    fun submit() {
        if (listing != null) return
        val cleanHost = hostState.text.toString().trim()
        val cleanShare = shareState.text.toString().trim()
        when {
            cleanHost.isBlank() || cleanHost.contains('/') || cleanHost.contains('\\') -> {
                error = invalidHostMsg
            }
            pickedService != null && pickedService.host != cleanHost -> {
                error = scopedAddressMsg
            }
            cleanShare.isEmpty() -> {
                error = null
                if (pickedService?.network != null) findShares() else {
                    waitingForAccess = true
                    withLanAccess(::findShares)
                }
            }
            !validSmbName(cleanShare) -> {
                error = invalidShareMsg
            }
            else -> {
                val target = endpoint(cleanShare)
                passwordState.clearText()
                onConnect(target)
            }
        }
    }

    val found = shares
    Dialog(onDismissRequest = {
        if (found != null) shares = null else { passwordState.clearText(); onDismiss() }
    }) {
        Surface(
            shape = VireoCardShape,
            colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
            border = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
        ) {
            if (found != null) SmbSharePicker(hostState.text.toString().trim(), found) { share ->
                shareState.setTextAndPlaceCursorAtEnd(share)
                submit()
            } else Column(
                modifier = Modifier
                    .widthIn(min = 420.dp, max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LaunchedEffect(Unit) { firstFocus.requestFocus() }
                Text(stringResource(R.string.smb_connect_card_title), style = MaterialTheme.typography.titleLarge)
                if (changedAddressProfile != null && pickedService != null) {
                    Text(
                        stringResource(R.string.smb_scoped_address_changed,
                            formatSmbUriAuthority(pickedService.host, pickedService.port)),
                        color = vireoMutedContent()
                    )
                }
                TvTextField(
                    state = hostState,
                    label = stringResource(R.string.smb_host_label),
                    inputFocusRequester = firstFocus.takeIf { initialHost.isEmpty() }
                )
                TvTextField(
                    state = shareState,
                    label = stringResource(R.string.smb_share_label)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvTextField(
                        state = userState,
                        label = stringResource(R.string.smb_user_label),
                        // With the server chosen and the share left to the list, the user comes first.
                        inputFocusRequester = firstFocus.takeIf { initialHost.isNotEmpty() },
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
                (error ?: accessStatus.takeIf { waitingForAccess })?.let {
                    Text(it, color = vireoErrorContent(), style = MaterialTheme.typography.bodyMedium)
                }
                if (listing != null) {
                    Text(
                        stringResource(R.string.smb_shares_loading),
                        color = vireoMutedContent(), style = MaterialTheme.typography.bodyMedium
                    )
                }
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

@Composable
private fun SmbSharePicker(host: String, shares: List<String>, onPick: (String) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(shares) { first.requestFocus() }
    Column(
        Modifier.widthIn(min = 420.dp, max = 560.dp).padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            stringResource(R.string.smb_shares_title), Modifier.padding(horizontal = 24.dp),
            style = MaterialTheme.typography.titleLarge
        )
        Text(
            host, Modifier.padding(horizontal = 24.dp),
            color = vireoMutedContent(), style = MaterialTheme.typography.bodyMedium
        )
        LazyColumn(
            Modifier.heightIn(max = 340.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(shares, key = { _, name -> name }) { index, name ->
                ListItem(
                    selected = false,
                    onClick = { onPick(name) },
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    leadingContent = { ExplorerIcon(R.drawable.symbol_folder) },
                    headlineContent = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}
