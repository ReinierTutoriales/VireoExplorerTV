package com.reiniertutoriales.vireoexplorertv

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun <T> smbClipboardFiles(
    clipboard: Pair<List<T>, Boolean>?,
    isDirectory: (T) -> Boolean,
): List<T> = clipboard?.takeUnless { it.second }?.first?.filterNot(isDirectory).orEmpty()

internal suspend fun <T> copySmbClipboardFiles(
    clipboard: Pair<List<T>, Boolean>,
    isDirectory: (T) -> Boolean,
    currentClipboard: () -> Pair<List<T>, Boolean>?,
    updateClipboard: (Pair<List<T>, Boolean>?) -> Unit,
    upload: suspend (T) -> Unit,
): Boolean {
    // False when a newer selection replaced this one before the upload started.
    if (currentClipboard() !== clipboard) return false
    val verified = mutableSetOf<T>()
    try {
        for (entry in smbClipboardFiles(clipboard, isDirectory)) {
            currentCoroutineContext().ensureActive()
            upload(entry)
            verified.add(entry)
        }
    } finally {
        // Keep the remainder even on cancellation, but never replace a newer selection.
        if (verified.isNotEmpty() && currentClipboard() === clipboard) {
            val pending = clipboard.first.filterNot(verified::contains)
            updateClipboard(pending.takeIf { it.isNotEmpty() }?.let { it to false })
        }
    }
    return true
}
