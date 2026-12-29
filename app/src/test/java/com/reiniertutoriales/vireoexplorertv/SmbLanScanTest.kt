package com.reiniertutoriales.vireoexplorertv

import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SmbLanScanTest {
    private fun ip(vararg parts: Int) = ByteArray(4) { parts[it].toByte() }

    @Test fun subnetHostsExcludeNetworkBroadcastAndSelf() {
        val hosts = ipv4SubnetHosts(ip(192, 168, 1, 37), 24)
        assertEquals(253, hosts.size)
        assertArrayEquals(ip(192, 168, 1, 1), hosts.first())
        assertArrayEquals(ip(192, 168, 1, 254), hosts.last())
        assertTrue(hosts.none { it.contentEquals(ip(192, 168, 1, 37)) })
    }

    @Test fun largeSubnetsStopAtOwnSlash20AndStartNearby() {
        val hosts = ipv4SubnetHosts(ip(10, 0, 18, 15), 16)
        assertEquals(4093, hosts.size)
        assertTrue(hosts.take(255).all { it[2].toInt() == 18 })
        assertArrayEquals(ip(10, 0, 16, 1), hosts[255])
        assertArrayEquals(ip(10, 0, 31, 254), hosts.last())
    }

    @Test fun smallerAndInvalidPrefixes() {
        assertEquals(253, ipv4SubnetHosts(ip(10, 0, 2, 15), 32).size)
        assertEquals(1021, ipv4SubnetHosts(ip(172, 16, 5, 9), 22).size)
        assertEquals(listOf(ip(10, 0, 0, 2).toList()), ipv4SubnetHosts(ip(10, 0, 0, 1), 30).map { it.toList() })
    }

    @Test fun statusRequestEncodesWildcardName() {
        val packet = netbiosStatusRequest(0xBEEF)
        assertEquals(50, packet.size)
        assertEquals(0xBE.toByte(), packet[0]); assertEquals(0xEF.toByte(), packet[1])
        assertEquals(1, packet[5].toInt()); assertEquals(0x20, packet[12].toInt())
        assertEquals("CK" + "A".repeat(30), String(packet, 13, 32, Charsets.US_ASCII))
        assertEquals(0, packet[45].toInt()); assertEquals(0x21, packet[47].toInt()); assertEquals(1, packet[49].toInt())
    }

    private fun statusResponse(id: Int, vararg names: Triple<String, Int, Boolean>): ByteArray {
        val header = byteArrayOf((id shr 8).toByte(), id.toByte(), 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0)
        val question = netbiosStatusRequest(id).copyOfRange(12, 46)
        val fixed = byteArrayOf(0, 0x21, 0, 1, 0, 0, 0, 0, 0, 0, names.size.toByte())
        val entries = names.flatMap { (name, suffix, group) ->
            name.padEnd(15).toByteArray(Charsets.US_ASCII).toList() + suffix.toByte() + (if (group) 0x84 else 0x04).toByte() + 0
        }
        return header + question + fixed + entries.toByteArray() + ByteArray(46)
    }

    @Test fun parsesUniqueServerName() {
        val response = statusResponse(7, Triple("WORKGROUP", 0x00, true), Triple("MEDIA-PC", 0x20, false))
        assertEquals("MEDIA-PC", parseNetbiosStatusName(response, response.size, 7))
    }

    @Test fun rejectsWrongTransactionGroupOnlyAndTruncated() {
        val response = statusResponse(7, Triple("MEDIA-PC", 0x20, false))
        assertNull(parseNetbiosStatusName(response, response.size, 8))
        val groups = statusResponse(7, Triple("WORKGROUP", 0x00, true))
        assertNull(parseNetbiosStatusName(groups, groups.size, 7))
        assertNull(parseNetbiosStatusName(response, 60, 7))
    }

    private fun address(last: Int) = InetAddress.getByAddress(ip(192, 168, 1, last))

    @Test fun scanRetriesOnlySilentNearbyHostsAndNamesOpenOnes() = runBlocking {
        val calls = ConcurrentLinkedQueue<Pair<Int, Int>>()
        val updates = scanSmbHosts(
            near = listOf(address(1), address(2), address(3)), far = listOf(address(200)),
            probe = { target, timeout ->
                val last = target.address[3].toInt() and 0xFF
                calls += last to timeout
                when {
                    last == 1 || last == 2 && timeout > 1000 -> SmbProbe.OPEN
                    last == 3 -> SmbProbe.CLOSED
                    else -> SmbProbe.SILENT
                }
            },
            name = { if (it == address(1)) "NAS" else null },
        ).toList()
        assertEquals(listOf(1, 2, 2, 3, 200), calls.map { it.first }.sorted())
        val end = updates.last()
        assertEquals(setOf(LanSmbHost("192.168.1.1", "NAS"), LanSmbHost("192.168.1.2", null)), end.hosts.toSet())
        assertEquals(7, end.total)
        assertEquals(end.total, end.probed)
    }

    @Test fun openHostIsListedBeforeItsNameAndTheRestOfTheScan() = runBlocking {
        val listed = CountDownLatch(1)
        scanSmbHosts(
            near = listOf(address(1), address(2)), far = emptyList(),
            probe = { target, _ ->
                if (target == address(1)) SmbProbe.OPEN
                else SmbProbe.CLOSED.also { assertTrue(listed.await(5, TimeUnit.SECONDS)) }
            },
            name = { assertTrue(listed.await(5, TimeUnit.SECONDS)); "NAS" },
        ).flowOn(Dispatchers.IO).collect { if (it.hosts.isNotEmpty()) listed.countDown() }
        assertEquals(0L, listed.count)
    }

    @Test fun searchKeepsScanResultsWhenMdnsFailsAndMergesResolvedAddresses() = runBlocking {
        val scan = flowOf(LanScan(listOf(LanSmbHost("192.168.1.5", "DISKSTATION")), 1, 1))
        val failedMdns = searchSmbServers(flow { error("no mDNS") }, scan) { error("unused") }.toList().last()
        assertEquals(listOf("DISKSTATION"), failedMdns.services.map { it.name })
        assertEquals(100, failedMdns.percent)
        assertFalse(failedMdns.failed)
        assertTrue(searchSmbServers(flow { error("no mDNS") }, flow { error("no LAN") }) { "" }.toList().last().failed)
        // Same server under another name: one entry, with its address.
        val merged = searchSmbServers(flowOf(listOf(SmbService("Salon", null))), scan) { "192.168.1.5" }.toList().last()
        assertEquals(listOf(SmbService("Salon", null, "192.168.1.5")), merged.services)
    }

    @Test fun mergeDropsScannedHostsAlreadyAdvertised() {
        val merged = mergeSmbDiscoveries(
            listOf(SmbService("MyNAS", null)),
            listOf(LanSmbHost("192.168.1.5", "MYNAS.lan"), LanSmbHost("192.168.1.9", "DESKTOP-1"), LanSmbHost("192.168.1.20", null)),
        )
        assertEquals(listOf("MyNAS", "DESKTOP-1", "192.168.1.20"), merged.map { it.name })
        assertEquals(listOf(null, "192.168.1.9", "192.168.1.20"), merged.map { it.address })
    }

    @Test fun guestSessionRejectedForSigningStillAllowsReadingTheServerName() {
        ignoreRefusedLogon { throw SMB2GuestSigningRequiredException() }
        assertThrows(IllegalStateException::class.java) { ignoreRefusedLogon { throw IllegalStateException() } }
    }
}
