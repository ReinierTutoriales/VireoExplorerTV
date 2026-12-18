package com.reiniertutoriales.vireoexplorertv

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

// SCSI transparent, Bulk-Only Transport. UAS requires a different protocol.
internal fun UsbDevice.bulkStorage(): UsbInterface? =
    (0 until interfaceCount).map { getInterface(it) }.firstOrNull {
        it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE &&
            it.interfaceSubclass == 6 && it.interfaceProtocol == 0x50
    }

internal class UsbInUse : Exception()

internal suspend fun <T> UsbManager.withDisk(device: UsbDevice, block: suspend (UsbDisk) -> T): T {
    val intf = checkNotNull(device.bulkStorage())
    check(hasPermission(device) && deviceList[device.deviceName] == device)
    val connection = checkNotNull(openDevice(device))
    try {
        // Never detach a kernel driver, including one that owns other partitions on this disk.
        if (!connection.claimInterface(intf, false)) throw UsbInUse()
        try {
            val endpoints = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
                .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val input = endpoints.single { it.direction == UsbConstants.USB_DIR_IN }
            val output = endpoints.single { it.direction == UsbConstants.USB_DIR_OUT }
            val disk = HostDisk(
                send = { connection.bulkTransfer(output, it, it.size, 3000) },
                receive = { connection.bulkTransfer(input, it, it.size, 5000) },
                job = coroutineContext[Job]
            )
            return block(disk)
        } finally {
            connection.releaseInterface(intf)
        }
    } finally {
        connection.close()
    }
}

internal class HostDisk(
    private val send: (ByteArray) -> Int,
    private val receive: (ByteArray) -> Int,
    private val job: Job?
) : UsbDisk {
    private var tag = 0
    override val sectorSize: Int
    override val sectors: Long

    init {
        // Clear a possible unit-attention condition after insertion.
        if (command(ByteArray(6), 0, allowFailure = true) == null) {
            command(byteArrayOf(3, 0, 0, 0, 18, 0), 18)
        }
        val capacity = ByteBuffer.wrap(checkNotNull(command(byteArrayOf(0x25) + ByteArray(9), 8)))
        val last = capacity.u32(0)
        if (last == 0xffffffffL) {
            val request = ByteBuffer.allocate(16).put(0x9e.toByte()).put(0x10).putLong(0).putInt(32).putShort(0)
            val extended = ByteBuffer.wrap(checkNotNull(command(request.array(), 32)))
            sectors = Math.addExact(extended.getLong(0), 1L)
            sectorSize = extended.getInt(8)
        } else {
            sectors = last + 1
            sectorSize = capacity.getInt(4)
        }
        require(sectorSize in setOf(512, 1024, 2048, 4096) && sectors in 1..Long.MAX_VALUE / sectorSize)
    }

    private fun command(cdb: ByteArray, bytes: Int, allowFailure: Boolean = false): ByteArray? {
        job?.ensureActive()
        // Only readiness, sense, capacity and read commands. No data-out phase.
        require((cdb[0].toInt() and 255) in setOf(0, 3, 0x25, 0x28, 0x88, 0x9e))
        val packet = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x43425355).putInt(++tag).putInt(bytes)
            .put(0x80.toByte()).put(0).put(cdb.size.toByte()).put(cdb).array()
        check(send(packet) == packet.size)
        val data = ByteArray(bytes)
        if (bytes > 0) check(receive(data) == bytes)
        val status = ByteArray(13)
        check(receive(status) == status.size)
        val result = status.le()
        check(result.getInt(0) == 0x53425355 && result.getInt(4) == tag)
        if (allowFailure && result.u8(12) == 1) return null
        check(result.u8(12) == 0 && result.getInt(8) == 0)
        return data
    }

    override fun read(lba: Long, count: Int): ByteArray {
        require(lba >= 0 && count in 1..(1048576 / sectorSize) && lba <= sectors - count)
        val result = ByteArray(count * sectorSize)
        var done = 0
        while (done < count) {
            val blocks = minOf(count - done, 16384 / sectorSize)
            val address = lba + done
            val request = if (address + blocks <= 0x100000000L) {
                ByteBuffer.allocate(10).put(0x28).put(0).putInt(address.toInt()).put(0).putShort(blocks.toShort()).put(0)
            } else {
                ByteBuffer.allocate(16).put(0x88.toByte()).put(0).putLong(address).putInt(blocks).putShort(0)
            }
            checkNotNull(command(request.array(), blocks * sectorSize)).copyInto(result, done * sectorSize)
            done += blocks
        }
        return result
    }
}
