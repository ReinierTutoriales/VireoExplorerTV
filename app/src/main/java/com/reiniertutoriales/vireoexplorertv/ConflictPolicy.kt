package com.reiniertutoriales.vireoexplorertv

import java.util.Locale

internal enum class ConflictPolicy(val label: Int) {
    STOP(R.string.explorer_conflict_stop),
    SKIP(R.string.explorer_conflict_skip),
    KEEP_BOTH(R.string.explorer_conflict_keep_both)
}

/** The destination already holds [itemName]; the UI turns this into a message in the user's language. */
internal class NameConflictException(val itemName: String) :
    IllegalStateException("Destination already exists: $itemName")

internal fun resolveConflict(name: String, directory: Boolean, existing: List<String>, policy: ConflictPolicy): String? {
    val occupied = existing.mapTo(HashSet(existing.size)) { it.lowercase(Locale.ROOT) }
    return resolveConflictInSet(name, directory, occupied, policy)
}

internal fun resolveConflictInSet(
    name: String,
    directory: Boolean,
    occupiedLowercase: Set<String>,
    policy: ConflictPolicy
): String? {
    fun free(value: String) = value.lowercase(Locale.ROOT) !in occupiedLowercase
    if (free(name)) return name
    if (policy == ConflictPolicy.SKIP) return null
    if (policy != ConflictPolicy.KEEP_BOTH) throw NameConflictException(name)
    val dot = if (directory) -1 else name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val extension = if (dot > 0) name.substring(dot) else ""
    for (i in 1..10000) {
        val candidate = "$stem ($i)$extension"
        if (free(candidate)) return candidate
    }
    error("No available alternative name")
}
