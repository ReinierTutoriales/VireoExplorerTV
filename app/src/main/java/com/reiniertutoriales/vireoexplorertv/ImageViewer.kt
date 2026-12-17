package com.reiniertutoriales.vireoexplorertv

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

internal sealed interface DecodedVisual {
    data class Static(val bitmap: Bitmap) : DecodedVisual
    data class Animated(val drawable: Drawable) : DecodedVisual
}

internal fun sampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int {
    require(width > 0 && height > 0 && maxWidth > 0 && maxHeight > 0)
    var sample = 1
    while (width / sample > maxWidth || height / sample > maxHeight) sample *= 2
    return sample
}

internal fun exifTransformDegreesAndFlip(orientation: Int): Pair<Float, Boolean> = when (orientation) {
    ExifInterface.ORIENTATION_ROTATE_90 -> 90f to false
    ExifInterface.ORIENTATION_ROTATE_180 -> 180f to false
    ExifInterface.ORIENTATION_ROTATE_270 -> 270f to false
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0f to true
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f to true
    ExifInterface.ORIENTATION_TRANSPOSE -> 90f to true
    ExifInterface.ORIENTATION_TRANSVERSE -> 270f to true
    else -> 0f to false
}

internal fun clampPanOffset(offset: Float, delta: Float, viewportPx: Int, zoom: Float): Float {
    if (zoom <= 1f || viewportPx <= 0) return 0f
    val maxOffset = (viewportPx * (zoom - 1f) / 2f).coerceAtLeast(0f)
    return (offset + delta).coerceIn(-maxOffset, maxOffset)
}

private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val (degrees, flipHorizontal) = exifTransformDegreesAndFlip(orientation)
    if (degrees == 0f && !flipHorizontal) return bitmap
    val matrix = Matrix().apply {
        if (flipHorizontal) postScale(-1f, 1f)
        if (degrees != 0f) postRotate(degrees)
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

private fun decodeSampledStream(openInput: () -> InputStream, width: Int, height: Int): Bitmap {
    val orientation = try {
        openInput().use { ExifInterface(it).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        ) }
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openInput().use { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, width, height)
    }
    val decoded = checkNotNull(openInput().use { BitmapFactory.decodeStream(it, null, options) }) {
        "Cannot decode image"
    }
    return applyExifOrientation(decoded, orientation)
}

@androidx.annotation.RequiresApi(28)
private fun decodeSourceVisual(source: ImageDecoder.Source, width: Int, height: Int): DecodedVisual {
    val listener = ImageDecoder.OnHeaderDecodedListener { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        require(w > 0 && h > 0)
        val scale = minOf(1.0, width.toDouble() / w, height.toDouble() / h)
        decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
    }
    return when (val drawable = ImageDecoder.decodeDrawable(source, listener)) {
        is AnimatedImageDrawable -> DecodedVisual.Animated(drawable)
        is BitmapDrawable -> DecodedVisual.Static(drawable.bitmap)
        else -> DecodedVisual.Static(ImageDecoder.decodeBitmap(source, listener))
    }
}

private suspend fun decode(
    context: Context,
    resolver: ContentResolver?,
    entry: Entry,
    width: Int,
    height: Int,
    openStream: (suspend (Entry) -> InputStream)?,
    onRemoteProgress: (Int) -> Unit
): DecodedVisual = withContext(Dispatchers.IO) {
    val jobContext = coroutineContext
    jobContext.ensureActive()
    val imageCache = File(context.cacheDir, "remote-images")
    fun decodeFile(file: File): DecodedVisual = withPngPreview(
        file, imageCache, checkCancelled = { jobContext.ensureActive() }
    ) { source ->
        if (Build.VERSION.SDK_INT >= 28) {
            decodeSourceVisual(ImageDecoder.createSource(source), width, height)
        } else {
            DecodedVisual.Static(decodeSampledStream({ source.inputStream() }, width, height))
        }
    }
    if (openStream != null) {
        val expectedSize = entry.size.takeIf { it >= 0 }
        return@withContext withStagedImage(
            imageCache, expectedSize, { openStream(entry) },
            onBytesWritten = { bytes ->
                if (expectedSize != null && expectedSize > 0) {
                    // Report in five-point increments, not on every read buffer.
                    val progress = (20.0 * bytes / expectedSize).toInt().coerceIn(0, 19) * 5
                    onRemoteProgress(progress)
                }
            }
        ) { file ->
            onRemoteProgress(100)
            decodeFile(file)
        }
    }
    if (entry.uri.scheme == "file") return@withContext decodeFile(File(requireNotNull(entry.uri.path)))
    val content = checkNotNull(resolver)
    if (Build.VERSION.SDK_INT >= 28) {
        decodeSourceVisual(ImageDecoder.createSource(content, entry.uri), width, height)
    } else {
        DecodedVisual.Static(decodeSampledStream({ checkNotNull(content.openInputStream(entry.uri)) }, width, height))
    }
}

@Composable
internal fun ImageViewer(
    entry: Entry,
    resolver: ContentResolver? = null,
    siblings: List<Entry> = emptyList(),
    slideshowSeconds: Int = 5,
    openStream: (suspend (Entry) -> InputStream)? = null,
    onClose: () -> Unit
) {
    val images = remember(entry.uri, siblings) {
        val filtered = siblings.filter { !it.directory && mediaMime(it.name, it.mime).startsWith("image/") }
        if (filtered.any { it.uri == entry.uri }) filtered else listOf(entry)
    }
    var currentIndex by remember(entry.uri, images) {
        mutableIntStateOf(images.indexOfFirst { it.uri == entry.uri }.coerceAtLeast(0))
    }
    val current = images.getOrElse(currentIndex) { entry }
    val backFocus = remember { FocusRequester() }
    val viewportFocus = remember { FocusRequester() }
    val hiddenSurfaceFocus = remember { FocusRequester() }
    var viewportFocused by remember { mutableStateOf(false) }
    var hudVisible by remember { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { backFocus.requestFocus() }
    var zoom by remember(current.uri) { mutableFloatStateOf(1f) }
    var rotation by remember(current.uri) { mutableFloatStateOf(0f) }
    var panX by remember(current.uri) { mutableFloatStateOf(0f) }
    var panY by remember(current.uri) { mutableFloatStateOf(0f) }
    var slideshow by remember { mutableStateOf(false) }

    LaunchedEffect(zoom) {
        if (zoom <= 1f && viewportFocused) backFocus.requestFocus()
    }

    LaunchedEffect(slideshow, hudVisible, interaction) {
        if (slideshow && hudVisible) {
            delay(3500L)
            hudVisible = false
        }
    }

    LaunchedEffect(hudVisible) {
        if (!hudVisible) hiddenSurfaceFocus.requestFocus() else if (!viewportFocused) backFocus.requestFocus()
    }

    LaunchedEffect(slideshow, currentIndex, images.size, slideshowSeconds) {
        if (slideshow && images.size > 1) {
            delay(slideshowSeconds.coerceIn(2, 30) * 1000L)
            currentIndex = (currentIndex + 1) % images.size
        }
    }

    BackHandler {
        when {
            !hudVisible -> { slideshow = false; hudVisible = true }
            viewportFocused -> backFocus.requestFocus()
            zoom > 1f || panX != 0f || panY != 0f -> {
                zoom = 1f
                panX = 0f
                panY = 0f
            }
            else -> onClose()
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) interaction++
                if (!hudVisible && event.type == KeyEventType.KeyUp) {
                    slideshow = false
                    hudVisible = true
                    true
                } else false
            }
    ) {
        val context = LocalContext.current
        val density = LocalDensity.current
        val width = with(density) { maxWidth.roundToPx() }.coerceIn(1, 3840)
        val height = with(density) { maxHeight.roundToPx() }.coerceIn(1, 2160)
        var visual by remember(current.uri) { mutableStateOf<DecodedVisual?>(null) }
        var error by remember(current.uri) { mutableStateOf<String?>(null) }
        var remoteProgress by remember(current.uri, width, height) { mutableIntStateOf(0) }
        val cacheSpaceMessage = stringResource(R.string.image_cache_space)
        val openFailedMessage = stringResource(R.string.image_open_failed)
        val networkFailedMessage = stringResource(R.string.image_remote_read_failed)
        LaunchedEffect(current.uri, width, height) {
            visual = null
            error = null
            remoteProgress = 0
            try {
                visual = decode(context, resolver, current, width, height, openStream) { progress ->
                    if (remoteProgress != progress) remoteProgress = progress
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: ImageCacheSpaceException) {
                error = cacheSpaceMessage
            } catch (_: Exception) {
                error = if (openStream != null && remoteProgress < 100) networkFailedMessage else openFailedMessage
            }
        }
        LifecycleStartEffect(visual) {
            val anim = (visual as? DecodedVisual.Animated)?.drawable
            if (Build.VERSION.SDK_INT >= 28 && anim is AnimatedImageDrawable) anim.start()
            onStopOrDispose {
                if (Build.VERSION.SDK_INT >= 28 && anim is AnimatedImageDrawable) anim.stop()
            }
        }
        val colors = MaterialTheme.colorScheme

        // Fullscreen edge-to-edge image canvas
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (zoom > 1f) {
                        Modifier
                            .focusRequester(viewportFocus)
                            .onFocusChanged { viewportFocused = it.isFocused }
                            .border(
                                width = if (viewportFocused) 2.dp else 0.dp,
                                color = if (viewportFocused) colors.primary else Color.Transparent
                            )
                            .onPreviewKeyEvent { event ->
                                if (!viewportFocused) return@onPreviewKeyEvent false
                                val step = 120f
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        if (event.type == KeyEventType.KeyDown) panX = clampPanOffset(panX, step, width, zoom)
                                        true
                                    }
                                    Key.DirectionRight -> {
                                        if (event.type == KeyEventType.KeyDown) panX = clampPanOffset(panX, -step, width, zoom)
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        if (event.type == KeyEventType.KeyDown) panY = clampPanOffset(panY, step, height, zoom)
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        if (event.type == KeyEventType.KeyDown) panY = clampPanOffset(panY, -step, height, zoom)
                                        true
                                    }
                                    Key.DirectionCenter, Key.Enter -> {
                                        if (event.type == KeyEventType.KeyUp) backFocus.requestFocus()
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable()
                    } else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            val decoded = visual
            val transformModifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                rotationZ = rotation
                translationX = if (zoom > 1f) panX else 0f
                translationY = if (zoom > 1f) panY else 0f
            }
            when (decoded) {
                is DecodedVisual.Static -> Image(
                    remember(decoded.bitmap) { decoded.bitmap.asImageBitmap() },
                    current.name,
                    transformModifier,
                    contentScale = ContentScale.Fit
                )
                is DecodedVisual.Animated -> AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            isFocusable = false
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        }
                    },
                    update = { view ->
                        if (view.drawable !== decoded.drawable) view.setImageDrawable(decoded.drawable)
                    },
                    onRelease = { view -> view.setImageDrawable(null) },
                    modifier = transformModifier
                )
                null -> Text(
                    error ?: when {
                        openStream == null -> stringResource(R.string.viewer_loading_image)
                        remoteProgress == 100 -> stringResource(R.string.image_remote_decoding)
                        current.size > 0 -> stringResource(R.string.image_remote_progress, remoteProgress)
                        else -> stringResource(R.string.image_remote_reading)
                    },
                    color = colors.onSurface
                )
            }
        }

        if (!hudVisible) {
            Box(Modifier.fillMaxSize().focusRequester(hiddenSurfaceFocus).focusable())
        } else {
            // Top translucent title pill
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 20.dp, start = 40.dp, end = 40.dp)
                    .background(colors.surface.copy(alpha = 0.90f), VireoPillShape)
                    .border(BorderStroke(1.dp, colors.borderVariant), VireoPillShape)
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    if (images.size > 1) "${current.name} (${currentIndex + 1}/${images.size})" else current.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Bottom AMOLED translucent HUD
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 32.dp, vertical = 20.dp)
                    .background(colors.surface.copy(alpha = 0.94f), VireoCardShape)
                    .border(BorderStroke(1.dp, colors.borderVariant), VireoCardShape)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (viewportFocused) {
                    Text(stringResource(R.string.viewer_panning_hint), color = colors.primary, style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VireoButton(
                        text = stringResource(R.string.explorer_back),
                        icon = R.drawable.symbol_arrow_back,
                        modifier = Modifier.focusRequester(backFocus),
                        onClick = onClose
                    )
                    if (images.size > 1) {
                        VireoOutlinedButton(
                            text = stringResource(R.string.player_previous),
                            icon = R.drawable.symbol_skip_previous,
                            enabled = currentIndex > 0,
                            onClick = { slideshow = false; currentIndex = (currentIndex - 1).coerceAtLeast(0) }
                        )
                        VireoOutlinedButton(
                            text = stringResource(R.string.player_next),
                            icon = R.drawable.symbol_skip_next,
                            enabled = currentIndex < images.lastIndex,
                            onClick = { slideshow = false; currentIndex = (currentIndex + 1).coerceAtMost(images.lastIndex) }
                        )
                        VireoOutlinedButton(
                            text = stringResource(if (slideshow) R.string.viewer_stop_slideshow else R.string.viewer_slideshow),
                            icon = if (slideshow) R.drawable.symbol_pause else R.drawable.symbol_play_arrow,
                            onClick = { slideshow = !slideshow }
                        )
                    }
                    VireoOutlinedButton(
                        text = stringResource(R.string.viewer_zoom_out),
                        icon = R.drawable.symbol_zoom_out,
                        enabled = visual != null && zoom > 1f,
                        onClick = {
                            zoom = (zoom - .5f).coerceAtLeast(1f)
                            panX = clampPanOffset(panX, 0f, width, zoom)
                            panY = clampPanOffset(panY, 0f, height, zoom)
                        }
                    )
                    VireoOutlinedButton(
                        text = stringResource(R.string.viewer_zoom_in),
                        icon = R.drawable.symbol_zoom_in,
                        enabled = visual != null && zoom < 3f,
                        onClick = { zoom = (zoom + .5f).coerceAtMost(3f) }
                    )
                    if (zoom > 1f) {
                        VireoOutlinedButton(
                            text = stringResource(R.string.viewer_pan),
                            icon = R.drawable.symbol_open_with,
                            onClick = { viewportFocus.requestFocus() }
                        )
                    }
                    VireoOutlinedButton(
                        text = stringResource(R.string.viewer_rotate),
                        icon = R.drawable.symbol_rotate_right,
                        enabled = visual != null,
                        onClick = { rotation = (rotation + 90f) % 360f }
                    )
                    VireoOutlinedButton(
                        text = stringResource(R.string.viewer_reset),
                        icon = R.drawable.symbol_restart_alt,
                        enabled = visual != null,
                        onClick = { zoom = 1f; rotation = 0f; panX = 0f; panY = 0f }
                    )
                }
            }
        }
    }
}
