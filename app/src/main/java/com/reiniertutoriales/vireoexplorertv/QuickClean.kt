package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.util.Locale

// One-tap cleanup follows the stock, no-root categories of leading cleaners (temporary and log files,
// trash, thumbnail caches, LOST.DIR, Windows/macOS residue, installers of already installed apps and
// empty folders). Except for installers, an item must be untouched for a day so active writers keep it.
// Backups and partial downloads stay in the per-file review of the storage analysis.
internal const val QUICK_CLEAN_MIN_AGE_MS = 24L * 60 * 60 * 1000
private const val QUICK_CLEAN_APK_LIMIT = 200

internal enum class QuickJunkKind { TEMPORARY, LOG, TRASH, THUMBNAILS, OBSOLETE_APK, EMPTY_FOLDER }

private val RESIDUE_NAMES = setOf("thumbs.db", ".ds_store", "desktop.ini")

/** Regenerable media previews and recovered transfer fragments, identified by their folder. */
internal fun isRegenerableJunkPath(path: String?): Boolean {
    val folders = path?.lowercase(Locale.ROOT)?.split('/')?.dropLast(1) ?: return false
    return ".thumbnails" in folders || "lost.dir" in folders
}

internal fun quickJunkKind(path: String?, name: String, directory: Boolean, modifiedMs: Long, nowMs: Long): QuickJunkKind? {
    if (modifiedMs <= 0L || nowMs - modifiedMs < QUICK_CLEAN_MIN_AGE_MS) return null
    if (directory) return QuickJunkKind.EMPTY_FOLDER
    val lower = name.lowercase(Locale.ROOT)
    if (path?.lowercase(Locale.ROOT)?.split('/')?.dropLast(1)?.contains(".thumbnails") == true) {
        return QuickJunkKind.THUMBNAILS
    }
    if (isRegenerableJunkPath(path)) return QuickJunkKind.TEMPORARY
    if (lower.startsWith(".trashed-")) return QuickJunkKind.TRASH
    if (lower in RESIDUE_NAMES || lower.startsWith("._")) return QuickJunkKind.TEMPORARY
    return when (lower.substringAfterLast('.', "")) {
        "tmp", "temp" -> QuickJunkKind.TEMPORARY
        "log", "dmp", "crash" -> QuickJunkKind.LOG
        else -> null
    }
}

/** An installer is obsolete when the same package is installed at the same or a newer version. */
internal fun isObsoleteInstaller(archiveVersion: Long, installedVersion: Long?): Boolean =
    installedVersion != null && installedVersion >= archiveVersion

internal fun installedVersionOf(context: Context, apkPath: String): Pair<Long, Long?>? {
    val pm = context.packageManager
    val archive: PackageInfo = (if (Build.VERSION.SDK_INT >= 33) {
        pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION") pm.getPackageArchiveInfo(apkPath, 0)
    }) ?: return null
    val installed = try {
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(archive.packageName, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getPackageInfo(archive.packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
    return PackageInfoCompat.getLongVersionCode(archive) to installed?.let { PackageInfoCompat.getLongVersionCode(it) }
}

internal data class QuickCleanPlan(val entries: List<Entry>, val counts: Map<QuickJunkKind, Int>, val bytes: Long) {
    companion object {
        val EMPTY = QuickCleanPlan(emptyList(), emptyMap(), 0L)
    }
}

/**
 * Builds the plan from a storage scan. Only items that [deletable] accepts, i.e. that carry a
 * deletion review, enter it; files go before folders. Call off the main thread: installers are parsed.
 */
internal fun quickCleanPlan(
    scan: ScanResult,
    nowMs: Long,
    deletable: (Entry) -> Boolean,
    obsoleteApk: (Entry) -> Boolean
): QuickCleanPlan {
    val chosen = ArrayList<Pair<Entry, QuickJunkKind>>()
    var apkChecks = 0
    for (entry in (scan.candidates + scan.files).distinctBy { it.uri }) {
        val modified = entry.cleanupStamp?.modifiedMs ?: entry.modified
        val kind = quickJunkKind(entry.uri.path, entry.name, entry.directory, modified, nowMs)
            ?: if (!entry.directory && entry.name.lowercase(Locale.ROOT).endsWith(".apk") &&
                apkChecks++ < QUICK_CLEAN_APK_LIMIT && obsoleteApk(entry)) QuickJunkKind.OBSOLETE_APK else null
        if (kind != null && deletable(entry)) chosen.add(entry to kind)
    }
    chosen.sortBy { it.second == QuickJunkKind.EMPTY_FOLDER }
    return QuickCleanPlan(
        entries = chosen.map { it.first },
        counts = chosen.groupingBy { it.second }.eachCount(),
        bytes = chosen.sumOf { (entry, _) -> if (entry.directory) 0L else entry.size.coerceAtLeast(0L) }
    )
}
