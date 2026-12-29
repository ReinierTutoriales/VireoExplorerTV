package com.reiniertutoriales.vireoexplorertv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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

// A storage location shown on Home: internal storage, each mounted removable volume, the network and folders.
internal data class HomeDrive(
    val key: String,
    val label: String,
    val detail: String,
    val fraction: Float?,
    val icon: Int,
    val tone: VireoIconTone,
    val onClick: () -> Unit
)

// A saved folder shown on Home. Favorites come first, then recently opened folders.
internal data class HomeFolder(
    val key: String,
    val name: String,
    val location: String,
    val favorite: Boolean,
    val onClick: () -> Unit
)

@Composable
internal fun ExplorerHome(
    page: ExplorerPage,
    notice: String?,
    onPage: (ExplorerPage) -> Unit,
    onSearch: () -> Unit,
    onCategory: (FileCategory) -> Unit,
    drives: List<HomeDrive> = emptyList(),
    folders: List<HomeFolder> = emptyList(),
    resume: List<Entry> = emptyList(),
    onResume: (Entry) -> Unit = {},
    enabled: Boolean = true,
    searchPage: Int? = null,
    searchHeader: (@Composable () -> Unit)? = null,
    // Row that takes focus by itself when the page opens, instead of the page's first control.
    initialItem: Int? = null,
    support: @Composable (FocusRequester) -> Unit = {},
    content: LazyListScope.() -> Unit
) {
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(page, searchPage) { if (initialItem == null) initialFocus.requestFocus() }
    val colors = MaterialTheme.colorScheme

    ExplorerNavigation(page = page, onNavigate = onPage) {
        if (page == ExplorerPage.SUPPORT) {
            support(initialFocus)
            return@ExplorerNavigation
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 0.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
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
                    style = MaterialTheme.typography.headlineSmall
                )
                if (page == ExplorerPage.HOME) {
                    IconButton(onClick = onSearch) {
                        ExplorerIcon(R.drawable.symbol_search, description = stringResource(R.string.explorer_search))
                    }
                }
            }
            searchHeader?.invoke()
            // Outside the lists: a notice must be visible at any scroll position and must not move focused rows.
            if (notice != null) {
                Text(
                    notice,
                    Modifier
                        .padding(start = HomeRowInset, bottom = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.primary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            androidx.compose.animation.Crossfade(
                targetState = page to searchPage,
                animationSpec = androidx.compose.animation.core.tween(durationMillis = 160),
                modifier = Modifier.weight(1f),
                label = "explorer_page"
            ) { (activePage, _) ->
                if (activePage == ExplorerPage.HOME) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = rememberLazyListState(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        homeSection("storage", R.string.explorer_storage) {
                            HomeRow(drives, columns = 4, key = { it.key }) { index, drive, size ->
                                DriveCard(
                                    drive,
                                    enabled = enabled,
                                    modifier = if (index == 0 && activePage == page) {
                                        size.focusRequester(initialFocus)
                                    } else size
                                )
                            }
                        }
                        if (folders.isNotEmpty()) {
                            homeSection("folders", R.string.explorer_recent) {
                                HomeRow(folders, columns = 3, key = { it.key }) { _, folder, size ->
                                    FolderCard(folder, enabled = enabled, modifier = size)
                                }
                            }
                        }
                        homeSection("categories", R.string.explorer_categories) {
                            HomeRow(FileCategory.entries, columns = 6, key = { it.name }) { _, category, size ->
                                CategoryCard(category, enabled = enabled, modifier = size) { onCategory(category) }
                            }
                        }
                        if (resume.isNotEmpty()) {
                            homeSection("resume", R.string.explorer_continue_watching) {
                                HomeRow(resume, columns = 4, key = { it.uri.toString() }) { _, entry, size ->
                                    FolderEntry(
                                        entry = entry,
                                        grid = true,
                                        selected = false,
                                        enabled = enabled,
                                        onClick = { onResume(entry) },
                                        onLongClick = null,
                                        modifier = size
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = rememberLazyListState(initialItem ?: 0),
                        contentPadding = PaddingValues(start = 6.dp, top = 6.dp, end = 8.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

// Rows inset their items so the focused scale never clips against the list edges.
private val HomeRowInset = 8.dp
private const val HomeFocusScale = 1.05f

private fun LazyListScope.homeSection(key: String, title: Int, row: @Composable () -> Unit) {
    item(key = "$key-title", contentType = "home-title") {
        Text(
            stringResource(title),
            Modifier.padding(start = HomeRowInset, top = 6.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    item(key = "$key-row", contentType = "home-row") { row() }
}

// Each row sizes its cards so that [columns] of them fill the visible width; longer rows scroll.
@Composable
private fun <T> HomeRow(
    items: List<T>,
    columns: Int,
    key: (T) -> Any,
    itemContent: @Composable (Int, T, Modifier) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 16.dp
        val width = (maxWidth - HomeRowInset * 2 - gap * (columns - 1)) / columns
        LazyRow(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = HomeRowInset, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
                itemContent(index, item, Modifier.width(width))
            }
        }
    }
}

@Composable
private fun homeCardColors(container: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.surface) =
    CardDefaults.colors(
        containerColor = container,
        contentColor = MaterialTheme.colorScheme.onSurface,
        focusedContainerColor = container,
        focusedContentColor = MaterialTheme.colorScheme.onSurface,
        pressedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        pressedContentColor = MaterialTheme.colorScheme.onPrimaryContainer
    )

@Composable
private fun homeCardBorder() = CardDefaults.border(
    border = Border(BorderStroke(1.dp, MaterialTheme.colorScheme.borderVariant), shape = VireoCardShape),
    focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = VireoCardShape)
)

@Composable
private fun DriveCard(drive: HomeDrive, enabled: Boolean, modifier: Modifier = Modifier) {
    Card(
        onClick = { if (enabled) drive.onClick() },
        modifier = modifier,
        shape = CardDefaults.shape(VireoCardShape),
        colors = homeCardColors(),
        border = homeCardBorder(),
        scale = CardDefaults.scale(focusedScale = HomeFocusScale)
    ) {
        Column(Modifier.fillMaxWidth().height(124.dp).padding(14.dp)) {
            Box(
                Modifier.size(36.dp).background(drive.tone.container, VireoThumbnailShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(drive.icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = drive.tone.icon)
            }
            Spacer(Modifier.weight(1f))
            Text(drive.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                drive.detail,
                style = MaterialTheme.typography.bodySmall,
                color = vireoMutedContent(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (drive.fraction != null) VireoProgressBar(progress = drive.fraction, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun FolderCard(folder: HomeFolder, enabled: Boolean, modifier: Modifier) {
    Card(
        onClick = { if (enabled) folder.onClick() },
        modifier = modifier,
        shape = CardDefaults.shape(VireoCardShape),
        colors = homeCardColors(),
        border = homeCardBorder(),
        scale = CardDefaults.scale(focusedScale = HomeFocusScale)
    ) {
        Row(
            Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(R.drawable.symbol_folder_filled),
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = VireoFolderTone.icon
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (folder.favorite) {
                        Icon(
                            painterResource(R.drawable.symbol_star),
                            contentDescription = stringResource(R.string.explorer_favorites),
                            modifier = Modifier.size(16.dp),
                            tint = vireoAccentContent()
                        )
                    }
                    Text(folder.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    folder.location,
                    style = MaterialTheme.typography.bodySmall,
                    color = vireoMutedContent(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CategoryCard(category: FileCategory, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tone = vireoCategoryTone(category)
    Card(
        onClick = { if (enabled) onClick() },
        modifier = modifier,
        shape = CardDefaults.shape(VireoCardShape),
        colors = homeCardColors(tone.container),
        border = homeCardBorder(),
        scale = CardDefaults.scale(focusedScale = HomeFocusScale)
    ) {
        Column(
            Modifier.fillMaxWidth().height(92.dp).padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
        ) {
            Icon(painterResource(category.icon), contentDescription = null, modifier = Modifier.size(32.dp), tint = tone.icon)
            Text(
                stringResource(category.label),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
        ),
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

// Splits a saved folder into a display name and its parent location. [location] is a file path
// such as /storage/emulated/0/Movies or a storage document id such as primary:Movies.
internal fun savedFolderLabel(location: String, primaryPath: String?, internalLabel: String): Pair<String, String> {
    val segments = when {
        location.startsWith("/") -> {
            val root = primaryPath?.trimEnd('/')
            if (root != null && (location == root || location.startsWith("$root/"))) {
                listOf(internalLabel) + location.removePrefix(root).split('/').filter { it.isNotEmpty() }
            } else {
                // Removable volumes live at /storage/<uuid>; keep the uuid as the volume label.
                location.removePrefix("/storage/").split('/').filter { it.isNotEmpty() }
            }
        }
        ':' in location -> {
            val volume = location.substringBefore(':')
            listOf(if (volume.equals("primary", ignoreCase = true)) internalLabel else volume) +
                location.substringAfter(':').split('/').filter { it.isNotEmpty() }
        }
        else -> location.split('/').filter { it.isNotEmpty() }
    }
    if (segments.isEmpty()) return location to ""
    return segments.last() to segments.dropLast(1).joinToString(" › ")
}
