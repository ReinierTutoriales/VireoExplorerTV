package com.reiniertutoriales.vireoexplorertv

import android.os.Build
import android.os.FileObserver
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import java.io.File

internal const val FOLDER_CHANGE_SETTLE_MS = 500L

// Watch names and completed file writes, not reads or every block of a write.
private val folderChangeEvents =
    FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or
        FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE

internal fun observeLocalFolderChanges(directory: File): Flow<Unit> = callbackFlow<Unit> {
    val changed = { trySend(Unit); Unit }
    val observer = if (Build.VERSION.SDK_INT >= 29) fileObserver(directory, changed)
        else legacyFileObserver(directory, changed)
    observer.startWatching()
    awaitClose { observer.stopWatching() }
}.conflate().flowOn(Dispatchers.IO)

@RequiresApi(29)
private fun fileObserver(directory: File, changed: () -> Unit): FileObserver =
    object : FileObserver(directory, folderChangeEvents) {
        override fun onEvent(event: Int, path: String?) { changed() }
    }

@Suppress("DEPRECATION") // The File constructor is only available from API 29.
private fun legacyFileObserver(directory: File, changed: () -> Unit): FileObserver =
    object : FileObserver(directory.absolutePath, folderChangeEvents) {
        override fun onEvent(event: Int, path: String?) { changed() }
    }
