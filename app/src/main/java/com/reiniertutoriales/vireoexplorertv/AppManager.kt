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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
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
    storage: Storage,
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
    var quickPlan by remember { mutableStateOf<QuickCleanPlan?>(null) }
    var quickCleaning by remember { mutableStateOf(false) }
    var confirmQuickClean by remember { mutableStateOf(false) }
    var quickRevision by remember { mutableIntStateOf(0) }
    var quickPlanKey by remember { mutableStateOf<List<Any?>?>(null) }
    var mediaDuplicatesOpen by rememberSaveable { mutableStateOf(false) }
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
    val directWritable = remember(revision) { hasDirectStorageWriteAccess(context) }
    val safRoots = remember(revision) {
        context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }
    }

    fun open(intent: Intent) {
        try { context.startActivity(intent) }
        catch (_: Exception) { error = resources.getString(R.string.app_manager_system_action_unavailable) }
    }

    if (mediaDuplicatesOpen) {
        MediaDuplicates(onClose = { mediaDuplicatesOpen = false; revision++ })
        return
    }
    BackHandler(onBack = onClose)
    // The selected tab stays composed even when the first app is off screen.
    val primaryFocus = remember { FocusRequester() }
    // D-pad down from the Cleanup tab lands on the primary action, not on whatever button sits below the tab.
    val quickCleanFocus = remember { FocusRequester() }
    var quickCleanAttached by remember { mutableStateOf(false) }
    LaunchedEffect(applicationsPage) { primaryFocus.requestFocus() }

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
        catch (_: Exception) { error = resources.getString(R.string.app_manager_list_unavailable) }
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
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = resources.getString(R.string.app_manager_storage_unavailable)
        }
    }

    // One-tap cleanup reuses the storage analysis and its deletion review for shared storage.
    // The result is kept until a cleanup or an access change, not recomputed on every resume.
    val quickKey = listOf(quickRevision, directInternalUri, directWritable)
    LaunchedEffect(applicationsPage, quickKey) {
        if (applicationsPage || (quickPlan != null && quickPlanKey == quickKey)) return@LaunchedEffect
        quickPlan = null
        val root = directInternalUri
        val plan = if (root == null || !directWritable) QuickCleanPlan.EMPTY else try {
            val scanned = storage.scan(root)
            withContext(Dispatchers.IO) {
                quickCleanPlan(
                    scanned,
                    System.currentTimeMillis(),
                    deletable = { entry ->
                        entry.cleanupStamp != null &&
                            (if (entry.directory) entry.uri.scheme == "file" else entry.size >= 0) &&
                            entry.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0 &&
                            entry.hasDeletionReview(Build.VERSION.SDK_INT)
                    },
                    obsoleteApk = { entry ->
                        val path = entry.uri.path
                        entry.uri.scheme == "file" && path != null && try {
                            installedVersionOf(context, path)?.let { (archive, installed) ->
                                isObsoleteInstaller(archive, installed)
                            } == true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                    }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            QuickCleanPlan.EMPTY
        }
        quickPlan = plan
        quickPlanKey = quickKey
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
    fun manageStorage() {
        if (Build.VERSION.SDK_INT >= 25) {
            try {
                context.startActivity(Intent(android.os.storage.StorageManager.ACTION_MANAGE_STORAGE))
                return
            } catch (_: android.content.ActivityNotFoundException) {
                // TV builds may omit the storage manager.
            } catch (_: SecurityException) {
                // Some vendors restrict this activity to system apps.
            }
        }
        open(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
    }

    val externalCacheLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        notice = listOfNotNull(notice, resources.getString(cacheResultMessage(result.resultCode))).joinToString(" · ")
        revision++
    }
    val canClear = remember(revision) { canClearExternalAppCaches() }

    fun runQuickClean(plan: QuickCleanPlan) {
        quickCleaning = true
        notice = null
        error = null
        scope.launch {
            var freed = 0L
            var failed = 0
            try {
                for (entry in plan.entries) {
                    try {
                        storage.cleanCandidate(entry)
                        if (!entry.directory) freed += entry.size.coerceAtLeast(0L)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed++
                    }
                }
                try {
                    val own = cleanOwnInactiveCache(context)
                    freed += own.logicalBytes
                    failed += own.failures
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed++
                }
                val freedSize = Formatter.formatFileSize(context, freed)
                notice = if (failed == 0) resources.getString(R.string.quick_clean_done, freedSize)
                else resources.getQuantityString(R.plurals.quick_clean_partial, failed, freedSize, failed)
            } finally {
                quickCleaning = false
                quickRevision++
                revision++
            }
            // Other apps' caches can only be cleared by Android itself, after the user's consent (API 30+).
            if (Build.VERSION.SDK_INT >= 30 && canClearExternalAppCaches()) {
                try {
                    externalCacheLauncher.launch(Intent(android.os.storage.StorageManager.ACTION_CLEAR_APP_CACHE))
                } catch (_: Exception) {
                    // The TV build has no handler; the notice already reports what was freed.
                }
            }
        }
    }

    val readyPlan = quickPlan
    if (confirmQuickClean && readyPlan != null) {
        TvConfirmDialog(
            title = stringResource(R.string.quick_clean_confirm_title),
            message = pluralStringResource(
                R.plurals.quick_clean_confirm,
                readyPlan.entries.size,
                readyPlan.entries.size,
                Formatter.formatFileSize(context, readyPlan.bytes + ownCacheBytes)
            ),
            confirmLabel = stringResource(R.string.quick_clean_confirm_action),
            onConfirm = { runQuickClean(readyPlan) },
            onDismiss = { confirmQuickClean = false }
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
                    modifier = if (applicationsPage) Modifier.focusRequester(primaryFocus) else Modifier,
                    selected = applicationsPage,
                    onClick = { applicationsPage = true },
                    leadingIcon = { ExplorerIcon(R.drawable.symbol_android) }
                ) {
                    Text(stringResource(R.string.manager_applications))
                }
                ExplorerOption(
                    modifier = if (!applicationsPage) {
                        Modifier.focusRequester(primaryFocus).focusProperties {
                            if (quickCleanAttached) down = quickCleanFocus
                        }
                    } else Modifier,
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
                    // The system package installer confirms removal; preinstalled apps keep it in settings.
                    onUninstall = if (app.system || app.pkg == context.packageName) null else {{
                        open(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.pkg, null)))
                        chosenApp = null
                    }},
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
                            val plan = quickPlan
                            val junkAccess = directInternalUri != null && directWritable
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
                                    Text(stringResource(R.string.quick_clean_title), style = MaterialTheme.typography.titleLarge)
                                    capacity?.let { (total, free) ->
                                        val used = (total - free).coerceAtLeast(0L)
                                        val fraction = if (total > 0L) (used.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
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
                                    val junkBytes = (plan?.bytes ?: 0L) + ownCacheBytes
                                    Text(
                                        when {
                                            quickCleaning -> stringResource(R.string.quick_clean_running)
                                            plan == null -> stringResource(R.string.quick_clean_scanning)
                                            junkBytes > 0L || plan.entries.isNotEmpty() ->
                                                stringResource(R.string.quick_clean_found, Formatter.formatFileSize(context, junkBytes))
                                            else -> stringResource(R.string.quick_clean_nothing)
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.primary
                                    )
                                    if (plan != null) {
                                        Text(
                                            stringResource(
                                                R.string.quick_clean_breakdown,
                                                plan.counts[QuickJunkKind.TEMPORARY] ?: 0,
                                                plan.counts[QuickJunkKind.LOG] ?: 0,
                                                plan.counts[QuickJunkKind.TRASH] ?: 0,
                                                plan.counts[QuickJunkKind.THUMBNAILS] ?: 0,
                                                plan.counts[QuickJunkKind.OBSOLETE_APK] ?: 0,
                                                plan.counts[QuickJunkKind.EMPTY_FOLDER] ?: 0,
                                                Formatter.formatFileSize(context, ownCacheBytes)
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        when {
                                            !junkAccess -> stringResource(R.string.quick_clean_needs_access)
                                            canClear -> stringResource(R.string.quick_clean_system_cache)
                                            else -> stringResource(R.string.quick_clean_system_settings)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        // Stays focusable while the scan runs so D-pad order does not shift.
                                        DisposableEffect(Unit) {
                                            quickCleanAttached = true
                                            onDispose { quickCleanAttached = false }
                                        }
                                        VireoButton(
                                            text = stringResource(R.string.quick_clean_action),
                                            modifier = Modifier.focusRequester(quickCleanFocus),
                                            icon = R.drawable.symbol_cleaning_services,
                                            onClick = { if (quickPlan != null && !quickCleaning) confirmQuickClean = true }
                                        )
                                        if (!junkAccess) {
                                            VireoOutlinedButton(
                                                text = stringResource(R.string.quick_clean_allow),
                                                onClick = onRequestStorageAccess
                                            )
                                        } else if (!canClear) {
                                            VireoOutlinedButton(
                                                text = stringResource(R.string.cleaner_system_manage),
                                                onClick = { manageStorage() }
                                            )
                                        }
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
                                modifier = Modifier.fillMaxWidth(),
                                shape = CardDefaults.shape(VireoCardShape),
                                colors = CardDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                ),
                                border = CardDefaults.border(border = restingBorder, focusedBorder = focusBorder),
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
                                        Text(stringResource(R.string.cleaner_scan_internal_subtitle), style = MaterialTheme.typography.bodySmall, color = vireoMutedContent(), maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                                    Text(stringResource(R.string.media_duplicates_subtitle), color = vireoMutedContent())
                                },
                                shape = ListItemDefaults.shape(VireoCardShape),
                                colors = ListItemDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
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
                                        Text(stringResource(R.string.explorer_analyze_folder), color = vireoMutedContent())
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
                                                        error = resources.getString(R.string.app_manager_usage_access_hint)
                                                    }
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (_: Exception) {
                                                    error = resources.getString(R.string.app_manager_usage_access_hint)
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
                                leadingContent = { InstalledAppIcon(app.pkg, revision) },
                                headlineContent = {
                                    Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                },
                                supportingContent = {
                                    val sub = if (usedDate != null) "${app.pkg} · $usedDate" else app.pkg
                                    Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, color = vireoMutedContent())
                                },
                                trailingContent = if (appSize != null) {
                                    {
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                Formatter.formatFileSize(context, appSize.total),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = vireoAccentContent()
                                            )
                                            if (appSize.cache > 0L) {
                                                Text(
                                                    stringResource(R.string.cleaner_cache_label, Formatter.formatFileSize(context, appSize.cache)),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = vireoMutedContent()
                                                )
                                            }
                                        }
                                    }
                                } else null,
                                shape = ListItemDefaults.shape(VireoCardShape),
                                colors = ListItemDefaults.colors(
                                    containerColor = colors.surface,
                                    contentColor = colors.onSurface,
                                ),
                                border = ListItemDefaults.border(border = restingBorder, focusedBorder = focusBorder),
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
