package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.View
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

// Frame-rate matching per https://developer.android.com/media/optimize/performance/frame-rate
// (checked 2026-12-18): ExoPlayer's strategy is OFF and the app calls Surface.setFrameRate with
// FRAME_RATE_COMPATIBILITY_FIXED_SOURCE. CHANGE_FRAME_RATE_ALWAYS (non-seamless) is used only for
// long videos and only when the user chose "Match content frame rate: Always" (API 31+).

internal enum class FrameRateSwitch { NONE, SEAMLESS, ALWAYS }

internal const val LONG_VIDEO_MS = 10 * 60 * 1000L

// DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS.
private const val MATCH_ALWAYS = 2

internal fun frameRateSwitch(sdk: Int, userPreference: Int, durationMs: Long, frameRate: Float): FrameRateSwitch = when {
    sdk < 30 || frameRate <= 0f -> FrameRateSwitch.NONE
    sdk >= 31 && userPreference == MATCH_ALWAYS && durationMs >= LONG_VIDEO_MS -> FrameRateSwitch.ALWAYS
    else -> FrameRateSwitch.SEAMLESS
}

// A display refresh rate plays a video without pulldown when it is an integer multiple of it.
internal fun refreshFits(refreshRate: Float, frameRate: Float): Boolean {
    if (refreshRate <= 0f || frameRate <= 0f) return false
    val ratio = refreshRate / frameRate
    val whole = ratio.roundToInt()
    return whole >= 1 && abs(ratio - whole) < 0.01f
}

internal fun userFrameRatePreference(context: Context): Int =
    if (Build.VERSION.SDK_INT >= 31) context.getSystemService(DisplayManager::class.java).matchContentFrameRateUserPreference else -1

// True when the display has a mode at this resolution whose refresh fits, and it is not active.
internal fun displayNeedsModeSwitch(display: Display?, frameRate: Float): Boolean {
    val current = display?.mode ?: return false
    if (refreshFits(current.refreshRate, frameRate)) return false
    return display.supportedModes.any {
        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight &&
            refreshFits(it.refreshRate, frameRate)
    }
}

internal fun setSurfaceFrameRate(surface: Surface?, frameRate: Float, switch: FrameRateSwitch) {
    if (surface == null || !surface.isValid || Build.VERSION.SDK_INT < 30) return
    runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            surface.setFrameRate(
                frameRate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                if (switch == FrameRateSwitch.ALWAYS) Surface.CHANGE_FRAME_RATE_ALWAYS else Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
            )
        } else if (Build.VERSION.SDK_INT >= 30) {
            surface.setFrameRate(frameRate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
        }
    }
}

// Waits for the HDMI mode change triggered by a non-seamless request, bounded by a timeout.
internal suspend fun awaitDisplayChange(view: View, timeoutMs: Long): Boolean {
    val displayId = view.display?.displayId ?: return false
    val manager = view.context.getSystemService(DisplayManager::class.java)
    return withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine<Boolean> { continuation ->
            val listener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(id: Int) = Unit
                override fun onDisplayRemoved(id: Int) = Unit
                override fun onDisplayChanged(id: Int) {
                    if (id == displayId && continuation.isActive) {
                        manager.unregisterDisplayListener(this)
                        continuation.resumeWith(Result.success(true))
                    }
                }
            }
            manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
            continuation.invokeOnCancellation { manager.unregisterDisplayListener(listener) }
        }
    } ?: false
}
