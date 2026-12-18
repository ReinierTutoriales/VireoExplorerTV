package com.reiniertutoriales.vireoexplorertv

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import androidx.annotation.RequiresApi
import java.io.IOException

// Other apps' caches can only be released through the platform (checked 2026-12-18,
// https://developer.android.com/reference/android/os/storage/StorageManager):
// - allocateBytes(UUID, bytes), API 26: "This will cause the system to delete any cached files
//   necessary to satisfy your request"; asking for getAllocatableBytes releases every cache the
//   system considers clearable. No permission and no file is created.
// - ACTION_CLEAR_APP_CACHE, API 30, MANAGE_EXTERNAL_STORAGE: system dialog that clears app external
//   cache directories after the user confirms.
// Apps cannot open other apps' Android/data or private cache directories.

internal data class CacheEstimate(val freeBytes: Long, val reclaimableBytes: Long)

internal fun reclaimableBytes(allocatable: Long, free: Long): Long = (allocatable - free).coerceAtLeast(0L)

@RequiresApi(26)
internal fun internalFreeBytes(context: Context): Long =
    context.getSystemService(StorageStatsManager::class.java).getFreeBytes(StorageManager.UUID_DEFAULT)

@RequiresApi(26)
internal fun estimateSystemCache(context: Context): CacheEstimate {
    val manager = context.getSystemService(StorageManager::class.java)
    val free = internalFreeBytes(context)
    return CacheEstimate(free, reclaimableBytes(manager.getAllocatableBytes(StorageManager.UUID_DEFAULT), free))
}

// Returns the bytes freed on internal storage. Must run off the main thread.
@RequiresApi(26)
internal fun releaseSystemCache(context: Context): Long {
    val manager = context.getSystemService(StorageManager::class.java)
    val before = internalFreeBytes(context)
    val target = manager.getAllocatableBytes(StorageManager.UUID_DEFAULT)
    if (target > before) {
        try {
            manager.allocateBytes(StorageManager.UUID_DEFAULT, target)
        } catch (_: IOException) {
            // Free space moved between the two calls; ask again for what is allocatable now.
            manager.allocateBytes(StorageManager.UUID_DEFAULT, manager.getAllocatableBytes(StorageManager.UUID_DEFAULT))
        }
    }
    return (internalFreeBytes(context) - before).coerceAtLeast(0L)
}

internal fun canClearExternalAppCaches(): Boolean =
    Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
