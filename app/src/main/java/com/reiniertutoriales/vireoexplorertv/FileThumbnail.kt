package com.reiniertutoriales.vireoexplorertv

import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.os.Build
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
private val thumbnailDispatcher = Dispatchers.IO.limitedParallelism(4)

private val thumbnailCache: LruCache<String, Bitmap> by lazy {
    val maxBytes = (Runtime.getRuntime().maxMemory() / 16L).coerceIn(4L * 1024 * 1024, 32L * 1024 * 1024).toInt()
    object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
}

internal fun thumbnailCacheKey(entry: Entry, revision: Int): String = "${entry.uri}:${entry.size}:$revision"

internal fun trimThumbnailCache(level: Int) {
    if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
        thumbnailCache.evictAll()
    } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
        thumbnailCache.trimToSize(thumbnailCache.maxSize() / 2)
    }
}

@Composable
internal fun FileThumbnail(
    entry: Entry,
    revision: Int,
    modifier: Modifier = Modifier,
    preview: Boolean = false,
    iconSize: androidx.compose.ui.unit.Dp = 46.dp
) {
    if (Build.VERSION.SDK_INT < 29 || entry.directory ||
        entry.flags and DocumentsContract.Document.FLAG_SUPPORTS_THUMBNAIL == 0) {
        FileTypeIcon(entry, modifier, iconSize = iconSize)
        return
    }
    val resolver = LocalContext.current.contentResolver
    val key = remember(entry.uri, entry.size, revision, preview) {
        thumbnailCacheKey(entry, revision) + if (preview) ":preview" else ":tile"
    }
    var bitmap by remember(key) { mutableStateOf(thumbnailCache.get(key)) }
    val scope = rememberCoroutineScope()
    DisposableEffect(resolver, key) {
        val signal = CancellationSignal()
        val job = if (bitmap == null) {
            scope.launch {
                try {
                    if (preview) delay(180)
                    val image = withContext(thumbnailDispatcher) {
                        thumbnailCache.get(key) ?: run {
                            val size = if (preview) Size(640, 360) else Size(320, 180)
                            val loaded = if (entry.uri.scheme == "file") {
                                val file = File(requireNotNull(entry.uri.path))
                                val mime = mediaMime(entry.name, entry.mime)
                                if (mime.startsWith("video/")) {
                                    ThumbnailUtils.createVideoThumbnail(file, size, signal)
                                } else {
                                    ThumbnailUtils.createImageThumbnail(file, size, signal)
                                }
                            } else {
                                resolver.loadThumbnail(entry.uri, size, signal)
                            }
                            loaded.also { thumbnailCache.put(key, it) }
                        }
                    }
                    bitmap = image
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { bitmap = null }
            }
        } else null
        onDispose {
            signal.cancel()
            job?.cancel()
        }
    }
    val image = bitmap
    if (image == null) FileTypeIcon(entry, modifier, iconSize = iconSize)
    else Image(
        bitmap = image.asImageBitmap(),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Crop
    )
}

@Composable
internal fun FileTypeIcon(
    entry: Entry,
    modifier: Modifier = Modifier,
    iconSize: Dp = 46.dp
) {
    val tone = vireoEntryTone(entry.directory, entry.name, entry.mime)
    val icon = if (entry.directory) R.drawable.symbol_folder_filled
    else FileCategory.entries.firstOrNull { it.matches(entry) }?.icon ?: R.drawable.symbol_description
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            tint = tone.icon
        )
    }
}
