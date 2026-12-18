package com.reiniertutoriales.vireoexplorertv

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.View
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

// Frame-rate matching per https://developer.android.com/media/optimize/performance/frame-rate
// Media3 handles seamless changes. Only an opted-in HDMI interruption needs a separate request.

internal enum class FrameRateSwitch { NONE, SEAMLESS, ALWAYS }

internal const val LONG_VIDEO_MS = 10 * 60 * 1000L

// A pause requested by the renderer during an HDMI change is invisible to the user.
internal fun playbackRequested(playWhenReady: Boolean, modeSwitching: Boolean, ended: Boolean): Boolean =
    !ended && (playWhenReady || modeSwitching)

// DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS.
private const val MATCH_ALWAYS = 2

internal fun frameRateSwitch(sdk: Int, userPreference: Int, durationMs: Long, frameRate: Float): FrameRateSwitch = when {
    sdk < 30 || !frameRate.isFinite() || frameRate <= 0f || (sdk >= 31 && userPreference == 0) -> FrameRateSwitch.NONE
    sdk >= 31 && userPreference == MATCH_ALWAYS && durationMs >= LONG_VIDEO_MS -> FrameRateSwitch.ALWAYS
    else -> FrameRateSwitch.SEAMLESS
}

// A display refresh rate plays a video without pulldown when it is an integer multiple of it.
internal fun refreshFits(refreshRate: Float, frameRate: Float): Boolean {
    if (!refreshRate.isFinite() || !frameRate.isFinite() || refreshRate <= 0f || frameRate <= 0f) return false
    val ratio = refreshRate / frameRate
    val whole = ratio.roundToInt()
    return whole >= 1 && abs(refreshRate - frameRate * whole) < 0.01f
}

internal fun needsInterruption(current: Float, alternatives: FloatArray, fps: Float): Boolean =
    !refreshFits(current, fps) && alternatives.none { refreshFits(it, fps) }

// Register before voting so a fast change cannot be missed. Ignore unrelated HDMI events.
@androidx.annotation.RequiresApi(31)
internal suspend fun requestMovieMode(view: View, surface: Surface, fps: Float, pause: suspend () -> Boolean): Boolean {
    val display = view.display ?: return false
    val current = display.mode
    if (!surface.isValid || !needsInterruption(current.refreshRate, current.alternativeRefreshRates, fps)) return false
    fun fits(mode: Display.Mode) = mode.physicalWidth == current.physicalWidth &&
        mode.physicalHeight == current.physicalHeight && refreshFits(mode.refreshRate, fps)
    if (display.supportedModes.none(::fits)) return false
    val manager = view.context.getSystemService(DisplayManager::class.java) ?: return false
    val matched = kotlinx.coroutines.CompletableDeferred<Unit>()
    val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            if (id == display.displayId && fits(display.mode)) matched.complete(Unit)
        }
    }
    manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    try {
        if (!pause() || !surface.isValid) return false
        surface.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS)
        return fits(display.mode) || withTimeoutOrNull(5000L) { matched.await() } != null
    } finally {
        manager.unregisterDisplayListener(listener)
    }
}

