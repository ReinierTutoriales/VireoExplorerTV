package com.reiniertutoriales.vireoexplorertv

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.*

private const val RELEASES_URL = "https://github.com/$UPDATE_REPO/releases/latest"

internal enum class SupportLink(val label: Int, val icon: Int, val qr: Int, val url: String) {
    RELEASES(R.string.support_releases, R.drawable.symbol_download, R.drawable.qr_releases, RELEASES_URL),
    ISSUES(R.string.support_issues, R.drawable.symbol_info, R.drawable.qr_issues,
        "https://github.com/$UPDATE_REPO/issues"),
    PAYPAL(R.string.support_paypal, R.drawable.symbol_star, R.drawable.qr_paypal,
        "https://www.paypal.com/paypalme/ReinierTutoriales")
}

@Composable
internal fun SupportScreen(model: UpdateModel, initialFocus: FocusRequester) {
    val context = LocalContext.current
    var browserMissing by remember { mutableStateOf(false) }
    // Android may end the app when the install permission changes, so the pending step must survive that.
    var awaitingPermission by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(model) { model.onOpen() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!awaitingPermission) return@LifecycleEventEffect
        awaitingPermission = false
        if (!model.canInstall()) return@LifecycleEventEffect
        if (model.update is UpdateState.Available) model.installLatest() else model.check(thenInstall = true)
    }

    fun installRelease() {
        if (model.canInstall()) {
            model.installLatest()
            return
        }
        model.permissionRequested()
        try {
            awaitingPermission = true
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            )
        } catch (_: RuntimeException) {
            awaitingPermission = false
            model.permissionUnavailable()
        }
    }

    SupportContent(
        updateState = model.update,
        installState = model.install,
        browserMissing = browserMissing,
        initialFocus = initialFocus,
        onUpdate = {
            when {
                model.update !is UpdateState.Available -> model.check()
                model.install is InstallState.Downloading -> model.cancelDownload()
                else -> installRelease()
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
                    val downloading = if (available) installState as? InstallState.Downloading else null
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
                                when {
                                    downloading != null -> stringResource(R.string.support_cancel_download)
                                    updateState is UpdateState.Available ->
                                        stringResource(R.string.support_install_update, updateState.release.tag)
                                    else -> stringResource(R.string.support_check)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = {
                            Column {
                                Text(
                                    updateStatusText(updateState, installState),
                                    color = vireoMutedContent(),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (downloading != null) {
                                    VireoProgressBar(downloading.percent / 100f, Modifier.padding(top = 6.dp))
                                }
                            }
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
        is InstallState.Failed -> stringResource(install.message)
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
