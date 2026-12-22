package com.reiniertutoriales.vireoexplorertv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val RELEASES_URL = "https://github.com/$UPDATE_REPO/releases/latest"
private const val UPDATE_CACHE_MS = 5 * 60 * 1000L

private sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val tag: String) : UpdateState
    data class Available(val release: LatestRelease) : UpdateState
    data object RateLimited : UpdateState
    data object Failed : UpdateState
}

/** Progress of downloading and installing an available release. */
private sealed interface InstallState {
    data object Idle : InstallState
    data class Downloading(val percent: Int) : InstallState
    data object Installing : InstallState
    data object NeedsPermission : InstallState
    data object Failed : InstallState
}

private var cachedUpdateState: UpdateState? = null
private var cachedUpdateAtMs: Long = 0L

private enum class SupportLink(val label: Int, val icon: Int, val qr: Int, val url: String) {
    RELEASES(R.string.support_releases, R.drawable.symbol_download, R.drawable.qr_releases, RELEASES_URL),
    ISSUES(R.string.support_issues, R.drawable.symbol_info, R.drawable.qr_issues,
        "https://github.com/$UPDATE_REPO/issues"),
    PAYPAL(R.string.support_paypal, R.drawable.symbol_star, R.drawable.qr_paypal,
        "https://www.paypal.com/paypalme/ReinierTutoriales")
}

internal fun newerRelease(installed: String, tag: String): Boolean {
    fun parts(value: String): List<Int> {
        val numbers = value.removePrefix("v").split('.')
        require(numbers.size == 3)
        return numbers.map { part ->
            require(part.isNotEmpty() && part.all { it in '0'..'9' })
            part.toInt()
        }
    }
    val current = parts(installed)
    val latest = parts(tag)
    val index = current.indices.firstOrNull { current[it] != latest[it] } ?: return false
    return latest[index] > current[index]
}

@Composable
internal fun SupportScreen(initialFocus: FocusRequester) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val focusBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
    val itemColors = ListItemDefaults.colors(
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        selectedContainerColor = colors.primaryContainer,
        selectedContentColor = colors.onPrimaryContainer,
    )
    val itemBorders = ListItemDefaults.border(border = Border.None, focusedBorder = focusBorder)

    var active by remember { mutableStateOf(SupportLink.RELEASES) }
    var unavailable by remember { mutableStateOf(false) }
    var updateState by remember {
        mutableStateOf(
            cachedUpdateState?.takeIf { SystemClock.elapsedRealtime() - cachedUpdateAtMs < UPDATE_CACHE_MS }
                ?: UpdateState.Idle
        )
    }

    var installState by remember { mutableStateOf<InstallState>(InstallState.Idle) }
    var installJob by remember { mutableStateOf<Job?>(null) }
    val installResult by UpdateInstallEvents.latest.collectAsState()
    LaunchedEffect(installResult) {
        when (installResult) {
            is InstallResult.Failed -> installState = InstallState.Failed
            InstallResult.Cancelled -> installState = InstallState.Idle
            else -> Unit
        }
    }

    val abi = remember { Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "unknown" } }

    fun checkVersion(force: Boolean = false) {
        if (updateState is UpdateState.Checking) return
        val now = SystemClock.elapsedRealtime()
        val cached = cachedUpdateState
        if (!force && cached != null && now - cachedUpdateAtMs < UPDATE_CACHE_MS &&
            (cached is UpdateState.UpToDate || cached is UpdateState.Available)
        ) {
            updateState = cached
            return
        }
        updateState = UpdateState.Checking
        scope.launch {
            try {
                val release = fetchLatestRelease()
                val next = if (newerRelease(BuildConfig.VERSION_NAME, release.tag)) {
                    UpdateState.Available(release)
                } else {
                    clearDownloadedUpdates(context)
                    UpdateState.UpToDate(release.tag)
                }
                cachedUpdateState = next
                cachedUpdateAtMs = SystemClock.elapsedRealtime()
                updateState = next
            } catch (e: CancellationException) {
                throw e
            } catch (_: GitHubRateLimitException) {
                updateState = UpdateState.RateLimited
            } catch (_: Exception) {
                updateState = UpdateState.Failed
            }
        }
    }

    fun installRelease(release: LatestRelease) {
        if (installJob?.isActive == true) return
        val apk = release.apk
        if (apk == null) {
            installState = InstallState.Failed
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            installState = InstallState.NeedsPermission
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
            } catch (_: RuntimeException) {
                installState = InstallState.Failed
            }
            return
        }
        installState = InstallState.Downloading(0)
        installJob = scope.launch {
            try {
                val file = downloadUpdate(context, apk) { installState = InstallState.Downloading(it) }
                installState = InstallState.Installing
                installUpdate(context, file)
            } catch (e: CancellationException) {
                installState = InstallState.Idle
                throw e
            } catch (_: Exception) {
                installState = InstallState.Failed
            }
        }
    }

    fun openUrl(url: String, link: SupportLink) {
        active = link
        unavailable = false
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            unavailable = true
        } catch (_: SecurityException) {
            unavailable = true
        }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Header with app identity, runtime info and update status pill.
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.support_title), style = MaterialTheme.typography.headlineMedium)
                Text(
                    stringResource(
                        R.string.settings_about_details,
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE,
                        Build.VERSION.RELEASE,
                        Build.VERSION.SDK_INT,
                        abi
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val badgeText = when (val state = updateState) {
                is UpdateState.Available -> stringResource(R.string.support_status_new, state.release.tag)
                is UpdateState.UpToDate -> stringResource(R.string.support_status_current)
                UpdateState.Checking -> stringResource(R.string.support_checking)
                else -> null
            }
            if (badgeText != null) {
                val highlight = updateState is UpdateState.Available
                Box(
                    Modifier
                        .background(if (highlight) colors.primary else colors.primaryContainer, VireoPillShape)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        badgeText,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (highlight) colors.onPrimary else colors.onPrimaryContainer,
                        maxLines = 1
                    )
                }
            }
        }

        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(
                Modifier.weight(1.25f).verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val currentUpdate = updateState
                if (currentUpdate is UpdateState.Available) {
                    val tag = currentUpdate.release.tag
                    ListItem(
                        selected = true,
                        modifier = Modifier.focusRequester(initialFocus).onFocusChanged {
                            if (it.hasFocus) { active = SupportLink.RELEASES; unavailable = false }
                        },
                        onClick = { installRelease(currentUpdate.release) },
                        leadingContent = {
                            IconBadge(R.drawable.symbol_download, VireoInternalTone)
                        },
                        headlineContent = {
                            Text(stringResource(R.string.support_install_update, tag))
                        },
                        supportingContent = {
                            Text(
                                when (val install = installState) {
                                    InstallState.Idle -> stringResource(R.string.support_install_hint)
                                    is InstallState.Downloading -> stringResource(R.string.support_downloading, install.percent)
                                    InstallState.Installing -> stringResource(R.string.support_installing)
                                    InstallState.NeedsPermission -> stringResource(R.string.support_install_permission)
                                    InstallState.Failed -> stringResource(R.string.support_install_failed)
                                }
                            )
                        },
                        shape = ListItemDefaults.shape(VireoCardShape),
                        colors = itemColors,
                        border = itemBorders,
                    )
                }
                ListItem(
                    selected = false,
                    modifier = (if (currentUpdate !is UpdateState.Available) Modifier.focusRequester(initialFocus) else Modifier)
                        .onFocusChanged {
                            if (it.hasFocus) { active = SupportLink.RELEASES; unavailable = false }
                        },
                    onClick = { checkVersion(force = currentUpdate is UpdateState.Failed || currentUpdate is UpdateState.RateLimited) },
                    leadingContent = { IconBadge(R.drawable.symbol_refresh, VireoInternalTone) },
                    headlineContent = { Text(stringResource(R.string.support_check)) },
                    supportingContent = {
                        Text(
                            when (currentUpdate) {
                                UpdateState.Idle -> stringResource(R.string.support_check_hint)
                                UpdateState.Checking -> stringResource(R.string.support_checking)
                                is UpdateState.UpToDate -> stringResource(R.string.support_current)
                                is UpdateState.Available -> stringResource(R.string.support_new, currentUpdate.release.tag)
                                UpdateState.RateLimited -> stringResource(R.string.support_rate_limited)
                                UpdateState.Failed -> stringResource(R.string.support_failed)
                            },
                            color = vireoMutedContent()
                        )
                    },
                    shape = ListItemDefaults.shape(VireoCardShape),
                    colors = itemColors,
                    border = itemBorders,
                )
                SupportLink.entries.forEach { link ->
                    val tone = when (link) {
                        SupportLink.RELEASES -> VireoFolderTone
                        SupportLink.ISSUES -> VireoNetworkTone
                        SupportLink.PAYPAL -> VireoZipTone
                    }
                    ListItem(
                        selected = false,
                        modifier = Modifier.onFocusChanged {
                            if (it.hasFocus) { active = link; unavailable = false }
                        },
                        onClick = { openUrl(link.url, link) },
                        leadingContent = { IconBadge(link.icon, tone) },
                        headlineContent = { Text(stringResource(link.label)) },
                        shape = ListItemDefaults.shape(VireoCardShape),
                        colors = itemColors,
                        border = itemBorders,
                    )
                }
            }

            // Dedicated QR card with light quiet-zone for reliable scanning in dark TV rooms.
            Surface(
                modifier = Modifier.weight(0.95f).fillMaxHeight(),
                shape = VireoCardShape,
                colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface)
            ) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        stringResource(active.label),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .background(Color.White, VireoCardShape)
                            .padding(14.dp)
                    ) {
                        Image(
                            painterResource(active.qr),
                            contentDescription = stringResource(active.label),
                            modifier = Modifier.size(184.dp)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    // Readable address for viewers who cannot scan the code and type it elsewhere.
                    Text(
                        active.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(if (unavailable) R.string.support_no_browser else R.string.support_scan),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (unavailable) colors.error else colors.primary
                    )
                    if (active == SupportLink.PAYPAL) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.support_optional),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IconBadge(icon: Int, tone: VireoIconTone) {
    Box(
        Modifier.size(42.dp).background(tone.container, VireoThumbnailShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = tone.icon)
    }
}
