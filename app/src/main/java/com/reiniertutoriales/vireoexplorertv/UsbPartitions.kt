package com.reiniertutoriales.vireoexplorertv

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Sector addresses and counts are always in the device's logical block size. */
internal interface UsbDisk {
    val sectors: Long
    val sectorSize: Int
    fun read(lba: Long, count: Int = 1): ByteArray
}

internal interface UsbFileReader {
    fun list(folder: DiskEntry? = null): List<DiskEntry>
    fun open(entry: DiskEntry): InputStream
}

internal data class UsbPartition(val scheme: String, val first: Long, val count: Long, val format: String) {
    val readable get() = format == "NTFS" || format == "FAT32" || format == "exFAT"
    fun reader(disk: UsbDisk): UsbFileReader = when (format) {
        "NTFS" -> UsbNtfsReader(disk, this)
        "FAT32", "exFAT" -> UsbFatReader(disk, this)
        else -> error("Unsupported volume")
    }
}

internal fun ByteArray.le(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
internal fun ByteBuffer.u8(i: Int) = get(i).toInt() and 255
internal fun ByteBuffer.u16(i: Int) = getShort(i).toInt() and 65535
internal fun ByteBuffer.u32(i: Int) = getInt(i).toLong() and 0xffffffffL
internal fun ByteArray.ascii(start: Int, length: Int) = String(this, start, length, Charsets.US_ASCII)

private fun ByteArray.formatHint(): String = when {
    ascii(3, 8) == "EXFAT   " -> "exFAT"
    ascii(3, 8) == "NTFS    " -> "NTFS"
    ascii(82, 8) == "FAT32   " -> "FAT32"
    ascii(54, 8) == "FAT16   " -> "FAT16"
    ascii(54, 8) == "FAT12   " -> "FAT12"
    else -> "?"
}

internal fun UsbDisk.partitions(): List<UsbPartition> {
    require(sectorSize in setOf(512, 1024, 2048, 4096) && sectors in 1..Long.MAX_VALUE / sectorSize)
    val boot = read(0)
    val mbr = boot.le()
    require(mbr.u16(510) == 0xaa55)
    val ranges = mutableListOf<LongRange>()
    fun add(start: Long, length: Long) {
        require(ranges.size < 256 && start in 1 until sectors && length in 1..(sectors - start))
        val end = start + length - 1
        require(ranges.none { start <= it.last && end >= it.first })
        ranges.add(start..end)
    }
    val protective = (0..3).any { mbr.u8(450 + 16 * it) == 0xee }
    if (protective) {
        val header = read(1)
        require(header.ascii(0, 8) == "EFI PART")
        val h = header.le()
        val size = h.getInt(12)
        require(size in 92..sectorSize && h.getLong(24) == 1L)
        val expected = h.u32(16)
        h.putInt(16, 0)
        require(CRC32().apply { update(header, 0, size) }.value == expected)
        val first = h.getLong(40)
        val last = h.getLong(48)
        val table = h.getLong(72)
        val rows = h.getInt(80)
        val stride = h.getInt(84)
        require(first in 3 until sectors && last in first until sectors - 1 && table in 2 until first)
        require(rows in 1..4096 && stride in 128..4096 && stride % 128 == 0 && rows * stride <= 1048576)
        val bytes = rows * stride
        val blocks = (bytes + sectorSize - 1) / sectorSize
        require(blocks <= first - table)
        val entries = read(table, blocks)
        require(CRC32().apply { update(entries, 0, bytes) }.value == h.u32(88))
        val data = entries.le()
        repeat(rows) { row ->
            val off = row * stride
            if (data.getLong(off) == 0L && data.getLong(off + 8) == 0L) return@repeat
            val start = data.getLong(off + 32)
            val end = data.getLong(off + 40)
            require(start in first..last && end in start..last)
            add(start, end - start + 1)
        }
    } else {
        val hint = boot.formatHint()
        if (hint != "?" && mbr.u8(0) in setOf(0xeb, 0xe9)) {
            return listOf(UsbPartition("USB", 0, sectors, hint))
        }
        val extended = setOf(0x05, 0x0f, 0x85)
        repeat(4) { slot ->
            val off = 446 + 16 * slot
            val type = mbr.u8(off + 4)
            if (type == 0) return@repeat
            val base = mbr.u32(off + 8)
            val length = mbr.u32(off + 12)
            if (type !in extended) {
                add(base, length)
            } else {
                require(base > 0 && length in 1..(sectors - base))
                val seen = mutableSetOf<Long>()
                var next = base
                while (true) {
                    require(next in base until base + length && seen.size < 128 && seen.add(next))
                    val ebr = read(next).le()
                    require(ebr.u16(510) == 0xaa55 && ebr.u8(450) != 0 && ebr.u8(450) !in extended)
                    val start = next + ebr.u32(454)
                    val count = ebr.u32(458)
                    require(start > next && start + count <= base + length)
                    add(start, count)
                    if (ebr.u8(466) == 0) break
                    require(ebr.u8(466) in extended)
                    next = base + ebr.u32(470)
                }
            }
        }
    }
    require(ranges.isNotEmpty())
    return ranges.map {
        UsbPartition(if (protective) "GPT" else "MBR", it.first, it.last - it.first + 1, read(it.first).formatHint())
    }
}
