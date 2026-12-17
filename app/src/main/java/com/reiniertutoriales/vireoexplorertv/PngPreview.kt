package com.reiniertutoriales.vireoexplorertv

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.CRC32

private const val MIN_OPTIONAL_CHUNK_BYTES = 8 * 1024 * 1024
private const val MAX_PREVIEW_BYTES = 64L * 1024 * 1024
private const val MAX_PREVIEW_SOURCE_BYTES = 256L * 1024 * 1024
private const val MAX_SCAN_CHUNKS = 4096
private const val IHDR = 0x49484452
private const val IDAT = 0x49444154
private const val IEND = 0x49454e44

private data class OptionalPngChunk(val offset: Long, val dataBytes: Int) {
    val end: Long get() = offset + 12 + dataBytes
}

private fun isOptionalPrivateChunk(type: Int): Boolean {
    val first = type ushr 24
    val second = type ushr 16 and 0xff
    val third = type ushr 8 and 0xff
    val fourth = type and 0xff
    // Android recognizes npTc/npLb/npOl; never discard the NinePatch family.
    return first in 97..122 && second in 97..122 && third in 65..90 && fourth in 97..122 &&
        (type ushr 16) != 0x6e70
}

private fun scanOptionalPngChunks(input: RandomAccessFile, length: Long, minimum: Int,
                                  checkCancelled: () -> Unit): List<OptionalPngChunk> {
    if (input.readLong() != 0x89504e470d0a1a0aUL.toLong()) return emptyList()
    val omitted = mutableListOf<OptionalPngChunk>()
    var hasPixels = false
    var endedPixels = false
    repeat(MAX_SCAN_CHUNKS) { index ->
        checkCancelled()
        val offset = input.filePointer
        if (length - offset < 12) return emptyList()
        val dataBytes = input.readInt()
        val type = input.readInt()
        if (dataBytes < 0 || dataBytes > length - offset - 12 ||
            (index == 0 && (type != IHDR || dataBytes != 13)) || (index != 0 && type == IHDR)) {
            return emptyList()
        }
        val chunk = OptionalPngChunk(offset, dataBytes)
        if (type == IEND) return if (hasPixels && dataBytes == 0 && chunk.end == length) omitted else emptyList()
        if (type == IDAT) {
            if (endedPixels) return emptyList() // IDAT chunks must be consecutive.
            hasPixels = true
        } else if (hasPixels) {
            endedPixels = true
            if (dataBytes >= minimum && isOptionalPrivateChunk(type)) omitted.add(chunk)
        }
        input.seek(chunk.end)
    }
    return emptyList()
}

private fun transferPngBytes(input: RandomAccessFile, count: Long, buffer: ByteArray, output: OutputStream?,
                             crc: CRC32?, checkCancelled: () -> Unit) {
    var remaining = count
    while (remaining > 0) {
        checkCancelled()
        val block = minOf(remaining, buffer.size.toLong()).toInt()
        input.readFully(buffer, 0, block)
        output?.write(buffer, 0, block)
        crc?.update(buffer, 0, block)
        remaining -= block
    }
}

/** Give the native decoder a private preview without large optional trailing metadata. */
internal fun <T> withPngPreview(
    source: File,
    cache: File,
    minChunkBytes: Int = MIN_OPTIONAL_CHUNK_BYTES,
    checkCancelled: () -> Unit = {},
    decode: (File) -> T
): T {
    require(minChunkBytes > 0)
    if (source.length() !in (minChunkBytes + 12L)..MAX_PREVIEW_SOURCE_BYTES) return decode(source)
    var preview: File? = null
    try {
        val prepared = try {
            RandomAccessFile(source, "r").use sourceFile@{ input ->
                val length = input.length()
                if (length > MAX_PREVIEW_SOURCE_BYTES) return@sourceFile null
                val omitted = scanOptionalPngChunks(input, length, minChunkBytes, checkCancelled)
                if (omitted.isEmpty()) return@sourceFile null
                val retained = length - omitted.sumOf { 12L + it.dataBytes }
                if (retained > MAX_PREVIEW_BYTES || (!cache.isDirectory && !cache.mkdirs()) ||
                    cache.usableSpace < retained + MAX_PREVIEW_BYTES) return@sourceFile null
                val target = File.createTempFile("png-preview-", ".tmp", cache).also { preview = it }
                val buffer = ByteArray(128 * 1024)
                input.seek(0)
                target.outputStream().buffered().use { output ->
                    for (chunk in omitted) {
                        transferPngBytes(input, chunk.offset - input.filePointer, buffer, output, null, checkCancelled)
                        input.skipBytes(4) // Length is not covered by the PNG CRC.
                        val crc = CRC32()
                        transferPngBytes(input, 4L + chunk.dataBytes, buffer, null, crc, checkCancelled)
                        if (input.readInt() != crc.value.toInt()) return@sourceFile null
                    }
                    transferPngBytes(input, length - input.filePointer, buffer, output, null, checkCancelled)
                }
                target.takeIf { input.length() == length }
            }
        } catch (_: IOException) {
            null
        }
        checkCancelled()
        return decode(prepared ?: source)
    } finally {
        preview?.delete()
    }
}
