package com.reiniertutoriales.vireoexplorertv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

private const val MAX_TEXT_PREVIEW_BYTES = 256 * 1024

private val TEXT_EXTENSIONS = setOf(
    "txt", "log", "md", "json", "xml", "csv", "nfo", "ini", "conf",
    "cfg", "properties", "yaml", "yml", "sh", "py", "kt", "kts", "srt", "vtt", "ass", "ssa"
)

internal fun isTextViewable(name: String, reportedMime: String = ""): Boolean {
    if (reportedMime.startsWith("text/")) return true
    if (reportedMime == "application/json" || reportedMime == "application/xml") return true
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return ext in TEXT_EXTENSIONS
}

internal data class LoadedTextPreview(
    val lines: List<String>,
    val truncated: Boolean
)

internal fun readBoundedText(
    input: InputStream,
    maxBytes: Int = MAX_TEXT_PREVIEW_BYTES,
    checkCancellation: () -> Unit = {}
): LoadedTextPreview {
    require(maxBytes > 0)
    val buffer = ByteArray(16 * 1024)
    val out = ByteArrayOutputStream()
    var truncated = false
    while (true) {
        checkCancellation()
        val remaining = maxBytes - out.size()
        if (remaining == 0) {
            if (input.read() >= 0) truncated = true
            break
        }
        val n = input.read(buffer, 0, minOf(buffer.size, remaining))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    val raw = out.toByteArray()
    val decoded = raw.toString(Charsets.UTF_8)
    val lines = decoded.lines().take(5000)
    return LoadedTextPreview(lines = if (lines.isEmpty()) listOf("") else lines, truncated = truncated)
}

@Composable
internal fun TextViewer(
    entry: Entry,
    openStream: suspend () -> InputStream,
    onOpenExternal: (() -> Unit)? = null,
    onClose: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val backFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var preview by remember(entry.uri) { mutableStateOf<LoadedTextPreview?>(null) }
    var error by remember(entry.uri) { mutableStateOf<String?>(null) }
    var showLineNumbers by remember { mutableStateOf(true) }
    var fontScaleIndex by remember { mutableIntStateOf(1) }
    val fontSizes = listOf(14.sp, 17.sp, 21.sp)

    val failedMessage = stringResource(R.string.text_viewer_failed)

    LaunchedEffect(Unit) { backFocus.requestFocus() }
    LaunchedEffect(entry.uri) {
        preview = null
        error = null
        try {
            preview = withContext(Dispatchers.IO) {
                openStream().use { readBoundedText(it) { coroutineContext.ensureActive() } }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = failedMessage
        }
    }
    BackHandler(onBack = onClose)

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 40.dp, vertical = 24.dp)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.PageDown, Key.ChannelDown -> {
                        scope.launch {
                            listState.scrollToItem((listState.firstVisibleItemIndex + 15).coerceAtLeast(0))
                        }
                        true
                    }
                    Key.PageUp, Key.ChannelUp -> {
                        scope.launch {
                            listState.scrollToItem((listState.firstVisibleItemIndex - 15).coerceAtLeast(0))
                        }
                        true
                    }
                    else -> false
                }
            },
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            VireoOutlinedButton(
                text = stringResource(R.string.explorer_back),
                icon = R.drawable.symbol_arrow_back,
                modifier = Modifier.focusRequester(backFocus),
                onClick = onClose
            )
            Column(Modifier.weight(1f)) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (preview?.truncated == true) {
                    Text(
                        stringResource(R.string.text_viewer_truncated),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary
                    )
                }
            }
            ExplorerOption(
                selected = showLineNumbers,
                onClick = { showLineNumbers = !showLineNumbers },
                leadingIcon = { ExplorerIcon(R.drawable.symbol_view_list) }
            ) {
                Text(stringResource(R.string.text_viewer_lines))
            }
            ExplorerOption(
                selected = false,
                onClick = { fontScaleIndex = (fontScaleIndex + 1) % fontSizes.size }
            ) {
                Text(listOf("A−", "A", "A+")[fontScaleIndex])
            }
            if (onOpenExternal != null) {
                VireoOutlinedButton(
                    text = stringResource(R.string.explorer_action_open_external),
                    onClick = onOpenExternal
                )
            }
        }

        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            shape = VireoCardShape,
            colors = SurfaceDefaults.colors(containerColor = colors.surface, contentColor = colors.onSurface),
            border = Border(BorderStroke(1.dp, colors.borderVariant), shape = VireoCardShape)
        ) {
            val loaded = preview
            when {
                error != null -> Box(Modifier.fillMaxSize().padding(24.dp)) {
                    Text(error.orEmpty(), color = colors.error)
                }
                loaded == null -> Box(Modifier.fillMaxSize().padding(24.dp)) {
                    Text(stringResource(R.string.explorer_reading_storage), color = colors.onSurfaceVariant)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(loaded.lines, key = { idx, _ -> idx }) { idx, line ->
                        Row(
                            Modifier.fillMaxWidth().focusable(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (showLineNumbers) {
                                Text(
                                    text = (idx + 1).toString().padStart(4, ' '),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = fontSizes[fontScaleIndex],
                                    color = colors.onSurfaceVariant
                                )
                            }
                            Text(
                                text = line.ifEmpty { " " },
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSizes[fontScaleIndex],
                                color = colors.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}
