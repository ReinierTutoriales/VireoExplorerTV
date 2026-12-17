package com.reiniertutoriales.vireoexplorertv

import android.net.nsd.NsdManager
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@RequiresApi(37)
class SmbPickerTest {
    @Test fun systemDismissalCompletesWithoutSelectionOrSecondUnregister() = runBlocking {
        val result = withTimeout(1_000) {
            awaitSmbPicker(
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
            awaitSmbPicker(
                register = {
                    it.onServiceInfoCallbackRegistrationFailed(4)
                    it.onServiceInfoCallbackUnregistered()
                },
                unregister = { error("Failed registration must not be unregistered") },
            )
        }.exceptionOrNull()
        assertEquals("Picker failed: 4", failure?.message)
    }

    @Test fun callerCancellationUnregistersOnceAndIgnoresLateDismissal() = runBlocking {
        lateinit var registered: NsdManager.ServiceInfoCallback
        var unregisterCount = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitSmbPicker(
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
}
