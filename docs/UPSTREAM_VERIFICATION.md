# Upstream verification
2026-11-24: Android official reference confirms PACKAGE_USAGE_STATS can be user-granted through Settings and StorageStatsManager queries belong on worker threads: https://developer.android.com/reference/android/app/usage/StorageStatsManager and https://developer.android.com/reference/android/Manifest.permission . This supports the narrow manifest lint exception, not a privileged grant. Jetpack stable index observed Media3 1.11.1 and TV Material 1.1.0: https://developer.android.com/jetpack/androidx/versions/stable-channel . Remaining catalog and toolchain versions need individual release/artifact verification; no version changed in this documentation batch.

Current catalog snapshot:
```toml
[versions]
agp = "9.5.2"
kotlin = "2.4.21"
compose = "1.13.0"
tv = "1.1.0"
activity = "1.13.0"
coroutines = "1.11.0"
media3 = "1.11.1"
[libraries]
media3-exoplayer = { module = "androidx.media3:media3-exoplayer", version.ref = "media3" }
media3-ui = { module = "androidx.media3:media3-ui", version.ref = "media3" }
media3-session = { module = "androidx.media3:media3-session", version.ref = "media3" }
tv-material = { module = "androidx.tv:tv-material", version.ref = "tv" }
compose-foundation = { module = "androidx.compose.foundation:foundation", version.ref = "compose" }
activity-compose = { module = "androidx.activity:activity-compose", version.ref = "activity" }
coroutines = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-android", version.ref = "coroutines" }
[plugins]
android = { id = "com.android.application", version.ref = "agp" }
compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }

```

## Mandatory upstream-first verification (2026-11-24)
Before each implementation batch, verify current official Android platform behavior changes, API contract, permissions, target/min/compile SDK and actual SDK package availability. Check every direct dependency and tool against its official release notes and published artifact metadata; use newest compatible stable release, never assume a version copied from another repository is current. Record date, URL, installed and candidate versions, compatibility and exceptions. Check Kotlin/AGP/Gradle/JDK matrix, Compose alignment, Media3 and TV releases, transitive conflicts, license/security and native ABI/page size. No speculative upgrades, dynamic version selectors or unnecessary libraries. Run focused tests, build, lint and release checks before declaring completion; inspect actual CI logs and fix root causes. Suppress lint only locally with documented API justification and regression coverage; never globally silence errors. Optimize from measured evidence, remove replaced code and avoid unused scaffolding. If upstream or runtime verification is unavailable, disclose and leave status unverified. Official entry points: https://developer.android.com/latest-updates ; https://developer.android.com/jetpack/androidx/versions ; https://developer.android.com/jetpack/androidx/versions/stable-channel ; https://developer.android.com/build/releases/gradle-plugin ; https://developer.android.com/reference ; https://developer.android.com/training/tv ; https://developer.android.com/media/media3 ; https://kotlinlang.org/docs/releases.html ; https://docs.gradle.org/current/userguide/compatibility.html .

2026-11-24: official Lifecycle release page https://developer.android.com/jetpack/androidx/releases/lifecycle identifies 2.11.1 stable (Nov 18); 2.12 alpha not selected. https://developer.android.com/topic/libraries/architecture/lifecycle recommends LifecycleEventEffect for one-shot lifecycle events and collectAsStateWithLifecycle for Flow. MainActivity adopts both, volume receiver collection follows STARTED lifecycle, explicit runtime-compose and savedstate dependencies aligned. Artifact resolution and compatibility pending CI. Previous CI 45450567854 passed.

2026-11-24 TV audit: existing catalog kept. The Android SDK manager installed platform 37.2 and Build Tools 36.0.0. Debug and Release resolved the existing dependency graph. Official references include the [AndroidX release table](https://developer.android.com/jetpack/androidx/versions), [AGP compatibility and releases](https://developer.android.com/build/releases/agp-9-5-0-release-notes), [Kotlin release history](https://kotlinlang.org/docs/releases.html), [coroutines 1.11.0](https://github.com/Kotlin/kotlinx.coroutines/releases/tag/1.11.0), and [SMBJ 0.15.0](https://github.com/hierynomus/smbj/releases/tag/v0.15.0). Validation used the repository's Gradle 9.9.1 and JDK 25. [Gradle 9.9.2](https://docs.gradle.org/9.9.2/release-notes.html) is available upstream. The [Kotlin compatibility table](https://kotlinlang.org/docs/gradle-configure-project.html) lists full compatibility for Kotlin 2.4.21 through Gradle 9.7.0 and AGP 9.3.1. Retain the tested set for this audit pending a build and TV run with a new combination. Local resolution and compilation establish the result for the tested toolchain.

Android TV interaction references: [D-pad and Back](https://developer.android.com/training/tv/get-started/navigation), [Compose focus](https://developer.android.com/develop/ui/compose/touch-input/focus), and [Media3 on TV](https://developer.android.com/media/media3/ui/androidtv). The app targets API 36. [Android 17 LAN permission](https://developer.android.com/privacy-and-security/local-network-permission) applies to apps targeting API 37 or higher. The app uses foreground-only playback without ExoPlayer [wake mode](https://developer.android.com/reference/androidx/media3/exoplayer/ExoPlayer#setWakeMode(int)).

2026-11-24 optimization pass: verified `androidx.exifinterface:exifinterface:1.4.2` stable against official AndroidX ExifInterface release notes (https://developer.android.com/jetpack/androidx/releases/exifinterface) and added it to the version catalog along with `junit:junit:4.13.2`. Migrated Compose text inputs in TV dialogs to state-based `BasicTextField(state)` and `BasicSecureTextField(state)` from `androidx.compose.foundation:foundation:1.13.0` (https://developer.android.com/develop/ui/compose/text/migrate-state-based). Replaced `@TargetApi(34)` with `@RequiresApi(34)` in `SmbDiscovery.kt`.

## 2026-11-29 Android 17 (`targetSdk = 37`), Baseline Profile, and Stable Catalog Verification

Verified directly against Google Maven (`dl.google.com/dl/android/maven2/`), Maven Central metadata, Android SDK `platforms;android-37.2` (`android.jar` inspected via `javap`), and Gradle release distribution index on `2026-11-29`:

| Artifact / Platform | Installed / Selected | Latest Upstream Stable | Notes & Official Sources |
| --- | --- | --- | --- |
| `compileSdk` / `targetSdk` | `37.2` / `37` | `platforms;android-37.2`, `build-tools;37.0.0` | Upgraded `targetSdk` from `36` to `37` (Android 17). Verified `Manifest.permission.ACCESS_LOCAL_NETWORK` and `NsdManager` `DiscoveryRequest.FLAG_SHOW_PICKER` (`@RequiresApi(37)`): https://developer.android.com/privacy-and-security/local-network-permission |
| Gradle | `9.9.4` | `9.9.4` (2026-12-10) | Updated from `9.9.3` (2026-12-23): stable per https://services.gradle.org/versions/all ; release notes https://docs.gradle.org/9.9.4/release-notes.html not reachable from the audit environment; compilation, unit tests and lint verified locally with AGP 9.5.3 |
| Android Gradle Plugin | `9.5.3` | `9.5.3` | `9.6.0-alpha07` excluded per stable-only policy: https://developer.android.com/build/releases/gradle-plugin |
| Kotlin / Coroutines | `2.4.21` / `1.11.0` | `2.4.21` / `1.11.0` | Latest stable: https://kotlinlang.org/docs/releases.html |
| Compose Foundation | `1.13.0` | `1.13.0` | `1.14.0-alpha01` excluded: https://developer.android.com/jetpack/androidx/releases/compose-foundation |
| AndroidX TV Material | `1.1.0` | `1.1.0` | Latest stable (`tv-foundation` deprecated in favor of Compose Foundation + `tv-material`): https://developer.android.com/jetpack/androidx/releases/tv |
| Media3 (`exoplayer`, `ui`, `session`) | `1.11.1` | `1.11.1` | `1.12.0-rc01` excluded per stable-only policy: https://developer.android.com/jetpack/androidx/releases/media3 |
| Core / Activity / Lifecycle | `1.19.1` / `1.13.0` / `2.11.1` | `1.19.1` / `1.13.0` / `2.11.1` | Latest stable releases on Google Maven |
| DataStore / ExifInterface | `1.3.0` / `1.4.2` | `1.3.0` / `1.4.2` | Latest stable releases on Google Maven |
| ProfileInstaller | `1.4.1` | `1.4.1` | Added `androidx.profileinstaller:profileinstaller:1.4.1` with `app/src/main/baseline-prof.txt` for AOT compilation of startup/TV focus classes: https://developer.android.com/jetpack/androidx/releases/profileinstaller |
| SMBJ | `0.15.0` | `0.15.0` | Audited runtime transitives (`asn-one 0.6.0`, `mbassy 1.3.0`, `bcprov-jdk18on 1.78.1`, `slf4j-api 1.7.36`) recorded in `NOTICE.md`: https://github.com/hierynomus/smbj |

2026-12-16: en [Google Maven](https://dl.google.com/dl/android/maven2/) se verificaron Core 1.20.0 y Foundation 1.13.1 como publicaciones estables. Ambos AAR requieren minSdk 24 y AGP 9.1 como mínimo; sus mínimos de compilación son 37 y 37.1 respectivamente (la app compila con 37.2). El [grafo de release anterior](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/46331188115/artifacts/15338182061) confirma Bouncy Castle 1.85.2, MBassador 1.3.2 y SLF4J 2.0.18; los avisos se alinean con el grafo sin forzar versiones de SMBJ. [Kotlin 2.5.0](https://kotlinlang.org/docs/whatsnew25.html) es estable pero declara compatibilidad total hasta Gradle 9.8.1; CI usa 9.9.3. No se cambia el compilador sin verificar el conjunto.

Referencias de la implementación: [MediaStore e IS_PENDING](https://developer.android.com/training/data-storage/shared/media), [SAF](https://developer.android.com/training/data-storage/shared/documents-files), [StorageVolume.getDirectory](https://developer.android.com/reference/android/os/storage/StorageVolume#getDirectory()), [permiso de red local y selector](https://developer.android.com/privacy-and-security/local-network-permission), [NsdManager](https://developer.android.com/reference/android/net/nsd/NsdManager), [SMBJ 0.15.0](https://github.com/hierynomus/smbj/releases/tag/v0.15.0), [ImageDecoder](https://developer.android.com/reference/android/graphics/ImageDecoder).

## 2026-12-18 · USB Host

- Se verificó [USB Host](https://developer.android.com/develop/connectivity/usb/host), [claimInterface](https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection#claimInterface(android.hardware.usb.UsbInterface,%20boolean)) y [getRecentStorageVolumes](https://developer.android.com/reference/android/os/storage/StorageManager#getRecentStorageVolumes()). El permiso USB se comprueba con UsbManager antes de abrir cada operación.
- [libaums core 0.10.0](https://repo.maven.apache.org/maven2/me/jahnen/libaums/core/0.10.0/) es Apache 2.0. El AAR tiene SHA-256 `20b30c2ee360af7ac19f4aa3e601dae36987d690f23bb3d73c72e37e0f8fda7f`. Se descartó por el uso de claimInterface con desconexión forzada, la detección GPT con sectores fijos de 512 bytes y el alcance FAT32 del controlador incluido. Se implementó un lector limitado de solo lectura. No se empaquetan libusb ni controladores nativos nuevos.
- Referencias de formatos consultadas en [UEFI GPT y MBR](https://uefi.org/specs/UEFI/2.10/05_GUID_Partition_Table_Format.html), [exFAT](https://learn.microsoft.com/en-us/windows/win32/fileio/exfat-specification), [MFT](https://learn.microsoft.com/en-us/windows/win32/devnotes/master-file-table), [segmentos NTFS](https://learn.microsoft.com/en-us/windows/win32/devnotes/file-record-segment-header) y [atributos NTFS](https://learn.microsoft.com/en-us/windows/win32/devnotes/attribute-record-header).
- [Activity Compose 1.13.1](https://dl.google.com/dl/android/maven2/androidx/activity/activity-compose/1.13.1/activity-compose-1.13.1.pom) sustituye a 1.13.0 según Google Maven. SHA-256 del AAR `a1de0b76e75b941a5db5e7dd5308b855c3302c4a8a5aba4210d9aae17e8da883`. Requiere compile SDK 36 y AGP 8.9.1 como mínimo. Se mantienen SDK 37.2, AGP 9.5.3 y el resto del catálogo, incluida la excepción de Kotlin documentada arriba.

## 2026-12-21 · Kotlin, Media3 y Baseline Profiles

- Kotlin `2.4.21` → `2.5.0` (estable en [Maven Central](https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugin/)), con el plugin del compilador de Compose de la misma versión. Compilación, tests unitarios, lint y release verificados localmente con AGP 9.5.3 y Gradle 9.9.3. No se pudieron leer las notas de compatibilidad de kotlinlang.org desde este entorno; la evidencia es la compilación.
- Media3 `1.11.1` → `1.11.2`, parche estable publicado el 2026-12-21 en [Google Maven](https://dl.google.com/android/maven2/androidx/media3/media3-exoplayer/1.11.2/media3-exoplayer-1.11.2.pom).
- Baseline Profiles según la [guía oficial](https://developer.android.com/topic/performance/baselineprofiles/create-baselineprofile): plugin `androidx.baselineprofile` y `benchmark-macro-junit4` `1.5.0` (último estable de `androidx.benchmark`; `1.6.0-alpha04` excluido), UiAutomator `2.4.1`, `androidx.test.ext:junit` `1.3.0`. [DEX layout optimization](https://developer.android.com/topic/performance/baselineprofiles/dex-layout-optimizations) activada.
- Sin cambios: Compose `1.13.1`, TV Material `1.1.0`, Core `1.20.0`, Activity `1.13.1`, Lifecycle `2.11.1`, AGP `9.5.3`, ProfileInstaller `1.4.1`, Coroutines `1.11.0` (`1.12.0-rc01` excluido), SMBJ `0.15.0`.

## 2026-12-22 · Lista de recursos compartidos SMB

- Android y SMBJ no enumeran recursos compartidos. [smbj-rpc](https://github.com/rapid7/smbj-rpc) `0.12.13` (última versión en [Maven Central](https://repo1.maven.org/maven2/com/rapid7/client/dcerpc/), publicada en junio de 2025) implementa NetrShareEnum de [MS-SRVS](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-srvs/accf23b0-0f57-441c-9185-43041f1b0ee9) sobre SMBJ. BSD de 3 cláusulas, compatible con distribución propietaria.
- Declara SMBJ `0.12.2`; se resuelve a `0.15.0` y se probó con esa versión. Se elevan Guava a `33.8.0-android`, commons-io a `2.22.0` y commons-lang3 a `3.22.0`, últimas estables.
- Usa `java.rmi.UnmarshalException`, que no existe en Android, solo ante respuestas mal formadas: hay una regla `-dontwarn` y el error se convierte en `IOException`.
- El APK de release crece 56 KB (4 595 815 → 4 651 743 bytes).
