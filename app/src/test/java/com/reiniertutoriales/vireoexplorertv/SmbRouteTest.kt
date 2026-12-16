package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.*
import org.junit.Test

class SmbRouteTest {
    @Test fun keepsTheAdvertisedPortWithIpv6AndDoesNotChangeDefaultUri() {
        assertEquals("[fd00::10]:1445", formatSmbUriAuthority("fd00::10", 1445))
        assertEquals("nas.local", formatSmbUriAuthority("nas.local", 445))
        assertEquals("192.168.10.2:1445", formatSmbUriAuthority("192.168.10.2", 1445))
    }
    @Test fun keepsBackwardCompatibleProfileIdentityAndSeparatesPorts() {
        assertEquals("nas.local/media@user", smbProfileId("NAS.local", "Media", "User", 445))
        assertNotEquals(smbProfileId("nas.local", "Media", "User", 445),
            smbProfileId("nas.local", "Media", "User", 1445))
    }
}
