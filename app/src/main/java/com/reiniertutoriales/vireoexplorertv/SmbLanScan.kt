package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.random.Random

// Windows, routers and many NAS do not announce _smb._tcp over mDNS, so discovery also probes
// TCP 445 across the TV's own IPv4 subnet (the approach of X-plore, CX File Explorer and VLC's
// NetBIOS browsing) and names hosts with a NetBIOS node status query or reverse DNS.
private const val SMB_PORT = 445
private const val NETBIOS_PORT = 137
private const val CONNECT_TIMEOUT_MS = 450
private const val NAME_TIMEOUT_MS = 700
private const val PARALLEL_PROBES = 64

internal data class LanSmbHost(val address: String, val name: String?)

/** Hosts of [address]'s IPv4 subnet, without network, broadcast and [address]; large subnets use the own /24. */
internal fun ipv4SubnetHosts(address: ByteArray, prefixLength: Int): List<ByteArray> {
    require(address.size == 4)
    val prefix = if (prefixLength in 22..30) prefixLength else 24
    val own = address.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }
    val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
    val network = own and mask
    val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
    return ((network + 1) until broadcast).filter { it != own }.map { value ->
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

private fun netbiosName(network: Network, address: InetAddress): String? = try {
    DatagramSocket().use { socket ->
        network.bindSocket(socket)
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

private fun acceptsSmb(network: Network, address: InetAddress): Boolean = try {
    Socket().use { socket ->
        network.bindSocket(socket)
        socket.connect(InetSocketAddress(address, SMB_PORT), CONNECT_TIMEOUT_MS)
        true
    }
} catch (_: Exception) {
    false
}

/** Probes the active network's IPv4 subnet for SMB servers. Cancellable; returns hosts in address order. */
internal suspend fun scanLanSmbHosts(context: Context): List<LanSmbHost> = withContext(Dispatchers.IO) {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return@withContext emptyList()
    val network = connectivity.activeNetwork ?: return@withContext emptyList()
    val link = connectivity.getLinkProperties(network)?.linkAddresses
        ?.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress }
        ?: return@withContext emptyList()
    val candidates = ipv4SubnetHosts(link.address.address, link.prefixLength).map { InetAddress.getByAddress(it) }
    val gate = Semaphore(PARALLEL_PROBES)
    coroutineScope {
        candidates.map { address ->
            async { gate.withPermit { address.takeIf { acceptsSmb(network, it) } } }
        }.awaitAll().filterNotNull().map { address ->
            async {
                gate.withPermit {
                    // Reverse DNS uses the system resolver and its own timeouts; it runs only for open hosts.
                    val name = netbiosName(network, address) ?: runCatching { reverseDnsName(address) }.getOrNull()
                    LanSmbHost(checkNotNull(address.hostAddress), name)
                }
            }
        }.awaitAll()
    }
}

