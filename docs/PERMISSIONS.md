# Permissions and storage access

Verified against the app manifest and Android platform documentation on 2026-11-29.

| Manifest entry | Platform and purpose |
| --- | --- |
| `INTERNET` | SMB connections and streaming across APIs 24–37+. |
| `ACCESS_LOCAL_NETWORK` | API 37 and newer (`targetSdk = 37`). Requested for manual LAN access or broad discovery. SMB profiles saved via the system `NsdManager` picker (`_smb._tcp`) keep their per-service authorization: the app checks it before resolving, and if it is missing, reopens the picker filtered to the saved service. This flow never asks for broad LAN permission. Below API 37, LAN access is governed by `INTERNET`. |
| `ACCESS_NETWORK_STATE` | Normal install-time permission, all APIs. SMB discovery reads `ConnectivityManager.getActiveNetwork()` and its `LinkProperties` to probe TCP 445 on the TV's own IPv4 subnets (at most the own /20, starting with the own /24) and to name open hosts with a NetBIOS node status query (UDP 137), reverse DNS or an anonymous SMB handshake. Behind a VPN it reads the Wi-Fi or Ethernet network below it. Sockets follow the default route, like the SMB connection itself. The scan starts only from "Scan local network", behind the same `ACCESS_LOCAL_NETWORK` request on API 37+. |
| `MANAGE_EXTERNAL_STORAGE` | API 30 and newer. Optional direct access to shared internal storage and mounted USB. Other apps' private directories remain restricted. |
| `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE` | APIs 24–29: legacy runtime permissions for direct shared storage; legacy storage is requested for Android 10. `READ_EXTERNAL_STORAGE` extends to API 32 only so the Cleaner can read MediaStore for duplicate media. `WRITE_EXTERNAL_STORAGE` stays capped at 29. |
| `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO` | API 33 and newer. Requested in context from "Duplicate photos, videos and music". They let that screen compare indexed media without all-files access. Deletion on API 30+ uses `MediaStore.createDeleteRequest`, which shows the system consent dialog. |
| `READ_MEDIA_VISUAL_USER_SELECTED` | On Android 14 and newer, users can [choose specific photos and videos](https://developer.android.com/about/versions/14/changes/partial-photo-video-access) and change that selection from duplicate review. The app refreshes partial results on resume. A hidden item alone cannot confirm deletion. |
| `PACKAGE_USAGE_STATS` | Optional access granted in system settings for app usage and available storage statistics. |
| `REQUEST_INSTALL_PACKAGES` | Allows user-mediated APK installation. On API 26 and newer, Android separately checks whether this app may request installs from unknown sources. |
| `REQUEST_DELETE_PACKAGES` | Normal permission required on API 28+ to start the system uninstall confirmation (`ACTION_DELETE`) for a user app chosen in the cleaner. Android always asks the user; nothing is removed silently. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Added 2026-12-20. `TransferService` (type `dataSync`, which the [service-type guide](https://developer.android.com/develop/background-work/services/fgs/service-types#data-sync) lists for local file processing and import/export) runs only while a user-started copy, move, delete or ZIP job lasts longer than 1.5 s, and stops itself when none is active. No runtime prerequisite. It is started from the visible app, never from `BOOT_COMPLETED`; on Android 15+ `onTimeout` stops it. `POST_NOTIFICATIONS` is not requested: without it Android still runs the service and only hides its notification. Distribution through Google Play requires declaring this type in the Play Console. |
| `WAKE_LOCK` | Removed from the merged manifest. Foreground playback uses the window's screen-on behavior. |

Package visibility queries are scoped to TV and regular launchers. Android controls launch, uninstall, cache and data management through its system screens.

## Folder grants and direct access

The explorer derives access from Android grants and reports needs consent, granted, read only, unavailable settings, and revoked access. It refreshes the state when returning to the app.

- **Add folder** opens Android's Storage Access Framework directory selector. Persist only the granted read and write flags. Recheck them on resume and before mutations. A provider's flags determine whether a folder supports creation or an entry supports rename, moving, or deletion.
- Canceling the selector returns to the explorer. Some TV firmwares supply a picker stub that reports cancellation, while others lack a handler. The app reports both outcomes and shows an explicit action for direct access on the Files page.
- **Allow access** opens app-specific all-files settings, with the global settings screen as fallback. If both screens fail to open, a diagnostics dialog shows the optional ADB test command with a copy action. Authorized folders and SMB remain available. On Android 11 and newer, the picker cannot grant the primary shared-storage root, the `Download` directory or restricted app directories. A folder search keeps the original tree root in its path so valid grants survive resume and process recreation.
- Installing a local APK or opening a local document in another app uses a temporary read-only content URI. Direct-path files are staged in a dedicated private cache subdirectory with a total 1 GiB budget. Expired copies are purged on the next export and failed preparations are removed. Files already backed by SAF retain their original content URI.

The following ADB command is for independent testing on an isolated Android TV emulator or an authorized test device.

```sh
adb shell appops set --uid com.reiniertutoriales.vireoexplorertv MANAGE_EXTERNAL_STORAGE allow
```

Sources: [Android 11 storage changes](https://developer.android.com/about/versions/11/privacy/storage), [all-files access](https://developer.android.com/training/data-storage/manage-all-files), [SAF grants](https://developer.android.com/training/data-storage/shared/documents-files), [secure file sharing](https://developer.android.com/training/secure-file-sharing), [local network permissions](https://developer.android.com/privacy-and-security/local-network-permission).

## Optional USB host access

The USB host feature is optional. Direct reads require a device-specific Android USB grant. The app requests it on selection and checks the current device and grant again before each read session. Android releases this permission when the device disconnects. The reader never forces an interface away from the system. The Downloads destination uses MediaStore on API 29+ and the existing shared storage write permission on older systems.
