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

internal const val SMB_SERVICE_TYPE = "_smb._tcp"

// NsdServiceInfo.getServiceType() documents no dot convention, so leading and trailing dots are
// tolerated. DNS-SD names compare case-insensitively, as DiscoveryRequest.Builder.setServiceNameFilter does.
internal fun normalizedSmbServiceType(type: String): String = type.trim('.').lowercase(Locale.ROOT)

internal data class SmbServiceIdentity(val name: String, val type: String) {
    init {
        require(name.isNotBlank() && normalizedSmbServiceType(type) == SMB_SERVICE_TYPE)
    }

    fun matches(other: SmbServiceIdentity): Boolean =
        name.equals(other.name, ignoreCase = true) &&
            normalizedSmbServiceType(type) == normalizedSmbServiceType(other.type)
}

internal suspend fun <T> findScopedSmbService(
    identity: SmbServiceIdentity,
    hasGrant: suspend (SmbServiceIdentity) -> Boolean,
    resolve: suspend (SmbServiceIdentity) -> T?,
    pick: suspend (SmbServiceIdentity) -> T?,
): T? = if (hasGrant(identity)) resolve(identity) else pick(identity)

internal fun canReuseScopedSmbCredentials(
    saved: SmbServiceIdentity, savedHost: String, savedPort: Int,
    found: SmbServiceIdentity, foundHost: String, foundPort: Int,
): Boolean = saved.matches(found) && savedHost == foundHost && savedPort == foundPort
