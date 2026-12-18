package com.reiniertutoriales.vireoexplorertv

import java.io.InputStream
import java.nio.ByteBuffer

internal data class DiskEntry(
    val name: String, val directory: Boolean, val cluster: Long, val size: Long,
    val contiguous: Boolean = false, val initialized: Long = size
)

// Read only. All sector arithmetic stays inside the selected partition.
internal class UsbFatReader(private val disk: UsbDisk, private val part: UsbPartition) : UsbFileReader {
    private val bytes = disk.sectorSize
    private val ex = part.format == "exFAT"
    private val spc: Int
    private val fat: Long
    private val heap: Long
    private val maxCluster: Long
    private val root: Long
    private var cachedLba = -1L
    private lateinit var cachedFat: ByteBuffer

    init {
        require(ex || part.format == "FAT32")
        require(part.first >= 0 && part.count > 0 && part.first <= disk.sectors - part.count)
        val boot = disk.read(part.first).le()
        require(boot.u16(510) == 0xaa55)
        val length: Long
        val fatSize: Long
        if (ex) {
            require(boot.u8(108) in 9..12 && 1 shl boot.u8(108) == bytes)
            require(boot.u8(109) <= 20 - boot.u8(108) && boot.u8(110) in 1..2)
            spc = 1 shl boot.u8(109)
            length = boot.getLong(72)
            fatSize = boot.u32(84)
            fat = boot.u32(80) + (boot.u16(106) and 1) * fatSize
            heap = boot.u32(88)
            maxCluster = boot.u32(92) + 1
            root = boot.u32(96)
            require(fat >= 24 && maxCluster <= 0xfffffff6L)
        } else {
            require(boot.u16(11) == bytes && boot.u16(17) == 0 && boot.u16(22) == 0)
            spc = boot.u8(13)
            require(spc in 1..128 && spc.countOneBits() == 1 && boot.u8(16) in 1..2)
            length = boot.u32(32)
            fatSize = boot.u32(36)
            val flags = boot.u16(40)
            val active = if ((flags and 128) == 0) 0 else flags and 15
            require(active < boot.u8(16))
            fat = boot.u16(14) + active * fatSize
            heap = boot.u16(14) + boot.u8(16) * fatSize
            maxCluster = (length - heap) / spc + 1
            root = boot.u32(44)
            require(maxCluster <= 0x0fffffefL)
        }
        require(length in 1..part.count && fat > 0 && fat + fatSize <= heap && heap < length)
        require(root in 2..maxCluster && maxCluster < fatSize * bytes / 4)
        require(maxCluster - 1 <= (length - heap) / spc)
    }

    private fun next(cluster: Long): Long {
        require(cluster in 2..maxCluster)
        val sector = fat + cluster * 4 / bytes
        if (sector != cachedLba) {
            cachedFat = disk.read(part.first + sector).le()
            cachedLba = sector
        }
        val raw = cachedFat.u32((cluster * 4 % bytes).toInt())
        val value = if (ex) raw else raw and 0x0fffffffL
        if (value >= (if (ex) 0xfffffff8L else 0x0ffffff8L)) return 0
        require(value in 2..maxCluster)
        return value
    }

    private fun data(cluster: Long, limit: Long): ByteArray {
        require(cluster in 2..maxCluster)
        val count = minOf(spc.toLong(), (limit - 1) / bytes + 1).toInt()
        return disk.read(part.first + heap + (cluster - 2) * spc, count)
    }

    override fun list(folder: DiskEntry?): List<DiskEntry> {
        require(folder == null || folder.directory)
        val entries = mutableListOf<DiskEntry>()
        val seen = mutableSetOf<Long>()
        var current = folder?.cluster ?: root
        var remaining = if (ex && folder != null) folder.initialized else Long.MAX_VALUE
        val records = mutableListOf<ByteArray>()
        var scanned = 0
        while (current != 0L && remaining > 0) {
            require(seen.add(current) && seen.size <= 8192)
            val chunk = data(current, remaining)
            scanned += chunk.size
            require(scanned <= 16 * 1024 * 1024)
            for (offset in 0 until minOf(remaining, chunk.size.toLong()).toInt() - 31 step 32) {
                val record = chunk.copyOfRange(offset, offset + 32)
                val kind = record[0].toInt() and 255
                if (kind == 0) return entries
                val entry = if (ex) {
                    if (kind == 0x85) records.clear()
                    if (kind == 0x85 || (records.isNotEmpty() && kind in 0xc0..0xff)) records.add(record)
                    else records.clear()
                    if (records.isEmpty()) continue
                    val count = records.first()[1].toInt() and 255
                    if (count !in 2..18) { records.clear(); continue }
                    if (records.size <= count) continue
                    exEntry(records)
                } else {
                    val attr = record[11].toInt() and 255
                    if (kind == 0xe5 || (attr != 15 && attr and 8 != 0)) { records.clear(); continue }
                    if (attr == 15) {
                        if (kind and 64 != 0 || records.size >= 20) records.clear()
                        records.add(record)
                        continue
                    }
                    fatEntry(record, records)
                }
                records.clear()
                if (entry != null && validName(entry.name) && entry.name.none { it.isISOControl() }) {
                    require(entries.size < 10000)
                    entries.add(entry)
                }
            }
            remaining -= chunk.size
            if (remaining > 0) current = if (folder?.contiguous == true) current + 1 else next(current)
        }
        return entries
    }

    override fun open(entry: DiskEntry): InputStream {
        require(!entry.directory && entry.initialized in 0..entry.size && entry.size <= part.count * bytes)
        return object : InputStream() {
            var current = entry.cluster
            var position = 0L
            var chunk = ByteArray(0)
            var offset = 0
            override fun read(): Int {
                val single = ByteArray(1)
                return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 255
            }

            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                require(off >= 0 && len >= 0 && off <= buffer.size - len)
                if (len == 0) return 0
                if (position >= entry.size) return -1
                if (position >= entry.initialized) {
                    val count = minOf(len.toLong(), entry.size - position).toInt()
                    buffer.fill(0, off, off + count)
                    position += count
                    return count
                }
                if (offset == chunk.size) {
                    if (position > 0) current = if (entry.contiguous) current + 1 else next(current)
                    chunk = data(current, entry.initialized - position)
                    offset = 0
                    if (!entry.contiguous && entry.size - position <= chunk.size) require(next(current) == 0L)
                }
                val count = minOf(len.toLong(), (chunk.size - offset).toLong(), entry.initialized - position).toInt()
                chunk.copyInto(buffer, off, offset, offset + count)
                position += count
                offset += count
                return count
            }
        }
    }
}

private fun exEntry(records: List<ByteArray>): DiskEntry? {
    val file = records[0].le()
    val stream = records[1].le()
    if (stream.u8(0) != 0xc0) return null
    var sum = 0
    records.forEachIndexed { index, record ->
        record.forEachIndexed { i, b ->
            if (index != 0 || i !in 2..3) sum = (((sum ushr 1) or (sum shl 15)) + (b.toInt() and 255)) and 65535
        }
    }
    if (sum != file.u16(2)) return null
    val length = stream.u8(3)
    val name = records.drop(2).filter { it[0] == 0xc1.toByte() }
        .joinToString("") { String(it, 2, 30, Charsets.UTF_16LE) }
    val size = stream.getLong(24)
    val initialized = stream.getLong(8)
    if (length !in 1..name.length || initialized !in 0..size) return null
    return DiskEntry(name.take(length), file.u16(4) and 16 != 0, stream.u32(20), size,
        stream.u8(1) and 2 != 0, initialized)
}

private fun fatEntry(record: ByteArray, longName: List<ByteArray>): DiskEntry {
    val data = record.le()
    var sum = 0
    for (i in 0..10) sum = (((sum ushr 1) or (sum shl 7)) + data.u8(i)) and 255
    val ext = record.ascii(8, 3).trimEnd()
    val short = record.ascii(0, 8).trimEnd() + if (ext.isEmpty()) "" else ".$ext"
    val name = if (longName.isNotEmpty() && longName.indices.all { i ->
        val r = longName[i].le()
        r.u8(13) == sum && r.u8(0) == (longName.size - i) + (if (i == 0) 64 else 0)
    }) {
        buildString {
            for (r in longName.asReversed()) {
                val le = r.le()
                for (i in intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)) append(le.getChar(i))
            }
        }.substringBefore(0.toChar())
    } else short
    return DiskEntry(name, data.u8(11) and 16 != 0, (data.u16(20).toLong() shl 16) or data.u16(26).toLong(), data.u32(28))
}
