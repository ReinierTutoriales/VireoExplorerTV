package com.reiniertutoriales.vireoexplorertv

internal fun zipPath(name: String): List<String> {
    require(name.length in 1..4096 && !name.startsWith('/') && '\\' !in name && ':' !in name)
    val parts = name.removeSuffix("/").split('/')
    require(parts.size <= 32 && parts.all { it.isNotEmpty() && it != "." && it != ".." && it.length <= 255 && it.none { c -> c.isISOControl() } })
    return parts
}

/** Names one extraction created, per destination folder, compared case-insensitively like FAT, exFAT and NTFS. */
internal class ExtractedNames {
    private val claimed = HashMap<List<String>, HashSet<String>>()

    /** Records [name] inside [folder]; false when that folder already holds the name in any letter case. */
    fun claim(folder: List<String>, name: String): Boolean =
        claimed.getOrPut(folder) { HashSet() }.add(name.lowercase(java.util.Locale.ROOT))
}
