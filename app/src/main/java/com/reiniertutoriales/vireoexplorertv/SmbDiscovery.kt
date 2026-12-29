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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** A discovered SMB host: an mDNS service ([info], with [address] once resolved) or a scanned LAN host. */
internal data class SmbService(val name: String, val info: NsdServiceInfo?, val address: String? = null) {
    /** Stays the same while the entry gains an address or a name, so the list keeps its focus. */
    val key: String get() = if (info != null || address == null) "mdns:$name" else address
}

private const val MDNS_SEARCH_MS = 15_000L
private const val MDNS_RESOLVE_MS = 5_000L

private fun hostLabel(name: String) = name.substringBefore('.').trim().lowercase()

/**
 * mDNS services first, then scanned hosts that no mDNS service already covers. Services with a known IPv4
 * address are matched by it; the others, by name.
 */
internal fun mergeSmbDiscoveries(mdns: List<SmbService>, lan: List<LanSmbHost>): List<SmbService> {
    val addresses = mdns.mapNotNullTo(HashSet()) { it.address }
    val names = mdns.filter { it.address?.contains('.') != true }.mapTo(HashSet()) { hostLabel(it.name) }
    return mdns + lan.filter { host -> host.address !in addresses && (host.name == null || hostLabel(host.name) !in names) }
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
    awaitClose { releaseQuietly { manager.stopServiceDiscovery(listener) } }
}

/** Servers found so far, scan progress in percent, and whether every search method failed. */
internal data class SmbSearch(val services: List<SmbService>, val percent: Int, val failed: Boolean = false)

/** mDNS finds Bonjour/Avahi servers; the subnet scan finds Windows, routers and NAS that stay silent. */
internal fun searchSmbServers(context: Context): Flow<SmbSearch> =
    searchSmbServers(discoverSmb(context), scanLanSmbHosts(context)) { resolveSmb(context, it) }

internal fun searchSmbServers(
    mdns: Flow<List<SmbService>>, lan: Flow<LanScan>, resolve: suspend (SmbService) -> String,
): Flow<SmbSearch> = channelFlow {
    val lock = Any()
    var advertised = emptyList<SmbService>()
    var scan = LanScan(emptyList(), 0, 0)
    val addresses = HashMap<String, String?>()
    var failures = 0
    fun publish(change: () -> Unit) = synchronized(lock) {
        change()
        val named = advertised.map { it.copy(address = addresses[it.name]) }
        val percent = if (scan.total == 0) 0 else scan.probed * 100 / scan.total
        trySend(SmbSearch(mergeSmbDiscoveries(named, scan.hosts), percent, failures == 2))
    }
    launch {
        try {
            withTimeoutOrNull(MDNS_SEARCH_MS) {
                mdns.collect { found ->
                    val new = synchronized(lock) { found.filter { it.name !in addresses }.onEach { addresses[it.name] = null } }
                    publish { advertised = found }
                    // The address shows in the list and tells this server apart from the scanned ones.
                    new.forEach { service ->
                        this@channelFlow.launch {
                            val address = try {
                                withTimeoutOrNull(MDNS_RESOLVE_MS) { resolve(service) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (address != null) publish { addresses[service.name] = address }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            publish { failures++ }
        }
    }
    launch {
        try {
            lan.collect { publish { scan = it } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            publish { failures++ }
        }
    }
}.conflate()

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
            if (finish(result)) releaseQuietly { unregister(this) }
        }
        override fun onServiceLost() {
            if (finish(Result.failure(IllegalStateException("Service lost")))) {
                releaseQuietly { unregister(this) }
            }
        }
        override fun onServiceInfoCallbackUnregistered() {
            // Android also calls this when the picker is dismissed without any selection.
            finish(Result.success(null))
        }
    }
    register(callback)
    continuation.invokeOnCancellation {
        if (finished.compareAndSet(false, true)) releaseQuietly { unregister(callback) }
    }
}

// Before API 34, NsdManager resolves one service at a time and rejects the others (FAILURE_ALREADY_ACTIVE).
private val resolveTurn = Mutex()

internal suspend fun resolveSmb(context: Context, service: SmbService): String =
    if (Build.VERSION.SDK_INT >= 34) resolveNow(context, service)
    else resolveTurn.withLock { resolveNow(context, service) }

@Suppress("DEPRECATION")
private suspend fun resolveNow(context: Context, service: SmbService): String =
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
                    releaseQuietly { manager.unregisterServiceInfoCallback(this) }
                    continuation.resumeWith(Result.success(host))
                }
            }
        }
        override fun onServiceLost() {
            if (finished.compareAndSet(false, true)) {
                continuation.resumeWith(Result.failure(IllegalStateException("Service lost")))
            }
            releaseQuietly { manager.unregisterServiceInfoCallback(this) }
        }
        override fun onServiceInfoCallbackUnregistered() {}
    }
    manager.registerServiceInfoCallback(info, Executor { it.run() }, callback)
    continuation.invokeOnCancellation { finished.set(true); releaseQuietly { manager.unregisterServiceInfoCallback(callback) } }
}
