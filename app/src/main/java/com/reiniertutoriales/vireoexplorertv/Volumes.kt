package com.reiniertutoriales.vireoexplorertv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbDevice
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.io.File

internal data class VolumeInfo(
    val label: String,
    val state: String,
    val removable: Boolean,
    val volume: StorageVolume,
    val directory: File?,
    val readable: Boolean,
    val key: String,
    val capacity: VolumeCapacity?
) {
    val isMounted: Boolean
        get() = isMountedState(state)
    val location get() = UsbLocation(volume.uuid, directory?.absolutePath)
    val readOnly get() = state == Environment.MEDIA_MOUNTED_READ_ONLY
    val directUri: Uri?
        get() = directory?.takeIf { isMounted && readable }?.let { Uri.fromFile(it) }
}

internal fun hasDirectStorageAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

internal fun hasDirectStorageWriteAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

internal fun primaryDirectStorageDir(): File? {
    val dir = Environment.getExternalStorageDirectory()
    return dir?.takeIf { it.exists() }
}

internal data class VolumeSnapshot(
    val volumes: List<VolumeInfo>,
    val devices: List<UsbDevice>,
    val recent: List<RecentDrive>,
    val failed: Boolean
)

private fun usbStorage(context: Context): List<UsbDevice> {
    val usb = context.getSystemService(UsbManager::class.java) ?: return emptyList()
    return usb.deviceList.values.filter { device ->
        device.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE ||
            (0 until device.interfaceCount).any {
                device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE
            }
    }
}

private fun resolveVolumeDirectory(
    context: Context, manager: StorageManager, volume: StorageVolume, legacyDirs: Lazy<List<File>>
): File? {
    if (Build.VERSION.SDK_INT >= 30) return volume.directory
    if (volume.isPrimary) return Environment.getExternalStorageDirectory()
    // API 24–29 has no StorageVolume.directory. Check the volume owning each system path.
    for (files in legacyDirs.value) {
        if (manager.getStorageVolume(files) != volume) continue
        val root = legacyVolumeRoot(files, context.packageName) ?: continue
        if (manager.getStorageVolume(root) == volume) return root
    }
    // Transient USB media may be omitted from getExternalFilesDirs.
    val uuid = volume.uuid?.takeIf { it.isNotBlank() && '/' !in it && it != "." && it != ".." } ?: return null
    val candidate = File("/storage", uuid)
    return candidate.takeIf { it.isDirectory && manager.getStorageVolume(it) == volume }
}

internal data class VolumeCapacity(val available: Long, val total: Long)

private fun volumeCapacity(root: File): VolumeCapacity? = try {
    val stats = StatFs(root.absolutePath)
    VolumeCapacity(stats.availableBytes, stats.totalBytes).takeIf { it.total > 0L && it.available >= 0L }
} catch (_: RuntimeException) {
    // Capacity can be unavailable even when a provider can open the drive.
    null
}

private fun readVolumes(context: Context, manager: StorageManager): List<VolumeInfo> {
    val detected = manager.storageVolumes.toMutableList()
    if (Build.VERSION.SDK_INT >= 29) {
        // MediaStore can already see a newly mounted disk while the initial list is stale.
        val names = try { MediaStore.getExternalVolumeNames(context) } catch (_: RuntimeException) { emptySet() }
        for (name in names) {
            if (name == MediaStore.VOLUME_EXTERNAL_PRIMARY ||
                detected.any { it.uuid.equals(name, true) && isMountedState(it.state) }) continue
            val extra = try {
                manager.getStorageVolume(MediaStore.Files.getContentUri(name))
            } catch (_: RuntimeException) { continue }
            if (!isMountedState(extra.state)) continue
            detected.removeAll { it == extra }
            detected.add(extra)
        }
    }
    val canRead = hasDirectStorageAccess(context)
    val legacyDirs = lazy(LazyThreadSafetyMode.NONE) {
        try { context.getExternalFilesDirs(null).filterNotNull() } catch (_: RuntimeException) { emptyList() }
    }
    val occurrences = mutableMapOf<String, Int>()
    return detected.map { volume ->
        val directory = if (isMountedState(volume.state)) {
            try { resolveVolumeDirectory(context, manager, volume, legacyDirs) } catch (_: RuntimeException) { null }
        } else null
        val label = try { volume.getDescription(context) } catch (_: RuntimeException) { null }
        val description = label?.takeIf { it.isNotBlank() } ?: volume.uuid ?:
            context.getString(if (volume.isPrimary) R.string.explorer_internal else R.string.explorer_usb)
        val id = directory?.absolutePath ?: volume.uuid ?: description
        val ordinal = occurrences.getOrDefault(id, 0)
        occurrences[id] = ordinal + 1
        val portable = isPortableVolume(volume.isPrimary, volume.isRemovable, volume.isEmulated)
        VolumeInfo(
            capacity = if (portable && directory != null) volumeCapacity(directory) else null,
            key = "vol:$ordinal:$id",
            label = description,
            state = volume.state,
            removable = portable,
            volume = volume,
            directory = directory,
            readable = canRead && directory != null && directory.isDirectory && directory.canRead()
        )
    }
}

internal fun isPendingPartition(state: String): Boolean = state == Environment.MEDIA_CHECKING ||
    state == Environment.MEDIA_UNMOUNTABLE || state == Environment.MEDIA_NOFS || state == Environment.MEDIA_UNMOUNTED

internal fun isMountedState(state: String): Boolean =
    state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY

internal fun observeVolumes(context: Context): Flow<VolumeSnapshot> {
    val manager = context.getSystemService(StorageManager::class.java)
    return callbackFlow<Unit> {
        val notify = { trySend(Unit); Unit }
        // Keep broadcasts active on newer TVs too. USB attachment precedes filesystem mounting.
        val listeners = mutableListOf<() -> Unit>()
        fun listen(register: () -> (() -> Unit)) {
            try { listeners.add(register()) } catch (_: RuntimeException) {
                // Other listeners, resume and explicit refresh still work on restricted firmware.
            }
        }
        if (Build.VERSION.SDK_INT >= 30 && manager != null) {
            listen { registerVolumeCallback(context, manager, notify) }
        }
        listen { registerVolumeReceiver(context, notify) }
        listen {
            registerReceiver(context, IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }, notify)
        }
        notify()
        awaitClose { listeners.forEach { unregister -> releaseQuietly { unregister() } } }
    }.conflate().map {
        val devices = try { usbStorage(context) } catch (_: RuntimeException) { emptyList() }
        try {
            val current = readVolumes(context, checkNotNull(manager))
            val recent = if (Build.VERSION.SDK_INT >= 30) {
                try {
                    manager.recentStorageVolumes.mapNotNull { volume ->
                        val uuid = volume.uuid ?: return@mapNotNull null
                        if (!isPortableVolume(volume.isPrimary, volume.isRemovable, volume.isEmulated)) null
                        else RecentDrive(uuid, volume.getDescription(context))
                    }
                } catch (_: RuntimeException) { emptyList() }
            } else emptyList()
            VolumeSnapshot(current, devices, disconnectedDrives(recent, current.mapNotNull { it.volume.uuid }), false)
        } catch (_: RuntimeException) {
            VolumeSnapshot(emptyList(), devices, emptyList(), true)
        }
    }.flowOn(Dispatchers.IO)
}

@RequiresApi(30)
private fun registerVolumeCallback(context: Context, manager: StorageManager, notify: () -> Unit): () -> Unit {
    val callback = object : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) { notify() }
    }
    manager.registerStorageVolumeCallback(context.mainExecutor, callback)
    return { manager.unregisterStorageVolumeCallback(callback) }
}

private fun registerVolumeReceiver(context: Context, notify: () -> Unit): () -> Unit {
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_MEDIA_CHECKING)
        addAction(Intent.ACTION_MEDIA_UNMOUNTABLE)
        addAction(Intent.ACTION_MEDIA_NOFS)
        addAction(Intent.ACTION_MEDIA_MOUNTED)
        addAction(Intent.ACTION_MEDIA_UNMOUNTED)
        addAction(Intent.ACTION_MEDIA_REMOVED)
        addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
        addAction(Intent.ACTION_MEDIA_EJECT)
        addDataScheme("file")
    }
    return registerReceiver(context, filter, notify)
}

private fun registerReceiver(context: Context, filter: IntentFilter, notify: () -> Unit): () -> Unit {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { notify() }
    }
    // Protected system broadcasts can originate in privileged processes. Never trust their payload.
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    return { context.unregisterReceiver(receiver) }
}
