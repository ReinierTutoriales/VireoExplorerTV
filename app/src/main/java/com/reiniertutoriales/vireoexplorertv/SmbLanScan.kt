package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.NetworkCapabilities
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

// Windows, routers and many NAS do not announce _smb._tcp over mDNS, so discovery also probes
// TCP 445 across the TV's own IPv4 subnet (the approach of X-plore, CX File Explorer and VLC's
// NetBIOS browsing) and names hosts with a NetBIOS node status query, reverse DNS or the SMB handshake.
// Sockets follow the default route, the one the later SMB connection uses, so every listed host is reachable.
private const val SMB_PORT = 445
private const val NETBIOS_PORT = 137
private const val CONNECT_TIMEOUT_MS = 450
// Sleeping NAS disks and Wi-Fi power saving can miss the first, short probe.
private const val RETRY_TIMEOUT_MS = 1_500
private const val NAME_TIMEOUT_MS = 700
private const val HANDSHAKE_TIMEOUT_S = 3L
// Also keeps unanswered ARP entries below the kernel's default neighbour table limit (1024).
private const val PARALLEL_PROBES = 64
private const val WIDEST_PREFIX = 20

internal data class LanSmbHost(val address: String, val name: String?)

/** Servers found so far, with [probed] of [total] connection attempts finished. */
internal data class LanScan(val hosts: List<LanSmbHost>, val probed: Int, val total: Int)

internal enum class SmbProbe { OPEN, CLOSED, SILENT }

/**
 * Hosts of [address]'s IPv4 subnet, without network, broadcast and [address], the own /24 first.
 * Subnets larger than /20 are limited to the own /20.
 */
internal fun ipv4SubnetHosts(address: ByteArray, prefixLength: Int): List<ByteArray> {
    require(address.size == 4)
    val prefix = if (prefixLength > 30) 24 else prefixLength.coerceAtLeast(WIDEST_PREFIX)
    val own = address.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }
    val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
    val network = own and mask
    val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
    return ((network + 1) until broadcast).filter { it != own }.sortedBy { it shr 8 != own shr 8 }.map { value ->
        ByteArray(4) { index -> (value shr (8 * (3 - index))).toByte() }
    }
}

/** RFC 1002 node status (NBSTAT) request for the wildcard name "*". */
internal fun netbiosStatusRequest(transactionId: Int): ByteArray {
    val packet = ByteArray(50)
    packet[0] = (transactionId shr 8).toByte()
    packet[1] = transactionId.toByte()
    packet[5] = 1 // QDCOUNT
    packet[12] = 0x20
    val name = ByteArray(16).also { it[0] = '*'.code.toByte() }
    for (i in 0 until 16) {
        val value = name[i].toInt() and 0xFF
        packet[13 + 2 * i] = ('A'.code + (value shr 4)).toByte()
        packet[14 + 2 * i] = ('A'.code + (value and 0x0F)).toByte()
    }
    // packet[45] = 0 ends the name; type NBSTAT (0x21), class IN (1).
    packet[47] = 0x21
    packet[49] = 1
    return packet
}

/** The unique workstation or server name from a node status response, or null when absent or malformed. */
internal fun parseNetbiosStatusName(response: ByteArray, length: Int, transactionId: Int): String? {
    if (length < 12) return null
    val id = ((response[0].toInt() and 0xFF) shl 8) or (response[1].toInt() and 0xFF)
    if (id != (transactionId and 0xFFFF) || response[6].toInt() == 0 && response[7].toInt() == 0) return null
    var offset = 12
    while (offset < length) {
        val label = response[offset].toInt() and 0xFF
        if (label and 0xC0 == 0xC0) { offset += 2; break }
        offset += 1
        if (label == 0) break
        offset += label
    }
    offset += 10 // type, class, TTL, RDLENGTH
    if (offset >= length) return null
    val count = response[offset].toInt() and 0xFF
    offset += 1
    for (i in 0 until count) {
        val start = offset + i * 18
        if (start + 18 > length) return null
        val suffix = response[start + 15].toInt() and 0xFF
        val group = response[start + 16].toInt() and 0x80 != 0
        if (!group && (suffix == 0x20 || suffix == 0x00)) {
            val name = String(response, start, 15, Charsets.US_ASCII).trim { it <= ' ' }
            if (name.isNotEmpty() && name.all { it in ' '..'~' }) return name
        }
    }
    return null
}

private fun netbiosName(address: InetAddress): String? = try {
    DatagramSocket().use { socket ->
        socket.soTimeout = NAME_TIMEOUT_MS
        val id = Random.nextInt(0x10000)
        val request = netbiosStatusRequest(id)
        socket.send(DatagramPacket(request, request.size, address, NETBIOS_PORT))
        val buffer = ByteArray(1024)
        val reply = DatagramPacket(buffer, buffer.size)
        socket.receive(reply)
        parseNetbiosStatusName(buffer, reply.length, id)
    }
} catch (_: Exception) {
    null
}

private fun reverseDnsName(address: InetAddress): String? {
    val name = InetAddress.getByAddress(address.address).canonicalHostName
    return name.takeIf { it != address.hostAddress }?.removeSuffix(".")
}

/**
 * A refused logon can still supply the server name. smbj reports refusals by the server, and guest sessions it
 * rejects itself because the server requires signing, as different subclasses of SMBRuntimeException.
 */
internal inline fun ignoreRefusedLogon(logon: () -> Unit) {
    try {
        logon()
    } catch (_: SMBRuntimeException) {
        // The caller reads the name from the connection.
    }
}

/**
 * The computer name an SMB server gives in its NTLM challenge. Windows stopped answering NetBIOS by default in
 * many setups, so this is often its only name. The anonymous logon sends no user data and may be refused.
 */
private fun smbHandshakeName(address: InetAddress): String? {
    val config = SmbConfig.builder().withTimeout(HANDSHAKE_TIMEOUT_S, TimeUnit.SECONDS).build()
    return SMBClient(config).use { client ->
        client.connect(address.hostAddress).use { connection ->
            ignoreRefusedLogon {
                val session = connection.authenticate(AuthenticationContext.anonymous())
                releaseQuietly { session.close() }
            }
            connection.connectionContext.netBiosName?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
}

private fun smbHostName(address: InetAddress): String? =
    // Reverse DNS uses the system resolver and its own timeouts; names are looked up only for open hosts.
    netbiosName(address)
        ?: runCatching { reverseDnsName(address) }.getOrNull()
        ?: runCatching { smbHandshakeName(address) }.getOrNull()

private fun probeSmb(address: InetAddress, timeoutMs: Int): SmbProbe = try {
    Socket().use { it.connect(InetSocketAddress(address, SMB_PORT), timeoutMs) }
    SmbProbe.OPEN
} catch (_: SocketTimeoutException) {
    SmbProbe.SILENT
} catch (_: Exception) {
    SmbProbe.CLOSED
}

/** The LAN addresses of the TV. Behind a VPN these come from the Wi-Fi or Ethernet network below it. */
// allNetworks is deprecated in favour of callbacks for tracking changes; this is a single snapshot.
@Suppress("DEPRECATION")
private fun lanLinks(connectivity: ConnectivityManager): List<LinkAddress> {
    val active = connectivity.activeNetwork ?: return emptyList()
    val networks = if (connectivity.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
        connectivity.allNetworks.filter { network ->
            connectivity.getNetworkCapabilities(network)?.let {
                !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    (it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) || it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            } == true
        }
    } else listOf(active)
    return networks.flatMap { connectivity.getLinkProperties(it)?.linkAddresses.orEmpty() }
        .filter { it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress }
}

/**
 * Probes [near] twice, the second time with a longer timeout for hosts that stayed silent, then [far] once.
 * Emits a host as soon as it answers, and again once [name] resolves.
 */
internal fun scanSmbHosts(
    near: List<InetAddress>, far: List<InetAddress>,
    probe: (InetAddress, Int) -> SmbProbe, name: (InetAddress) -> String?,
): Flow<LanScan> = channelFlow {
    val gate = Semaphore(PARALLEL_PROBES)
    val state = ScanState(this, total = near.size * 2 + far.size)
    state.publish()
    suspend fun pass(addresses: List<InetAddress>, timeoutMs: Int): List<InetAddress> {
        val silent = java.util.Collections.synchronizedList(mutableListOf<InetAddress>())
        coroutineScope {
            addresses.forEach { address ->
                launch {
                    val result = gate.withPermit { probe(address, timeoutMs) }
                    if (result == SmbProbe.SILENT) silent += address
                    state.probed(address.takeIf { result == SmbProbe.OPEN })
                    // Names resolve outside the pass so that a slow lookup does not hold back the scan.
                    if (result == SmbProbe.OPEN) this@channelFlow.launch { name(address)?.let { state.named(address, it) } }
                }
            }
        }
        return silent
    }
    val silent = pass(near, CONNECT_TIMEOUT_MS)
    state.skip(near.size - silent.size)
    pass(silent, RETRY_TIMEOUT_MS)
    pass(far, CONNECT_TIMEOUT_MS)
}.conflate()

private class ScanState(private val output: ProducerScope<LanScan>, private val total: Int) {
    private val hosts = linkedMapOf<InetAddress, LanSmbHost>()
    private var done = 0

    @Synchronized fun publish() { output.trySend(LanScan(hosts.values.toList(), done, total)) }
    @Synchronized fun skip(count: Int) { done += count; publish() }
    @Synchronized fun probed(open: InetAddress?) {
        done++
        if (open != null) hosts[open] = LanSmbHost(checkNotNull(open.hostAddress), null)
        publish()
    }
    @Synchronized fun named(address: InetAddress, name: String) {
        hosts[address] = LanSmbHost(checkNotNull(address.hostAddress), name)
        publish()
    }
}

/** Probes the TV's IPv4 subnets for SMB servers. Cancellable. */
internal fun scanLanSmbHosts(context: Context): Flow<LanScan> = flow {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return@flow
    val near = linkedSetOf<InetAddress>()
    val far = linkedSetOf<InetAddress>()
    lanLinks(connectivity).forEach { link ->
        val own = link.address.address
        ipv4SubnetHosts(own, link.prefixLength).forEach { host ->
            val target = if (host[0] == own[0] && host[1] == own[1] && host[2] == own[2]) near else far
            target += InetAddress.getByAddress(host)
        }
    }
    emitAll(scanSmbHosts(near.toList(), (far - near).toList(), ::probeSmb, ::smbHostName))
    // A view of its own, so that waiting probes do not occupy the threads that file operations use.
}.flowOn(Dispatchers.IO.limitedParallelism(PARALLEL_PROBES))
