package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.DiscoveryRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.PatternMatcher
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.net.Inet4Address
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** A discovered SMB host: an mDNS service to resolve ([info]) or a scanned LAN host with a known [address]. */
internal data class SmbService(val name: String, val info: NsdServiceInfo?, val address: String? = null)
private fun hostLabel(name: String) = name.substringBefore('.').trim().lowercase()

/** mDNS services first, then scanned hosts whose name or address no mDNS service already covers. */
internal fun mergeSmbDiscoveries(mdns: List<SmbService>, lan: List<LanSmbHost>): List<SmbService> {
    val advertised = mdns.mapTo(HashSet()) { hostLabel(it.name) }
    return mdns + lan.filter { host -> host.name == null || hostLabel(host.name) !in advertised }
        .map { host -> SmbService(host.name ?: host.address, null, host.address) }
}

internal data class PickedSmbService(
    val host: String, val port: Int, val network: android.net.Network, val service: SmbServiceIdentity,
)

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
internal suspend fun pickSmbServerViaSystem(
    context: Context, known: SmbServiceIdentity? = null,
): PickedSmbService? {
    val manager = context.getSystemService(NsdManager::class.java)
    val request = DiscoveryRequest.Builder(SMB_SERVICE_TYPE)
        .setFlags(DiscoveryRequest.FLAG_SHOW_PICKER)
        .apply {
            if (known != null) {
                setServiceNameFilter(PatternMatcher(known.name, PatternMatcher.PATTERN_LITERAL))
            }
        }
        .build()
    return awaitSmbRoute(
        register = { manager.registerServiceInfoCallback(request, Executor { it.run() }, it) },
        unregister = manager::unregisterServiceInfoCallback,
    )
}

@RequiresApi(37)
internal suspend fun reopenScopedSmb(context: Context, service: SmbServiceIdentity): PickedSmbService? {
    val manager = context.getSystemService(NsdManager::class.java)
    val executor = Executor { it.run() }
    val endpoint = findScopedSmbService(
        identity = service,
        hasGrant = { known ->
            withTimeout(5_000) {
                suspendCancellableCoroutine { continuation ->
                    manager.checkPermissionForService(known.name, SMB_SERVICE_TYPE, executor) { result ->
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.success(result == NsdManager.SERVICE_PERMISSION_GRANTED))
                        }
                    }
                }
            }
        },
        resolve = { known ->
            withTimeout(10_000) {
                val request = NsdServiceInfo().apply {
                    serviceName = known.name
                    serviceType = SMB_SERVICE_TYPE
                }
                awaitSmbRoute(
                    register = { manager.registerServiceInfoCallback(request, executor, it) },
                    unregister = manager::unregisterServiceInfoCallback,
                )
            }
        },
        pick = { known -> withTimeout(120_000) { pickSmbServerViaSystem(context, known) } },
    )
    check(endpoint == null || service.matches(endpoint.service)) { "Unexpected SMB service" }
    return endpoint
}

@RequiresApi(37)
internal suspend fun awaitSmbRoute(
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
            finish(Result.failure(IllegalStateException("SMB discovery failed: $errorCode")))
        }
        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
            val host = serviceInfo.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                ?: serviceInfo.hostAddresses.firstOrNull()?.hostAddress
            val network = serviceInfo.network
            val port = serviceInfo.port
            val result = runCatching {
                check(host != null && network != null && port in 1..65535) { "Incomplete SMB endpoint" }
                PickedSmbService(host, port, network,
                    SmbServiceIdentity(serviceInfo.serviceName, checkNotNull(serviceInfo.serviceType)))
            }
            // onServiceUpdated repeats "until NsdManager.unregisterServiceInfoCallback is called".
            // Automatic removal after a picker selection appears only in sample comments, and
            // unregistering again is documented as safe on SDK extension 22+.
            if (finish(result)) runCatching { unregister(this) }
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
        val info = checkNotNull(service.info) { "Service has no mDNS record" }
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
