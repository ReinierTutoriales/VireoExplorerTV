package com.reiniertutoriales.vireoexplorertv

import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

private val stagingLock = Mutex()
private const val CACHE_RESERVE_BYTES = 64L * 1024 * 1024

/** Use private disk, not a byte array proportional to the compressed image. */
internal suspend fun <T> withStagedImage(
    directory: File,
    expectedBytes: Long?,
    openSource: suspend () -> InputStream,
    onBytesWritten: (Long) -> Unit = {},
    decode: (File) -> T
): T = stagingLock.withLock {
    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Image cache unavailable")
    // Only these app-owned files may remain after an interrupted process.
    directory.listFiles().orEmpty().filter { it.name.startsWith("view-") }.forEach { it.delete() }
    val available = (directory.usableSpace - CACHE_RESERVE_BYTES).coerceAtLeast(0)
    if (available == 0L || (expectedBytes != null && expectedBytes > available)) throw ImageCacheSpaceException()
    val target = File.createTempFile("view-", ".tmp", directory)
    try {
        openSource().use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(128 * 1024)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) throw IOException("Image stream made no progress")
                    if (n > available - total) throw ImageCacheSpaceException()
                    total += n
                    if (expectedBytes != null && total > expectedBytes) throw IOException("Image size changed")
                    output.write(buffer, 0, n)
                    onBytesWritten(total)
                }
                if (total == 0L || (expectedBytes != null && total != expectedBytes)) {
                    throw IOException("Image stream incomplete")
                }
            }
        }
        coroutineContext.ensureActive()
        // ImageDecoder keeps its open input for animated drawables; unlinking the
        // private name does not invalidate that descriptor.
        decode(target)
    } finally {
        target.delete()
    }
}

internal class ImageCacheSpaceException : IOException()
