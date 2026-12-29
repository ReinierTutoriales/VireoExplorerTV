package com.reiniertutoriales.vireoexplorertv

import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*

/** The open folder: toolbar, filters, selection, transfer status and its list or grid. */
@Composable
internal fun FolderScreen(
    model: ExplorerModel,
    parent: Uri,
    settings: ExplorerSettings,
    dialogs: FolderDialogState,
    folderAccess: StorageAccessState,
    readOnlyVolume: Boolean,
    writable: Boolean,
    canCreateChildren: Boolean,
    category: FileCategory?,
    homeSearch: String,
    openingExternalFile: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
    returnEntries: MutableMap<Uri, Uri>,
    updateSettings: (suspend () -> Unit) -> Unit,
    openEntry: (Entry) -> Unit,
    onRequestDelete: (Entry) -> Unit,
    onCancelExternalOpen: () -> Unit,
    onCategory: (FileCategory?) -> Unit,
    onClearHomeSearch: () -> Unit,
    onNavigate: (ExplorerPage) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val preferences = model.preferences
    val sortLabels = explorerSortLabels()
    val folderEntries = model.entriesFor(parent)
    val visible = model.visibleFor(parent)
    val listingPending = model.listingPending

    val primaryFocus = remember { FocusRequester() }
    val toolsFocus = remember { FocusRequester() }
    var showFolderTools by remember(parent) { mutableStateOf(false) }
    FolderDialogs(dialogs, model, parent, visible, returnEntries)

    val actionsOpen = model.selected != null
    LaunchedEffect(parent, model.revision) {
        model.loadAvailableSpace(parent)
    }

    fun backFromFolder() {
        if (model.mutating) return
        when {
            openingExternalFile -> onCancelExternalOpen()
            actionsOpen -> model.selected = null
            model.multi -> { model.multi = false; model.marked = emptySet() }
            showFolderTools -> {
                showFolderTools = false
                toolsFocus.requestFocus()
            }
            model.search.isNotEmpty() -> model.search = ""
            else -> model.path = model.path.dropLast(1)
        }
    }
    LaunchedEffect(parent, model.busy, listingPending, visible.isEmpty()) {
        if (!model.busy && !listingPending && visible.isEmpty()) {
            primaryFocus.requestFocus()
        }
    }
    BackHandler { backFromFolder() }

    model.selected?.let { item ->
        EntryActionsDialog(
            item = item,
            enabled = !model.mutating,
            writable = writable,
            canCreateChildren = canCreateChildren,
            onDismiss = { model.selected = null },
            onOpen = { model.selected = null; openEntry(item) },
            onRename = { model.selected = null; dialogs.rename = item },
            onDelete = { model.selected = null; onRequestDelete(item) },
            onCreateZip = { model.selected = null; dialogs.createZip = item },
            onExtractZip = { model.selected = null; dialogs.extractZip = item },
            onCopy = { model.clipboard = listOf(item) to false; model.selected = null },
            onMove = {
                model.clipboardParent = parent
                model.clipboard = listOf(item) to true
                model.selected = null
            },
            onProperties = { model.selected = null; dialogs.properties = item }
        )
    }

    val isFavorite = parent.toString() in settings.favorites
    var focusedUri by remember(parent) { mutableStateOf<Uri?>(null) }
    var showDetailsPanel by remember(parent) { mutableStateOf(false) }
    val detailsToggleFocus = remember { FocusRequester() }
    fun closeFolderDetails() {
        showDetailsPanel = false
        detailsToggleFocus.requestFocus()
    }
    val detailsReady = !model.mutating && !model.busy && !listingPending && !model.multi && !openingExternalFile
    // Read on demand (key handlers, the details panel) so a D-pad move does not recompose the whole screen.
    fun focusedEntry(): Entry? = visible.firstOrNull { it.uri == focusedUri } ?: visible.firstOrNull()

    FolderWorkspace(
        enabled = !model.mutating,
        showDetails = showDetailsPanel,
        onCloseDetails = ::closeFolderDetails,
        onNavigate = { destination ->
            if (destination != ExplorerPage.FILES && !model.mutating && !openingExternalFile) {
                model.selected = null
                model.multi = false
                model.marked = emptySet()
                onNavigate(destination)
            }
        },
        details = {
            val focusedEntry = remember(visible, focusedUri) { focusedEntry() }
            val moveSupported = focusedEntry?.let {
                writable && it.flags and (if (it.directory) DocumentsContract.Document.FLAG_SUPPORTS_MOVE
                else DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0
            } == true
            FolderDetails(
                entry = focusedEntry,
                enabled = detailsReady,
                canMove = moveSupported,
                onOpen = { focusedEntry?.let { openEntry(it) } },
                onCopy = { focusedEntry?.let { model.clipboard = listOf(it) to false } },
                onMove = {
                    focusedEntry?.let {
                        model.clipboardParent = parent
                        model.clipboard = listOf(it) to true
                    }
                },
                onProperties = { focusedEntry?.let { dialogs.properties = it } },
                onMore = { focusedEntry?.let { model.selected = it } }
            )
        }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Menu -> {
                            val focusedEntry = focusedEntry()
                            if (detailsReady && focusedEntry != null) {
                                returnEntries[parent] = focusedEntry.uri
                                model.selected = focusedEntry
                                true
                            } else false
                        }
                        Key.Info -> {
                            val focusedEntry = focusedEntry()
                            if (detailsReady && focusedEntry != null) {
                                dialogs.properties = focusedEntry
                                true
                            } else false
                        }
                        else -> false
                    }
                },
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VireoOutlinedButton(
                    text = stringResource(R.string.explorer_back),
                    icon = R.drawable.symbol_arrow_back,
                    modifier = Modifier.focusRequester(primaryFocus),
                    enabled = !model.mutating,
                    onClick = ::backFromFolder
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        model.path.last().second,
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val freeFormatted = model.freeBytes?.let { free ->
                        stringResource(R.string.explorer_free_space, Formatter.formatFileSize(context, free))
                    }
                    val breadcrumb = listOfNotNull(
                        compactFolderPath(model.path.dropLast(1).map { it.second }).ifEmpty { null },
                        freeFormatted
                    ).joinToString("  ·  ")
                    if (breadcrumb.isNotEmpty()) {
                        Text(
                            breadcrumb,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    enabled = !model.mutating,
                    onClick = { dialogs.search = true }
                ) {
                    ExplorerIcon(R.drawable.symbol_search, description = stringResource(R.string.explorer_search))
                }
                IconButton(modifier = Modifier.focusRequester(toolsFocus), enabled = !model.mutating,
                    onClick = { showFolderTools = !showFolderTools }) {
                    ExplorerIcon(R.drawable.symbol_tune, description = stringResource(R.string.explorer_folder_tools))
                }
                ExplorerLayoutButton(settings.grid, !model.mutating) {
                    focusedUri?.let { returnEntries[parent] = it }
                    updateSettings { preferences.toggleGrid() }
                }
                IconButton(
                    enabled = !model.mutating,
                    modifier = Modifier.focusRequester(detailsToggleFocus),
                    onClick = { if (showDetailsPanel) closeFolderDetails() else showDetailsPanel = true }
                ) {
                    ExplorerIcon(R.drawable.symbol_info, description = stringResource(R.string.properties_title))
                }
            }

            if (showFolderTools) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating,
                        onClick = { updateSettings { preferences.nextSort() } },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_sort) }
                    ) {
                        Text(sortLabels[settings.sort])
                    }
                    ExplorerOption(
                        selected = settings.showHidden,
                        enabled = !model.mutating,
                        onClick = { updateSettings { preferences.toggleShowHidden() } },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_visibility) }
                    ) {
                        Text(stringResource(R.string.explorer_show_hidden))
                    }
                    if (canCreateChildren) {
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating && !model.busy,
                            onClick = { dialogs.newFolder = true },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_create_new_folder) }
                        ) {
                            Text(stringResource(R.string.explorer_new_folder))
                        }
                    }
                    ExplorerOption(
                        selected = model.multi,
                        enabled = !model.mutating && !model.busy,
                        onClick = {
                            model.multi = !model.multi
                            model.marked = emptySet()
                        },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_checklist) }
                    ) {
                        Text(stringResource(if (model.multi) R.string.explorer_cancel_selection else R.string.explorer_select_multiple))
                    }
                    ExplorerOption(
                        selected = isFavorite,
                        enabled = !model.mutating,
                        onClick = { updateSettings { preferences.toggleFavorite(parent.toString()) } },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_star) }
                    ) {
                        Text(stringResource(R.string.explorer_favorites))
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating && !model.busy,
                        onClick = { model.scanOpen = true },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_cleaning_services) }
                    ) {
                        Text(stringResource(R.string.explorer_analyze_folder))
                    }
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating,
                        onClick = { model.error = null; forgetFailedThumbnails(); model.revision++ },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_refresh) }
                    ) {
                        Text(stringResource(R.string.explorer_refresh))
                    }
                }

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ExplorerOption(
                        selected = category == null,
                        enabled = !model.mutating,
                        onClick = { onCategory(null) }
                    ) { Text(stringResource(R.string.explorer_filter_all)) }
                    listOf(FileCategory.VIDEO, FileCategory.AUDIO, FileCategory.IMAGE, FileCategory.DOCUMENT, FileCategory.ZIP, FileCategory.APK).forEach { filter ->
                        ExplorerOption(
                            selected = category == filter,
                            enabled = !model.mutating,
                            onClick = { onCategory(if (category == filter) null else filter) },
                            leadingIcon = { ExplorerIcon(filter.icon) }
                        ) {
                            Text(stringResource(filter.label))
                        }
                    }
                }
            }

            if (category != null || homeSearch.isNotEmpty() || model.search.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    category?.let { active ->
                        ClearFilterButton(stringResource(active.label), active.icon, enabled = !model.mutating) {
                            onCategory(null)
                            primaryFocus.requestFocus()
                        }
                    }
                    if (homeSearch.isNotEmpty()) {
                        ClearFilterButton(homeSearch, R.drawable.symbol_search, enabled = !model.mutating) {
                            onClearHomeSearch()
                            primaryFocus.requestFocus()
                        }
                    }
                    if (model.search.isNotEmpty()) {
                        ClearFilterButton(model.search, R.drawable.symbol_search, enabled = !model.mutating) {
                            model.search = ""
                            primaryFocus.requestFocus()
                        }
                    }
                }
            }

            if (openingExternalFile) Text(stringResource(R.string.explorer_exporting))
            model.error?.let { Text(it, color = colors.error) }
            if (readOnlyVolume || folderAccess == StorageAccessState.READ_ONLY) {
                Text(stringResource(R.string.explorer_storage_read_only), color = colors.onSurfaceVariant)
            }
            if (model.busy) Text(stringResource(R.string.explorer_reading_storage), color = colors.onSurfaceVariant)
            else if (model.loadingMore) Text(stringResource(R.string.explorer_loading_more), color = colors.onSurfaceVariant)
            if (model.mutating) Text(stringResource(R.string.explorer_working), color = colors.primary)

            val pending = model.clipboard
            if (pending != null) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val namesSummary = pending.first.joinToString(limit = 2) { it.name }
                    Text(
                        stringResource(
                            if (pending.second) R.string.explorer_clipboard_move_prefix else R.string.explorer_clipboard_copy_prefix,
                            namesSummary
                        ),
                        color = colors.primary,
                        style = MaterialTheme.typography.titleSmall
                    )
                    VireoButton(
                        text = stringResource(R.string.explorer_action_paste_here),
                        icon = R.drawable.symbol_content_paste,
                        enabled = canCreateChildren && !model.mutating && !model.busy,
                        onClick = { model.paste(parent) }
                    )
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating,
                        onClick = {
                            model.conflictPolicy = ConflictPolicy.entries[(model.conflictPolicy.ordinal + 1) % ConflictPolicy.entries.size]
                        }
                    ) { Text(stringResource(model.conflictPolicy.label)) }
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating,
                        onClick = { model.clipboard = null }
                    ) { Text(stringResource(R.string.explorer_action_clear)) }
                }
            }

            if (model.transferJob != null) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val progress by model.progress.collectAsStateWithLifecycle()
                    Text(transferProgressLabel(progress), color = colors.primary)
                    ExplorerOption(selected = false, onClick = { model.transferJob?.cancel() }) {
                        Text(stringResource(R.string.explorer_cancel))
                    }
                }
            }

            if (model.multi) {
                val batch = remember(folderEntries, model.marked) {
                    folderEntries.filter { it.uri in model.marked }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        pluralStringResource(R.plurals.explorer_selected_count, batch.size, batch.size),
                        color = colors.primary,
                        style = MaterialTheme.typography.titleSmall
                    )
                    ExplorerOption(
                        selected = batch.size == visible.size && visible.isNotEmpty(),
                        enabled = !model.mutating && !model.busy && !listingPending,
                        onClick = {
                            model.marked = if (batch.size == visible.size) emptySet() else visible.map { it.uri }.toSet()
                        }
                    ) { Text(stringResource(R.string.explorer_select_all_visible, visible.size)) }
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating && batch.isNotEmpty(),
                        onClick = { model.clipboard = batch to false; model.multi = false; model.marked = emptySet() },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_content_copy) }
                    ) { Text(stringResource(R.string.explorer_action_copy)) }
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating && writable && batch.isNotEmpty() &&
                            batch.all { if (it.directory) it.flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0 else it.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0 },
                        onClick = { model.clipboardParent = parent; model.clipboard = batch to true; model.multi = false; model.marked = emptySet() },
                        leadingIcon = { ExplorerIcon(R.drawable.symbol_drive_file_move) }
                    ) { Text(stringResource(R.string.explorer_action_move)) }
                    if (canCreateChildren) {
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating && batch.isNotEmpty(),
                            onClick = { dialogs.createZipBatch = batch },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_folder_zip) }
                        ) { Text(stringResource(R.string.explorer_action_create_zip)) }
                    }
                    if (writable) {
                        ExplorerOption(
                            selected = false,
                            enabled = !model.mutating && batch.isNotEmpty() &&
                                batch.all { it.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0 },
                            onClick = { dialogs.delete = batch },
                            leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
                        ) { Text(stringResource(R.string.explorer_action_delete)) }
                    }
                }
            }

            val itemReady = !model.mutating && !model.busy && !listingPending && !openingExternalFile
            val select: (Entry) -> Unit = { entry ->
                if (itemReady) {
                    if (model.multi) model.marked = if (entry.uri in model.marked) model.marked - entry.uri else model.marked + entry.uri
                    else openEntry(entry)
                }
            }
            if (!model.busy && !model.loadingMore && !listingPending && visible.isEmpty() && model.error == null) {
                Text(
                    when {
                        model.search.isNotEmpty() || homeSearch.isNotEmpty() -> stringResource(R.string.explorer_no_search_results)
                        category != null -> stringResource(R.string.explorer_no_category_files)
                        else -> stringResource(R.string.explorer_empty_folder)
                    },
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            val entryFocus = remember { FocusRequester() }
            var restoreFocus by remember(parent, settings.grid, actionsOpen) { mutableStateOf(true) }
            var restoreEntry by remember(parent, settings.grid, actionsOpen) { mutableStateOf(returnEntries[parent]) }
            // A requested entry (renamed, created, or a deletion's neighbour) waits until the reloaded listing
            // holds it; it falls back to the first item only when the loaded folder hides it.
            val requestedFocus = model.focusRequest
            val wantedEntry = requestedFocus ?: restoreEntry
            val restoreIndex = remember(visible, wantedEntry, requestedFocus, folderEntries, listingPending) {
                val found = visible.indexOfFirst { it.uri == wantedEntry }
                when {
                    found >= 0 -> found
                    requestedFocus != null && (listingPending || folderEntries.none { it.uri == requestedFocus }) -> -1
                    else -> 0
                }
            }
            val focusTarget = visible.getOrNull(restoreIndex)?.uri
            val canRestore = (restoreFocus || requestedFocus != null) && itemReady && !actionsOpen && focusTarget != null
            LaunchedEffect(parent, canRestore, restoreIndex, settings.grid) {
                if (!canRestore) return@LaunchedEffect
                if (settings.grid) {
                    if (gridState.layoutInfo.visibleItemsInfo.none { it.index == restoreIndex }) gridState.scrollToItem(restoreIndex)
                } else if (listState.layoutInfo.visibleItemsInfo.none { it.index == restoreIndex }) {
                    listState.scrollToItem(restoreIndex)
                }
            }
            val contentModifier = Modifier.weight(1f).focusRestorer().explorerPaging(
                settings.grid, gridState, listState, visible.size,
                focusedIndex = { visible.indexOfFirst { it.uri == focusedUri } }
            ) { index ->
                if (itemReady) {
                    restoreEntry = visible[index].uri
                    restoreFocus = true
                }
            }
            val renderEntry: @Composable (Entry) -> Unit = { entry ->
                val restoring = entry.uri == focusTarget
                if (restoring && canRestore) {
                    LaunchedEffect(entry.uri) {
                        if (entryFocus.requestFocus()) {
                            restoreFocus = false
                            returnEntries.remove(parent)
                            model.focusRequest = null
                        }
                    }
                }
                val action = if (model.multi) null else ({
                    if (itemReady) {
                        returnEntries[parent] = entry.uri
                        model.selected = entry
                    }
                })
                FolderEntry(
                    entry = entry,
                    grid = settings.grid,
                    selected = model.multi && entry.uri in model.marked,
                    enabled = !model.mutating,
                    onClick = { select(entry) },
                    onLongClick = action,
                    modifier = Modifier.fillMaxWidth().onFocusChanged {
                        if (it.hasFocus) focusedUri = entry.uri
                    }.then(
                        if (restoring) Modifier.focusRequester(entryFocus) else Modifier
                    )
                )
            }
            val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            if (settings.grid) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(ExplorerGridWidth),
                    modifier = contentModifier,
                    contentPadding = padding,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(visible, key = { it.uri.toString() }, contentType = { if (it.directory) "folder" else "file" }) { renderEntry(it) }
                }
            } else {
                LazyColumn(
                    contentModifier,
                    state = listState,
                    contentPadding = padding,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visible, key = { it.uri.toString() }, contentType = { if (it.directory) "folder" else "file" }) { renderEntry(it) }
                }
            }
        }
    }
}
