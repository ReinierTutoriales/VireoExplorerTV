package com.reiniertutoriales.vireoexplorertv

import androidx.annotation.StringRes
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.mssrvs.dto.NetShareInfo1
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.IOException

// MS-SRVS 2.2.2.4: the low bits hold the kind of share (0 is a disk) and the high ones, its flags.
private const val SHARE_KIND_MASK = 0x0FFFFFFF
private const val SHARE_SPECIAL = 0x80000000.toInt()

/** Folder shares a person would browse: no printers, pipes, administrative (C$) or hidden (name$) shares. */
internal fun browsableShares(shares: List<NetShareInfo1>): List<String> = shares
    .filter { it.type and SHARE_KIND_MASK == 0 && it.type and SHARE_SPECIAL == 0 }
    .mapNotNull { it.netName }
    .filter { !it.endsWith('$') && validSmbName(it) }
    .distinct()
    .sortedWith(String.CASE_INSENSITIVE_ORDER)

/** Folder shares of [endpoint]'s server, visible to its user. Ignores [SmbEndpoint.share]. */
internal suspend fun listSmbShares(endpoint: SmbEndpoint): List<String> = runInterruptible(Dispatchers.IO) {
    smbClient(endpoint.network, isGuestLogon(endpoint.user, endpoint.password)).use { client ->
        client.connect(endpoint.host, endpoint.port).use { connection ->
            val session = connection.logOn(endpoint.user, endpoint.password, endpoint.domain)
            try {
                browsableShares(ServerService(SMBTransportFactories.SRVSVC.getTransport(session)).shares1)
            } catch (e: NoClassDefFoundError) {
                // smbj-rpc reports a malformed reply with java.rmi.UnmarshalException, absent on Android.
                throw IOException("Malformed share list", e)
            }
        }
    }
}

/** The message for a rejected logon, or null when [error] has another cause. */
@StringRes
internal fun smbLogonMessage(error: Throwable): Int? = generateSequence(error) { it.cause }.take(8).firstNotNullOfOrNull {
    when {
        it is SmbPasswordRequiredException -> R.string.smb_password_required
        it is SMB2GuestSigningRequiredException -> R.string.smb_guest_only
        it is SMBApiException && it.statusCode in LOGON_FAILURES -> R.string.smb_logon_failed
        else -> null
    }
}

private val LOGON_FAILURES = setOf(
    NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_PASSWORD_EXPIRED,
    NtStatus.STATUS_ACCOUNT_DISABLED, NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED,
).mapTo(HashSet()) { it.value }
