package com.reiniertutoriales.vireoexplorertv

import com.hierynomus.asn1.ASN1ParseException
import com.hierynomus.protocol.commons.buffer.Buffer
import com.hierynomus.protocol.commons.buffer.Endian
import com.hierynomus.spnego.NegTokenTarg
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger

/** Covers the asn-one version that the application raises above the one smbj asks for. */
class SmbLoginReplyTest {
    @Test
    fun loginReplySurvivesARoundTrip() {
        val challenge = ByteArray(600) { it.toByte() }
        val buffer = Buffer.PlainBuffer(Endian.LE)
        NegTokenTarg().apply {
            setNegotiationResult(BigInteger.ONE)
            setResponseToken(challenge)
        }.write(buffer)
        assertArrayEquals(challenge, NegTokenTarg().read(buffer.compactData).responseToken)
    }

    @Test
    fun oversizedLengthIsRejectedWithoutExhaustingMemory() {
        // Tag A1 declaring 2 GB with a single byte behind it; asn-one 0.6.0 threw OutOfMemoryError.
        val reply = byteArrayOf(0xA1.toByte(), 0x84.toByte(), 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x30)
        assertThrows(ASN1ParseException::class.java) { NegTokenTarg().read(reply) }
    }
}
