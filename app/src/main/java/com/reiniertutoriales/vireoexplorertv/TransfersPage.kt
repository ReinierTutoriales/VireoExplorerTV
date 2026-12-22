package com.reiniertutoriales.vireoexplorertv

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import androidx.tv.material3.ColorScheme

/** Pending clipboard and running local and SMB transfers. */
internal fun LazyListScope.transfersPage(
    model: ExplorerModel,
    smbModel: SmbModel,
    colors: ColorScheme,
    restingBorder: Border
) {
    val pending = model.clipboard
    val smbJob = smbModel.transferJob
    if (pending == null && model.transferJob == null && smbJob == null) {
        item {
            Text(stringResource(R.string.explorer_no_transfer), color = colors.onSurfaceVariant)
        }
    }
    if (pending != null) {
        item {
            Surface(
                shape = VireoCardShape,
                colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                border = restingBorder,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val label = if (pending.second) R.plurals.explorer_move_queue else R.plurals.explorer_copy_queue
                    Text(
                        pluralStringResource(label, pending.first.size, pending.first.size),
                        style = MaterialTheme.typography.titleMedium
                    )
                    ExplorerOption(
                        selected = false,
                        enabled = !model.mutating,
                        onClick = { model.clipboard = null }
                    ) {
                        Text(stringResource(R.string.explorer_clear_queue))
                    }
                }
            }
        }
    }
    if (model.transferJob != null) {
        item {
            val progress by model.progress.collectAsStateWithLifecycle()
            Surface(
                shape = VireoCardShape,
                colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                border = restingBorder,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        transferProgressLabel(progress),
                        style = MaterialTheme.typography.titleMedium,
                        color = vireoAccentContent()
                    )
                    ExplorerOption(
                        selected = false,
                        onClick = { model.transferJob?.cancel() }
                    ) {
                        Text(stringResource(R.string.explorer_cancel))
                    }
                }
            }
        }
    }
    if (smbJob != null) {
        item {
            val context = LocalContext.current
            val smbBytes by smbModel.progress.collectAsStateWithLifecycle()
            Surface(
                shape = VireoCardShape,
                colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                border = restingBorder,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "SMB · " + stringResource(R.string.explorer_transfer_progress, Formatter.formatFileSize(context, smbBytes)),
                        style = MaterialTheme.typography.titleMedium,
                        color = vireoAccentContent()
                    )
                    ExplorerOption(
                        selected = false,
                        onClick = { smbJob.cancel() }
                    ) {
                        Text(stringResource(R.string.explorer_cancel_transfer))
                    }
                }
            }
        }
    }
}
