package com.reiniertutoriales.vireoexplorertv

import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Test

class UsbDiskTest {
    private class Image(override val sectorSize: Int = 512) : UsbDisk {
        override val sectors = 256L
        val content = ByteArray(256 * sectorSize)
        val b = content.le()
        init { b.putShort(510, 0xaa55.toShort()) }
        override fun read(lba: Long, count: Int): ByteArray {
            require(lba >= 0 && count > 0 && lba <= sectors - count)
            return content.copyOfRange(lba.toInt() * sectorSize, (lba.toInt() + count) * sectorSize)
        }
    }

    @Test fun recentDrivesExcludeReconnectedAndDuplicateIds() {
        val a = RecentDrive("abcd", "TV")
        val b = RecentDrive("ef01", "TV")
        assertEquals(listOf(b), disconnectedDrives(listOf(a, b, b), listOf("ABCD")))
    }

    @Test fun mbrRejectsOverlapsAndLoopsInExtendedPartitions() {
        val img = Image()
        val b = img.b
        b.put(450, 7).putInt(454, 1).putInt(458, 20)
        b.put(466, 15).putInt(470, 40).putInt(474, 120)
        val ebr = 40 * 512
        b.putShort(ebr + 510, 0xaa55.toShort()).put(ebr + 450, 7).putInt(ebr + 454, 1).putInt(ebr + 458, 10)
        assertEquals(listOf(1L, 41L), img.partitions().map { it.first })
        b.put(ebr + 466, 15)
        assertThrows(IllegalArgumentException::class.java) { img.partitions() }
        b.put(ebr + 466, 0).putInt(458, 42)
        assertThrows(IllegalArgumentException::class.java) { img.partitions() }
    }

    @Test fun gptWith4kSectorsSkipsUnusedSlotsAndChecksBothCrcs() {
        val img = Image(4096)
        val b = img.b
        b.put(450, 0xee.toByte())
        val h = 4096
        b.position(h)
        b.put("EFI PART".toByteArray()).putInt(h + 12, 92).putLong(h + 24, 1)
            .putLong(h + 40, 8).putLong(h + 48, 249).putLong(h + 72, 2)
            .putInt(h + 80, 128).putInt(h + 84, 128)
        val entry = 8192 + 128
        b.put(entry + 1, 1).putLong(entry + 32, 12).putLong(entry + 40, 55)
        fun crc(start: Int, length: Int) = CRC32().apply { update(img.content, start, length) }.value.toInt()
        b.putInt(h + 88, crc(8192, 16384)).putInt(h + 16, crc(h, 92))
        assertEquals(UsbPartition("GPT", 12, 44, "?"), img.partitions().single())
        b.put(entry + 12, 1)
        assertThrows(IllegalArgumentException::class.java) { img.partitions() }
        b.put(entry + 12, 0).put(h + 8, 1)
        assertThrows(IllegalArgumentException::class.java) { img.partitions() }
    }

    @Test fun fragmentedFatFileAndCorruptChain() {
        val img = Image()
        val b = img.b
        b.put(0, 0xeb.toByte()).putShort(11, 512).put(13, 1).putShort(14, 1)
            .put(16, 1).putInt(32, 100).putInt(36, 1).putInt(44, 2)
        b.position(82)
        b.put("FAT32   ".toByteArray())
        b.putInt(512 + 12, 5).putInt(512 + 20, 0x0fffffff)
        b.position(1024)
        b.put("VIDEO   MP4".toByteArray()).putShort(1024 + 26, 3).putInt(1024 + 28, 513)
        b.put(512 * 5, 17)
        val part = img.partitions().single()
        val reader = UsbFatReader(img, part)
        val file = reader.list().single()
        assertEquals("VIDEO.MP4", file.name)
        assertArrayEquals(ByteArray(512) + 17.toByte(), reader.open(file).readBytes())
        b.putInt(512 + 12, 120)
        assertThrows(IllegalArgumentException::class.java) {
            UsbFatReader(img, part).open(file).use { stream ->
                val bytes = stream.readBytes()
                fail("Invalid FAT chain returned ${bytes.size} bytes")
            }
        }
    }

    @Test fun exfatNeverExposesUninitializedBytes() {
        val img = Image()
        val b = img.b
        b.putLong(72, 120).putInt(80, 24).putInt(84, 1).putInt(88, 25).putInt(92, 90)
            .putInt(96, 2).put(108, 9).put(110, 1)
        b.put(26 * 512, 3).put(26 * 512 + 1, 88)
        val reader = UsbFatReader(img, UsbPartition("USB", 0, 120, "exFAT"))
        val file = DiskEntry("clip", false, 3, 3, contiguous = true, initialized = 1)
        assertArrayEquals(byteArrayOf(3, 0, 0), reader.open(file).readBytes())
    }

    @Test fun ntfsUsesRecordSequenceAndRejectsTornOrEncryptedFiles() {
        val img = Image()
        val b = img.b
        b.position(3)
        b.put("NTFS    ".toByteArray()).putShort(11, 512).put(13, 1)
            .putLong(40, 255).putLong(48, 4).put(64, (-10).toByte())
        fun record(id: Int): Int {
            val start = 2048 + id * 1024
            b.position(start)
            b.put("FILE".toByteArray()).putShort(start + 4, 48).putShort(start + 6, 3)
                .putShort(start + 16, 7).putShort(start + 20, 56).putShort(start + 22, 1)
                .putInt(start + 24, 160).putShort(start + 48, 77)
                .putShort(start + 510, 77).putShort(start + 1022, 77)
            return start + 56
        }
        val mft = record(0)
        b.putInt(mft, 128).putInt(mft + 4, 72).put(mft + 8, 1)
            .putShort(mft + 32, 64).putLong(mft + 48, 20480).putLong(mft + 56, 20480)
            .put(mft + 64, 0x11).put(mft + 65, 40).put(mft + 66, 4)
        val data = record(16)
        b.putInt(data, 128).putInt(data + 4, 32).putInt(data + 16, 2).putShort(data + 20, 24)
            .put(data + 24, 9).put(data + 25, 11)
        val reader = UsbPartition("USB", 0, 256, "NTFS").reader(img)
        val file = DiskEntry("sample.txt", false, (7L shl 48) + 16, 2)
        assertArrayEquals(byteArrayOf(9, 11), reader.open(file).readBytes())
        assertThrows(IllegalArgumentException::class.java) { reader.open(file.copy(cluster = 16)) }
        b.putShort(data + 12, 0x4000)
        assertThrows(IllegalArgumentException::class.java) { reader.open(file) }
        b.putShort(data + 12, 0).putShort(data - 56 + 510, 1)
        assertThrows(IllegalArgumentException::class.java) { reader.open(file) }
    }
}
