package com.reiniertutoriales.vireoexplorertv

import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

// Read throughput while data is actually flowing. Progressive playback keeps one transfer open
// and pauses inside it when the buffer is full, so wall-clock averages report the media bitrate,
// not the link speed. Gaps longer than idleGapNanos are treated as idle and excluded.
@UnstableApi
internal class ActiveThroughput(private val idleGapNanos: Long = 250_000_000L) : TransferListener {
    private var lastNanos = -1L
    private var bytes = 0L
    private var activeNanos = 0L

    @Synchronized
    fun record(count: Int, nowNanos: Long) {
        if (count <= 0) return
        if (lastNanos >= 0) {
            val gap = nowNanos - lastNanos
            if (gap in 0..idleGapNanos) {
                activeNanos += gap
                bytes += count
            }
        }
        lastNanos = nowNanos
    }

    @Synchronized
    fun bytesPerSecond(): Long = if (activeNanos > 0) (bytes.toDouble() * 1_000_000_000.0 / activeNanos).toLong() else 0L

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) =
        record(bytesTransferred, SystemClock.elapsedRealtimeNanos())
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
}

// Audio groups exist but the TV has no decoder or passthrough route for any of them.
internal fun unsupportedAudioCodecs(groups: List<Pair<Boolean, String>>): String? =
    if (groups.isNotEmpty() && groups.none { it.first }) groups.map { it.second }.distinct().joinToString(", ") else null
