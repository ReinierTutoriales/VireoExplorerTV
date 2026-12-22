package com.reiniertutoriales.vireoexplorertv

import android.hardware.usb.UsbDevice
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.tv.material3.*
import androidx.tv.material3.ColorScheme

/** Volumes, authorized and recent folders, or the results of a storage-wide search. */
internal fun LazyListScope.filesPage(
    settings: ExplorerSettings,
    preferences: ExplorerPreferences,
    colors: ColorScheme,
    restingBorder: Border,
    focusBorder: Border,
    usbOnly: Boolean,
    openingExternalFile: Boolean,
    directStorageGranted: Boolean,
    directStorageWritable: Boolean,
    volumes: List<VolumeInfo>,
    partitions: List<VolumeInfo>,
    mountedUsb: List<VolumeInfo>,
    offlineVolumes: List<RecentDrive>,
    devices: List<UsbDevice>,
    authorizedFolders: List<Uri>,
    category: FileCategory?,
    homeSearch: String,
    search: ExplorerSearchState?,
    updateSettings: (suspend () -> Unit) -> Unit,
    onRefreshStorage: () -> Unit,
    onRefreshVolumes: () -> Unit,
    onStorageSettings: () -> Unit,
    onRequestWriteAccess: () -> Unit,
    onPickFolder: (VolumeInfo?) -> Unit,
    onDirectDevice: (UsbDevice) -> Unit,
    onOpenRoot: (Uri) -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenHit: (SearchHit<Entry>) -> Unit,
    onShowFolder: (SearchHit<Entry>) -> Unit,
    onClearCategory: () -> Unit,
    onClearSearch: () -> Unit
) {
    val searching = search != null
    if (usbOnly) {
        item(key = "usb-actions") {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VireoOutlinedButton(
                    text = stringResource(R.string.explorer_refresh),
                    icon = R.drawable.symbol_refresh,
                    onClick = onRefreshStorage
                )
                VireoOutlinedButton(
                    text = stringResource(R.string.cleaner_system_storage),
                    icon = R.drawable.symbol_settings,
                    onClick = onStorageSettings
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
                onClick = { onPickFolder(volume) },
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
                    val context = LocalContext.current
                    val hint = when {
                        volume.state == Environment.MEDIA_CHECKING -> stringResource(R.string.usb_checking)
                        !volume.isMounted -> stringResource(R.string.usb_not_mounted)
                        path != null -> path
                        else -> stringResource(R.string.usb_choose_folder)
                    }
                    val capacity = volume.capacity?.let {
                        stringResource(
                            R.string.usb_space,
                            Formatter.formatFileSize(context, it.available),
                            Formatter.formatFileSize(context, it.total)
                        )
                    }
                    val access = if (volume.readOnly) stringResource(R.string.explorer_storage_read_only) else null
                    Text(
                        listOfNotNull(access, capacity, hint).joinToString(" · "),
                        color = vireoMutedContent()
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
                onClick = { onDirectDevice(device) },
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
                onClick = { onOpenFolder(value) },
                headlineContent = { Text(stringResource(R.string.explorer_recent)) },
                supportingContent = { Text(value.toUri().lastPathSegment.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }
        items(offlineVolumes, key = { "offline:" + it.uuid }) { drive ->
            ListItem(
                selected = false,
                onClick = onRefreshVolumes,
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
            onClick = { onPickFolder(null) }
        )
    }
    if (!directStorageWritable) {
        item {
            Card(
                onClick = onRequestWriteAccess,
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
                            color = vireoAccentContent()
                        )
                        Text(
                            stringResource(R.string.explorer_grant_storage_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = vireoMutedContent()
                        )
                    }
                    Text(
                        stringResource(R.string.explorer_grant_storage_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = vireoAccentContent()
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
                        onClearCategory()
                    }
                }
                if (homeSearch.isNotEmpty()) {
                    ClearFilterButton(homeSearch, R.drawable.symbol_search, enabled = true) {
                        onClearSearch()
                    }
                }
            }
        }
        if (search != null) {
            explorerSearchResults(
                search = search,
                searchingByName = homeSearch.isNotEmpty(),
                enabled = !openingExternalFile,
                onOpen = onOpenHit,
                onShowFolder = onShowFolder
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
                    onClick = { onOpenRoot(uri) },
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
                    onClick = { onOpenFolder(value) },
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
                        Text(parsed.path ?: value, maxLines = 1, overflow = TextOverflow.Ellipsis, color = vireoMutedContent())
                    },
                    shape = ListItemDefaults.shape(VireoCardShape),
                    border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                )
            }
        }
    }
}

@Composable
internal fun ClearFilterButton(label: String, icon: Int, enabled: Boolean, onClear: () -> Unit) {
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
        ),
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
                tint = vireoAccentContent()
            )
        }
    }
}
