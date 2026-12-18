package com.reiniertutoriales.vireoexplorertv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*

@Composable
internal fun ExplorerNavigation(
    page: ExplorerPage,
    onNavigate: (ExplorerPage) -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val itemColors = NavigationDrawerItemDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = colors.onSurfaceVariant,
        selectedContainerColor = colors.primaryContainer,
        selectedContentColor = colors.onPrimaryContainer,
        focusedContainerColor = colors.inverseSurface,
        focusedContentColor = colors.inverseOnSurface,
        focusedSelectedContainerColor = colors.inverseSurface,
        focusedSelectedContentColor = colors.inverseOnSurface
    )
    ModalNavigationDrawer(
        drawerState = rememberDrawerState(DrawerValue.Closed),
        drawerContent = { drawerValue ->
            Column(
                modifier = Modifier.fillMaxHeight()
                    .background(colors.background)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 24.dp)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ExplorerPage.entries.forEach { destination ->
                    val label = stringResource(destination.label)
                    NavigationDrawerItem(
                        modifier = if (drawerValue == DrawerValue.Closed) {
                            Modifier.semantics { contentDescription = label }
                        } else Modifier,
                        selected = page == destination,
                        enabled = enabled,
                        onClick = { onNavigate(destination) },
                        leadingContent = { ExplorerIcon(destination.icon) },
                        shape = NavigationDrawerItemDefaults.shape(shape = VireoPillShape),
                        colors = itemColors,
                        scale = NavigationDrawerItemDefaults.scale(focusedScale = 1f, focusedSelectedScale = 1f)
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        content = {
            // Reserve only the closed rail. Opening the drawer must not reflow a focused grid.
            Box(Modifier.fillMaxSize().padding(start = 80.dp)) { content() }
        }
    )
}
