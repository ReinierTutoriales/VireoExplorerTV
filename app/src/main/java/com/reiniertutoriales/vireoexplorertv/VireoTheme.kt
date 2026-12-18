package com.reiniertutoriales.vireoexplorertv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme

internal val VireoCardShape = RoundedCornerShape(24.dp)
internal val VireoEntryShape = RoundedCornerShape(16.dp)
internal val VireoThumbnailShape = RoundedCornerShape(10.dp)
internal val VireoInputShape = RoundedCornerShape(16.dp)
internal val VireoPillShape = CircleShape

private val AmoledColors = darkColorScheme(
    primary = Color(0xFF80DCC0),
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF124B3C),
    onPrimaryContainer = Color(0xFFA6F5DC),
    secondary = Color(0xFFB3CCC2),
    onSecondary = Color(0xFF1E352E),
    secondaryContainer = Color(0xFF1D2925),
    onSecondaryContainer = Color(0xFFD6E6DF),
    inverseSurface = Color(0xFF80DCC0),
    inverseOnSurface = Color(0xFF00382B),
    background = Color.Black,
    onBackground = Color(0xFFF2F4F3),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFF2F4F3),
    surfaceVariant = Color(0xFF1E2422),
    onSurfaceVariant = Color(0xFFBFC9C4),
    border = Color(0xFF35423E),
    borderVariant = Color(0xFF242D2A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

@Composable
fun VireoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AmoledColors) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            colors = SurfaceDefaults.colors(
                containerColor = AmoledColors.background,
                contentColor = AmoledColors.onBackground
            )
        ) {
            content()
        }
    }
}

@Composable
internal fun VireoProgressBar(progress: Float, modifier: Modifier = Modifier) {
    val clamped = progress.coerceIn(0f, 1f)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val activeColor = MaterialTheme.colorScheme.primary
    Canvas(
        modifier.fillMaxWidth().height(8.dp).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
        }
    ) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color = trackColor, cornerRadius = radius)
        if (clamped > 0f) {
            val fillWidth = (size.width * clamped).coerceAtLeast(size.height.coerceAtMost(size.width))
            drawRoundRect(
                color = activeColor,
                size = Size(fillWidth, size.height),
                cornerRadius = radius
            )
        }
    }
}

@Composable
internal fun VireoSeekBar(
    progress: Float,
    enabled: Boolean,
    onStepBackward: (repeatCount: Int) -> Unit,
    onStepForward: (repeatCount: Int) -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clamped = progress.coerceIn(0f, 1f)
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(22.dp)
            .then(
                if (focused) Modifier.border(2.dp, colors.primary, VireoPillShape) else Modifier
            )
            .padding(horizontal = 8.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
            }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (!enabled || !focused) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (event.type == KeyEventType.KeyDown) {
                            onStepBackward(event.nativeKeyEvent.repeatCount)
                        }
                        true
                    }
                    Key.DirectionRight -> {
                        if (event.type == KeyEventType.KeyDown) {
                            onStepForward(event.nativeKeyEvent.repeatCount)
                        }
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        if (event.type == KeyEventType.KeyUp) onSelect()
                        true
                    }
                    else -> false
                }
            }
            .focusable(enabled = enabled)
    ) {
        val trackHeight = if (focused) 8.dp.toPx() else 6.dp.toPx()
        val top = (size.height - trackHeight) / 2f
        val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
        drawRoundRect(
            color = colors.surfaceVariant,
            topLeft = Offset(0f, top),
            size = Size(size.width, trackHeight),
            cornerRadius = radius
        )
        val fillWidth = (size.width * clamped).coerceIn(0f, size.width)
        if (fillWidth > 0f) {
            drawRoundRect(
                color = colors.primary,
                topLeft = Offset(0f, top),
                size = Size(fillWidth.coerceAtLeast(trackHeight.coerceAtMost(size.width)), trackHeight),
                cornerRadius = radius
            )
        }
        if (enabled) {
            val thumbRadius = if (focused) 7.dp.toPx() else 4.5.dp.toPx()
            drawCircle(
                color = if (focused) colors.onSurface else colors.primary,
                radius = thumbRadius,
                center = Offset(fillWidth.coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius)), size.height / 2f)
            )
        }
    }
}

@Composable
internal fun VireoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Int? = null
) {
    Button(onClick = onClick, modifier = modifier, enabled = enabled) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(text)
        }
    }
}

@Composable
internal fun VireoOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Int? = null
) {
    OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(text)
        }
    }
}

internal data class VireoIconTone(val icon: Color, val container: Color)

internal val VireoFolderTone = VireoIconTone(Color(0xFF80DCC0), Color(0xFF0E261F))
internal val VireoInternalTone = VireoIconTone(Color(0xFF80DCC0), Color(0xFF0E261F))
internal val VireoUsbTone = VireoIconTone(Color(0xFF7AE8DC), Color(0xFF0D2523))
internal val VireoNetworkTone = VireoIconTone(Color(0xFF7AD8FF), Color(0xFF0E2330))
internal val VireoVideoTone = VireoIconTone(Color(0xFF82CFFF), Color(0xFF102230))
internal val VireoAudioTone = VireoIconTone(Color(0xFFD0BCFF), Color(0xFF201930))
internal val VireoImageTone = VireoIconTone(Color(0xFFFFB59C), Color(0xFF2D1913))
internal val VireoDocumentTone = VireoIconTone(Color(0xFFBCC9DB), Color(0xFF171E28))
internal val VireoZipTone = VireoIconTone(Color(0xFFFFD580), Color(0xFF2B200D))
internal val VireoApkTone = VireoIconTone(Color(0xFF9AE682), Color(0xFF162811))

internal fun vireoCategoryTone(category: FileCategory): VireoIconTone = when (category) {
    FileCategory.VIDEO -> VireoVideoTone
    FileCategory.AUDIO -> VireoAudioTone
    FileCategory.IMAGE -> VireoImageTone
    FileCategory.DOCUMENT -> VireoDocumentTone
    FileCategory.ZIP -> VireoZipTone
    FileCategory.APK -> VireoApkTone
}

internal fun vireoEntryTone(directory: Boolean, name: String, reportedMime: String = ""): VireoIconTone {
    if (directory) return VireoFolderTone
    val matched = FileCategory.entries.firstOrNull { it.matches(false, name, reportedMime) }
    return if (matched != null) vireoCategoryTone(matched) else VireoDocumentTone
}

