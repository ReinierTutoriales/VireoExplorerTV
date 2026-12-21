package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbLanScanTest {
    private fun ip(vararg parts: Int) = ByteArray(4) { parts[it].toByte() }

    @Test fun subnetHostsExcludeNetworkBroadcastAndSelf() {
        val hosts = ipv4SubnetHosts(ip(192, 168, 1, 37), 24)
        assertEquals(253, hosts.size)
        assertArrayEquals(ip(192, 168, 1, 1), hosts.first())
        assertArrayEquals(ip(192, 168, 1, 254), hosts.last())
        assertTrue(hosts.none { it.contentEquals(ip(192, 168, 1, 37)) })
    }

    @Test fun largeOrInvalidPrefixesFallBackToOwnSlash24() {
        assertEquals(253, ipv4SubnetHosts(ip(10, 0, 2, 15), 16).size)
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

    @Test fun mergeDropsScannedHostsAlreadyAdvertised() {
        val merged = mergeSmbDiscoveries(
            listOf(SmbService("MyNAS", null)),
            listOf(LanSmbHost("192.168.1.5", "MYNAS.lan"), LanSmbHost("192.168.1.9", "DESKTOP-1"), LanSmbHost("192.168.1.20", null)),
        )
        assertEquals(listOf("MyNAS", "DESKTOP-1", "192.168.1.20"), merged.map { it.name })
        assertEquals(listOf(null, "192.168.1.9", "192.168.1.20"), merged.map { it.address })
    }
}
