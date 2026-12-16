package com.reiniertutoriales.vireoexplorertv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VerifiedTransferTest {
    @Test fun publishesOnlyAfterRereadingAndVerifying() = runBlocking {
        val events = mutableListOf<String>()
        val staged = ByteArrayOutputStream()
        val body = byteArrayOf(23, 42)
        publishVerifiedTransfer(expected = 2, openSource = { body.inputStream() }, openTarget = { staged },
            readTarget = { events += "verify"; staged.toByteArray().inputStream() },
            publish = { events += "publish" }, discard = { events += "discard" })
        assertArrayEquals(body, staged.toByteArray())
        assertEquals(listOf("verify", "publish"), events)
    }

    @Test fun leavesNoPublishedFileAfterDisconnectOrWrongBytes() = runBlocking {
        for (failDuringCopy in listOf(true, false)) {
            var published = false
            var discarded = false
            val result = runCatching {
                publishVerifiedTransfer(expected = 2,
                    openSource = { if (failDuringCopy) throw IOException("disconnected") else byteArrayOf(1, 2).inputStream() },
                    openTarget = { ByteArrayOutputStream() },
                    readTarget = { ByteArrayInputStream(byteArrayOf(1, 3)) },
                    publish = { published = true }, discard = { discarded = true })
            }
            assertTrue(result.isFailure)
            assertFalse(published)
            assertTrue(discarded)
        }
    }

    @Test fun keepsCancellationEvenIfCleanupAlsoFails() = runBlocking {
        val interrupted = CancellationException("cancelled")
        val cleanup = IOException("offline during cleanup")
        val result = runCatching {
            publishVerifiedTransfer(expected = null, openSource = { throw interrupted },
                openTarget = { ByteArrayOutputStream() }, readTarget = { ByteArrayInputStream(byteArrayOf()) },
                publish = { fail("Cancelled transfer was published") }, discard = { throw cleanup })
        }
        assertSame(interrupted, result.exceptionOrNull())
        assertEquals(listOf(cleanup), interrupted.suppressed.toList())
    }
}
