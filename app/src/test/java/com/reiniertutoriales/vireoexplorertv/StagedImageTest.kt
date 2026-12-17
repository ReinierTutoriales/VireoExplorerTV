package com.reiniertutoriales.vireoexplorertv

import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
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

    @Test fun reportsOnlyBytesWrittenBeforeDecoding() = runBlocking {
        val dir = temp.newFolder()
        val size = 300 * 1024
        val progress = mutableListOf<Long>()
        withStagedImage(dir, size.toLong(), { ByteArray(size).inputStream() }, onBytesWritten = { progress += it }) {
            assertEquals(size.toLong(), it.length())
            assertEquals(listOf(131072L, 262144L, size.toLong()), progress)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun exactBytesArePreservedAndInvalidLengthsDoNotDecode() = runBlocking {
        val dir = temp.newFolder()
        val bytes = ByteArray(4096) { (it % 251).toByte() }
        assertArrayEquals(bytes, withStagedImage(dir, bytes.size.toLong(), { bytes.inputStream() }) { it.readBytes() })

        val invalid = listOf(bytes to 2048L, bytes to 8192L, ByteArray(0) to null)
        for ((source, expected) in invalid) {
            val failure = runCatching {
                withStagedImage(dir, expected, { source.inputStream() }) {
                    fail("Do not decode an incomplete or changed image")
                }
            }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun rejectsImageThatDoesNotFitBeforeOpeningTheSource() = runBlocking {
        val dir = temp.newFolder()
        var opened = false
        val failure = runCatching {
            withStagedImage(dir, Long.MAX_VALUE, {
                opened = true
                byteArrayOf(1).inputStream()
            }) { fail("Do not decode an image that does not fit") }
        }.exceptionOrNull()
        assertTrue(failure is ImageCacheSpaceException)
        assertFalse(opened)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun cancellationAfterOpeningDoesNotReadOrLeaveATemporaryFile() = runBlocking {
        val dir = temp.newFolder()
        val input = ByteArray(8).inputStream()
        var opened = false
        val transfer = launch {
            withStagedImage(dir, 8, {
                opened = true
                currentCoroutineContext().job.cancel(CancellationException("test cancellation"))
                input
            }) { fail("Do not decode a cancelled image") }
        }
        transfer.join()
        assertTrue(opened)
        assertTrue(transfer.isCancelled)
        assertEquals(8, input.available())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
