package com.reiniertutoriales.vireoexplorertv

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val RELEASES_URL = "https://github.com/$UPDATE_REPO/releases/latest"
private const val UPDATE_CACHE_MS = 5 * 60 * 1000L

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val tag: String) : UpdateState
    data class Available(val release: LatestRelease) : UpdateState
    data object RateLimited : UpdateState
    data object Failed : UpdateState
}

/** Progress of downloading and installing an available release. */
internal sealed interface InstallState {
    data object Idle : InstallState
    data class Downloading(val percent: Int) : InstallState
    data object Installing : InstallState
    data object NeedsPermission : InstallState
    data object Failed : InstallState
}

private var cachedUpdateState: UpdateState? = null
private var cachedUpdateAtMs: Long = 0L

internal enum class SupportLink(val label: Int, val icon: Int, val qr: Int, val url: String) {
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
    var updateState by remember {
        mutableStateOf(
            cachedUpdateState?.takeIf { SystemClock.elapsedRealtime() - cachedUpdateAtMs < UPDATE_CACHE_MS }
                ?: UpdateState.Idle
        )
    }
    var installState by remember { mutableStateOf<InstallState>(InstallState.Idle) }
    var installJob by remember { mutableStateOf<Job?>(null) }
    var browserMissing by remember { mutableStateOf(false) }
    val installResult by UpdateInstallEvents.latest.collectAsStateWithLifecycle()
    LaunchedEffect(installResult) {
        // Consume each result once so a past failure does not reappear when the screen opens again.
        when (installResult) {
            is InstallResult.Failed -> installState = InstallState.Failed
            InstallResult.Cancelled -> installState = InstallState.Idle
            else -> return@LaunchedEffect
        }
        UpdateInstallEvents.publish(null)
    }

    fun checkVersion() {
        if (updateState is UpdateState.Checking) return
        val cached = cachedUpdateState
        if ((cached is UpdateState.UpToDate || cached is UpdateState.Available) &&
            SystemClock.elapsedRealtime() - cachedUpdateAtMs < UPDATE_CACHE_MS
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
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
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

    SupportContent(
        updateState = updateState,
        installState = installState,
        browserMissing = browserMissing,
        initialFocus = initialFocus,
        onUpdate = {
            when (val state = updateState) {
                is UpdateState.Available -> installRelease(state.release)
                else -> checkVersion()
            }
        },
        onFocusLink = { browserMissing = false },
        onOpenLink = { link ->
            browserMissing = try {
                context.startActivity(Intent(Intent.ACTION_VIEW, link.url.toUri()))
                false
            } catch (_: ActivityNotFoundException) {
                true
            } catch (_: SecurityException) {
                true
            }
        }
    )
}

/** Stateless layout: one update action, the GitHub/PayPal links, and a QR panel sized to the screen. */
@Composable
internal fun SupportContent(
    updateState: UpdateState,
    installState: InstallState,
    browserMissing: Boolean,
    initialFocus: FocusRequester,
    onUpdate: () -> Unit,
    onFocusLink: () -> Unit,
    onOpenLink: (SupportLink) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val itemColors = ListItemDefaults.colors(
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        selectedContainerColor = colors.primaryContainer,
        selectedContentColor = colors.onPrimaryContainer,
    )
    val itemBorders = ListItemDefaults.border(
        border = Border.None,
        focusedBorder = Border(BorderStroke(2.dp, colors.primary), shape = VireoCardShape)
    )
    val itemShape = ListItemDefaults.shape(VireoCardShape)
    var active by remember { mutableStateOf(SupportLink.RELEASES) }
    val abi = remember { Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "unknown" } }

    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 40.dp, top = 24.dp, bottom = 24.dp)) {
        Text(
            stringResource(R.string.support_title),
            color = colors.onSurface,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            stringResource(
                R.string.settings_about_details,
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, abi
            ),
            Modifier.padding(top = 4.dp, bottom = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            LazyColumn(
                Modifier.weight(1.4f).fillMaxHeight(),
                contentPadding = PaddingValues(6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "update", contentType = "update") {
                    val available = updateState is UpdateState.Available
                    ListItem(
                        selected = available,
                        onClick = onUpdate,
                        modifier = Modifier.focusRequester(initialFocus).onFocusChanged {
                            if (it.hasFocus) { active = SupportLink.RELEASES; onFocusLink() }
                        },
                        leadingContent = {
                            IconBadge(if (available) R.drawable.symbol_download else R.drawable.symbol_refresh)
                        },
                        headlineContent = {
                            Text(
                                if (updateState is UpdateState.Available) {
                                    stringResource(R.string.support_install_update, updateState.release.tag)
                                } else {
                                    stringResource(R.string.support_check)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = {
                            Text(
                                updateStatusText(updateState, installState),
                                color = vireoMutedContent(),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        shape = itemShape,
                        colors = itemColors,
                        border = itemBorders,
                    )
                }
                items(SupportLink.entries, key = { it.name }, contentType = { "link" }) { link ->
                    ListItem(
                        selected = false,
                        onClick = { active = link; onOpenLink(link) },
                        modifier = Modifier.onFocusChanged {
                            if (it.hasFocus) { active = link; onFocusLink() }
                        },
                        leadingContent = { IconBadge(link.icon) },
                        headlineContent = {
                            Text(stringResource(link.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        shape = itemShape,
                        colors = itemColors,
                        border = itemBorders,
                    )
                }
            }
            QrPanel(active, browserMissing, Modifier.weight(1f).fillMaxHeight().padding(vertical = 6.dp))
        }
    }
}

@Composable
private fun updateStatusText(update: UpdateState, install: InstallState): String = when (update) {
    is UpdateState.Available -> when (install) {
        InstallState.Idle -> stringResource(R.string.support_install_hint)
        is InstallState.Downloading -> stringResource(R.string.support_downloading, install.percent)
        InstallState.Installing -> stringResource(R.string.support_installing)
        InstallState.NeedsPermission -> stringResource(R.string.support_install_permission)
        InstallState.Failed -> stringResource(R.string.support_install_failed)
    }
    UpdateState.Idle -> stringResource(R.string.support_check_hint)
    UpdateState.Checking -> stringResource(R.string.support_checking)
    is UpdateState.UpToDate -> stringResource(R.string.support_current)
    UpdateState.RateLimited -> stringResource(R.string.support_rate_limited)
    UpdateState.Failed -> stringResource(R.string.support_failed)
}

/** The QR code takes whatever height is left after its caption, so it never pushes text off screen. */
@Composable
private fun QrPanel(link: SupportLink, browserMissing: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = VireoCardShape,
        colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface)
    ) {
        Column(
            Modifier.fillMaxSize().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(link.label),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .sizeIn(maxWidth = 240.dp, maxHeight = 240.dp)
                        .aspectRatio(1f)
                        .background(Color.White, VireoCardShape)
                        .padding(12.dp)
                ) {
                    Image(
                        painterResource(link.qr),
                        contentDescription = stringResource(link.label),
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Text(
                link.url.removePrefix("https://"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                stringResource(
                    when {
                        browserMissing -> R.string.support_no_browser
                        link == SupportLink.PAYPAL -> R.string.support_optional
                        else -> R.string.support_scan
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (browserMissing) colors.error else colors.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun IconBadge(icon: Int) {
    Box(
        Modifier.size(40.dp).background(VireoInternalTone.container, VireoThumbnailShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = VireoInternalTone.icon)
    }
}
