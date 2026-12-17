package com.reiniertutoriales.vireoexplorertv

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    revision: Int,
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
        FileThumbnail(entry, revision, artworkModifier, iconSize = if (grid) 46.dp else 24.dp)
    }
}

internal val ExplorerGridWidth = 156.dp
private val ExplorerGridArtworkHeight = 84.dp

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
    val shape = VireoCardShape
    val listBadgeShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    val restingBorder = Border(BorderStroke(1.dp, colors.borderVariant), shape = shape)
    val selectedRestingBorder = Border(BorderStroke(1.dp, colors.primary), shape = shape)
    val focusBorder = Border(BorderStroke(3.dp, colors.primary), shape = shape)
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
                border = restingBorder,
                selectedBorder = selectedRestingBorder,
                focusedBorder = focusBorder,
                focusedSelectedBorder = focusBorder
            ),
            scale = SelectableSurfaceDefaults.scale(focusedScale = 1.05f, focusedSelectedScale = 1.05f)
        ) {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(ExplorerGridArtworkHeight)
                        .background(tone.container),
                    contentAlignment = Alignment.Center
                ) {
                    if (directory) {
                        Icon(
                            painterResource(R.drawable.symbol_folder_filled),
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = tone.icon
                        )
                    } else {
                        artwork(Modifier.fillMaxSize())
                    }
                    if (selected) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp)
                                .background(colors.primary, VireoPillShape),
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
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        name,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (subtitle.isNotEmpty()) {
                        Text(
                            subtitle,
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    } else {
                        Spacer(Modifier.height(16.dp))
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
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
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
                            modifier = Modifier.size(26.dp),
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
                { Text(it, style = MaterialTheme.typography.labelLarge, color = colors.primary) }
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
                border = restingBorder,
                selectedBorder = selectedRestingBorder,
                focusedBorder = focusBorder,
                focusedSelectedBorder = focusBorder
            ),
            scale = ListItemDefaults.scale(focusedScale = 1.01f, focusedSelectedScale = 1.01f)
        )
    }
}
