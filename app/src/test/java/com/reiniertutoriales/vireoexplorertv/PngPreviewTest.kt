package com.reiniertutoriales.vireoexplorertv

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PngPreviewTest {
    @get:Rule val work = TemporaryFolder()
    private val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private val header = chunk("IHDR", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0))
    private val pixels = ByteArrayOutputStream().let { compressed ->
        DeflaterOutputStream(compressed).use { it.write(byteArrayOf(0, 12, 34, 56, -1)) }
        chunk("IDAT", compressed.toByteArray())
    }
    private val end = chunk("IEND", byteArrayOf())

    @Test fun omitsOnlyLargePrivateAncillaryDataFromPreview() {
        val unknown = chunk("vpAg", ByteArray(24))
        val androidPatch = chunk("npTc", ByteArray(24))
        val animation = chunk("fcTL", ByteArray(24))
        val color = chunk("iCCP", ByteArray(24))
        val original = signature + header + color + pixels + unknown + androidPatch + animation + end
        val input = work.newFile().apply { writeBytes(original) }
        val cache = work.newFolder()
        var preview: File? = null
        withPngPreview(input, cache, minChunkBytes = 16) {
            preview = it
            assertArrayEquals(signature + header + color + pixels + androidPatch + animation + end, it.readBytes())
        }
        assertFalse(requireNotNull(preview).exists())
        assertArrayEquals(original, input.readBytes())
    }

    @Test fun malformedOptionalChunkUsesOriginalWithoutLeakingPreview() {
        val corrupt = chunk("vpAg", ByteArray(24)).apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        val original = signature + header + pixels + corrupt + end
        val input = work.newFile().apply { writeBytes(original) }
        val cache = work.newFolder()
        withPngPreview(input, cache, minChunkBytes = 16) { assertEquals(input, it) }
        assertEquals(0, cache.listFiles()!!.size)
        assertArrayEquals(original, input.readBytes())
    }

    @Test fun ordinaryPngAndTruncatedContainerKeepTheOriginalRoute() {
        val cache = work.newFolder()
        val privateBeforePixels = chunk("vpAg", ByteArray(24))
        for (bytes in listOf(signature + header + privateBeforePixels + pixels + end,
                             signature + header + pixels + privateBeforePixels + pixels + end,
                             signature + header + pixels + chunk("vpAg", ByteArray(24)) + end.copyOf(7))) {
            val input = work.newFile().apply { writeBytes(bytes) }
            withPngPreview(input, cache, minChunkBytes = 16) { assertEquals(input, it) }
        }
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun decoderFailureStillRemovesTemporaryPreview() {
        val input = work.newFile().apply {
            writeBytes(signature + header + pixels + chunk("vpAg", ByteArray(24)) + end)
        }
        val cache = work.newFolder()
        val failure = IllegalStateException("decoder test")
        val actual = org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            withPngPreview(input, cache, minChunkBytes = 16) { throw failure }
        }
        assertEquals(failure, actual)
        assertEquals(0, cache.listFiles()!!.size)
    }

    private fun chunk(name: String, payload: ByteArray): ByteArray {
        val type = name.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(type); update(payload) }
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use {
            it.writeInt(payload.size)
            it.write(type)
            it.write(payload)
            it.writeInt(crc.value.toInt())
        }
        return raw.toByteArray()
    }
}
