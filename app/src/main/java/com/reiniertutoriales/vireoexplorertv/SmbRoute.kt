package com.reiniertutoriales.vireoexplorertv

import java.util.Locale

internal const val DEFAULT_SMB_PORT = 445

internal fun formatSmbUriAuthority(host: String, port: Int = DEFAULT_SMB_PORT): String {
    require(port in 1..65535)
    val clean = host.substringBefore('%')
    val address = if (':' in clean && !clean.startsWith('[')) "[$clean]" else clean
    return if (port == DEFAULT_SMB_PORT) address else "$address:$port"
}

internal fun smbProfileId(host: String, share: String, user: String, port: Int): String {
    // Keep existing IDs for profiles that use the default port, including legacy IPv6 IDs.
    val address = if (port == DEFAULT_SMB_PORT) host else formatSmbUriAuthority(host, port)
    return "${address.lowercase(Locale.ROOT)}/${share.lowercase(Locale.ROOT)}@${user.lowercase(Locale.ROOT)}"
}
