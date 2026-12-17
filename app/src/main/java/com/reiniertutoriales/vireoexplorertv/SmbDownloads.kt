package com.reiniertutoriales.vireoexplorertv

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.InputStream
import java.util.Locale

internal fun canSaveToDownloads(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 29 || hasDirectStorageWriteAccess(context)

internal suspend fun saveVerifiedDownload(
    context: Context,
    name: String,
    mime: String,
    expected: Long,
    openSource: () -> InputStream,
    progress: (Long) -> Unit,
): String {
    require(validName(name) && expected >= 0)
    if (Build.VERSION.SDK_INT >= 29) {
        return saveMediaStoreDownload(context, name, mime, expected, openSource, progress)
    }
    check(hasDirectStorageWriteAccess(context)) { "Downloads write permission unavailable" }
    @Suppress("DEPRECATION")
    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    check(dir.isDirectory || dir.mkdirs()) { "Downloads folder unavailable" }
    val occupied = dir.list().orEmpty().mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    val file = reserveLegacyDownload(dir, name, occupied)
    publishVerifiedTransfer(expected, openSource, { file.outputStream() }, { file.inputStream() }, progress,
        discard = { check(file.delete() || !file.exists()) { "Incomplete download could not be removed" } })
    return file.name
}

internal fun reserveLegacyDownload(dir: File, name: String, occupied: MutableSet<String>): File {
    require(validName(name))
    repeat(10001) {
        val candidate = checkNotNull(resolveConflictInSet(name, false, occupied, ConflictPolicy.KEEP_BOTH))
        val file = File(dir, candidate)
        if (file.createNewFile()) return file
        occupied.add(candidate.lowercase(Locale.ROOT))
    }
    error("No available alternative name")
}

@RequiresApi(29)
private suspend fun saveMediaStoreDownload(
    context: Context,
    name: String,
    mime: String,
    expected: Long,
    openSource: () -> InputStream,
    progress: (Long) -> Unit,
): String {
    val resolver = context.contentResolver
    val pending = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    })) { "Downloads provider unavailable" }
    var actualName = name
    publishVerifiedTransfer(expected, openSource,
        openTarget = { checkNotNull(resolver.openOutputStream(pending, "w")) },
        readTarget = { checkNotNull(resolver.openInputStream(pending)) },
        progress = progress,
        publish = {
            actualName = resolver.query(pending, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) ?: name else name } ?: name
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(resolver.update(pending, values, null, null) == 1) { "Could not publish the download" }
        },
        discard = { check(resolver.delete(pending, null, null) == 1) { "Pending download could not be removed" } })
    return actualName
}
