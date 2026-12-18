package com.reiniertutoriales.vireoexplorertv

import android.app.Activity
import android.os.Build
import android.os.Environment

internal fun canClearExternalAppCaches(): Boolean =
    Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

// ACTION_CLEAR_APP_CACHE reports status only. Other processes can change free space concurrently.
internal fun cacheResultMessage(resultCode: Int): Int = when (resultCode) {
    Activity.RESULT_OK -> R.string.cleaner_system_cache_done
    Activity.RESULT_CANCELED -> R.string.cleaner_system_cache_cancelled
    else -> R.string.cleaner_cache_failed
}
