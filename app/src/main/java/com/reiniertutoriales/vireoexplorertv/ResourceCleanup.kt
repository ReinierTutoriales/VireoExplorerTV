package com.reiniertutoriales.vireoexplorertv

/** Continue releasing independent resources if one is already closed or unregistered. */
internal inline fun releaseQuietly(release: () -> Unit) {
    try {
        release()
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
    } catch (_: Exception) {
        // Cleanup is best effort. VM errors must still propagate.
    }
}
