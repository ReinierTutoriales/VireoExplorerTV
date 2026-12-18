package com.reiniertutoriales.vireoexplorertv

import java.io.File

internal data class UsbLocation(val uuid: String?, val directory: String?) {
    fun containsFile(path: String): Boolean {
        val root = directory?.takeIf { it.startsWith('/') }?.let { File(it).normalize().path.trimEnd('/') }
            ?.takeIf { it.isNotEmpty() } ?: return false
        if (!path.startsWith('/')) return false
        val normalized = File(path).normalize().path
        return normalized == root || normalized.startsWith("$root/")
    }

    fun containsDocumentId(id: String): Boolean {
        val separator = id.indexOf(':')
        return separator > 0 && uuid?.equals(id.substring(0, separator), ignoreCase = true) == true
    }
}

internal class UsbRemoval(private val previous: List<UsbLocation>, private val mounted: List<UsbLocation>) {
    fun containsFile(path: String): Boolean =
        previous.any { it.containsFile(path) } && mounted.none { it.containsFile(path) }

    fun containsTree(authority: String?, documentId: String): Boolean =
        authority == "com.android.externalstorage.documents" &&
            previous.any { it.containsDocumentId(documentId) } &&
            mounted.none { it.containsDocumentId(documentId) }
}

// Some TV firmware reports a physical secondary volume as non-removable.
internal fun isPortableVolume(primary: Boolean, removable: Boolean, emulated: Boolean): Boolean =
    removable || (!primary && !emulated)

internal fun isPortableTree(authority: String?, documentId: String): Boolean {
    val id = documentId.substringBefore(':', "")
    return authority == "com.android.externalstorage.documents" && id.isNotBlank() &&
        !id.equals("primary", true) && !id.equals("home", true)
}

// Only accept the exact app-specific suffix from getExternalFilesDirs, never arbitrary parents.
internal fun legacyVolumeRoot(files: File, packageName: String): File? {
    if (!files.isAbsolute || files.normalize() != files) return null
    val suffix = "/Android/data/$packageName/files"
    if (!files.path.endsWith(suffix)) return null
    return files.path.removeSuffix(suffix).takeIf { it.isNotBlank() }?.let(::File)
}

internal data class RecentDrive(val uuid: String, val label: String)

internal fun disconnectedDrives(recent: List<RecentDrive>, present: List<String>): List<RecentDrive> {
    val known = present.mapTo(mutableSetOf()) { it.lowercase() }
    return recent.filter { it.uuid.isNotBlank() && known.add(it.uuid.lowercase()) }.take(12)
}
