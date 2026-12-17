package com.reiniertutoriales.vireoexplorertv

internal data class SmbListing<T>(val items: List<T>, val truncated: Boolean)

/** Consume no more than one usable entry beyond the display window. */
internal inline fun <T, R> readSmbListing(
    entries: Iterator<T>,
    limit: Int,
    checkActive: () -> Unit = {},
    convert: (T) -> R?,
): SmbListing<R> {
    require(limit > 0)
    val items = ArrayList<R>()
    while (true) {
        checkActive()
        if (!entries.hasNext()) return SmbListing(items, false)
        val item = convert(entries.next()) ?: continue
        if (items.size == limit) return SmbListing(items, true)
        items.add(item)
    }
}
