package com.reiniertutoriales.vireoexplorertv

import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Date

@Composable
internal fun PropertiesDialog(
    entry: Entry,
    storage: Storage,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val closeFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var metadata by remember(entry.uri) { mutableStateOf<EntryMetadata?>(null) }
    var treeSummary by remember(entry.uri) { mutableStateOf<TreeSummary?>(null) }
    var sha256 by remember(entry.uri) { mutableStateOf<String?>(null) }
    var hashing by remember(entry.uri) { mutableStateOf(false) }
    var hashFailed by remember(entry.uri) { mutableStateOf(false) }

    LaunchedEffect(Unit) { closeFocus.requestFocus() }
    LaunchedEffect(entry.uri) {
        try {
            metadata = storage.inspectMetadata(entry)
            if (entry.directory) treeSummary = storage.inspectTree(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = VireoCardShape,
            colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
            border = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
        ) {
            Column(
                modifier = Modifier.widthIn(min = 420.dp, max = 580.dp).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FileTypeIcon(entry, Modifier.size(32.dp))
                    Text(
                        entry.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    stringResource(
                        R.string.properties_type,
                        if (entry.directory) stringResource(R.string.explorer_type_folder) else entry.mime
                    ),
                    color = vireoMutedContent()
                )
                if (!entry.directory && entry.size >= 0L) {
                    Text(
                        stringResource(
                            R.string.properties_size,
                            Formatter.formatFileSize(context, entry.size),
                            entry.size
                        ),
                        color = vireoAccentContent()
                    )
                }
                treeSummary?.let { summary ->
                    Text(
                        stringResource(
                            R.string.properties_folder_summary,
                            pluralStringResource(R.plurals.files_count, summary.files, summary.files),
                            pluralStringResource(R.plurals.folders_count, summary.folders, summary.folders),
                            Formatter.formatFileSize(context, summary.totalBytes)
                        ),
                        color = vireoAccentContent()
                    )
                }
                metadata?.let { meta ->
                    meta.lastModifiedMs?.let { ts ->
                        val dateText = DateFormat.getMediumDateFormat(context).format(Date(ts)) + " " +
                            DateFormat.getTimeFormat(context).format(Date(ts))
                        Text(stringResource(R.string.properties_modified, dateText), color = vireoMutedContent())
                    }
                    Text(
                        stringResource(R.string.properties_location, meta.location),
                        color = vireoMutedContent(),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        stringResource(
                            R.string.properties_access,
                            stringResource(if (meta.writable) R.string.properties_access_rw else R.string.properties_access_ro)
                        ),
                        color = vireoMutedContent()
                    )
                }
                if (hashFailed) Text(stringResource(R.string.properties_sha256_failed), color = colors.error)
                sha256?.let { digest ->
                    Text(
                        stringResource(R.string.properties_sha256_value, digest),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = vireoAccentContent()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
                ) {
                    if (!entry.directory && sha256 == null) {
                        OutlinedButton(
                            enabled = !hashing,
                            onClick = {
                                hashing = true
                                hashFailed = false
                                scope.launch {
                                    try {
                                        val digest = storage.computeSha256(entry)
                                        // This button goes away with the result, so focus moves first.
                                        closeFocus.requestFocus()
                                        sha256 = digest
                                    }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { hashFailed = true }
                                    finally { hashing = false }
                                }
                            }
                        ) {
                            Text(if (hashing) stringResource(R.string.explorer_working) else stringResource(R.string.properties_sha256_calc))
                        }
                    }
                    Button(
                        modifier = Modifier.focusRequester(closeFocus),
                        onClick = onDismiss
                    ) {
                        Text(stringResource(R.string.explorer_back))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ZipBrowserDialog(
    entry: Entry,
    storage: Storage,
    canExtract: Boolean,
    onExtract: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val closeFocus = remember { FocusRequester() }
    var summary by remember(entry.uri) { mutableStateOf<ZipSummary?>(null) }
    var error by remember(entry.uri) { mutableStateOf<String?>(null) }

    val failedMessage = stringResource(R.string.zip_browser_failed)

    LaunchedEffect(Unit) { closeFocus.requestFocus() }
    LaunchedEffect(entry.uri) {
        try {
            summary = storage.inspectZip(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = failedMessage
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = VireoCardShape,
            colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
            border = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
        ) {
            Column(
                modifier = Modifier.widthIn(min = 460.dp, max = 640.dp).heightIn(max = 520.dp).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.zip_browser_title, entry.name),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                summary?.let { loaded ->
                    Text(
                        pluralStringResource(
                            R.plurals.zip_browser_summary,
                            loaded.items.size,
                            loaded.items.size,
                            Formatter.formatFileSize(context, loaded.totalBytes)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = vireoAccentContent()
                    )
                }
                error?.let { Text(it, color = vireoErrorContent()) }
                if (summary == null && error == null) {
                    Text(stringResource(R.string.explorer_reading_storage), color = vireoMutedContent())
                }
                summary?.let { loaded ->
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(loaded.items, key = { it.path + ":" + it.directory }) { item ->
                            ListItem(
                                selected = false,
                                onClick = {},
                                leadingContent = {
                                    val tone = vireoEntryTone(item.directory, item.path)
                                    Icon(
                                        painterResource(
                                            if (item.directory) R.drawable.symbol_folder_filled
                                            else FileCategory.entries.firstOrNull { it.matches(false, item.path, "") }?.icon
                                                ?: R.drawable.symbol_description
                                        ),
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                        tint = tone.icon
                                    )
                                },
                                headlineContent = {
                                    Text(item.path, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                trailingContent = if (!item.directory && item.size >= 0L) {
                                    {
                                        Text(
                                            Formatter.formatFileSize(context, item.size),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = vireoAccentContent()
                                        )
                                    }
                                } else null,
                                shape = ListItemDefaults.shape(VireoInputShape)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
                ) {
                    OutlinedButton(
                        modifier = Modifier.focusRequester(closeFocus),
                        onClick = onDismiss
                    ) {
                        Text(stringResource(R.string.explorer_back))
                    }
                    if (canExtract && summary != null) {
                        Button(onClick = { onDismiss(); onExtract() }) {
                            Text(stringResource(R.string.explorer_action_extract_zip))
                        }
                    }
                }
            }
        }
    }
}
