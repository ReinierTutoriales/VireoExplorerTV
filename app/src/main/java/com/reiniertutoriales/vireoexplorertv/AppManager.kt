package com.reiniertutoriales.vireoexplorertv

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale

private data class AppSize(val app: Long, val data: Long, val cache: Long) {
    val total get() = app + data
}

private data class InstalledApp(val name: String, val pkg: String, val system: Boolean)

@Composable
internal fun AppManager(
    onNavigate: (ExplorerPage) -> Unit,
    onClose: () -> Unit,
    onAnalyze: (Uri) -> Unit,
    onRequestStorageAccess: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = MaterialTheme.colorScheme
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var capacity by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var ownCacheBytes by remember { mutableLongStateOf(0L) }
    var cleaningOwnCache by remember { mutableStateOf(false) }
    var confirmCacheCleanup by remember { mutableStateOf(false) }
    var systemCache by remember { mutableStateOf<CacheEstimate?>(null) }
    var mediaDuplicatesOpen by rememberSaveable { mutableStateOf(false) }
    var releasingSystemCache by remember { mutableStateOf(false) }
    var confirmSystemCache by remember { mutableStateOf(false) }
    var systemFreedBytes by remember { mutableLongStateOf(0L) }
    var systemFreeBefore by remember { mutableLongStateOf(0L) }
    var applicationsPage by rememberSaveable { mutableStateOf(true) }
    var chosenApp by remember { mutableStateOf<InstalledApp?>(null) }
    var loading by remember { mutableStateOf(true) }
    var sizes by remember { mutableStateOf<Map<String, AppSize>>(emptyMap()) }
    var lastUsed by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var measuring by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var statsJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val directGranted = remember(revision) { hasDirectStorageAccess(context) }
    val directInternalDir = remember(revision, directGranted) {
        if (directGranted) primaryDirectStorageDir() else null
    }
    val directInternalUri = remember(directInternalDir) {
        directInternalDir?.let { Uri.fromFile(it) }
    }
    val safRoots = remember(revision) {
        context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }
    }

    fun open(intent: Intent) {
        try { context.startActivity(intent) }
        catch (_: Exception) { error = "System action unavailable on this TV" }
    }

    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(applicationsPage, loading, showSystem) {
        if (!applicationsPage || !loading) primaryFocus.requestFocus()
    }
    BackHandler(onBack = onClose)
    if (mediaDuplicatesOpen) {
        MediaDuplicates(onClose = { mediaDuplicatesOpen = false; revision++ })
        return
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        statsJob?.cancel()
        sizes = emptyMap()
        lastUsed = emptyMap()
        measuring = false
        revision++
    }

    LaunchedEffect(revision, directGranted) {
        loading = true
        error = null
        try {
            apps = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                pm.getInstalledApplications(0).map {
                    InstalledApp(
                        pm.getApplicationLabel(it).toString(),
                        it.packageName,
                        it.flags and ApplicationInfo.FLAG_SYSTEM != 0
                    )
                }.sortedBy { it.name.lowercase(Locale.ROOT) }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Unable to list visible applications" }
        finally { loading = false }
    }

    LaunchedEffect(revision, directGranted, applicationsPage) {
        if (applicationsPage) return@LaunchedEffect
        try {
            capacity = withContext(Dispatchers.IO) {
                val targetPath = directInternalDir?.absolutePath ?: context.filesDir.absolutePath
                val fs = StatFs(targetPath)
                fs.totalBytes to fs.availableBytes
            }
            ownCacheBytes = measureOwnInactiveCache(context)
            if (Build.VERSION.SDK_INT >= 26) systemCache = withContext(Dispatchers.IO) { estimateSystemCache(context) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Storage analysis unavailable"
        }
    }

    val sortLabels = listOf(
        stringResource(R.string.cleaner_sort_name),
        stringResource(R.string.cleaner_sort_size),
        stringResource(R.string.cleaner_sort_cache),
        stringResource(R.string.cleaner_sort_recent)
    )
    val visibleApps = remember(apps, showSystem, sort, sizes, lastUsed) {
        apps.filter { showSystem || !it.system }.let { list ->
            when (sort) {
                1 -> list.sortedByDescending { sizes[it.pkg]?.total ?: -1L }
                2 -> list.sortedByDescending { sizes[it.pkg]?.cache ?: -1L }
                3 -> list.sortedByDescending { lastUsed[it.pkg] ?: -1L }
                else -> list
            }
        }
    }
    val restingBorder = Border(BorderStroke(1.dp, colors.borderVariant), shape = VireoCardShape)
    val focusBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
    val cacheCleanupFailed = stringResource(R.string.cleaner_cache_failed)
    fun reportSystemCache(freed: Long) {
        notice = if (freed > 0L) resources.getString(R.string.cleaner_system_cache_freed, Formatter.formatFileSize(context, freed))
        else resources.getString(R.string.cleaner_system_cache_nothing)
        releasingSystemCache = false
        revision++
    }
    // Second, optional step on Android 11+: the system dialog for apps' external cache folders.
    val externalCacheLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch {
            val after = if (Build.VERSION.SDK_INT >= 26) withContext(Dispatchers.IO) { internalFreeBytes(context) } else 0L
            reportSystemCache((after - systemFreeBefore).coerceAtLeast(0L).coerceAtLeast(systemFreedBytes))
        }
    }
    if (confirmSystemCache) {
        TvConfirmDialog(
            title = stringResource(R.string.cleaner_system_cache_title),
            message = stringResource(R.string.cleaner_system_cache_confirm),
            confirmLabel = stringResource(R.string.cleaner_own_cache_clean),
            onConfirm = {
                confirmSystemCache = false
                if (Build.VERSION.SDK_INT < 26) {
                    open(Intent(if (Build.VERSION.SDK_INT >= 25) android.os.storage.StorageManager.ACTION_MANAGE_STORAGE else Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
                } else scope.launch {
                    releasingSystemCache = true
                    try {
                        systemFreeBefore = withContext(Dispatchers.IO) { internalFreeBytes(context) }
                        systemFreedBytes = withContext(Dispatchers.IO) { releaseSystemCache(context) }
                        if (Build.VERSION.SDK_INT >= 30 && canClearExternalAppCaches()) {
                            try {
                                externalCacheLauncher.launch(Intent(android.os.storage.StorageManager.ACTION_CLEAR_APP_CACHE))
                            } catch (_: Exception) {
                                reportSystemCache(systemFreedBytes)
                            }
                        } else reportSystemCache(systemFreedBytes)
                    } catch (e: CancellationException) {
                        releasingSystemCache = false
                        throw e
                    } catch (_: Exception) {
                        notice = cacheCleanupFailed
                        releasingSystemCache = false
                    }
                }
            },
            onDismiss = { confirmSystemCache = false }
        )
    }
    if (confirmCacheCleanup) {
        TvConfirmDialog(
            title = stringResource(R.string.cleaner_own_cache_title),
            message = stringResource(R.string.cleaner_confirm_cache),
            confirmLabel = stringResource(R.string.cleaner_own_cache_clean),
            onConfirm = {
                cleaningOwnCache = true
                scope.launch {
                    try {
                        val outcome = cleanOwnInactiveCache(context)
                        ownCacheBytes = measureOwnInactiveCache(context)
                        val deletedSize = Formatter.formatFileSize(context, outcome.logicalBytes)
                        notice = if (outcome.failures == 0) resources.getString(R.string.cleaner_own_cache_freed, deletedSize)
                        else resources.getQuantityString(
                            R.plurals.cleaner_own_cache_partial, outcome.failures, deletedSize, outcome.failures
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        notice = cacheCleanupFailed
                    } finally {
                        cleaningOwnCache = false
                    }
                }
            },
            onDismiss = { confirmCacheCleanup = false }
        )
    }


    ExplorerNavigation(
        page = ExplorerPage.CLEANER,
        onNavigate = { dest ->
            if (dest != ExplorerPage.CLEANER) {
                onClose()
                onNavigate(dest)
            }
        }
    ) {
        Column(
            Modifier.fillMaxSize().padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ExplorerOption(
                    selected = false,
                    onClick = onClose,
                    leadingIcon = { ExplorerIcon(R.drawable.symbol_arrow_back) }
                ) {
                    Text(stringResource(R.string.explorer_back))
                }
                Text(
                    stringResource(R.string.cleaner_title),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            notice?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodyMedium) }
            error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ExplorerOption(
                    selected = applicationsPage,
                    onClick = { applicationsPage = true },
                    leadingIcon = { ExplorerIcon(R.drawable.symbol_android) }
                ) {
                    Text(stringResource(R.string.manager_applications))
                }
                ExplorerOption(
                    selected = !applicationsPage,
                    onClick = { applicationsPage = false },
                    leadingIcon = { ExplorerIcon(R.drawable.symbol_cleaning_services) }
                ) {
                    Text(stringResource(R.string.manager_cleanup))
                }
                ExplorerOption(
                    selected = false,
                    onClick = { open(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) },
                    leadingIcon = { ExplorerIcon(R.drawable.symbol_hard_drive) }
                ) {
                    Text(stringResource(R.string.cleaner_system_storage))
                }
                ExplorerOption(
                    selected = false,
                    onClick = { open(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)) },
                    leadingIcon = { ExplorerIcon(R.drawable.symbol_android) }
                ) {
                    Text(stringResource(R.string.cleaner_manage_apps))
                }
            }
            val launchUnavailable = stringResource(R.string.manager_launch_unavailable)
            chosenApp?.let { app ->
                AppActionsDialog(
                    name = app.name,
                    packageName = app.pkg,
                    onOpen = {
                        val pm = context.packageManager
                        val intent = pm.getLeanbackLaunchIntentForPackage(app.pkg)
                            ?: pm.getLaunchIntentForPackage(app.pkg)
                        if (intent == null) error = launchUnavailable
                        else open(intent)
                        chosenApp = null
                    },
                    onSettings = {
                        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.pkg, null)))
                        chosenApp = null
                    },
                    onDismiss = { chosenApp = null }
                )
            }

            key(applicationsPage) {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    if (!applicationsPage) {
                        item {
                            capacity?.let { (total, free) ->
                                val used = (total - free).coerceAtLeast(0L)
                                val fraction = if (total > 0L) (used.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
                                Surface(
                                    shape = VireoCardShape,
                                    colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
                                    border = restingBorder,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth().padding(20.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(stringResource(R.string.cleaner_internal_card_title), style = MaterialTheme.typography.titleMedium)
                                            Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, color = colors.primary)
                                        }
                                        VireoProgressBar(progress = fraction)
                                        Text(
                                            stringResource(
                                                R.string.cleaner_storage_summary,
                                                Formatter.formatFileSize(context, used),
                                                Formatter.formatFileSize(context, total),
                                                Formatter.formatFileSize(context, free)
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            Card(
                                onClick = {
                                    if (directInternalUri != null) onAnalyze(directInternalUri)
                                    else onRequestStorageAccess()
                                },
                                modifier = Modifier.fillMaxWidth().focusRequester(primaryFocus),
                                shape = CardDefaults.shape(VireoCardShape),
                                colors = CardDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.primaryContainer,
                                    focusedContentColor = colors.onPrimaryContainer
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
                                scale = CardDefaults.scale(focusedScale = 1.02f)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(Modifier.size(48.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                        ExplorerIcon(R.drawable.symbol_hard_drive)
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(stringResource(R.string.cleaner_scan_internal), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(stringResource(R.string.cleaner_scan_internal_subtitle), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }

                        item {
                            ListItem(
                                selected = false,
                                onClick = { mediaDuplicatesOpen = true },
                                leadingContent = {
                                    Box(Modifier.size(44.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                        ExplorerIcon(R.drawable.symbol_content_copy)
                                    }
                                },
                                headlineContent = { Text(stringResource(R.string.media_duplicates_title)) },
                                supportingContent = {
                                    Text(stringResource(R.string.media_duplicates_subtitle), color = colors.onSurfaceVariant)
                                },
                                shape = ListItemDefaults.shape(VireoCardShape),
                                colors = ListItemDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.surfaceVariant,
                                    focusedContentColor = colors.onSurface
                                ),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                            )
                        }

                        item {
                            ListItem(
                                selected = false,
                                enabled = !releasingSystemCache,
                                onClick = { confirmSystemCache = true },
                                leadingContent = {
                                    Box(Modifier.size(44.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                        ExplorerIcon(R.drawable.symbol_cleaning_services)
                                    }
                                },
                                headlineContent = { Text(stringResource(R.string.cleaner_system_cache_title)) },
                                supportingContent = {
                                    val estimate = systemCache
                                    Text(
                                        when {
                                            releasingSystemCache -> stringResource(R.string.cleaner_system_cache_running)
                                            estimate != null -> stringResource(R.string.cleaner_system_cache_subtitle,
                                                Formatter.formatFileSize(context, estimate.reclaimableBytes))
                                            else -> stringResource(R.string.cleaner_system_cache_settings)
                                        },
                                        color = colors.onSurfaceVariant
                                    )
                                },
                                trailingContent = {
                                    Text(stringResource(R.string.cleaner_own_cache_clean), color = colors.primary, style = MaterialTheme.typography.labelLarge)
                                },
                                shape = ListItemDefaults.shape(VireoCardShape),
                                colors = ListItemDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.surfaceVariant,
                                    focusedContentColor = colors.onSurface
                                ),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                            )
                        }

                        item {
                            ListItem(
                                selected = false,
                                enabled = !cleaningOwnCache && ownCacheBytes > 0L,
                                onClick = { confirmCacheCleanup = true },
                                leadingContent = {
                                    Box(Modifier.size(44.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                        ExplorerIcon(R.drawable.symbol_cleaning_services)
                                    }
                                },
                                headlineContent = { Text(stringResource(R.string.cleaner_own_cache_title)) },
                                supportingContent = {
                                    Text(
                                        stringResource(R.string.cleaner_own_cache_subtitle, Formatter.formatFileSize(context, ownCacheBytes)),
                                        color = colors.onSurfaceVariant
                                    )
                                },
                                trailingContent = if (ownCacheBytes > 0L) {{
                                    Text(stringResource(R.string.cleaner_own_cache_clean), color = colors.primary, style = MaterialTheme.typography.labelLarge)
                                }} else null,
                                shape = ListItemDefaults.shape(VireoCardShape),
                                colors = ListItemDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.surfaceVariant,
                                    focusedContentColor = colors.onSurface
                                ),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                            )
                        }

                        if (safRoots.isNotEmpty()) {
                            items(safRoots, key = { "cleanup:$it" }) { root ->
                                ListItem(
                                    selected = false,
                                    onClick = { onAnalyze(root) },
                                    leadingContent = {
                                        Box(Modifier.size(40.dp).background(colors.surfaceVariant, VireoPillShape), contentAlignment = Alignment.Center) {
                                            ExplorerIcon(R.drawable.symbol_folder)
                                        }
                                    },
                                    headlineContent = {
                                        Text(DocumentsContract.getTreeDocumentId(root), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        Text(stringResource(R.string.explorer_analyze_folder), color = colors.onSurfaceVariant)
                                    },
                                    shape = ListItemDefaults.shape(VireoCardShape),
                                    border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder)
                                )
                            }
                        }
                    }

                    if (applicationsPage) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    stringResource(R.string.cleaner_apps_section, visibleApps.size),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                ExplorerOption(
                                    selected = showSystem,
                                    onClick = { showSystem = !showSystem }
                                ) {
                                    Text(stringResource(R.string.cleaner_show_system))
                                }
                                ExplorerOption(
                                    selected = false,
                                    onClick = { sort = (sort + 1) % 4 },
                                    leadingIcon = { ExplorerIcon(R.drawable.symbol_sort) }
                                ) {
                                    Text(sortLabels[sort])
                                }
                                if (Build.VERSION.SDK_INT >= 26) {
                                    ExplorerOption(
                                        selected = measuring,
                                        enabled = !loading && !measuring,
                                        onClick = {
                                            statsJob?.cancel()
                                            measuring = true
                                            sizes = emptyMap()
                                            lastUsed = emptyMap()
                                            val snapshot = apps
                                            statsJob = scope.launch {
                                                try {
                                                    sizes = withContext(Dispatchers.IO) {
                                                        buildMap {
                                                            for (app in snapshot) {
                                                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                                                try {
                                                                    put(app.pkg, applicationStorage(context, app.pkg))
                                                                } catch (e: CancellationException) {
                                                                    throw e
                                                                } catch (_: Exception) {
                                                                }
                                                            }
                                                        }
                                                    }
                                                    lastUsed = withContext(Dispatchers.IO) {
                                                        try {
                                                            val manager = context.getSystemService(android.app.usage.UsageStatsManager::class.java)
                                                            val now = System.currentTimeMillis()
                                                            manager?.queryAndAggregateUsageStats(now - 30L * 24 * 60 * 60 * 1000, now)
                                                                .orEmpty().mapValues { it.value.lastTimeUsed }.filterValues { it > 0L }
                                                        } catch (_: SecurityException) {
                                                            emptyMap()
                                                        }
                                                    }
                                                    if (sizes.isEmpty()) {
                                                        error = "Enable usage access to calculate app & cache sizes"
                                                    }
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (_: Exception) {
                                                    error = "Enable usage access to calculate app & cache sizes"
                                                } finally {
                                                    measuring = false
                                                }
                                            }
                                        }
                                    ) {
                                        Text(stringResource(R.string.cleaner_measure_apps))
                                    }
                                }
                                ExplorerOption(
                                    selected = false,
                                    onClick = { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                                ) {
                                    Text(stringResource(R.string.cleaner_usage_access))
                                }
                            }
                        }

                        if (loading) item { Text(stringResource(R.string.manager_loading)) }
                        if (!loading && visibleApps.isEmpty()) {
                            item {
                                OutlinedButton(
                                    modifier = Modifier.focusRequester(primaryFocus),
                                    onClick = { showSystem = !showSystem }
                                ) {
                                    Text(stringResource(R.string.cleaner_show_system))
                                }
                            }
                        }
                        items(visibleApps, key = { it.pkg }) { app ->
                            val appSize = sizes[app.pkg]
                            val usedDate = lastUsed[app.pkg]?.let {
                                DateFormat.getDateFormat(context).format(Date(it))
                            }
                            ListItem(
                                selected = false,
                                onClick = { chosenApp = app },
                                modifier = Modifier.then(
                                    if (app == visibleApps.firstOrNull()) Modifier.focusRequester(primaryFocus) else Modifier
                                ),
                                leadingContent = { InstalledAppIcon(app.pkg, revision) },
                                headlineContent = {
                                    Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                },
                                supportingContent = {
                                    val sub = if (usedDate != null) "${app.pkg} · $usedDate" else app.pkg
                                    Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                                },
                                trailingContent = if (appSize != null) {
                                    {
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                Formatter.formatFileSize(context, appSize.total),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = colors.primary
                                            )
                                            if (appSize.cache > 0L) {
                                                Text(
                                                    stringResource(R.string.cleaner_cache_label, Formatter.formatFileSize(context, appSize.cache)),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                } else null,
                                shape = ListItemDefaults.shape(VireoCardShape),
                                colors = ListItemDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                    focusedContainerColor = colors.surfaceVariant,
                                    focusedContentColor = colors.onSurface
                                ),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder),
                                scale = ListItemDefaults.scale(focusedScale = 1.01f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@RequiresApi(26)
private fun applicationStorage(context: android.content.Context, pkg: String): AppSize {
    val info = context.packageManager.getApplicationInfo(pkg, 0)
    val manager = requireNotNull(context.getSystemService(android.app.usage.StorageStatsManager::class.java))
    val stats = manager.queryStatsForPackage(info.storageUuid, pkg, android.os.Process.myUserHandle())
    return AppSize(stats.appBytes, stats.dataBytes, stats.cacheBytes)
}
