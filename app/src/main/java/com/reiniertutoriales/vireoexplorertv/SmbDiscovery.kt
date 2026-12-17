package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.DiscoveryRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.Inet4Address
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

internal data class SmbService(val name: String, val info: NsdServiceInfo)
internal data class PickedSmbService(val host: String, val port: Int, val network: android.net.Network)

internal fun hasLocalNetworkAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 37) {
        ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_LOCAL_NETWORK
        ) == PackageManager.PERMISSION_GRANTED
    } else true

internal fun discoverSmb(context: Context) = callbackFlow<List<SmbService>> {
    val manager = context.getSystemService(NsdManager::class.java)
    val services = linkedMapOf<String, SmbService>()
    val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) { close() }
        override fun onStartDiscoveryFailed(type: String, error: Int) { close(IllegalStateException("Discovery failed: $error")) }
        override fun onStopDiscoveryFailed(type: String, error: Int) { close() }
        override fun onServiceFound(info: NsdServiceInfo) {
            synchronized(services) {
                if (services.size < 100) services[info.serviceName] = SmbService(info.serviceName, info)
                trySend(services.values.toList())
            }
        }
        override fun onServiceLost(info: NsdServiceInfo) {
            synchronized(services) { services.remove(info.serviceName); trySend(services.values.toList()) }
        }
    }
    manager.discoverServices("_smb._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
    awaitClose { runCatching { manager.stopServiceDiscovery(listener) } }
}

@RequiresApi(37)
internal suspend fun pickSmbServerViaSystem(context: Context): PickedSmbService? {
    val manager = context.getSystemService(NsdManager::class.java)
    val request = DiscoveryRequest.Builder("_smb._tcp")
        .setFlags(DiscoveryRequest.FLAG_SHOW_PICKER)
        .build()
    return awaitSmbPicker(
        register = { manager.registerServiceInfoCallback(request, Executor { it.run() }, it) },
        unregister = manager::unregisterServiceInfoCallback,
    )
}

@RequiresApi(37)
internal suspend fun awaitSmbPicker(
    register: (NsdManager.ServiceInfoCallback) -> Unit,
    unregister: (NsdManager.ServiceInfoCallback) -> Unit,
): PickedSmbService? = suspendCancellableCoroutine { continuation ->
    val finished = AtomicBoolean(false)
    fun finish(result: Result<PickedSmbService?>): Boolean {
        if (!finished.compareAndSet(false, true)) return false
        continuation.resumeWith(result)
        return true
    }
    val callback = object : NsdManager.ServiceInfoCallback {
        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
            finish(Result.failure(IllegalStateException("Picker failed: $errorCode")))
        }
        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
            val host = serviceInfo.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                ?: serviceInfo.hostAddresses.firstOrNull()?.hostAddress
            val network = serviceInfo.network
            val port = serviceInfo.port
            val result = if (host != null && network != null && port in 1..65535) {
                Result.success(PickedSmbService(host, port, network))
            } else {
                Result.failure(IllegalStateException("Picker returned an incomplete SMB endpoint"))
            }
            // FLAG_SHOW_PICKER unregisters the callback itself after delivering the selected service.
            finish(result)
        }
        override fun onServiceLost() {
            if (finish(Result.failure(IllegalStateException("Service lost")))) {
                runCatching { unregister(this) }
            }
        }
        override fun onServiceInfoCallbackUnregistered() {
            // Android also calls this when the picker is dismissed without any selection.
            finish(Result.success(null))
        }
    }
    register(callback)
    continuation.invokeOnCancellation {
        if (finished.compareAndSet(false, true)) runCatching { unregister(callback) }
    }
}

@Suppress("DEPRECATION")
internal suspend fun resolveSmb(context: Context, service: SmbService): String =
    suspendCancellableCoroutine { continuation ->
        val manager = context.getSystemService(NsdManager::class.java)
        val info = service.info
        if (Build.VERSION.SDK_INT >= 34) {
            resolveModern(manager, info, continuation)
            return@suspendCancellableCoroutine
        }
        manager.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(IllegalStateException("Resolve failed: $error")))
            }
            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = info.host?.hostAddress
                if (continuation.isActive) continuation.resumeWith(
                    if (host != null && info.port == 445) Result.success(host)
                    else Result.failure(IllegalStateException("Unsupported SMB endpoint"))
                )
            }
        })
    }

@RequiresApi(34)
private fun resolveModern(manager: NsdManager, info: NsdServiceInfo, continuation: CancellableContinuation<String>) {
    val finished = AtomicBoolean(false)
    val callback = object : NsdManager.ServiceInfoCallback {
        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
            if (finished.compareAndSet(false, true)) {
                continuation.resumeWith(Result.failure(IllegalStateException("Resolution registration failed: $errorCode")))
            }
        }
        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
            val host = serviceInfo.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                ?: serviceInfo.hostAddresses.firstOrNull()?.hostAddress
            if (host != null && serviceInfo.port == 445) {
                if (finished.compareAndSet(false, true)) {
                    runCatching { manager.unregisterServiceInfoCallback(this) }
                    continuation.resumeWith(Result.success(host))
                }
            }
        }
        override fun onServiceLost() {
            if (finished.compareAndSet(false, true)) {
                continuation.resumeWith(Result.failure(IllegalStateException("Service lost")))
            }
            runCatching { manager.unregisterServiceInfoCallback(this) }
        }
        override fun onServiceInfoCallbackUnregistered() {}
    }
    manager.registerServiceInfoCallback(info, Executor { it.run() }, callback)
    continuation.invokeOnCancellation { finished.set(true); runCatching { manager.unregisterServiceInfoCallback(callback) } }
}
