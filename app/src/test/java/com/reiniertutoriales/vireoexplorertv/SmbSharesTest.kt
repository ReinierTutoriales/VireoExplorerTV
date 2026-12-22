package com.reiniertutoriales.vireoexplorertv

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2MessageCommandCode
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import com.rapid7.client.dcerpc.mssrvs.dto.NetShareInfo1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SmbSharesTest {
    @Test fun keepsOnlyFoldersAPersonWouldBrowse() {
        val special = 0x80000000.toInt()
        val shares = listOf(
            NetShareInfo1("videos", 0, ""), NetShareInfo1("Música", 0, null),
            NetShareInfo1("Temporal", 0x40000000, ""),
            NetShareInfo1("C$", special, "Default share"), NetShareInfo1("Oculta$", 0, ""),
            NetShareInfo1("IPC$", special or 3, ""), NetShareInfo1("Impresora", 1, ""),
            NetShareInfo1("a/b", 0, ""), NetShareInfo1(null, 0, ""),
        )
        assertEquals(listOf("Música", "Temporal", "videos"), browsableShares(shares))
    }

    @Test fun recognisesRejectedCredentials() {
        fun api(status: NtStatus) = SMBApiException(status.value, SMB2MessageCommandCode.SMB2_SESSION_SETUP, "", null)
        assertEquals(R.string.smb_logon_failed, smbLogonMessage(IOException(api(NtStatus.STATUS_LOGON_FAILURE))))
        assertEquals(R.string.smb_guest_only, smbLogonMessage(SMB2GuestSigningRequiredException()))
        assertEquals(R.string.smb_password_required, smbLogonMessage(SmbPasswordRequiredException(api(NtStatus.STATUS_LOGON_FAILURE))))
        assertNull(smbLogonMessage(api(NtStatus.STATUS_ACCESS_DENIED)))
        assertNull(smbLogonMessage(IOException("timeout")))
    }

    @Test fun onlyALogonWithPasswordMustBeSigned() {
        assertFalse(isGuestLogon("vireo", "clave".toCharArray()))
        assertTrue(isGuestLogon("vireo", CharArray(0)))
        assertTrue(isGuestLogon("", CharArray(0)))
        assertTrue(isGuestLogon(" ", "clave".toCharArray()))
    }
}
