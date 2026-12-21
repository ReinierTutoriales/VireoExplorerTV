package com.reiniertutoriales.vireoexplorertv

import java.util.Locale

// One-tap cleanup removes only regenerable or disposable items that nothing has touched for a day,
// so an active download, log writer or editor session keeps its file. Backups, installers and
// partial downloads stay in the per-file review of the storage analysis.
internal const val QUICK_CLEAN_MIN_AGE_MS = 24L * 60 * 60 * 1000

internal enum class QuickJunkKind { TEMPORARY, LOG, TRASH, EMPTY_FOLDER }

internal fun quickJunkKind(name: String, directory: Boolean, modifiedMs: Long, nowMs: Long): QuickJunkKind? {
    if (modifiedMs <= 0L || nowMs - modifiedMs < QUICK_CLEAN_MIN_AGE_MS) return null
    if (directory) return QuickJunkKind.EMPTY_FOLDER
    val lower = name.lowercase(Locale.ROOT)
    if (lower.startsWith(".trashed-")) return QuickJunkKind.TRASH
    if (lower == "thumbs.db" || lower == ".ds_store") return QuickJunkKind.TEMPORARY
    return when (lower.substringAfterLast('.', "")) {
        "tmp", "temp" -> QuickJunkKind.TEMPORARY
        "log", "dmp", "crash" -> QuickJunkKind.LOG
        else -> null
    }
}

internal data class QuickCleanPlan(val entries: List<Entry>, val counts: Map<QuickJunkKind, Int>, val bytes: Long) {
    companion object {
        val EMPTY = QuickCleanPlan(emptyList(), emptyMap(), 0L)
    }
}

/**
 * [candidates] are storage-analysis candidates (empty folders and named junk files). Only items that
 * [deletable] accepts, i.e. that carry a deletion review, enter the plan; files go before folders.
 */
internal fun quickCleanPlan(candidates: List<Entry>, nowMs: Long, deletable: (Entry) -> Boolean): QuickCleanPlan {
    val chosen = ArrayList<Pair<Entry, QuickJunkKind>>()
    for (entry in candidates) {
        val modified = entry.cleanupStamp?.modifiedMs ?: entry.modified
        val kind = quickJunkKind(entry.name, entry.directory, modified, nowMs) ?: continue
        if (deletable(entry)) chosen.add(entry to kind)
    }
    chosen.sortBy { it.second == QuickJunkKind.EMPTY_FOLDER }
    return QuickCleanPlan(
        entries = chosen.map { it.first },
        counts = chosen.groupingBy { it.second }.eachCount(),
        bytes = chosen.sumOf { (entry, _) -> if (entry.directory) 0L else entry.size.coerceAtLeast(0L) }
    )
}
