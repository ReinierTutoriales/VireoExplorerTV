package com.reiniertutoriales.vireoexplorertv

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.*

/** Which dialog of the file browser is open and for which entries. */
@Stable
internal class FolderDialogState {
    var search by mutableStateOf(false)
    var newFolder by mutableStateOf(false)
    var rename by mutableStateOf<Entry?>(null)
    var delete by mutableStateOf<Pair<Entry, TreeSummary?>?>(null)
    var batchDelete by mutableStateOf<List<Entry>?>(null)
    var createZip by mutableStateOf<Entry?>(null)
    var createZipBatch by mutableStateOf<List<Entry>?>(null)
    var extractZip by mutableStateOf<Entry?>(null)
    var browseZip by mutableStateOf<Entry?>(null)
    var properties by mutableStateOf<Entry?>(null)

    /** Closes the dialogs that act on the open folder, for example when its drive is removed. */
    fun closeFolderActions() {
        search = false
        newFolder = false
        rename = null
        delete = null
        batchDelete = null
        createZip = null
        createZipBatch = null
        extractZip = null
    }
}

@Composable
internal fun FolderDialogs(
    dialogs: FolderDialogState,
    model: ExplorerModel,
    parent: Uri,
    visible: List<Entry>,
    returnEntries: MutableMap<Uri, Uri>
) {
    val context = LocalContext.current
    val storage = model.storage
    val invalidNameMsg = stringResource(R.string.explorer_invalid_name)
    if (dialogs.search) {
        TvInputDialog(
            title = stringResource(R.string.explorer_search),
            label = stringResource(R.string.explorer_search),
            initial = model.search,
            confirmLabel = stringResource(R.string.explorer_ok),
            onConfirm = { model.search = it.trim() },
            onDismiss = { dialogs.search = false }
        )
    }

    if (dialogs.newFolder) {
        TvInputDialog(
            title = stringResource(R.string.explorer_new_folder),
            label = stringResource(R.string.explorer_folder_name_label),
            initial = "",
            confirmLabel = stringResource(R.string.explorer_ok),
            validate = { if (!validName(it)) invalidNameMsg else null },
            onConfirm = { name -> model.mutate { model.focusRequest = storage.create(parent, name) } },
            onDismiss = { dialogs.newFolder = false }
        )
    }

    val renaming = dialogs.rename
    if (renaming != null) {
        TvInputDialog(
            title = stringResource(R.string.explorer_action_rename),
            label = stringResource(R.string.explorer_new_name_label),
            initial = renaming.name,
            confirmLabel = stringResource(R.string.explorer_ok),
            validate = { if (!validName(it)) invalidNameMsg else null },
            onConfirm = { name -> model.mutate { model.focusRequest = storage.rename(renaming, name) } },
            onDismiss = { dialogs.rename = null }
        )
    }

    val deletingPair = dialogs.delete
    if (deletingPair != null) {
        val (deleting, tree) = deletingPair
        val nonEmptyDir = deleting.directory && tree != null && (tree.files + tree.folders) > 0
        val title = when {
            !deleting.directory -> stringResource(R.string.explorer_confirm_delete_file)
            nonEmptyDir -> stringResource(R.string.explorer_confirm_delete_folder_recursive)
            else -> stringResource(R.string.explorer_confirm_delete_empty_folder)
        }
        val message = if (nonEmptyDir) {
            pluralStringResource(
                R.plurals.explorer_confirm_delete_folder_recursive_msg,
                tree.files + tree.folders,
                deleting.name,
                tree.files + tree.folders,
                Formatter.formatFileSize(context, tree.totalBytes)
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
            onDismiss = { dialogs.delete = null }
        )
    }

    val batchDeleting = dialogs.batchDelete
    if (batchDeleting != null && batchDeleting.isNotEmpty()) {
        TvConfirmDialog(
            title = pluralStringResource(R.plurals.explorer_confirm_delete_batch, batchDeleting.size, batchDeleting.size),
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
            onDismiss = { dialogs.batchDelete = null }
        )
    }

    val creatingZip = dialogs.createZip
    if (creatingZip != null) {
        TvConfirmDialog(
            title = stringResource(R.string.explorer_confirm_create_zip),
            message = creatingZip.name + ".zip",
            confirmLabel = stringResource(R.string.explorer_confirm_create_Action),
            onConfirm = { model.archive { progress -> storage.createZip(creatingZip, parent, progress) } },
            onDismiss = { dialogs.createZip = null }
        )
    }

    val creatingBatchZip = dialogs.createZipBatch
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
            onDismiss = { dialogs.createZipBatch = null }
        )
    }

    val extractingZip = dialogs.extractZip
    if (extractingZip != null) {
        TvConfirmDialog(
            title = stringResource(R.string.explorer_confirm_extract_zip),
            message = stringResource(R.string.explorer_confirm_extract_msg),
            confirmLabel = stringResource(R.string.explorer_confirm_extract_action),
            onConfirm = { model.archive { progress -> storage.extractZip(extractingZip, parent, progress) } },
            onDismiss = { dialogs.extractZip = null }
        )
    }
}
