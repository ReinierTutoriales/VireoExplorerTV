package com.reiniertutoriales.vireoexplorertv

import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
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
                modifier = Modifier.widthIn(min = 420.dp, max = 580.dp).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(item.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (item.size >= 0) Formatter.formatFileSize(context, item.size) else item.mime,
                    color = vireoMutedContent()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VireoOutlinedButton(
                        text = stringResource(R.string.explorer_back),
                        icon = R.drawable.symbol_arrow_back,
                        modifier = Modifier.focusRequester(actionFocus),
                        enabled = enabled,
                        onClick = { onDismiss() }
                    )
                    VireoButton(
                        text = stringResource(
                            when {
                                !item.directory && FileCategory.APK.matches(item) -> R.string.explorer_action_install_apk
                                isZip -> R.string.explorer_action_browse_zip
                                else -> R.string.explorer_action_open
                            }
                        ),
                        enabled = enabled,
                        onClick = { onOpen() }
                    )
                    if (writable && item.flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0) {
                        VireoButton(
                            text = stringResource(R.string.explorer_action_rename),
                            icon = R.drawable.symbol_edit,
                            enabled = enabled,
                            onClick = { onRename() }
                        )
                    }
                    if (writable && item.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0) {
                        VireoButton(
                            text = stringResource(R.string.explorer_action_delete),
                            icon = R.drawable.symbol_delete,
                            enabled = enabled,
                            onClick = { onDelete() }
                        )
                    }
                    if (canCreateChildren) {
                        VireoButton(
                            text = stringResource(R.string.explorer_action_create_zip),
                            icon = R.drawable.symbol_folder_zip,
                            enabled = enabled,
                            onClick = { onCreateZip() }
                        )
                    }
                    if (canCreateChildren && isZip) {
                        VireoButton(
                            text = stringResource(R.string.explorer_action_extract_zip),
                            icon = R.drawable.symbol_folder_zip,
                            enabled = enabled,
                            onClick = { onExtractZip() }
                        )
                    }
                    VireoButton(
                        text = stringResource(R.string.explorer_action_copy),
                        icon = R.drawable.symbol_content_copy,
                        enabled = enabled,
                        onClick = { onCopy() }
                    )
                    if (writable && (if (item.directory) item.flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0 else item.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0)) {
                        VireoButton(
                            text = stringResource(R.string.explorer_action_move),
                            icon = R.drawable.symbol_drive_file_move,
                            enabled = enabled && (!item.directory || item.flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0),
                            onClick = { onMove() }
                        )
                    }
                    VireoOutlinedButton(
                        text = stringResource(R.string.explorer_action_properties),
                        icon = R.drawable.symbol_info,
                        enabled = enabled,
                        onClick = { onProperties() }
                    )
                }
            }
        }
    }
}
