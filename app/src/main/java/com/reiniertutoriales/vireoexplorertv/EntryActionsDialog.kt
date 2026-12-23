package com.reiniertutoriales.vireoexplorertv

import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*

/** Contextual actions of one file or folder, opened with a long press or the Menu key. */
@Composable
internal fun EntryActionsDialog(
    item: Entry,
    enabled: Boolean,
    writable: Boolean,
    canCreateChildren: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCreateZip: () -> Unit,
    onExtractZip: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onProperties: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val actionFocus = remember { FocusRequester() }
    val isZip = !item.directory && item.name.endsWith(".zip", ignoreCase = true)
    androidx.compose.ui.window.Dialog(onDismissRequest = { onDismiss() }) {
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
                modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (item.size >= 0) Formatter.formatFileSize(context, item.size) else item.mime,
                        color = vireoMutedContent()
                    )
                }
                // A vertical menu, as TV contextual actions are: Up/Down walks every action in order and Back closes.
                // The first action takes focus; the destructive one is last and uses the error colour pair.
                val apk = !item.directory && FileCategory.APK.matches(item)
                val media = !item.directory && mediaMime(item.name, item.mime).let { it.startsWith("video/") || it.startsWith("audio/") }
                EntryAction(
                    label = stringResource(
                        when {
                            apk -> R.string.explorer_action_install_apk
                            isZip -> R.string.explorer_action_browse_zip
                            else -> R.string.explorer_action_open
                        }
                    ),
                    icon = when {
                        item.directory -> R.drawable.symbol_folder_filled
                        apk -> R.drawable.symbol_android
                        isZip -> R.drawable.symbol_folder_zip
                        media -> R.drawable.symbol_play_arrow
                        else -> R.drawable.symbol_description
                    },
                    enabled = enabled,
                    modifier = Modifier.focusRequester(actionFocus),
                    onClick = onOpen
                )
                EntryAction(stringResource(R.string.explorer_action_copy), R.drawable.symbol_content_copy, enabled, onClick = onCopy)
                if (writable && (if (item.directory) item.flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0 else item.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0)) {
                    EntryAction(stringResource(R.string.explorer_action_move), R.drawable.symbol_drive_file_move, enabled, onClick = onMove)
                }
                if (writable && item.flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0) {
                    EntryAction(stringResource(R.string.explorer_action_rename), R.drawable.symbol_edit, enabled, onClick = onRename)
                }
                if (canCreateChildren) {
                    EntryAction(stringResource(R.string.explorer_action_create_zip), R.drawable.symbol_folder_zip, enabled, onClick = onCreateZip)
                }
                if (canCreateChildren && isZip) {
                    EntryAction(stringResource(R.string.explorer_action_extract_zip), R.drawable.symbol_folder_zip, enabled, onClick = onExtractZip)
                }
                EntryAction(stringResource(R.string.explorer_action_properties), R.drawable.symbol_info, enabled, onClick = onProperties)
                if (writable && item.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0) {
                    EntryAction(stringResource(R.string.explorer_action_delete), R.drawable.symbol_delete, enabled, destructive = true, onClick = onDelete)
                }
            }
        }
    }
}

@Composable
private fun EntryAction(
    label: String,
    icon: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    DenseListItem(
        selected = false,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier.padding(horizontal = 12.dp),
        leadingContent = { ExplorerIcon(icon, Modifier.size(20.dp)) },
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = if (destructive) {
            ListItemDefaults.colors(
                contentColor = colors.error,
                focusedContainerColor = colors.error,
                focusedContentColor = colors.onError
            )
        } else ListItemDefaults.colors()
    )
}
