package com.reiniertutoriales.vireoexplorertv

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.*

/** Which dialog of the file browser is open and for which entries. */
@Stable
internal class FolderDialogState {
    var search by mutableStateOf(false)
    var newFolder by mutableStateOf(false)
    var rename by mutableStateOf<Entry?>(null)
    var delete by mutableStateOf<List<Entry>?>(null)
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
    val resources = LocalResources.current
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

    val deleting = dialogs.delete
    if (deleting != null && deleting.isNotEmpty()) {
        var reviews by remember(deleting, parent) { mutableStateOf<Map<Uri, TreeSummary>?>(null) }
        LaunchedEffect(deleting, parent) {
            try {
                val snapshots = mutableMapOf<Uri, TreeSummary>()
                for (entry in deleting) {
                    if (!entry.directory) continue
                    val tree = storage.inspectTree(entry, reviewDelete = true)
                    if (tree.limited) {
                        dialogs.delete = null
                        model.error = resources.getString(R.string.explorer_delete_review_incomplete, entry.name)
                        return@LaunchedEffect
                    }
                    snapshots[entry.uri] = tree
                }
                reviews = snapshots
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                dialogs.delete = null
                model.error = resources.getString(R.string.explorer_read_folder_failed)
            }
        }
        val confirmedReviews = reviews
        val single = deleting.singleOrNull()
        val tree = single?.let { confirmedReviews?.get(it.uri) }
        val count = if (tree == null) 0 else tree.files + tree.folders
        val title = when {
            confirmedReviews == null -> stringResource(R.string.explorer_action_delete)
            single == null -> pluralStringResource(R.plurals.explorer_confirm_delete_batch, deleting.size, deleting.size)
            !single.directory -> stringResource(R.string.explorer_confirm_delete_file)
            count > 0 -> stringResource(R.string.explorer_confirm_delete_folder_recursive)
            else -> stringResource(R.string.explorer_confirm_delete_empty_folder)
        }
        val message = when {
            confirmedReviews == null -> stringResource(R.string.explorer_reading_storage)
            single == null -> stringResource(R.string.explorer_confirm_delete_batch_msg)
            tree != null && count > 0 -> pluralStringResource(
                R.plurals.explorer_confirm_delete_folder_recursive_msg,
                count, single.name, count, Formatter.formatFileSize(context, tree.totalBytes)
            )
            else -> single.name
        }
        TvConfirmDialog(
            title = title,
            message = message,
            confirmLabel = if (confirmedReviews == null) null else stringResource(R.string.explorer_action_delete),
            onConfirm = {
                if (confirmedReviews != null) {
                    returnEntries.remove(parent)
                    model.multi = false
                    model.marked = emptySet()
                    model.delete(
                        deleting,
                        reviews = confirmedReviews,
                        focusAfter = focusAfterRemoval(visible, deleting.mapTo(HashSet()) { it.uri }, Entry::uri)
                    )
                }
            },
            onDismiss = { dialogs.delete = null }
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
