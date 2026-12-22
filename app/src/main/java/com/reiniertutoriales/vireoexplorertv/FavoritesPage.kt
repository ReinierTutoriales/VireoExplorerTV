package com.reiniertutoriales.vireoexplorertv

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import androidx.tv.material3.ColorScheme

/** Favorite folders with their remove action. */
internal fun LazyListScope.favoritesPage(
    settings: ExplorerSettings,
    preferences: ExplorerPreferences,
    colors: ColorScheme,
    restingBorder: Border,
    focusBorder: Border,
    updateSettings: (suspend () -> Unit) -> Unit,
    onOpenFolder: (String) -> Unit
) {
    if (settings.favorites.isEmpty()) {
        item {
            Text(stringResource(R.string.explorer_no_favorites), color = colors.onSurfaceVariant)
        }
    }
    items(settings.favorites, key = { it }) { value ->
        val parsed = Uri.parse(value)
        val title = parsed.lastPathSegment?.substringAfterLast(':') ?: value
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ListItem(
                selected = false,
                onClick = { onOpenFolder(value) },
                modifier = Modifier.weight(1f),
                leadingContent = {
                    Box(
                        Modifier.size(40.dp).background(colors.surfaceVariant, VireoPillShape),
                        contentAlignment = Alignment.Center
                    ) {
                        ExplorerIcon(R.drawable.symbol_star)
                    }
                },
                headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(parsed.path ?: value, maxLines = 1, overflow = TextOverflow.Ellipsis, color = vireoMutedContent())
                },
                shape = ListItemDefaults.shape(VireoCardShape),
                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
            )
            ExplorerOption(
                selected = false,
                onClick = { updateSettings { preferences.toggleFavorite(value) } },
                leadingIcon = { ExplorerIcon(R.drawable.symbol_delete) }
            ) {
                Text(stringResource(R.string.explorer_remove_favorite))
            }
        }
    }
}
