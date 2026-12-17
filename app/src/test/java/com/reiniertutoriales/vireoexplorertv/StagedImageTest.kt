package com.reiniertutoriales.vireoexplorertv

import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StagedImageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun stagesImageBeyondOldLimitInBoundedReads() = runBlocking {
        val total = 33L * 1024 * 1024
        var sent = 0L
        val source = object : InputStream() {
            override fun read() = error("Expected buffered read")
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                assertTrue(length <= 128 * 1024)
                if (sent == total) return -1
                val n = minOf(total - sent, length.toLong()).toInt()
                bytes.fill(42, offset, offset + n)
                sent += n
                return n
            }
        }
        val dir = temp.newFolder()
        val result = withStagedImage(dir, total, { source }) { file ->
            assertEquals(total, file.length())
            file.inputStream().use { it.read() }
        }
        assertEquals(42, result)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun truncatedOrCancelledImageDoesNotLeaveAFile() = runBlocking {
        val dir = temp.newFolder()
        val short = runCatching {
            withStagedImage(dir, 4, { byteArrayOf(1).inputStream() }) { error("Do not decode a partial image") }
        }.exceptionOrNull()
        assertTrue(short is IOException)
        val cancelled = runCatching {
            withStagedImage(dir, 1, { throw CancellationException("test cancel") }) { error("Do not decode") }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
