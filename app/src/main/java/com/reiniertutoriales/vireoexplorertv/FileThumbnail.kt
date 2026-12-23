package com.reiniertutoriales.vireoexplorertv

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Point
import android.media.MediaMetadataRetriever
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

// Keys whose decode failed or produced nothing, so scrolling past a corrupt or unsupported file does not start
// the same decoder again every time its tile is composed. Entries are keys only, so the bound is a count.
private val failedThumbnails = LruCache<String, Boolean>(512)

// Keyed by content identity, not by the explorer's operation counter, so an unrelated rename or copy keeps
// every other thumbnail cached while a replaced file (new size or modification time) is decoded again.
internal fun thumbnailCacheKey(entry: Entry): String = "${entry.uri}:${entry.size}:${entry.modified}"

/** Lets an explicit refresh try again the thumbnails that failed before. */
internal fun forgetFailedThumbnails() = failedThumbnails.evictAll()

internal fun trimThumbnailCache(level: Int) {
    if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
        thumbnailCache.evictAll()
        failedThumbnails.evictAll()
    } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
        thumbnailCache.trimToSize(thumbnailCache.maxSize() / 2)
    }
}

@Composable
internal fun FileThumbnail(
    entry: Entry,
    modifier: Modifier = Modifier,
    preview: Boolean = false,
    iconSize: androidx.compose.ui.unit.Dp = 46.dp
) {
    if (entry.directory || entry.flags and DocumentsContract.Document.FLAG_SUPPORTS_THUMBNAIL == 0) {
        FileTypeIcon(entry, modifier, iconSize = iconSize)
        return
    }
    val resolver = LocalContext.current.contentResolver
    val key = remember(entry.uri, entry.size, entry.modified, preview) {
        thumbnailCacheKey(entry) + if (preview) ":preview" else ":tile"
    }
    var bitmap by remember(key) { mutableStateOf(thumbnailCache.get(key)) }
    val scope = rememberCoroutineScope()
    DisposableEffect(resolver, key) {
        val signal = CancellationSignal()
        val job = if (bitmap == null && failedThumbnails.get(key) == null) {
            scope.launch {
                try {
                    if (preview) delay(180)
                    val image = withContext(thumbnailDispatcher) {
                        thumbnailCache.get(key) ?: run {
                            val size = if (preview) Size(640, 360) else Size(320, 180)
                            loadThumbnail(resolver, entry, size, signal)?.also { thumbnailCache.put(key, it) }
                        }
                    }
                    if (image == null) failedThumbnails.put(key, true)
                    bitmap = image
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    // A cancelled decode surfaces as OperationCanceledException; only real failures are remembered.
                    if (!signal.isCanceled) failedThumbnails.put(key, true)
                    bitmap = null
                }
            }
        } else null
        onDispose {
            signal.cancel()
            job?.cancel()
        }
    }
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    if (image == null) FileTypeIcon(entry, modifier, iconSize = iconSize)
    else Image(
        bitmap = image,
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Crop
    )
}

private fun loadThumbnail(resolver: ContentResolver, entry: Entry, size: Size, signal: CancellationSignal): Bitmap? {
    val video = mediaMime(entry.name, entry.mime).startsWith("video/")
    if (entry.uri.scheme != "file") {
        return if (Build.VERSION.SDK_INT >= 29) resolver.loadThumbnail(entry.uri, size, signal)
        else legacyDocumentThumbnail(resolver, entry, size, signal)
    }
    val file = File(requireNotNull(entry.uri.path))
    if (Build.VERSION.SDK_INT >= 29) {
        return if (video) ThumbnailUtils.createVideoThumbnail(file, size, signal)
        else ThumbnailUtils.createImageThumbnail(file, size, signal)
    }
    return if (video) legacyVideoFrame(file, size)
    else decodeSampledStream({ file.inputStream() }, size.width, size.height)
}

// API 24-28: the provider's own thumbnail, as DocumentsUI requests it before ContentResolver.loadThumbnail.
@Suppress("DEPRECATION")
private fun legacyDocumentThumbnail(resolver: ContentResolver, entry: Entry, size: Size, signal: CancellationSignal): Bitmap? =
    DocumentsContract.getDocumentThumbnail(resolver, entry.uri, Point(size.width, size.height), signal)

// API 24-28 local video: one decoded frame, scaled by the retriever where it can (API 27+).
private fun legacyVideoFrame(file: File, size: Size): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        if (Build.VERSION.SDK_INT >= 27) {
            retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size.width, size.height)
        } else {
            retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
                ThumbnailUtils.extractThumbnail(it, size.width, size.height, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
            }
        }
    } finally {
        retriever.release()
    }
}

@Composable
internal fun FileTypeIcon(
    entry: Entry,
    modifier: Modifier = Modifier,
    iconSize: Dp = 46.dp
) {
    val tone = remember(entry.directory, entry.name, entry.mime) { vireoEntryTone(entry.directory, entry.name, entry.mime) }
    val icon = remember(entry.directory, entry.name, entry.mime) {
        if (entry.directory) R.drawable.symbol_folder_filled
        else FileCategory.entries.firstOrNull { it.matches(entry) }?.icon ?: R.drawable.symbol_description
    }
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
