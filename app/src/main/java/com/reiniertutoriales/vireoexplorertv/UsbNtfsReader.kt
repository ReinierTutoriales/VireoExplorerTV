package com.reiniertutoriales.vireoexplorertv

import java.io.InputStream
import java.nio.ByteBuffer

// Read-only NTFS 3.x. Follow live directory indexes instead of scanning unused MFT records.
internal class UsbNtfsReader(private val disk: UsbDisk, private val part: UsbPartition) : UsbFileReader {
    private val sector = disk.sectorSize
    private val clusterSize: Int
    private val recordSize: Int
    private val mft: Stream
    private val volumeBytes: Long

    init {
        require(part.format == "NTFS" && part.first >= 0 && part.count in 1..disk.sectors - part.first)
        val boot = disk.read(part.first)
        val b = boot.le()
        require(boot.ascii(3, 8) == "NTFS    " && b.u16(11) == sector && b.u16(510) == 0xaa55)
        require(b.u8(13).countOneBits() == 1)
        clusterSize = sector * b.u8(13)
        val code = boot[64].toInt()
        require(code in -16..-9 || code in 1..64)
        recordSize = if (code < 0) 1 shl -code else code * clusterSize
        require(recordSize in 512..65536 && recordSize.countOneBits() == 1)
        val sectors = b.getLong(40)
        require(sectors in 1..part.count)
        volumeBytes = sectors * sector
        val offset = Math.multiplyExact(b.getLong(48), clusterSize.toLong())
        val record = fixup(physical(offset, recordSize), "FILE")
        mft = checkNotNull(attribute(record, 0x80))
    }

    private fun physical(offset: Long, length: Int): ByteArray {
        require(length in 1..65536 && offset in 0..volumeBytes - length)
        val skip = (offset % sector).toInt()
        val raw = disk.read(part.first + offset / sector, (skip + length + sector - 1) / sector)
        return raw.copyOfRange(skip, skip + length)
    }

    private fun fixup(raw: ByteArray, expected: String): ByteArray {
        require(raw.ascii(0, 4) == expected)
        val b = raw.le()
        val pos = b.u16(4)
        val count = b.u16(6)
        require(count == raw.size / 512 + 1 && pos >= 8 && pos + count * 2 <= 510)
        for (i in 1 until count) {
            require(b.getShort(i * 512 - 2) == b.getShort(pos))
            b.putShort(i * 512 - 2, b.getShort(pos + i * 2))
        }
        return raw
    }

    private data class Run(val start: Long, val end: Long, val physical: Long)

    private inner class Stream(
        val size: Long, val bytes: ByteArray? = null, val runs: List<Run> = emptyList()
    ) {
        fun read(offset: Long, length: Int): ByteArray {
            require(length in 1..65536 && offset in 0..size - length)
            if (bytes != null) return bytes.copyOfRange(offset.toInt(), offset.toInt() + length)
            val result = ByteArray(length)
            var copied = 0
            while (copied < length) {
                val pos = offset + copied
                val index = runs.binarySearch { run ->
                    when {
                        pos < run.start -> 1
                        pos >= run.end -> -1
                        else -> 0
                    }
                }
                require(index >= 0)
                val run = runs[index]
                val n = minOf(run.end - pos, (length - copied).toLong()).toInt()
                physical(run.physical + (pos - run.start), n).copyInto(result, copied)
                copied += n
            }
            return result
        }
    }

    private fun runs(b: ByteBuffer, base: Int, end: Int): Stream {
        require(end - base >= 64 && b.getLong(base + 16) == 0L)
        val size = b.getLong(base + 48)
        require(size in 0..volumeBytes && b.getLong(base + 56) == size)
        var p = base + b.u16(base + 32)
        require(p >= base + 64)
        fun number(width: Int, signed: Boolean): Long {
            require(width in 1..8 && p + width <= end)
            var n = if (signed && b.get(p + width - 1) < 0) -1L else 0L
            for (i in width - 1 downTo 0) n = (n shl 8) or b.u8(p + i).toLong()
            p += width
            return n
        }
        val result = mutableListOf<Run>()
        var pos = 0L
        var cluster = 0L
        while (p < end && b.u8(p) != 0) {
            val descriptor = b.u8(p++)
            val count = number(descriptor and 15, false)
            cluster = Math.addExact(cluster, number(descriptor ushr 4, true))
            require(count > 0 && cluster >= 0 && cluster <= volumeBytes / clusterSize - count)
            val next = Math.addExact(pos, count * clusterSize)
            require(next <= volumeBytes)
            result.add(Run(pos, next, cluster * clusterSize))
            pos = next
        }
        require(p < end && pos >= size)
        return Stream(size, runs = result)
    }

    private fun attribute(record: ByteArray, type: Int, name: String = ""): Stream? {
        val b = record.le()
        val used = b.getInt(24)
        var p = b.u16(20)
        require(used in 48..record.size && p in 42 until used)
        while (p <= used - 4 && b.getInt(p) != -1) {
            require(p + 24 <= used)
            val length = b.getInt(p + 4)
            require(length in 24..used - p)
            val end = p + length
            if (b.getInt(p) == type && b.u8(p + 9) == name.length) {
                val nameStart = p + b.u16(p + 10)
                require(nameStart + 2 * name.length <= end)
                if (String(record, nameStart, 2 * name.length, Charsets.UTF_16LE) == name) {
                    // Compressed, sparse and encrypted streams require separate decoders.
                    require(b.u16(p + 12) == 0)
                    if (b.u8(p + 8) == 1) return runs(b, p, end)
                    require(b.u8(p + 8) == 0)
                    val len = b.getInt(p + 16)
                    val off = p + b.u16(p + 20)
                    require(off >= p + 24 && len in 0..end - off)
                    return Stream(len.toLong(), record.copyOfRange(off, off + len))
                }
            }
            p = end
        }
        return null
    }

    private fun record(reference: Long, directory: Boolean): ByteArray {
        val index = reference and 0xffffffffffffL
        val raw = fixup(mft.read(Math.multiplyExact(index, recordSize.toLong()), recordSize), "FILE")
        val b = raw.le()
        require(b.u16(22) and 3 == if (directory) 3 else 1)
        require(reference == 5L || b.u16(16) == (reference ushr 48).toInt())
        require(b.getLong(32) == 0L)
        return raw
    }

    override fun list(folder: DiskEntry?): List<DiskEntry> {
        val ref = folder?.cluster ?: 5L
        val directory = record(ref, true)
        val indexName = "\$I30"
        val root = checkNotNull(attribute(directory, 0x90, indexName)?.bytes)
        val blockSize = root.le().getInt(8)
        require(blockSize in 512..65536 && blockSize.countOneBits() == 1)
        val blocks by lazy { checkNotNull(attribute(directory, 0xa0, indexName)) }
        val result = mutableListOf<DiskEntry>()
        val visited = mutableSetOf<Long>()
        fun visit(raw: ByteArray, base: Int, depth: Int) {
            val b = raw.le()
            val used = b.getInt(base + 4)
            require(used in 16..raw.size - base)
            var p = base + b.getInt(base)
            val end = base + used
            require(p in base + 16..end)
            while (p <= end - 16) {
                val len = b.u16(p + 8)
                val keySize = b.u16(p + 10)
                val flags = b.u16(p + 12)
                require(len in 16..end - p && keySize <= len - 16)
                if (flags and 1 != 0) {
                    require(len >= 24 && depth < 12 && visited.size < 1024)
                    val vcn = b.getLong(p + len - 8)
                    require(vcn >= 0 && visited.add(vcn))
                    val unit = if (clusterSize <= blockSize) clusterSize else sector
                    val offset = Math.multiplyExact(vcn, unit.toLong())
                    val child = fixup(blocks.read(offset, blockSize), "INDX")
                    require(child.le().getLong(16) == vcn)
                    visit(child, 24, depth + 1)
                }
                if (flags and 2 != 0) return
                val id = b.getLong(p)
                val key = p + 16
                require(keySize >= 66)
                val length = b.u8(key + 64) * 2
                require(length <= keySize - 66)
                val name = String(raw, key + 66, length, Charsets.UTF_16LE)
                val attr = b.getInt(key + 56)
                val size = b.getLong(key + 48)
                if ((id and 0xffffffffffffL) >= 16 && b.u8(key + 65) != 2 && attr and 0x400 == 0 &&
                    validName(name) && name.none { it.isISOControl() } && size >= 0) {
                    require(result.size < 10000)
                    result.add(DiskEntry(name, attr and 0x10000000 != 0, id, size))
                }
                p += len
            }
            error("Incomplete directory index")
        }
        visit(root, 16, 0)
        return result
    }

    override fun open(entry: DiskEntry): InputStream {
        val data = checkNotNull(attribute(record(entry.cluster, false), 0x80))
        require(data.size == entry.size)
        return object : InputStream() {
            var pos = 0L
            var chunk = ByteArray(0)
            var offset = 0

            private fun ensureChunk(): Boolean {
                if (pos >= data.size) return false
                if (offset == chunk.size) {
                    val n = minOf(data.size - pos, 65536L).toInt()
                    chunk = data.read(pos, n)
                    offset = 0
                }
                return true
            }

            override fun read(): Int {
                if (!ensureChunk()) return -1
                pos++
                return chunk[offset++].toInt() and 0xFF
            }

            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                require(off >= 0 && len >= 0 && off <= buffer.size - len)
                if (len == 0) return 0
                if (!ensureChunk()) return -1
                val n = minOf(len, chunk.size - offset)
                chunk.copyInto(buffer, off, offset, offset + n)
                offset += n
                pos += n
                return n
            }
        }
    }
}
