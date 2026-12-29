package com.reiniertutoriales.vireoexplorertv

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import androidx.tv.material3.ColorScheme

/** Position of the version row, the last one of [settingsPage]. */
internal const val SETTINGS_ABOUT_INDEX = 9

/** Settings rows of the explorer home. [focusAbout] returns focus to the version row after the support screen. */
internal fun LazyListScope.settingsPage(
    settings: ExplorerSettings,
    preferences: ExplorerPreferences,
    sortLabels: List<String>,
    colors: ColorScheme,
    restingBorder: Border,
    focusBorder: Border,
    updateSettings: (suspend () -> Unit) -> Unit,
    onClearResume: () -> Unit,
    onOpenSupport: () -> Unit,
    focusAbout: Boolean,
    onAboutFocused: () -> Unit
) {
    item {
        ListItem(
            selected = settings.grid,
            onClick = { updateSettings { preferences.setGrid(!settings.grid) } },
            leadingContent = { ExplorerIcon(if (settings.grid) R.drawable.symbol_grid_view else R.drawable.symbol_view_list) },
            headlineContent = { Text(stringResource(R.string.explorer_grid)) },
            supportingContent = {
                Text(stringResource(if (settings.grid) R.string.explorer_grid_active else R.string.explorer_list_active))
            },
            trailingContent = { Switch(checked = settings.grid, onCheckedChange = null) },
            modifier = Modifier.fillMaxWidth(),
            shape = ListItemDefaults.shape(VireoCardShape),
            border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
        )
    }
    item {
        ListItem(
            selected = settings.showHidden,
            onClick = { updateSettings { preferences.setShowHidden(!settings.showHidden) } },
            leadingContent = { ExplorerIcon(R.drawable.symbol_visibility) },
            headlineContent = { Text(stringResource(R.string.explorer_show_hidden)) },
            supportingContent = { Text(stringResource(R.string.explorer_show_hidden_subtitle)) },
            trailingContent = { Switch(checked = settings.showHidden, onCheckedChange = null) },
            modifier = Modifier.fillMaxWidth(),
            shape = ListItemDefaults.shape(VireoCardShape),
            border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
        )
    }
    item {
        Text(stringResource(R.string.explorer_sort_by), style = MaterialTheme.typography.titleMedium)
    }
    item {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            sortLabels.forEachIndexed { index, label ->
                ExplorerOption(
                    selected = settings.sort == index,
                    onClick = { updateSettings { preferences.setSort(index) } }
                ) { Text(label) }
            }
        }
    }
    item {
        Text(stringResource(R.string.settings_subtitle_size), style = MaterialTheme.typography.titleMedium)
    }
    item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("S", "M", "L").forEachIndexed { idx, label ->
                ExplorerOption(
                    selected = settings.captionSize == idx,
                    onClick = { updateSettings { preferences.setCaptionSize(idx) } }
                ) { Text("CC $label") }
            }
        }
    }
    item {
        Text(stringResource(R.string.settings_slideshow_interval), style = MaterialTheme.typography.titleMedium)
    }
    item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(3, 5, 10).forEach { seconds ->
                ExplorerOption(
                    selected = settings.slideshowSeconds == seconds,
                    onClick = { updateSettings { preferences.setSlideshowSeconds(seconds) } }
                ) { Text("${seconds}s") }
            }
        }
    }
    item {
        ExplorerOption(
            selected = false,
            onClick = onClearResume,
            leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
        ) {
            Text(stringResource(R.string.settings_clear_resume))
        }
    }
    item {
        val abi = remember { Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "unknown" } }
        val aboutFocus = remember { FocusRequester() }
        LaunchedEffect(focusAbout) {
            if (focusAbout) {
                aboutFocus.requestFocus()
                onAboutFocused()
            }
        }
        ListItem(
            selected = false,
            onClick = onOpenSupport,
            leadingContent = {
                Box(
                    Modifier.size(42.dp).background(VireoInternalTone.container, VireoThumbnailShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.symbol_info),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = VireoInternalTone.icon
                    )
                }
            },
            headlineContent = { Text(stringResource(R.string.settings_about_title)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(
                            R.string.settings_about_details,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                            Build.VERSION.RELEASE,
                            Build.VERSION.SDK_INT,
                            abi
                        ),
                        color = vireoMutedContent()
                    )
                    Text(
                        stringResource(R.string.settings_about_open_support),
                        color = vireoAccentContent()
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().focusRequester(aboutFocus),
            shape = ListItemDefaults.shape(VireoCardShape),
            colors = ListItemDefaults.colors(
                containerColor = colors.surface,
                contentColor = colors.onSurface,
            ),
            border = ListItemDefaults.border(
                border = Border.None,
                focusedBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
            ),
        )
    }
}
