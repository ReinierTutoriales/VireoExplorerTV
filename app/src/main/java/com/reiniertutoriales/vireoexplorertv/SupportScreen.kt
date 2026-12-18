package com.reiniertutoriales.vireoexplorertv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.JsonReader
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import javax.net.ssl.HttpsURLConnection

private const val REPO = "ReinierTutoriales/VireoExplorerTV"

private enum class SupportLink(val label: Int, val icon: Int, val qr: Int, val url: String) {
    RELEASES(R.string.support_releases, R.drawable.symbol_download, R.drawable.qr_releases,
        "https://github.com/$REPO/releases/latest"),
    ISSUES(R.string.support_issues, R.drawable.symbol_info, R.drawable.qr_issues,
        "https://github.com/$REPO/issues"),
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

private suspend fun latestTag(): String = withContext(Dispatchers.IO) {
    val connection = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 5000
        connection.readTimeout = 7000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "VireoExplorerTV/" + BuildConfig.VERSION_NAME)
        check(connection.responseCode == 200)
        JsonReader(connection.inputStream.reader(Charsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "tag_name") return@withContext reader.nextString()
                reader.skipValue()
            }
            error("Missing release tag")
        }
    } finally {
        connection.disconnect()
    }
}

@Composable
internal fun SupportScreen(initialFocus: FocusRequester) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var active by remember { mutableStateOf(SupportLink.RELEASES) }
    var unavailable by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableIntStateOf(R.string.support_check_hint) }
    var latest by remember { mutableStateOf("") }

    fun checkVersion() {
        if (checking) return
        checking = true
        scope.launch {
            try {
                val tag = latestTag()
                result = if (newerRelease(BuildConfig.VERSION_NAME, tag)) R.string.support_new else R.string.support_current
                latest = tag
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                result = R.string.support_failed
            } finally {
                checking = false
            }
        }
    }

    fun open(link: SupportLink) {
        active = link
        unavailable = false
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)))
        } catch (_: ActivityNotFoundException) {
            unavailable = true
        } catch (_: SecurityException) {
            unavailable = true
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
        Text(stringResource(R.string.support_title), style = MaterialTheme.typography.headlineMedium)
        Text("VireoExplorerTV · " + BuildConfig.VERSION_NAME, color = colors.primary)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(
                Modifier.weight(1.2f).verticalScroll(rememberScrollState()).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ListItem(
                    selected = false,
                    modifier = Modifier.focusRequester(initialFocus).onFocusChanged {
                        if (it.hasFocus) { active = SupportLink.RELEASES; unavailable = false }
                    },
                    onClick = ::checkVersion,
                    headlineContent = { Text(stringResource(R.string.support_check)) },
                    supportingContent = {
                        Text(when {
                            checking -> stringResource(R.string.support_checking)
                            result == R.string.support_new -> stringResource(R.string.support_new, latest)
                            else -> stringResource(result)
                        })
                    }
                )
                SupportLink.entries.forEach { link ->
                    ListItem(
                        selected = false,
                        modifier = Modifier.onFocusChanged {
                            if (it.hasFocus) { active = link; unavailable = false }
                        },
                        onClick = { open(link) },
                        leadingContent = { ExplorerIcon(link.icon) },
                        headlineContent = { Text(stringResource(link.label)) }
                    )
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(if (unavailable) R.string.support_no_browser else R.string.support_scan),
                    color = colors.primary, style = MaterialTheme.typography.bodyLarge)
                Image(painterResource(active.qr), stringResource(active.label),
                    Modifier.weight(1f, fill = false).size(214.dp))
                Text(active.url, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                if (active == SupportLink.PAYPAL) Text(stringResource(R.string.support_optional))
            }
        }
    }
}
