# Application and system storage management
Use PackageManager with scoped package visibility for TV/mobile launchable applications; do not claim complete inventory. Open official application details and system storage settings for cache/data clearing, uninstall, disable and permission management where supported. Evaluate QUERY_ALL_PACKAGES only if core functionality and distribution policy justify it; usage access for StorageStatsManager is optional and explicit. No root, accessibility automation, hidden APIs, forced process killing or private cache bypass. Own cache cleanup must exclude active files; accessible temporary files, incomplete downloads, APK installers, empty folders and potential residues are review candidates, never automatically junk. Show actual bytes, scope, risk, consent and failures. Protect system files and personal data; verify deletion and distinguish cache from app data. APK installation via system consent only. Test visibility, unavailable settings, revoked access and system apps.

## System cache release (2026-12-18)
Source: https://developer.android.com/reference/android/os/storage/StorageManager and https://developer.android.com/training/data-storage/manage-all-files (checked 2026-12-18). "Free app caches (system)":
- On API 26+ it calls `StorageManager.allocateBytes(UUID_DEFAULT, getAllocatableBytes(UUID_DEFAULT))`, which makes Android delete clearable cached files of all apps. It needs no permission and creates no file.
- On API 30+, when all-files access is granted, it then launches `ACTION_CLEAR_APP_CACHE` with `startActivityForResult` so the user can confirm clearing apps' external cache folders.
- On API 24–25 it opens `ACTION_MANAGE_STORAGE` or the internal storage settings.
- The estimate shown is `getAllocatableBytes − StorageStatsManager.getFreeBytes`, and the result is the measured change in free bytes.
- Apps cannot read other apps' `Android/data` or private cache directories, even with all-files access.
Duplicate and temporary-file review of shared storage still requires all-files access, or an authorized folder for SAF. Physical validation is pending.
