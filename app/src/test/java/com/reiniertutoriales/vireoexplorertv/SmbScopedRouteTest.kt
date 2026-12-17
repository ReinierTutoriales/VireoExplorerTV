package com.reiniertutoriales.vireoexplorertv

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmbScopedRouteTest {
    private val identity = SmbServiceIdentity("Salon", "_smb._tcp.")

    @Test fun existingGrantResolvesWithoutPicker() = runBlocking {
        val route = findScopedSmbService(identity, { assertEquals(identity, it); true },
            { assertEquals(identity, it); "fresh route" }, { error("Grant already exists") })
        assertEquals("fresh route", route)
    }

    @Test fun revokedGrantFiltersPickerAndCancellationDoesNotResolve() = runBlocking {
        val route = findScopedSmbService<String>(identity, { false }, { error("No grant") },
            { assertEquals(identity, it); null })
        assertNull(route)
    }

    @Test fun unavailableGrantedServiceDoesNotPromptOrFallBack() = runBlocking {
        val route = findScopedSmbService<String>(identity, { true }, { null },
            { error("No change to permission") })
        assertNull(route)
    }

    @Test fun onlySameServiceAndSocketCanReuseCredentials() {
        assertTrue(canReuseScopedSmbCredentials(identity, "192.0.2.4", 445,
            SmbServiceIdentity("Salon", "_smb._tcp"), "192.0.2.4", 445))
        assertFalse(canReuseScopedSmbCredentials(identity, "192.0.2.4", 445,
            identity, "192.0.2.8", 445))
        assertFalse(canReuseScopedSmbCredentials(identity, "192.0.2.4", 445,
            identity, "192.0.2.4", 1445))
        assertFalse(canReuseScopedSmbCredentials(identity, "192.0.2.4", 445,
            SmbServiceIdentity("Otro", "_smb._tcp."), "192.0.2.4", 445))
    }
}
