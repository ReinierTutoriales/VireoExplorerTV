package com.reiniertutoriales.vireoexplorertv

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import java.util.Locale

internal fun entryTypeSubtitle(entry: Entry, folderLabel: String): String {
    if (entry.directory) return folderLabel
    val ext = entry.name.substringAfterLast('.', "").uppercase(Locale.ROOT)
    return if (ext.isNotEmpty() && ext.length <= 8) ext else ""
}

@Composable
internal fun FolderEntry(
    entry: Entry,
    grid: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val type = entryTypeSubtitle(entry, stringResource(R.string.explorer_type_folder))
    val tone = remember(entry.directory, entry.name, entry.mime) {
        vireoEntryTone(entry.directory, entry.name, entry.mime)
    }
    ExplorerFileItem(
        name = entry.name, directory = entry.directory, bytes = entry.size,
        typeLabel = type, grid = grid, selected = selected, enabled = enabled,
        tone = tone, onClick = onClick, onLongClick = onLongClick, modifier = modifier
    ) { artworkModifier ->
        FileThumbnail(entry, artworkModifier, iconSize = if (grid) 46.dp else 24.dp)
    }
}

internal val ExplorerGridWidth = 180.dp

// Page by measured rows. Preserve the column unless the last row is incomplete.
internal fun explorerPageIndex(current: Int, count: Int, columns: Int, rows: Int, forward: Boolean): Int {
    if (count <= 0) return -1
    val width = columns.coerceAtLeast(1)
    val index = current.coerceIn(0, count - 1)
    val step = rows.coerceAtLeast(1)
    val row = (index / width + if (forward) step else -step).coerceIn(0, (count - 1) / width)
    return (row * width + index % width).coerceAtMost(count - 1)
}

internal fun Modifier.explorerPaging(
    grid: Boolean,
    gridState: LazyGridState,
    listState: LazyListState,
    count: Int,
    focusedIndex: () -> Int,
    move: (Int) -> Unit
): Modifier = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown || count == 0) return@onPreviewKeyEvent false
    val forward = when (event.key) {
        Key.PageDown, Key.ChannelDown -> true
        Key.PageUp, Key.ChannelUp -> false
        else -> return@onPreviewKeyEvent false
    }
    val columns = if (grid) gridState.layoutInfo.maxSpan else 1
    val rows = if (grid) {
        val info = gridState.layoutInfo
        info.visibleItemsInfo.filter {
            it.row >= 0 && it.offset.y >= info.viewportStartOffset &&
                it.offset.y + it.size.height <= info.viewportEndOffset
        }.map { it.row }.distinct().size
    } else {
        val info = listState.layoutInfo
        info.visibleItemsInfo.count {
            it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset
        }
    }
    val current = focusedIndex()
    if (current < 0) return@onPreviewKeyEvent false
    val target = explorerPageIndex(current, count, columns, rows, forward)
    if (target != current) move(target)
    true
}

/** "3 of 12 · 1.2 GB of 4.5 GB · 27 %", leaving out what the running operation cannot know. */
@Composable
internal fun transferProgressLabel(progress: TransferProgress): String {
    val context = LocalContext.current
    val parts = ArrayList<String>(3)
    if (progress.itemCount > 1 || (progress.itemCount > 0 && progress.bytes <= 0 && progress.totalBytes <= 0)) {
        parts += stringResource(R.string.explorer_progress_items, progress.item.coerceAtLeast(1), progress.itemCount)
    }
    if (progress.totalBytes > 0) {
        parts += stringResource(
            R.string.explorer_progress_bytes,
            Formatter.formatFileSize(context, progress.bytes.coerceAtMost(progress.totalBytes)),
            Formatter.formatFileSize(context, progress.totalBytes)
        )
    } else if (progress.bytes > 0) {
        parts += stringResource(R.string.explorer_transfer_progress, Formatter.formatFileSize(context, progress.bytes))
    }
    progress.percent?.let { parts += stringResource(R.string.explorer_progress_percent, it) }
    return parts.joinToString(" · ")
}

/** Labels for the persisted sort index, in [EXPLORER_SORT_COUNT] order. */
@Composable
internal fun explorerSortLabels(): List<String> = listOf(
    stringResource(R.string.explorer_sort_name_ascending),
    stringResource(R.string.explorer_sort_name_descending),
    stringResource(R.string.explorer_sort_largest),
    stringResource(R.string.explorer_sort_smallest),
    stringResource(R.string.explorer_sort_newest),
    stringResource(R.string.explorer_sort_oldest)
)

internal fun compactFolderPath(parts: List<String>): String =
    if (parts.size <= 3) parts.joinToString("  /  ")
    else (listOf(parts.first(), "…") + parts.takeLast(2)).joinToString("  /  ")

@Composable
internal fun ExplorerLayoutButton(grid: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    IconButton(enabled = enabled, onClick = onToggle) {
        ExplorerIcon(
            if (grid) R.drawable.symbol_view_list else R.drawable.symbol_grid_view,
            description = stringResource(if (grid) R.string.explorer_list else R.string.explorer_grid)
        )
    }
}

@Composable
internal fun ExplorerFileItem(
    name: String,
    directory: Boolean,
    bytes: Long,
    typeLabel: String,
    grid: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    tone: VireoIconTone = vireoEntryTone(directory, name),
    artwork: @Composable (Modifier) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = VireoEntryShape
    val listBadgeShape = VireoThumbnailShape
    val selectedRestingBorder = Border(BorderStroke(2.dp, colors.primary), shape = shape)
    val focusBorder = Border(BorderStroke(2.dp, colors.primary), shape = shape)
    val focusSelectedBorder = Border(BorderStroke(2.dp, colors.onSurface), shape = shape)
    val size = remember(context, directory, bytes) {
        if (!directory && bytes >= 0) Formatter.formatFileSize(context, bytes) else null
    }
    val subtitle = if (directory) "" else when {
        typeLabel.isBlank() -> size.orEmpty()
        size == null -> typeLabel
        else -> "$typeLabel · $size"
    }

    if (grid) {
        Surface(
            selected = selected,
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier,
            shape = SelectableSurfaceDefaults.shape(shape),
            colors = SelectableSurfaceDefaults.colors(
                containerColor = colors.surface,
                contentColor = colors.onSurface,
                selectedContainerColor = colors.primaryContainer,
                selectedContentColor = colors.onPrimaryContainer,
                focusedContainerColor = colors.surfaceVariant,
                focusedContentColor = colors.onSurface,
                focusedSelectedContainerColor = colors.primaryContainer,
                focusedSelectedContentColor = colors.onPrimaryContainer
            ),
            border = SelectableSurfaceDefaults.border(
                border = Border.None,
                selectedBorder = selectedRestingBorder,
                focusedBorder = focusBorder,
                focusedSelectedBorder = focusSelectedBorder
            ),
            scale = SelectableSurfaceDefaults.scale(focusedScale = 1.04f, focusedSelectedScale = 1.04f)
        ) {
            if (directory) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        Modifier.size(46.dp).background(tone.container, listBadgeShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painterResource(if (selected) R.drawable.symbol_check else R.drawable.symbol_folder_filled),
                            contentDescription = null, modifier = Modifier.size(30.dp), tint = tone.icon
                        )
                    }
                    Text(
                        name, modifier = Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium
                    )
                }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(tone.container),
                        contentAlignment = Alignment.Center
                    ) {
                        artwork(Modifier.fillMaxSize())
                        if (selected) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp)
                                    .background(colors.primary, VireoPillShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(painterResource(R.drawable.symbol_check), null, modifier = Modifier.size(18.dp), tint = colors.onPrimary)
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            name, minLines = 2, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
        }
    } else {
        ListItem(
            selected = selected,
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier,
            headlineContent = {
                Text(
                    name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            supportingContent = if (!directory && typeLabel.isNotBlank()) {{
                Text(
                    typeLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium
                )
            }} else null,
            leadingContent = {
                Box(
                    Modifier
                        .size(44.dp)
                        .background(tone.container, listBadgeShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (directory) {
                        Icon(
                            painterResource(R.drawable.symbol_folder_filled),
                            null,
                            modifier = Modifier.size(32.dp),
                            tint = tone.icon
                        )
                    } else {
                        artwork(Modifier.fillMaxSize().clip(listBadgeShape))
                    }
                }
            },
            shape = ListItemDefaults.shape(shape),
            trailingContent = if (selected) {
                {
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
            } else size?.let {
                { Text(it, style = MaterialTheme.typography.labelLarge) }
            },
            colors = ListItemDefaults.colors(
                containerColor = colors.surface,
                contentColor = colors.onSurface,
                selectedContainerColor = colors.primaryContainer,
                selectedContentColor = colors.onPrimaryContainer,
                focusedContainerColor = colors.surfaceVariant,
                focusedContentColor = colors.onSurface,
                focusedSelectedContainerColor = colors.primaryContainer,
                focusedSelectedContentColor = colors.onPrimaryContainer
            ),
            border = ListItemDefaults.border(
                border = Border.None,
                selectedBorder = selectedRestingBorder,
                focusedBorder = focusBorder,
                focusedSelectedBorder = focusSelectedBorder
            ),
            scale = ListItemDefaults.scale(focusedScale = 1.015f, focusedSelectedScale = 1.015f)
        )
    }
}
