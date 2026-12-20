package com.reiniertutoriales.vireoexplorertv

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*

@Composable
internal fun FolderWorkspace(
    enabled: Boolean,
    showDetails: Boolean,
    onCloseDetails: () -> Unit,
    onNavigate: (ExplorerPage) -> Unit,
    details: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val dismissFocus = remember { FocusRequester() }
    BackHandler(enabled = showDetails && enabled) { onCloseDetails() }
    ExplorerNavigation(page = ExplorerPage.FILES, enabled = enabled, onNavigate = onNavigate) {
        Row(
            Modifier.fillMaxSize().padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            if (showDetails) {
                Surface(
                    modifier = Modifier.width(272.dp).fillMaxHeight(),
                    shape = VireoCardShape,
                    colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                    border = Border(BorderStroke(1.dp, colors.borderVariant), shape = VireoCardShape)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        LaunchedEffect(Unit) { dismissFocus.requestFocus() }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                stringResource(R.string.properties_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = vireoAccentContent()
                            )
                            IconButton(
                                onClick = onCloseDetails,
                                modifier = Modifier.focusRequester(dismissFocus)
                            ) {
                                ExplorerIcon(R.drawable.symbol_close, description = stringResource(R.string.explorer_cancel))
                            }
                        }
                        Box(Modifier.weight(1f)) { details() }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FolderDetails(
    entry: Entry?,
    revision: Int,
    enabled: Boolean,
    canMove: Boolean,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onProperties: () -> Unit,
    onMore: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (entry == null) {
            Icon(
                painterResource(R.drawable.symbol_folder_filled),
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = VireoFolderTone.icon
            )
            Text(
                stringResource(R.string.explorer_preview_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant
            )
        } else {
            val tone = vireoEntryTone(entry.directory, entry.name, entry.mime)
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .background(tone.container, VireoInputShape),
                contentAlignment = Alignment.Center
            ) {
                if (entry.directory) {
                    Icon(
                        painterResource(R.drawable.symbol_folder_filled),
                        contentDescription = null,
                        modifier = Modifier.size(72.dp),
                        tint = tone.icon
                    )
                } else {
                    FileThumbnail(entry, revision, Modifier.fillMaxSize(), preview = true, iconSize = 64.dp)
                }
            }
            Text(
                entry.name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                entryTypeSubtitle(entry, stringResource(R.string.explorer_type_folder)),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
            if (!entry.directory && entry.size >= 0) {
                Text(Formatter.formatFileSize(context, entry.size), color = colors.primary)
            }
            val isPlayable = !entry.directory &&
                mediaMime(entry.name, entry.mime).let { it.startsWith("video/") || it.startsWith("audio/") }
            VireoButton(
                text = stringResource(if (isPlayable) R.string.explorer_preview_play else R.string.explorer_preview_open),
                icon = if (isPlayable) R.drawable.symbol_play_arrow else null,
                enabled = enabled,
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth()
            )
            VireoOutlinedButton(
                text = stringResource(R.string.explorer_preview_copy),
                icon = R.drawable.symbol_content_copy,
                enabled = enabled,
                onClick = onCopy,
                modifier = Modifier.fillMaxWidth()
            )
            VireoOutlinedButton(
                text = stringResource(R.string.explorer_preview_move),
                icon = R.drawable.symbol_drive_file_move,
                enabled = enabled && canMove,
                onClick = onMove,
                modifier = Modifier.fillMaxWidth()
            )
            VireoOutlinedButton(
                text = stringResource(R.string.explorer_action_properties),
                icon = R.drawable.symbol_info,
                enabled = enabled,
                onClick = onProperties,
                modifier = Modifier.fillMaxWidth()
            )
            VireoOutlinedButton(
                text = stringResource(R.string.explorer_preview_more),
                enabled = enabled,
                onClick = onMore,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
