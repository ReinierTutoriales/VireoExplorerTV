package com.reiniertutoriales.vireoexplorertv

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal data class TransferDigest(val bytes: Long, val hash: ByteArray) {
    fun matches(other: TransferDigest): Boolean = bytes == other.bytes && hash.contentEquals(other.hash)
}

internal suspend fun transferDigest(input: InputStream, output: OutputStream? = null, expected: Long? = null, progress: (Long) -> Unit = {}): TransferDigest {
    require(expected == null || expected >= 0)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    var total = 0L
    var lastProgressBytes = 0L
    var lastProgressNs = System.nanoTime()
    val progressIntervalNs = 100_000_000L
    while (true) {
        coroutineContext.ensureActive()
        val n = input.read(buffer)
        if (n < 0) break
        check(n > 0) { "Input made no progress" }
        total = Math.addExact(total, n.toLong())
        check(expected == null || total <= expected) { "File size changed" }
        output?.write(buffer, 0, n)
        digest.update(buffer, 0, n)
        val now = System.nanoTime()
        if (now - lastProgressNs >= progressIntervalNs || total - lastProgressBytes >= 1024L * 1024L) {
            lastProgressNs = now
            lastProgressBytes = total
            progress(total)
        }
    }
    check(expected == null || total == expected) { "Incomplete transfer" }
    if (total != lastProgressBytes) progress(total)
    return TransferDigest(total, digest.digest())
}

/** The caller owns a new destination. Drop it on failure and publish only after rereading it. */
internal suspend fun publishVerifiedTransfer(
    expected: Long?,
    openSource: () -> InputStream,
    openTarget: () -> OutputStream,
    readTarget: () -> InputStream,
    progress: (Long) -> Unit = {},
    publish: () -> Unit = {},
    discard: () -> Unit,
) {
    try {
        val copied = openSource().use { input ->
            openTarget().use { output -> transferDigest(input, output, expected, progress) }
        }
        val verified = readTarget().use { transferDigest(it, expected = copied.bytes) }
        check(copied.matches(verified)) { "Destination verification failed" }
        coroutineContext.ensureActive()
        publish()
    } catch (failure: Exception) {
        try {
            discard()
        } catch (cleanup: Exception) {
            if (cleanup !== failure) failure.addSuppressed(cleanup)
        }
        throw failure
    }
}
