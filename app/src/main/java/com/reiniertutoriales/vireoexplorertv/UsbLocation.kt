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
