package com.reiniertutoriales.vireoexplorertv

import java.nio.ByteBuffer
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class UsbTransportTest {
    private class Transport {
        var badTag = false
        var shortRead = false
        val commands = mutableListOf<ByteArray>()
        val job = Job()

        fun disk() = HostDisk(send = { cbw ->
            assertEquals(31, cbw.size)
            assertEquals(0x43425355, cbw.le().getInt(0))
            assertEquals(128, cbw.le().u8(12))
            commands.add(cbw)
            cbw.size
        }, receive = { data ->
            val cbw = commands.last().le()
            if (data.size == 13) {
                data.le().putInt(0x53425355).putInt(cbw.getInt(4) + if (badTag) 1 else 0)
                13
            } else {
                assertEquals(cbw.getInt(8), data.size)
                when (cbw.u8(15)) {
                    0x25 -> ByteBuffer.wrap(data).putInt(-1).putInt(4096)
                    0x9e -> ByteBuffer.wrap(data).putLong(0x100000010L).putInt(4096)
                    0x28, 0x88 -> data.fill(7)
                    else -> fail("Unexpected command")
                }
                data.size - if (shortRead) 1 else 0
            }
        }, job = job)
    }

    @Test fun readsAcross32BitAddressBoundaryInBoundedRequests() {
        val usb = Transport()
        val disk = usb.disk()
        assertEquals(0x100000011L, disk.sectors)
        assertArrayEquals(ByteArray(5 * 4096) { 7 }, disk.read(0xfffffffcL, 5))
        assertEquals(listOf(0, 0x25, 0x9e, 0x28, 0x88), usb.commands.map { it.le().u8(15) })
        assertEquals(0x100000000L, ByteBuffer.wrap(usb.commands.last()).getLong(17))
        assertThrows(IllegalArgumentException::class.java) { disk.read(disk.sectors, 1) }
    }

    @Test fun rejectsShortReadsMismatchedRepliesAndCancelledRequests() {
        val usb = Transport()
        val disk = usb.disk()
        usb.badTag = true
        assertThrows(IllegalStateException::class.java) { disk.read(0) }
        usb.badTag = false
        usb.shortRead = true
        assertThrows(IllegalStateException::class.java) { disk.read(0) }
        usb.job.cancel()
        assertThrows(java.util.concurrent.CancellationException::class.java) { disk.read(0) }
    }
}
