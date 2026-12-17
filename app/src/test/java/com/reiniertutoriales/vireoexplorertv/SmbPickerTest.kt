package com.reiniertutoriales.vireoexplorertv

import android.net.nsd.NsdManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SmbPickerTest {
    @Test fun systemDismissalCompletesWithoutSelectionOrSecondUnregister() = runBlocking {
        val result = withTimeout(1_000) {
            awaitSmbRoute(
                register = {
                    it.onServiceInfoCallbackUnregistered()
                    it.onServiceInfoCallbackUnregistered()
                },
                unregister = { error("The system already unregistered the callback") },
            )
        }
        assertNull(result)
    }

    @Test fun registrationFailureIsNotTreatedAsDismissal() = runBlocking {
        val failure = runCatching {
            awaitSmbRoute(
                register = {
                    it.onServiceInfoCallbackRegistrationFailed(4)
                    it.onServiceInfoCallbackUnregistered()
                },
                unregister = { error("Failed registration must not be unregistered") },
            )
        }.exceptionOrNull()
        assertEquals("SMB discovery failed: 4", failure?.message)
    }

    @Test fun callerCancellationUnregistersOnceAndIgnoresLateDismissal() = runBlocking {
        lateinit var registered: NsdManager.ServiceInfoCallback
        var unregisterCount = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitSmbRoute(
                register = { registered = it },
                unregister = {
                    assertSame(registered, it)
                    unregisterCount++
                    it.onServiceInfoCallbackUnregistered()
                },
            )
        }
        job.cancelAndJoin()
        registered.onServiceInfoCallbackUnregistered()
        assertEquals(1, unregisterCount)
    }

    @Test fun lostBackgroundServiceReleasesCallbackExactlyOnce() = runBlocking {
        var unregistered = 0
        lateinit var registered: NsdManager.ServiceInfoCallback
        val failure = runCatching {
            awaitSmbRoute(
                register = {
                    registered = it
                    it.onServiceLost()
                    it.onServiceLost()
                },
                unregister = {
                    assertSame(registered, it)
                    unregistered++
                    it.onServiceInfoCallbackUnregistered()
                },
                systemPicker = false,
            )
        }.exceptionOrNull()
        assertEquals("Service lost", failure?.message)
        assertEquals(1, unregistered)
    }
}
