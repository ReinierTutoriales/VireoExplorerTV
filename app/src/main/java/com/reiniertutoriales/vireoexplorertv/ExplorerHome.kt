package com.reiniertutoriales.vireoexplorertv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import java.util.Locale

internal enum class ExplorerPage(val label: Int, val icon: Int) {
    HOME(R.string.explorer_home, R.drawable.symbol_home),
    FILES(R.string.explorer_files, R.drawable.symbol_folder),
    NETWORK(R.string.explorer_network, R.drawable.symbol_lan),
    CLEANER(R.string.explorer_cleaner, R.drawable.symbol_cleaning_services),
    TRANSFERS(R.string.explorer_transfers, R.drawable.symbol_swap_horiz),
    FAVORITES(R.string.explorer_favorites, R.drawable.symbol_star),
    SETTINGS(R.string.explorer_settings, R.drawable.symbol_settings),
    SUPPORT(R.string.support_tab, R.drawable.symbol_info),
}

internal enum class FileCategory(val label: Int, val icon: Int) {
    VIDEO(R.string.explorer_videos, R.drawable.symbol_movie),
    AUDIO(R.string.explorer_audio, R.drawable.symbol_music_note),
    IMAGE(R.string.explorer_photos, R.drawable.symbol_image),
    DOCUMENT(R.string.explorer_documents, R.drawable.symbol_description),
    ZIP(R.string.explorer_archives, R.drawable.symbol_folder_zip),
    APK(R.string.explorer_apk, R.drawable.symbol_android);

    fun matches(entry: Entry): Boolean = matches(entry.directory, entry.name, entry.mime)

    fun matches(directory: Boolean, name: String, reportedMime: String): Boolean {
        if (directory) return true
        val mime = mediaMime(name, reportedMime)
        return when (this) {
            VIDEO -> mime.startsWith("video/")
            AUDIO -> mime.startsWith("audio/")
            IMAGE -> mime.startsWith("image/")
            ZIP -> name.endsWith(".zip", ignoreCase = true) || mime == "application/zip"
            APK -> name.endsWith(".apk", ignoreCase = true) || mime == "application/vnd.android.package-archive"
            DOCUMENT -> mime.startsWith("text/") || mime == "application/pdf" ||
                name.substringAfterLast('.').lowercase(Locale.ROOT) in documentExtensions
        }
    }
}

private val documentExtensions = setOf("doc", "docx", "odt", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "rtf", "txt", "md", "csv", "pdf", "json", "xml", "log", "nfo")

@Composable
internal fun ExplorerHome(
    page: ExplorerPage,
    notice: String?,
    internalSummary: String? = null,
    internalFraction: Float? = null,
    usbSummary: String? = null,
    onPage: (ExplorerPage) -> Unit,
    onSearch: () -> Unit,
    onInternal: () -> Unit,
    onUsb: () -> Unit,
    onFolders: () -> Unit,
    onCategory: (FileCategory) -> Unit,
    searchPage: Int? = null,
    searchHeader: (@Composable () -> Unit)? = null,
    homeExtra: (LazyListScope.() -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(page, searchPage) { initialFocus.requestFocus() }
    val colors = MaterialTheme.colorScheme

    ExplorerNavigation(page = page, onNavigate = onPage) {
        if (page == ExplorerPage.SUPPORT) {
            SupportScreen(initialFocus)
            return@ExplorerNavigation
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 24.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (page != ExplorerPage.HOME) {
                    IconButton(onClick = onSearch, modifier = Modifier.focusRequester(initialFocus)) {
                        ExplorerIcon(R.drawable.symbol_search, description = stringResource(R.string.explorer_search))
                    }
                }
                Text(
                    stringResource(page.label),
                    Modifier.weight(1f),
                    color = colors.onSurface,
                    style = MaterialTheme.typography.headlineMedium
                )
                if (page == ExplorerPage.HOME) {
                    IconButton(onClick = onSearch) {
                        ExplorerIcon(R.drawable.symbol_search, description = stringResource(R.string.explorer_search))
                    }
                }
            }
            searchHeader?.invoke()
            androidx.compose.animation.Crossfade(
                targetState = page to searchPage,
                animationSpec = androidx.compose.animation.core.tween(durationMillis = 160),
                modifier = Modifier.weight(1f),
                label = "explorer_page"
            ) { (activePage, _) ->
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = rememberLazyListState(),
                    contentPadding = PaddingValues(start = 6.dp, top = 6.dp, end = 8.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (activePage == ExplorerPage.HOME) {
                        item {
                            Text(
                                stringResource(R.string.explorer_storage),
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.onSurfaceVariant
                            )
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                ExplorerTile(
                                    label = R.string.explorer_internal,
                                    subtitleText = internalSummary ?: stringResource(R.string.explorer_internal_subtitle),
                                    progress = internalFraction,
                                    icon = R.drawable.symbol_hard_drive,
                                    tone = VireoInternalTone,
                                    modifier = Modifier.weight(1f).then(
                                        if (activePage == page) Modifier.focusRequester(initialFocus) else Modifier
                                    ),
                                    onClick = onInternal
                                )
                                ExplorerTile(
                                    label = R.string.explorer_usb,
                                    subtitleText = usbSummary ?: stringResource(R.string.explorer_usb_subtitle),
                                    icon = R.drawable.symbol_usb,
                                    tone = VireoUsbTone,
                                    modifier = Modifier.weight(1f),
                                    onClick = onUsb
                                )
                            }
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                ExplorerTile(
                                    label = R.string.explorer_local_network,
                                    subtitleText = stringResource(R.string.explorer_local_network_subtitle),
                                    icon = R.drawable.symbol_lan,
                                    tone = VireoNetworkTone,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onPage(ExplorerPage.NETWORK) }
                                )
                                ExplorerTile(
                                    label = R.string.explorer_folders,
                                    subtitleText = stringResource(R.string.explorer_folders_subtitle),
                                    icon = R.drawable.symbol_folder_filled,
                                    tone = VireoFolderTone,
                                    modifier = Modifier.weight(1f),
                                    onClick = onFolders
                                )
                            }
                        }
                        if (notice != null) item { Text(notice, color = colors.primary, style = MaterialTheme.typography.bodyMedium) }
                        item {
                            Text(
                                stringResource(R.string.explorer_categories),
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        FileCategory.entries.chunked(3).forEach { row ->
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    row.forEach { category ->
                                        ExplorerTile(
                                            label = category.label,
                                            subtitleText = null,
                                            icon = category.icon,
                                            tone = vireoCategoryTone(category),
                                            modifier = Modifier.weight(1f),
                                            compact = true
                                        ) {
                                            onCategory(category)
                                        }
                                    }
                                }
                            }
                        }
                        homeExtra?.invoke(this)
                    } else {
                        if (notice != null) item { Text(notice, color = colors.primary, style = MaterialTheme.typography.bodyMedium) }
                        content()
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExplorerIcon(icon: Int, modifier: Modifier = Modifier, description: String? = null) {
    Icon(
        painterResource(icon),
        contentDescription = description,
        modifier = if (modifier === Modifier) Modifier.size(24.dp) else modifier
    )
}

@Composable
private fun ExplorerTile(
    label: Int,
    subtitleText: String?,
    icon: Int,
    tone: VireoIconTone,
    modifier: Modifier,
    progress: Float? = null,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = VireoCardShape
    val badgeShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(
            containerColor = colors.surface,
            contentColor = colors.onSurface,
            focusedContainerColor = colors.surfaceVariant,
            focusedContentColor = colors.onSurface,
            pressedContainerColor = colors.primaryContainer,
            pressedContentColor = colors.onPrimaryContainer
        ),
        scale = CardDefaults.scale(focusedScale = 1.035f),
        border = CardDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(2.dp, colors.primary), shape = shape)
        )
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (compact) 68.dp else 92.dp)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(if (compact) 38.dp else 48.dp)
                    .background(tone.container, badgeShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(if (compact) 22.dp else 26.dp),
                    tint = tone.icon
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(label),
                    style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitleText != null) {
                    Text(
                        subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (progress != null) {
                    VireoProgressBar(progress = progress, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
internal fun ExplorerOption(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val selectedBorder = Border(BorderStroke(1.5.dp, colors.primary), shape = VireoPillShape)
    val focus = Border(BorderStroke(2.dp, colors.primary), shape = VireoPillShape)
    Surface(
        modifier = modifier,
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = SelectableSurfaceDefaults.shape(VireoPillShape),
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
        scale = SelectableSurfaceDefaults.scale(focusedScale = 1.03f, focusedSelectedScale = 1.03f),
        border = SelectableSurfaceDefaults.border(
            border = Border.None,
            selectedBorder = selectedBorder,
            focusedBorder = focus,
            focusedSelectedBorder = focus
        )
    ) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(start = if (selected) 8.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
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
            } else {
                leadingIcon?.invoke()
            }
            content()
        }
    }
}
