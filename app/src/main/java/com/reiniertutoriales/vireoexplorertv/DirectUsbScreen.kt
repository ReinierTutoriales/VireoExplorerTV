package com.reiniertutoriales.vireoexplorertv

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
internal fun DirectUsbScreen(device: UsbDevice, onPicker: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val manager = checkNotNull(context.getSystemService(UsbManager::class.java))
    val scope = rememberCoroutineScope()
    val action = remember { context.packageName + ".USB." + UUID.randomUUID() }
    var ready by remember { mutableStateOf(manager.hasPermission(device)) }
    var requesting by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var parts by remember { mutableStateOf(emptyList<UsbPartition>()) }
    var sectorSize by remember { mutableIntStateOf(512) }
    var selected by remember { mutableStateOf<UsbPartition?>(null) }
    var folders by remember { mutableStateOf(emptyList<DiskEntry>()) }
    var files by remember { mutableStateOf(emptyList<DiskEntry>()) }
    var candidate by remember { mutableStateOf<DiskEntry?>(null) }
    var working by remember { mutableStateOf(false) }
    var percent by remember { mutableIntStateOf(0) }
    var transfer by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }

    DisposableEffect(action) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != action) return
                requesting = false
                ready = manager.hasPermission(device)
                denied = !ready
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { releaseQuietly { context.unregisterReceiver(receiver) } }
    }

    fun request() {
        if (requesting) return
        requesting = true
        try {
            val callback = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            manager.requestPermission(device, callback)
        } catch (_: RuntimeException) {
            requesting = false
            denied = true
        }
    }

    fun back() {
        message = null
        when {
            transfer != null -> transfer?.cancel()
            folders.isNotEmpty() -> folders = folders.dropLast(1)
            selected != null -> selected = null
            else -> onClose()
        }
    }
    BackHandler { back() }
    LaunchedEffect(ready, selected, folders, revision) {
        focus.requestFocus()
        if (!ready) return@LaunchedEffect
        message = null
        files = emptyList()
        working = true
        val part = selected
        val folder = folders.lastOrNull()
        try {
            val (size, table, listing) = withContext(Dispatchers.IO) {
                manager.withDisk(device) { disk ->
                    val table = disk.partitions()
                    val listing = if (part == null) emptyList() else {
                        check(part in table)
                        part.reader(disk).list(folder)
                    }
                    Triple(disk.sectorSize, table, listing)
                }
            }
            sectorSize = size
            parts = table
            files = listing
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            parts = emptyList()
            message = resources.getString(if (e is UsbInUse) R.string.usb_busy else R.string.usb_read_failed)
        } finally {
            working = false
        }
    }

    candidate?.let { target ->
        TvConfirmDialog(
            title = stringResource(R.string.usb_copy),
            message = target.name + " · " + Formatter.formatFileSize(context, target.size),
            confirmLabel = stringResource(R.string.usb_copy),
            onDismiss = { candidate = null },
            onConfirm = {
                val part = checkNotNull(selected)
                val folder = folders.lastOrNull()
                message = null
                percent = 0
                transfer = scope.launch {
                    val keepAlive = TransferKeepAlive.start(context, scope)
                    try {
                        focus.requestFocus()
                        val saved = withContext(Dispatchers.IO) {
                            manager.withDisk(device) { disk ->
                                check(part in disk.partitions())
                                val reader = part.reader(disk)
                                check(target in reader.list(folder))
                                saveVerifiedDownload(context, target.name, inferFileMime(target.name), target.size,
                                    openSource = { reader.open(target) },
                                    progress = { copied ->
                                        if (target.size > 0) {
                                            val next = (copied.toDouble() / target.size * 100).toInt().coerceIn(0, 100)
                                            if (percent != next) percent = next
                                        }
                                    })
                            }
                        }
                        message = resources.getString(R.string.smb_saved_to_downloads, saved)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        message = resources.getString(R.string.usb_copy_failed)
                    } finally {
                        keepAlive.stop()
                        transfer = null
                    }
                }
            }
        )
    }

    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(folders.lastOrNull()?.name ?: selected?.format ?: stringResource(R.string.usb_direct),
            style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            VireoOutlinedButton(
                text = stringResource(if (transfer == null) R.string.explorer_back else R.string.explorer_cancel_transfer),
                modifier = Modifier.focusRequester(focus), onClick = ::back
            )
            if (transfer == null) {
                if (!ready) VireoButton(text = stringResource(R.string.usb_allow), onClick = ::request)
                else VireoOutlinedButton(text = stringResource(R.string.explorer_refresh), onClick = { revision++ })
                VireoOutlinedButton(text = stringResource(R.string.explorer_add_folder), onClick = onPicker)
            }
        }
        Text(stringResource(R.string.usb_direct_hint), style = MaterialTheme.typography.bodyMedium)
        if (denied) Text(stringResource(R.string.usb_denied))
        if (working) Text(stringResource(R.string.explorer_working))
        if (transfer != null) {
            Text(if (percent == 100) stringResource(R.string.usb_verifying) else "$percent%")
            VireoProgressBar(progress = percent / 100f)
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (ready && !working && transfer == null) {
            if (selected != null && files.isEmpty() && message == null) Text(stringResource(R.string.usb_empty))
            key(selected, folders) {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selected == null) {
                        itemsIndexed(parts) { index, partition ->
                            val readable = partition.readable
                            ListItem(
                                selected = false,
                                onClick = { if (readable) selected = partition else onPicker() },
                                headlineContent = {
                                    val format = if (partition.format == "?") stringResource(R.string.usb_unknown) else partition.format
                                    Text("${partition.scheme} ${index + 1} · $format · " +
                                        Formatter.formatFileSize(context, partition.count * sectorSize))
                                },
                                supportingContent = {
                                    Text(stringResource(if (readable) R.string.explorer_storage_read_only else R.string.usb_provider))
                                }
                            )
                        }
                    } else {
                        itemsIndexed(files) { _, entry ->
                            ListItem(
                                selected = false,
                                onClick = {
                                    when {
                                        entry.directory && folders.size < 64 && folders.none { it.cluster == entry.cluster } ->
                                            folders = folders + entry
                                        entry.directory -> message = resources.getString(R.string.usb_read_failed)
                                        canSaveToDownloads(context) -> candidate = entry
                                        else -> message = resources.getString(R.string.usb_legacy_write)
                                    }
                                },
                                leadingContent = { ExplorerIcon(if (entry.directory) R.drawable.symbol_folder else R.drawable.symbol_download) },
                                headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = if (entry.directory) null else ({ Text(Formatter.formatFileSize(context, entry.size)) })
                            )
                        }
                    }
                }
            }
        }
    }
}
