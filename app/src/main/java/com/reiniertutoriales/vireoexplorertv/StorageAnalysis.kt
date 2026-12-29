package com.reiniertutoriales.vireoexplorertv

import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StorageAnalysis(
    storage: Storage,
    root: Uri,
    writable: Boolean,
    onNavigate: (ExplorerPage) -> Unit,
    onClose: () -> Unit
) {
    var result by remember(root) { mutableStateOf<ScanResult?>(null) }
    var error by remember(root) { mutableStateOf<String?>(null) }
    var mode by remember { mutableIntStateOf(2) }
    var revision by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf(false) }
    var selected by remember(root) { mutableStateOf<Set<Uri>>(emptySet()) }
    var removed by remember(root) { mutableIntStateOf(0) }
    var removedBytes by remember(root) { mutableLongStateOf(0L) }
    var failed by remember(root) { mutableIntStateOf(0) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var batchErrors by remember(root) { mutableStateOf<Map<Uri, String>>(emptyMap()) }
    var confirmDuplicateDelete by remember { mutableStateOf<Pair<Entry, Entry>?>(null) }
    var confirmLargestDelete by remember { mutableStateOf<Entry?>(null) }

    fun finishRemoval() {
        // Retire the old review before re-enabling controls; the rescan runs asynchronously.
        result = null
        revision++
        deleting = false
    }

    fun recordRemoval(entry: Entry) {
        removed++
        if (!entry.directory && entry.size >= 0) {
            removedBytes += entry.size
        }
    }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = MaterialTheme.colorScheme
    val backFocus = remember { FocusRequester() }
    val deleteSelectedFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { backFocus.requestFocus() }
    BackHandler { if (!deleting) onClose() }
    LaunchedEffect(root, revision) {
        try {
            val scanned = storage.scan(root)
            result = scanned
            if (revision > 0) backFocus.requestFocus()
            if (scanned.candidates.isEmpty() && scanned.largest.isNotEmpty() && mode == 2) {
                mode = 0
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = resources.getString(R.string.app_manager_storage_unavailable)
        }
    }

    val report = result
    var duplicates by remember(report) { mutableStateOf<DuplicateScan?>(null) }
    var duplicateError by remember(report) { mutableStateOf(false) }
    var extendedDuplicateScan by remember(report) { mutableStateOf(false) }
    LaunchedEffect(report, mode, extendedDuplicateScan) {
        if (report != null && mode == 1 && duplicates == null) {
            duplicateError = false
            try { duplicates = storage.scanDuplicates(report.files, extendedDuplicateScan) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { duplicateError = true }
        }
    }
    fun canReviewDelete(entry: Entry): Boolean = writable && entry.cleanupStamp != null &&
        (if (entry.directory) entry.uri.scheme == "file" else entry.size >= 0) &&
        entry.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0
    fun canDeleteReviewed(entry: Entry): Boolean = canReviewDelete(entry) &&
        entry.hasDeletionReview(Build.VERSION.SDK_INT)
    fun location(entry: Entry): String = if (entry.uri.scheme == "file") entry.uri.path.orEmpty()
        else runCatching { DocumentsContract.getDocumentId(entry.uri) }.getOrElse { entry.uri.toString() }
    val bulkUris = remember(report, writable) {
        report?.candidates.orEmpty().filter { canDeleteReviewed(it) && isConservativeCleanupCandidate(it.name, it.directory) }
            .map { it.uri }.toSet()
    }
    val targets = remember(report, selected, writable) {
        report?.candidates.orEmpty().filter {
            it.uri in selected && canDeleteReviewed(it)
        }
    }

    val firstReviewableCandidate = remember(report, writable) {
        report?.candidates?.firstOrNull { canDeleteReviewed(it) }?.uri
    }

    if (confirmBatchDelete && targets.isNotEmpty()) {
        TvConfirmDialog(
            title = stringResource(R.string.analysis_confirm_selected_title),
            message = pluralStringResource(
                R.plurals.analysis_confirm_selected,
                targets.size,
                targets.size,
                Formatter.formatFileSize(context, targets.sumOf { it.size.coerceAtLeast(0L) })
            ),
            confirmLabel = stringResource(R.string.explorer_action_delete),
            onConfirm = {
                deleting = true
                scope.launch {
                    val reviewErrors = LinkedHashMap<Uri, String>()
                    val processed = mutableSetOf<Uri>()
                    try {
                        for (entry in targets) {
                            try {
                                storage.cleanCandidate(entry)
                                recordRemoval(entry)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed++
                                reviewErrors[entry.uri] = resources.getString(R.string.analysis_item_changed)
                            }
                            processed.add(entry.uri)
                        }
                        error = if (reviewErrors.isNotEmpty()) resources.getQuantityString(
                            R.plurals.analysis_batch_failed, reviewErrors.size, reviewErrors.size
                        ) else null
                    } finally {
                        batchErrors = (batchErrors - processed) + reviewErrors
                        // Failed items remain visible, but a changed or inaccessible item
                        // cannot inherit the user's confirmation for the previous snapshot.
                        selected = selected - processed
                        finishRemoval()
                    }
                }
            },
            onDismiss = { confirmBatchDelete = false }
        )
    }

    val duplicatePair = confirmDuplicateDelete
    if (duplicatePair != null) {
        val (entry, keep) = duplicatePair
        TvConfirmDialog(
            title = stringResource(R.string.analysis_confirm_duplicate_title),
            message = stringResource(R.string.analysis_confirm_duplicate_msg, entry.name, keep.name),
            confirmLabel = stringResource(R.string.explorer_action_delete),
            onConfirm = {
                deleting = true
                scope.launch {
                    try {
                        storage.removeDuplicate(entry, keep)
                        recordRemoval(entry)
                        error = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed++
                        error = resources.getString(R.string.analysis_item_changed)
                    } finally {
                        finishRemoval()
                    }
                }
            },
            onDismiss = { confirmDuplicateDelete = null }
        )
    }

    val singleLargest = confirmLargestDelete
    if (singleLargest != null) {
        TvConfirmDialog(
            title = stringResource(R.string.analysis_confirm_large_title),
            message = "${singleLargest.name} (${Formatter.formatFileSize(context, singleLargest.size.coerceAtLeast(0L))})",
            confirmLabel = stringResource(R.string.explorer_action_delete),
            onConfirm = {
                deleting = true
                scope.launch {
                    try {
                        storage.deleteReviewedLargeFile(singleLargest)
                        recordRemoval(singleLargest)
                        error = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed++
                        error = resources.getString(R.string.analysis_item_changed)
                    } finally {
                        finishRemoval()
                    }
                }
            },
            onDismiss = { confirmLargestDelete = null }
        )
    }

    val restingBorder = Border(BorderStroke(1.dp, colors.borderVariant), shape = VireoCardShape)
    val selectedBorder = Border(BorderStroke(1.dp, colors.primary), shape = VireoCardShape)
    val focusBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)

    ExplorerNavigation(
        page = ExplorerPage.CLEANER,
        enabled = !deleting,
        onNavigate = { dest ->
            if (!deleting && dest != ExplorerPage.CLEANER) {
                onClose()
                onNavigate(dest)
            }
        }
    ) {
        Column(
            Modifier.fillMaxSize().padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VireoOutlinedButton(
                    text = stringResource(R.string.explorer_back),
                    icon = R.drawable.symbol_arrow_back,
                    modifier = Modifier.focusRequester(backFocus),
                    enabled = !deleting,
                    onClick = onClose
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.analysis_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (report != null) {
                        Text(
                            pluralStringResource(
                                R.plurals.analysis_summary,
                                report.count,
                                report.count,
                                Formatter.formatFileSize(context, report.bytes)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (report != null) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ExplorerOption(
                        selected = mode == 2,
                        enabled = !deleting,
                        onClick = { mode = 2 }
                    ) {
                        Text(stringResource(R.string.analysis_tab_candidates, report.candidates.size))
                    }
                    ExplorerOption(
                        selected = mode == 0,
                        enabled = !deleting,
                        onClick = { mode = 0 }
                    ) {
                        Text(stringResource(R.string.analysis_tab_largest, report.largest.size))
                    }
                    ExplorerOption(
                        selected = mode == 1,
                        enabled = !deleting,
                        onClick = { mode = 1 }
                    ) {
                        Text(duplicates?.let { stringResource(R.string.analysis_tab_duplicates, it.groups.size) }
                            ?: stringResource(R.string.analysis_duplicates_unscanned))
                    }
                }
            }

            if (removed > 0 || failed > 0) {
                Text(
                    if (failed > 0) {
                        stringResource(
                            R.string.analysis_freed_with_failures,
                            Formatter.formatFileSize(context, removedBytes),
                            pluralStringResource(R.plurals.deleted_count, removed, removed),
                            pluralStringResource(R.plurals.failed_count, failed, failed)
                        )
                    } else {
                        stringResource(
                            R.string.analysis_freed_summary,
                            Formatter.formatFileSize(context, removedBytes),
                            pluralStringResource(R.plurals.deleted_count, removed, removed)
                        )
                    },
                    color = colors.primary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            val deepScan = duplicates.takeIf { mode == 1 }
            if (report?.limited == true || deepScan?.limited == true ||
                (report?.failures ?: 0) + (deepScan?.failures ?: 0) > 0) {
                Text(stringResource(R.string.analysis_partial, (report?.failures ?: 0) + (deepScan?.failures ?: 0)),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            error?.let { Text(it, color = colors.error) }
            if (deleting) Text(stringResource(R.string.explorer_working), color = colors.primary)
            if (report == null && error == null) {
                Surface(
                    shape = VireoCardShape,
                    colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                    border = restingBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.analysis_scanning),
                        Modifier.padding(24.dp),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }

            if (report != null) {
                when (mode) {
                    2 -> {
                        if (report.candidates.isNotEmpty() && writable) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (bulkUris.isNotEmpty()) {
                                    val allLowRiskSelected = selected.containsAll(bulkUris)
                                    ExplorerOption(
                                        selected = allLowRiskSelected,
                                        enabled = !deleting,
                                        onClick = {
                                            selected = if (allLowRiskSelected) selected - bulkUris else selected + bulkUris
                                        },
                                        leadingIcon = { ExplorerIcon(R.drawable.symbol_checklist) }
                                    ) {
                                        Text(if (allLowRiskSelected) stringResource(R.string.analysis_clear_all)
                                            else stringResource(R.string.analysis_select_low_risk, bulkUris.size))
                                    }
                                }
                                if (targets.isNotEmpty()) {
                                    VireoButton(
                                        text = stringResource(R.string.analysis_delete_selected, targets.size),
                                        modifier = Modifier.focusRequester(deleteSelectedFocus),
                                        icon = R.drawable.symbol_delete,
                                        enabled = !deleting,
                                        onClick = { confirmBatchDelete = true }
                                    )
                                }
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (report.candidates.isEmpty()) {
                                item {
                                    Text(
                                        stringResource(R.string.analysis_no_candidates),
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 12.dp)
                                    )
                                }
                            }
                            items(report.candidates, key = { it.uri.toString() }) { entry ->
                                val isSelected = entry.uri in selected
                                val canDelete = !deleting && canDeleteReviewed(entry)
                                ListItem(
                                    modifier = if (canDelete && entry.uri == firstReviewableCandidate && targets.isNotEmpty()) {
                                        // The wide list item cannot reliably find the narrower action by geometry.
                                        Modifier.focusProperties { up = deleteSelectedFocus }
                                    } else Modifier,
                                    selected = isSelected,
                                    enabled = canDelete,
                                    onClick = {
                                        selected = if (isSelected) selected - entry.uri else selected + entry.uri
                                    },
                                    leadingContent = {
                                        val tone = vireoEntryTone(entry.directory, entry.name, entry.mime)
                                        Box(
                                            Modifier.size(44.dp).background(tone.container, VireoThumbnailShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            FileTypeIcon(entry, iconSize = 24.dp)
                                        }
                                    },
                                    headlineContent = {
                                        Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        Column {
                                            Text(batchErrors[entry.uri] ?: if (!canDeleteReviewed(entry)) stringResource(R.string.analysis_review_unavailable)
                                                else if (entry.directory) stringResource(R.string.analysis_empty_folder)
                                                else cleanupReason(entry.name).orEmpty(), color = vireoMutedContent())
                                            Text(location(entry), color = vireoMutedContent(),
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    },
                                    trailingContent = {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (!entry.directory && entry.size >= 0) {
                                                Text(
                                                    Formatter.formatFileSize(context, entry.size),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = vireoAccentContent()
                                                )
                                            }
                                            if (isSelected) {
                                                Box(
                                                    Modifier.size(26.dp).background(colors.primary, VireoPillShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        painterResource(R.drawable.symbol_check),
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp),
                                                        tint = colors.onPrimary
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    shape = ListItemDefaults.shape(VireoCardShape),
                                    border = ListItemDefaults.border(
                                        border = restingBorder,
                                        selectedBorder = selectedBorder,
                                        focusedBorder = focusBorder,
                                        focusedSelectedBorder = focusBorder
                                    )
                                )
                            }
                        }
                    }
                    1 -> {
                        val skipped = duplicates?.skipped ?: 0
                        if (skipped > 0) {
                            Text(
                                pluralStringResource(R.plurals.analysis_duplicate_skipped, skipped, skipped),
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (!extendedDuplicateScan) {
                                VireoOutlinedButton(
                                    text = stringResource(R.string.analysis_duplicate_extend),
                                    icon = R.drawable.symbol_search,
                                    enabled = !deleting,
                                    onClick = {
                                        duplicates = null
                                        extendedDuplicateScan = true
                                    }
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val groups = duplicates?.groups
                            if (groups.isNullOrEmpty()) {
                                item {
                                    Text(
                                        stringResource(
                                            when {
                                                duplicateError -> R.string.analysis_duplicate_scan_failed
                                                groups == null -> R.string.analysis_scanning
                                                else -> R.string.analysis_no_duplicates
                                            }
                                        ),
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 12.dp)
                                    )
                                }
                            }
                            items(groups.orEmpty(), key = { it.first().uri.toString() }) { group ->
                                val keep = group.first()
                                val eachSize = Formatter.formatFileSize(context, keep.size.coerceAtLeast(0L))
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        pluralStringResource(R.plurals.analysis_duplicate_group_header, group.size, group.size, eachSize, keep.name),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.primary
                                    )
                                    group.drop(1).forEach { entry ->
                                        ListItem(
                                            selected = false,
                                            enabled = !deleting && canReviewDelete(entry) && keep.cleanupStamp != null,
                                            onClick = { confirmDuplicateDelete = entry to keep },
                                            leadingContent = {
                                                val tone = vireoEntryTone(entry.directory, entry.name, entry.mime)
                                                Box(
                                                    Modifier.size(44.dp).background(tone.container, VireoThumbnailShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    FileTypeIcon(entry, iconSize = 24.dp)
                                                }
                                            },
                                            headlineContent = {
                                                Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            },
                                            supportingContent = {
                                                Text(location(entry), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            },
                                            trailingContent = {
                                                Text(eachSize, color = vireoAccentContent(), style = MaterialTheme.typography.labelLarge)
                                            },
                                            shape = ListItemDefaults.shape(VireoCardShape),
                                            border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (report.largest.isEmpty()) {
                                item {
                                    Text(
                                        stringResource(R.string.analysis_no_files),
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 12.dp)
                                    )
                                }
                            }
                            items(report.largest, key = { it.uri.toString() }) { entry ->
                                val canDelete = !deleting && canDeleteReviewed(entry)
                                ListItem(
                                    selected = false,
                                    enabled = canDelete,
                                    onClick = { if (canDelete) confirmLargestDelete = entry },
                                    leadingContent = {
                                        val tone = vireoEntryTone(entry.directory, entry.name, entry.mime)
                                        Box(
                                            Modifier.size(44.dp).background(tone.container, VireoThumbnailShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            FileTypeIcon(entry, iconSize = 24.dp)
                                        }
                                    },
                                    headlineContent = {
                                        Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        Text(
                                            location(entry),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = vireoMutedContent()
                                        )
                                    },
                                    trailingContent = {
                                        Text(
                                            Formatter.formatFileSize(context, entry.size.coerceAtLeast(0L)),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = vireoAccentContent()
                                        )
                                    },
                                    shape = ListItemDefaults.shape(VireoCardShape),
                                    border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
