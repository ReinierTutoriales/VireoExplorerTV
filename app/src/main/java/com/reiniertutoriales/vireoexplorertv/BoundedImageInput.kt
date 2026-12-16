package com.reiniertutoriales.vireoexplorertv

import java.io.ByteArrayOutputStream
import java.io.InputStream

private const val MAX_IMAGE_STREAM_BYTES = 32 * 1024 * 1024

internal fun readBoundedImageBytes(
    input: InputStream,
    maxBytes: Int = MAX_IMAGE_STREAM_BYTES,
    expectedBytes: Long? = null,
    checkCancellation: () -> Unit = {},
): ByteArray {
    require(maxBytes > 0)
    if (expectedBytes != null) {
        check(expectedBytes in 1..maxBytes.toLong()) { "Image exceeds the size limit or is empty" }
        // SMB reports a length before opening. Use that exact buffer, not a growing
        // ByteArrayOutputStream plus its second full copy; reject a changed length.
        checkCancellation()
        val bytes = ByteArray(expectedBytes.toInt())
        var offset = 0
        while (offset < bytes.size) {
            checkCancellation()
            val read = input.read(bytes, offset, minOf(64 * 1024, bytes.size - offset))
            check(read > 0) { "Image length changed or the stream was interrupted" }
            offset += read
        }
        checkCancellation()
        check(input.read() == -1) { "Image length changed" }
        return bytes
    }

    val buffer = ByteArray(minOf(64 * 1024, maxBytes))
    val output = ByteArrayOutputStream()
    while (true) {
        checkCancellation()
        val remaining = maxBytes - output.size()
        val requested = if (remaining == 0) 1 else minOf(buffer.size, remaining)
        val read = input.read(buffer, 0, requested)
        if (read < 0) break
        check(read > 0) { "Image stream made no progress" }
        check(read <= remaining) { "Image exceeds the $maxBytes-byte memory limit" }
        output.write(buffer, 0, read)
    }
    check(output.size() > 0) { "Empty image stream" }
    return output.toByteArray()
}
