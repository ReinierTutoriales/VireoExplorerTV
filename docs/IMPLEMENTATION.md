# Implementation status
Initial slice: Compose TV launcher, persisted SAF folder grants, lazy directory listing, breadcrumbs/back, refresh, file properties and external viewer handoff. No integrated media, network, cleaner or transfer UI yet. Storage provider create/delete primitives require UI confirmation and integration before exposure. SAF availability varies across TV firmware; all-files fallback is pending. Build and focus validation pending CI. API 24 minimum, target/compile 37 provisional pending compatibility checks. Compose 1.13.0, TV Material 1.1.0 and AGP 9.5.2 checked against official Android release pages on 2026-11-24; other pins reused from VireoAirTV and need independent verification. CI uses explicit Gradle distribution, wrapper not yet included.

## AMOLED TV UI
Mandatory native Jetpack Compose for TV and AndroidX TV Material, latest compatible stable versions verified against official releases. Pure black #000000 window and content background; #121212 surfaces, #80DCC0 mint accent, #F2F4F3 primary text. Centralize tokens in VireoTheme; preserve native TV focus, typography and D-pad behavior. No mobile-only Material components or unnecessary UI libraries. Verify startup, focus contrast, back navigation and accessibility. Theme source introduced in 147e72c; build and visual acceptance remain unverified.

CI run 45415816950: sdkmanager runs but cannot find platforms;android-37. Use API 36 provisionally for compile/target until API 37 availability is verified. Build remains unverified.

SAF operations: create folder, rename and confirmed deletion of selected files wired to UI, provider flags checked for rename/delete. Native framework input/confirmation dialogs are interim until TV Material dialog and text input validation. Directory rename/delete, transfer, direct storage fallback and focus validation remain pending. No new dependencies.

Run 45417554338 resolved dependencies but failed checkDebugAarMetadata: Compose 1.13.0 requires compile API 37.1 or newer. Attempt compile SDK 37.2 using minor API DSL and matching SDK package; retain target 36 and min 24. SDK availability and DSL/build still require CI confirmation.

CI run 45419227954 succeeded before image viewer changes. Initial integrated static image viewer routes image MIME types internally, uses ImageDecoder API 28+ and sampled BitmapFactory fallback, viewport bounds, cancellable coroutine and TV Material zoom/rotation/reset controls. Tests added for sampling. Animated images, EXIF fallback, region zoom, pan, slideshow, focus and remote providers remain pending. No new dependencies. New CI not yet verified.

Image viewer CI 45419695720 succeeded. Initial Media3 player integrates local audio/video, PlayerView default SurfaceView and subtitle rendering, TV Material controls, embedded track selection, MediaSession, audio focus and lifecycle release. Media3 1.11.1 sourced from sibling project; latest stable status not independently verified. External subtitles, persisted resume, network, advanced controls and codec extensions pending. New CI pending.

Media3 initial CI 45420417016 succeeded. Added external subtitle selection via SAF for SRT/ASS/SSA/VTT/TTML and local playback position persistence on lifecycle stop/exit. Automatic sidecar matching, caption styling, bounded resume history and picker error handling refinement remain pending. New CI pending.

Subtitle/resume CI 45421647085 succeeded. Added initial single-file SAF copy/move clipboard, bounded 128 KiB streaming, SHA-256 destination verification, source recheck before move deletion, conflict rejection, cancellation and partial cleanup. Directory transfers, provider abstraction, race-free conflict guarantees, progress refinement and provider integration tests remain pending. New CI pending.

Transfer CI 45422292205 succeeded. Added read-only storage analysis, bounded traversal (depth 32, 2000 folders, 20000 files), largest-file report, SHA-256 duplicate candidates with 512 MiB hash budget, cancellation and partial-result disclosure, and current-folder search. No deletion from analysis until byte comparison/revalidation and explicit review are implemented. Limits provisional; provider integration tests and new CI pending.

Application and system storage management: follow docs/APP_MANAGEMENT.md. Initial visible-app inventory and official settings shortcuts implemented; actual temporary-file cleanup, usage statistics and own-cache cleanup pending. No broad package visibility permission added. New CI pending.

App manager CI 45423079038 succeeded. Added review-only classification of temporary extensions, incomplete downloads, APK installers and empty folders, individual confirmation and metadata/empty-folder revalidation before deletion. No automatic deletion or duplicate deletion. Metadata cannot prove file inactivity or prevent provider races; actual reclaimed space reporting and stronger identity checks pending. New CI pending.

Added optional application storage statistics via StorageStatsManager on API 26+, explicit usage-access settings and per-app query on IO. Cache is included in data bytes; no double counting. No automatic grant. Cleanup CI was still running before this change; new CI pending. Own-cache deletion, verified duplicate deletion and SMB remain pending.

Cleanup CI 45423637442 succeeded. Statistics CI 45423885708 failed on ProtectedPermissions for PACKAGE_USAGE_STATS. Narrow manifest suppression for documented user-grantable usage access; no global lint suppression. Added explicit cleanup of reserved inactive analysis cache only (currently no producer, so normally zero bytes). Duplicate deletion and SMB pending. New CI pending.

CI 45425614581 succeeded. Added individually confirmed duplicate deletion, distinct document identity checks, exact bounded streaming comparison, metadata revalidation and retained reference copy. Provider concurrency/aliasing cannot be made atomic by SAF; no bulk deletion. New CI pending. Network providers still pending.

Duplicate CI 45426006634 succeeded. Added read-only network document-provider browsing through Android SAF, requiring an installed provider. No direct network protocol, new dependency or INTERNET permission. Direct SMB/NFS/SFTP/WebDAV and shared provider integration remain pending. New CI pending.

SMBJ 0.15.0 verified against Maven Central and upstream examples on 2026-11-24. Direct authenticated SMB directory browsing, signing required, timeouts, transient credentials and INTERNET permission. No file streaming or write operations yet; Android runtime crypto compatibility and dependency notices pending validation. https://central.sonatype.com/artifact/com.hierynomus/smbj

SMB compilation CI 45428142635 passed. Added read-only SMB download to user-selected SAF document with bounded buffer, size verification, cancellation and explicit partial-file warning. No automatic deletion of destination because provider ownership/overwrite cannot be assumed. New CI and real server validation pending.

CI 45429056502 passed. Consolidated SMB connection lifecycle and authentication; download now verifies local destination size and SHA-256 by rereading it. No new dependencies or permissions. A destination without read access cannot be reported verified. New CI pending.

CI 45430026684 passed. Added SMB upload from SAF OpenDocument using FILE_CREATE (no overwrite), bounded streaming, cancellation and remote SHA-256 verification. Partial remote files may remain on failure; no automatic destructive cleanup. New CI and server integration pending.

CI 45430913449 passed. Added seekable SMB Media3 DataSource and reused MediaViewer for remote audio/video. No full-file download or new dependency. Runtime server, seek and codec tests pending; new CI pending.

CI 45431467789 passed. Added SMB folder creation and non-replacing rename for files and directories, shared name validation and unit tests. Case-only rename deliberately rejected; remote deletion not yet enabled. New CI and server validation pending.

CI 45432402957 passed. Added explicitly confirmed permanent SMB deletion, metadata revalidation and nonrecursive empty-directory deletion. Path-based revalidation is not atomic against concurrent remote modifications. New CI and real server validation pending.

CI 45433047121 passed. Added explicit opt-in single saved SMB connection encrypted with AndroidKeyStore AES-256/GCM, fresh IV per save, encrypted preferences, manual restore and forget. No automatic connection or new permissions. Hardware-backed key availability varies; transient JVM strings cannot be guaranteed erased. New CI and runtime Keystore validation pending.

CI 45433634053 passed. Added user-triggered 15-second DNS-SD SMB discovery via NsdManager, bounded service list, manual resolution and connection form prefill. Legacy resolveService compatibility path retained for API 24; modern callback migration pending. Only advertised _smb._tcp services on port 445 supported; manual host remains available. No new permissions or dependencies. New CI and runtime validation pending.

CI 45434197304 passed. DNS-SD now retains original service information and uses ServiceInfoCallback on API 34+, with cancellation unregister and single completion; legacy resolution retained below API 34. New CI and network integration pending.

CI 45434880043 passed. Extracted reusable streaming SHA-256 transfer primitive and migrated SMB upload/download to it. Added unit tests for multi-buffer copy, hash mismatch and size mismatch. Local SAF migration remains pending. New CI pending.

Migrated local SAF copy/move to the same bounded JCA SHA-256 streaming primitive as SMB. Preserved progress, destination verification and source recheck before deletion. No new dependencies. CI pending; provider operations are not atomic.

CI 45438969655 passed. Consolidated SAF provider navigation into the main explorer; removed redundant NetworkBrowser. SAF picker now persists only returned read/write grants; refreshes grants on resume and gates write UI. Direct SMB remains separate. New CI pending; runtime grant revocation and picker compatibility require validation.

CI 45440710021 failed WrongConstant on persistable permission flags. Fixed explicit read or read/write constants, no lint suppression. Added StorageManager volume inventory and media mount/unmount observation, grant revalidation in SAF backend, metadata revalidation for rename/delete and cancellable directory iteration. Volume inventory is informational, access still requires SAF grant. New CI pending.

CI 45441684731 passed. Added volume-specific official SAF picker on API 29+ with generic fallback below 29, directory selection/open/rename and empty-only deletion. Directory copy/move intentionally disabled until safe recursive transfer implementation. New CI pending.

CI 45443447249 passed. Added bounded recursive SAF directory copy with preflight tree traversal, same-provider document ID descendant rejection, cycle/depth/count checks, no overwrite and per-file verified transfer. Partial completed copies preserved on failure/cancellation. Directory move remains disabled; provider aliases and concurrent changes cannot be fully excluded. New CI pending.

CI 45444038075 passed. Added multi-selection, select visible, batch copy of files/directories and batch move of files only. Sequential verified transfers retain unfinished clipboard entries after partial failure; no bulk deletion. New CI pending.

CI 45444597042 passed. Added provider-native directory move via DocumentsContract.moveDocument when FLAG_SUPPORTS_MOVE is present, restricted to same persisted tree, with source parent, descendant and conflict checks. No recursive deletion fallback. New CI pending.

CI 45445805113 failed NewApi for isChildDocument (API29). Added API guard and bounded cancellable directory traversal on API24–28, fail closed on traversal limits. Added optional provider-reported available bytes using DocumentsContract root metadata, only exact root document ID matches; unknown space remains hidden. New CI pending.

CI 45446808435 passed. Added stop/skip/keep-both conflict policies, case-insensitive alternate naming, per-item destination checks and three naming tests. Native folder move cannot rename on conflict; no overwrite policy. New CI pending.

CI 45448074062 passed. Explorer state and storage instance moved to AndroidViewModel; mutation and transfer jobs use viewModelScope, retaining state across Activity recreation. UI state still uses Compose snapshots; StateFlow and process-death restoration remain pending. New CI pending.

Moved directory loading, mutation and paste execution into ExplorerModel; retained load identity across Activity recreation, StateFlow progress from IO, corrected refactor UI labels. SavedStateHandle and full immutable UI state remain pending. CI pending.

CI 45449046306 passed. SavedStateHandle persists navigation URI/label pairs and restores only matching persisted read grants, bounded to 128 entries. Load generation prevents obsolete requests from publishing state. Transfer progress exposed read-only StateFlow. Horizontal scrolling prevents toolbar clipping; TV focus behavior still requires validation. No automatic destructive operation recovery. New CI pending.

CI 45451018307 passed. MediaViewer replaces manual observer with AndroidX LifecycleStartEffect; player/session released on stop or disposal, playback state reset. Subtitle metadata query moved to Dispatchers.IO with cancellation and errors. Existing PlayerView retained for subtitle rendering. New CI pending.

CI 45451713372 passed. AppManager removes unused analysis-cache action and helper (no active producer), refreshes package inventory and invalidates stale storage statistics on resume via LifecycleEventEffect, preserves system-app filter via rememberSaveable, uses framework Formatter for sizes and scrollable toolbar. System settings remain the supported route for other apps' cache/data. New CI pending.

CI 45452297983 passed. Explorer rows use ContentResolver.loadThumbnail on API29+ for providers advertising FLAG_SUPPORTS_THUMBNAIL, small requested size, IO dispatcher, CancellationSignal on disposal; unsupported providers retain text rows. Native formatted sizes and bounded filename lines. No new dependencies or permissions. API reference: https://developer.android.com/reference/android/content/ContentResolver#loadThumbnail(android.net.Uri,android.util.Size,android.os.CancellationSignal). New CI pending; no measured performance claim.

CI 45452958837 passed. Native LazyVerticalGrid adaptive 180dp and LazyColumn share filtered/sorted entries, stable URI keys and selection action. Four sort modes, folders first, unknown sizes last for size sorting, rememberSaveable view/sort selection. No new dependencies. New CI and D-pad focus validation pending.

CI 45453449308 passed. DataStore Preferences 1.3.0 verified against https://developer.android.com/jetpack/androidx/releases/datastore on 2026-11-24 (stable October 21). Singleton preferences delegate, transactional toggles and lifecycle-aware collection persist grid and sort across sessions. No credentials stored here. New CI pending. Favorites and recent history remain separate pending features.

CI 45455044731 passed. DataStore now stores bounded favorite (50) and recent (20) folder URI lists, explicit remove/clear actions and grant-matched reopening. Saved nested folders reopen with root and destination breadcrumb only; full ancestry and file history not implemented. No new dependencies or permissions. New CI pending.

CI 45456009860 passed. Native ZipInputStream extraction to a new SAF directory, explicit confirmation, path traversal rejection, 32 depth/10000 entry and directory caps, 4 GiB actual output cap, no intentional overwrite, incomplete current file cleanup, path unit tests. Completed files retained on failure. Provider-specific naming and cancellation UI still require validation. ZIP creation and GZIP pending. New CI pending.

CI 45456884843 passed. Native ZipOutputStream creation for selected file or folder, bounded preflight, source metadata/size checks, no intentional overwrite, best-effort incomplete archive deletion. Both ZIP actions use existing ViewModel progress and cancellation UI. 4 GiB input cap and 10000 entries. No post-write archive verification yet. New CI pending.

CI 45457593482 passed. GZIP single-file compression/decompression via native GZIP streams, existing archive job/progress, SAF grants, collision check, 4 GiB uncompressed data limit, source metadata revalidation and best-effort incomplete output deletion. TAR.GZ currently extracts only the TAR stream. No new dependency or permission. New CI and provider integration tests pending.

CI 45458693284 passed. Apache Commons Compress 1.28.0 selected from official release index https://commons.apache.org/ (checked 2026-11-24). TAR/TAR.GZ/TGZ extraction uses TarArchiveInputStream, native GZIP wrapper, rejects links/sparse/special entries and invalid header checksum. Existing bounds and SAF operations retained. New CI, Android runtime compatibility and archive integration tests pending.

Scope correction: removed GZIP/TAR/TGZ code and UI, Commons Compress catalog/build dependency and active notice. ZIP remains. Multimedia and LAN are the primary roadmap. Earlier entries are historical, not current support. New CI pending.

CI 45459858303 passed after ZIP-only cleanup. Media3 player now exposes elapsed/duration progress, buffering state, explicit 10-second seek increments, seekability gating and horizontally scrollable TV controls. Applies to local and SMB playback. No new dependencies. New CI pending; runtime focus and streaming validation pending.

CI 45460943253 passed. MediaViewer full-size PlayerView with bottom TV overlay, four-second auto-hide during video playback, D-pad key-up reveal and focus restoration, persistent audio controls. No new dependencies. New CI and actual focus/SurfaceView overlay validation pending.

CI 45461762052 passed. Media3 native resize modes fit/zoom/stretch, playback speed 0.75–2x, media metadata title/artist listener, local and SMB shared player. No new dependencies. New CI and runtime validation pending. HDR and codec capability reporting not implemented in this batch.

CI 45462208452 passed. Native Media3 DefaultRenderersFactory decoder initialization fallback enabled; subtitle fractional text size S/M/L through SubtitleView; track information exposes MIME, codec string, dimensions, frame rate, channel count, sample rate, language and Media3 support/selection state. No new codecs bundled; no universal hardware support claim. New CI pending.

CI 45463525178 passed. Local sidecar subtitles matched against current folder entries by exact stem or dot-delimited suffix, capped at 16, attached at initial MediaItem creation using Media3 SubtitleConfiguration. Manual subtitle selection retained alongside automatic tracks. Added filename matching unit test. SMB sidecars and runtime validation pending.

CI 45464087752 passed. SMB Media3 data source now resolves each DataSpec URI against an explicit session allowlist of the media file and up to 16 matched sibling subtitle files. DefaultDataSource still routes local content URIs to platform sources. No arbitrary SMB path resolution or new dependency. New CI and real SMB integration tests pending.

CI 45465265655 passed. Music presentation uses embedded Media3 artwork and metadata, sampled BitmapFactory decode on IO, 8 MiB encoded artwork acceptance cap and 1024-pixel sampled dimension target, AMOLED placeholder and large title/artist/album. No external artwork lookup or new dependencies. New CI and TV layout validation pending.

CI 45466264115 passed. Shared media routing hints for generic MIME types in local/USB and SMB browser, preserving explicit media MIME. Unit tests cover generic MKV, FLAC, AVIF, reported audio MP4 and ZIP. Routing does not imply decoder support. New CI pending.

## Android TV stability audit (2026-11-24)

Base: `767eab3c3d0fb70491cb4f2cdae4b9b5953c1749`. [GitHub Actions 45480913362](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/45480913362) passed Debug build, unit tests and lint. The workflow had no TV runtime test and did not build Release. The local workflow change adds `assembleRelease`; it is verified locally and has not run on GitHub.

- Theme: the startup capture exposed dark body text on the AMOLED background. A non-interactive TV Material Surface now supplies the content color. The home screen was visually checked at 720p and 1080p. This verifies legibility, and visual alignment with the approved product design is pending.
- Explorer: OK opens folders and media. Holding OK opens file actions. The list and grid use stable document keys and attempt to restore focus to the last opened item. Home keeps storage, favorites and recent folders in a scrollable list.
- Permissions: the Android TV API 36 image resolves the folder picker to the platform's TV stub and returns without a tree grant. Home now reports that outcome and offers the existing SMB route. Local/USB browsing on this image remains unavailable through SAF. The merged manifest removes the unused Media3 wake lock permission. Android TV-specific system settings still vary by firmware.
- SMB: Back moves to the parent directory, disconnects at the root of a share, then returns to the app home. The connection dialog keeps invalid entries visible for correction. Discovery, connection, and empty-folder states have distinct messages.
- Media and cleanup: playback errors offer a retry, subtitle errors keep their own message, and the image viewer has a reachable Back action during decoding or failure. Storage analysis displays read-only access and keeps destructive actions disabled without a writable grant.
- Release: R8 previously stopped on JVM-only Kerberos references in SMBJ and optional expression filters in MBassador. The new rules are scoped to those missing types and preserve SMBJ event handlers used by reflection. See [SMBJ Android authenticator selection](https://raw.githubusercontent.com/hierynomus/smbj/v0.15.0/src/main/java/com/hierynomus/smbj/SmbConfig.java) and [SMBJ event bus](https://raw.githubusercontent.com/hierynomus/smbj/v0.15.0/src/main/java/com/hierynomus/smbj/event/SMBEventBus.java). Release remains unsigned.

Checks: `gradle assembleDebug testDebugUnitTest lintDebug assembleRelease` with SDK platform 37.2. The 17 unit tests passed. Lint reported 14 warnings and zero errors. The TV smoke script passed at 720p and 1080p on Android TV API 36, including the picker fallback. The [TV smoke script](../tests/tv_smoke.py) runs against an installed debug APK and checks cold start, initial focus, D-pad and Back across the SMB dialog and Apps & storage. Use `--expect-picker-stub` to also check the fallback on an image with the stub. A loopback connection to a closed SMB port displayed the connection error. Back disconnected and returned to the network screen, and the next Back returned home. SMB streaming and transfers, sustained playback, granted local/USB access, ZIP operations and actual cleanup deletions require integration fixtures. No physical-TV or performance results are recorded.


## Explorer home redesign (2026-11-24)

The supplied reference defines the fixed left navigation and the storage and category cards. The implementation uses TV Material focusable surfaces and list items, plus individually imported Google Material Symbols Rounded vectors. New home labels are available in English and Spanish. Focus starts on Internal storage and re-enters the content or the selected navigation item after a page change.

Internal and USB use existing Android folder grants and volume entry points. Search and categories operate in a chosen accessible folder and keep subfolders navigable. ZIP is the supported archive category. The transfer page represents the local file selection and operation state available to the explorer. SMB and the apps/cleanup manager route to their existing screens.

The local Debug and Release builds passed, along with 17 unit tests and lint with zero errors. The D-pad smoke test passed at 720p and 1080p on the Android TV API 36 image. Both resolutions were visually checked in Spanish. This image provides a picker stub, so the smoke test verifies the missing-picker feedback and the category's folder-selection entry rather than granted local file browsing.


## Explorer and playback interaction refinement (2026-11-24)

Folder navigation separates the abbreviated path, search, and secondary tools. The file list and grid use native TV Material selection instead of prefix symbols. Refresh keeps the last listing in place during the query and revalidates the active selection. A failed read clears the stale listing. The free-space query now runs when folder tools are visible.

SMB uses file names and type icons as the main entry points for browsing and playback. Media downloads and file operations remain separate controls. Player transport and format controls have separate rows that wrap with the available width. Progress polling pauses when playback controls are hidden. No performance measurements are recorded for these changes.


## Native TV dialogs, SMB session reuse, EXIF/remote image viewer, and LRU thumbnail cache (2026-11-24)

- Google TV Design Kit (Material 3 for TV) in Pure AMOLED (`VireoTheme.kt`, `ExplorerHome.kt`, `FolderEntry.kt`, `MainActivity.kt`, `TvDialogs.kt`): migrated the home navigation sidebar to the official collapsible `androidx.tv.material3.NavigationDrawer` + `NavigationDrawerItem` icon rail (expanding smoothly on D-pad focus with `Settings` anchored at the bottom); adopted `24.dp` rounded tonal cards (`VireoCardShape`) with two-line hierarchy (title + localized EN/ES storage subtitles) and `1.02f` focus micro-scale; styled selectable options and active filter chips (`ClearFilterButton`) with circular `#80DCC0` accent badges and `✕` dismiss cues; styled `TvTextField` with `16.dp` rounded outlined containers (`VireoInputShape`), hairline resting borders, and `2.dp` `#80DCC0` focus borders; added pill-rounded `VireoProgressBar`.
- Native state-based TV dialogs (`TvDialogs.kt`): replaced all legacy `android.app.AlertDialog` and `android.widget.EditText` instances across `MainActivity.kt`, `SmbBrowser.kt`, and `StorageAnalysis.kt` with Compose for TV AMOLED dialogs (`TvConfirmDialog`, `TvInputDialog`, `SmbConnectDialog`) passing `TextFieldState` directly (`BasicTextField` and `BasicSecureTextField` with `clearText()` on password dismiss/submit), avoiding stale closure sync bugs and placing initial focus on Cancel for destructive confirmations.
- SMB session pooling, cancellation, and remote images (`SmbDataSource.kt`, `SmbBrowser.kt`): `SmbShareSession` copies credentials internally, zeroes them on `close()`, closes sockets asynchronously on a daemon thread on disposal, and exposes non-blocking `executeSuspend` on `Dispatchers.IO` (preserving coroutine cancellation during SMB uploads/downloads) alongside synchronous `execute` for `SmbDataSource.open()`. Added IPv6-safe authority formatting (`formatSmbUriAuthority`) and direct SMB image viewing via bounded streaming (`MAX_IMAGE_STREAM_BYTES = 32 MiB`).
- Image viewer (`ImageViewer.kt`): eliminated double static image decoding on API 28+ by extracting `BitmapDrawable.bitmap` from a single `ImageDecoder.decodeDrawable` pass while supporting lifecycle-bound `AnimatedImageDrawable` playback; added `androidx.exifinterface:exifinterface:1.4.2` orientation normalization for sampled `BitmapFactory` decoding; isolated 4-way D-pad panning (`clampPanOffset`) to a focusable viewport mode so zoomed images never trap D-pad navigation in the bottom toolbar; added `Previous`/`Next` and 5-second `Slideshow`.
- Media player and progressive duplicate hashing (`MediaViewer.kt`, `Storage.kt`): configured seamless frame-rate matching (`C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS`), repeat-safe hardware TV remote media transport keys (`KeyDown` with `repeatCount == 0` for Play/Pause, `KeyDown` hold-to-scrub for FastForward/Rewind), single-prepare initial manual subtitle configuration, chronological LRU playback resume eviction (`reconstructOrderedResumeMap` persisted via `_lru_order` capped at 200 entries), and separate `64 MiB` prefix sample hash budget (`sampledPrefixSha256`) from `512 MiB` full SHA-256 budget.
- Modal TV contextual file actions, memory trimming, and Android 12+ backup rules (`MainActivity.kt`, `SmbBrowser.kt`, `FileThumbnail.kt`, `AndroidManifest.xml`, `data_extraction_rules.xml`): long-pressing OK opens an AMOLED modal dialog without unmounting or stealing focus from the underlying file list/grid, restoring focus cleanly when items are deleted; wired `addOnTrimMemoryListener` to `trimThumbnailCache` alongside `LruCache<String, Bitmap>` and `Dispatchers.IO.limitedParallelism(4)`; added `REQUEST_INSTALL_PACKAGES` consent flow and `data_extraction_rules.xml` excluding `smb_credentials.xml` from cloud backup and device-to-device transfer.
- Verification: `gradle assembleDebug testDebugUnitTest lintDebug assembleRelease --no-daemon` passed with 0 compiler warnings, 24 unit tests passing, 0 lint errors, and minified Release APK generated.


## Large folders and provider lookups (2026-11-24)

Folder filtering and sorting run on the default coroutine dispatcher inside `ExplorerModel` (`syncListing` / `filterAndSortEntries`), surviving `MediaViewer`, `ImageViewer`, `StorageAnalysis`, and `Activity` configuration changes without resetting scroll state or recomputing unchanged listings. Default `Name A–Z` (`sortIndex == 0`) with no active filters returns the pre-sorted folder snapshot in $O(1)$ with zero allocations, and filtered `Name A–Z` skips redundant re-sorting in $O(N)$. Cooperative cancellation checks run every 256 steps rather than on every TimSort comparison. Focusable rows remain enabled during background recalculation and refresh (`enabled = !model.mutating`) while click/long-press actions wait for `!model.busy && !listingPending`, preventing Compose TV focus eviction. `ImageViewer` receives the active visible listing order for `Previous`/`Next`/`Slideshow`.

Copy, move, and ZIP conflict checks query display names only (`COLUMN_DISPLAY_NAME`), ignoring `null` provider display names instead of fabricating `"Unnamed"` collisions, and `extractZip` enforces case-insensitive archive path uniqueness in memory. Batch `paste` builds an in-memory lowercase `HashSet` once per destination (`resolveConflictInSet`) while retaining authoritative `hasChildNamed` checks immediately before writes. SMB and SAF `Storage.children()` share deterministic case-insensitive sorting with exact-name tie-breaking.

References: [Android coroutine dispatchers](https://developer.android.com/kotlin/coroutines/coroutines-adv#main-safety), [Compose TV focus](https://developer.android.com/develop/ui/compose/touch-input/focus), [UI layer state production](https://developer.android.com/topic/architecture/ui-layer/state-production), and [ContentResolver projections](https://developer.android.com/reference/android/content/ContentResolver). No dependencies or permissions were changed. No frame timing, provider latency, or runtime playback measurements are recorded.


## Direct filesystem access (`MANAGE_EXTERNAL_STORAGE`), AMOLED TV file explorer & cleaner overhaul, and 3.8 MB release APK (2026-11-24)

- Physical Android TV ADB audit (`192.168.1.197:5555`, `onn 4K Streaming Device`, Android 14 / API 34): verified that `Intent.ACTION_OPEN_DOCUMENT_TREE` resolves to `com.android.tv.frameworkpackagestubs/.Stubs$DocumentsStub` (which exits immediately with `RESULT_CANCELED`), whereas `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` resolves to `com.android.tv.settings/.device.apps.specialaccess.AllFilesAccessActivity`. Also verified that the CI debug APK (`app-debug.apk`) weighed 19.4 MB with a 6003 ms cold start, whereas the R8-minified release APK (`app-release.apk`) weighs 3.86 MB with a 1342 ms cold start on the same physical TV.
- Direct filesystem & USB storage backend (`AndroidManifest.xml`, `Volumes.kt`, `Storage.kt`, `FileThumbnail.kt`, `ImageViewer.kt`, `ExplorerModel.kt`, `MainActivity.kt`): declared `MANAGE_EXTERNAL_STORAGE` (API 30+) and `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="29"`), implemented full `file://` URI support across `Storage` (`children`, `childNames`, `hasChildNamed`, `queryCategoryOrSearch`, `create`, `rename`, `delete`, `transfer`, `copyDirectory`, `moveDirectory`, `createZip`, `extractZip`, `scan`, `availableBytes`), `ThumbnailUtils.createVideoThumbnail` / `createImageThumbnail` for `file://` thumbnails on API 29+, `ImageDecoder.createSource(File)` for `file://` images, and direct `Environment.getExternalStorageDirectory()` / `StorageVolume.getDirectory()` navigation for Internal storage, USB volumes, Categories, and Search.
- Google TV Design Kit AMOLED File View & Cleaner overhaul (`FolderEntry.kt`, `MainActivity.kt`, `AppManager.kt`, `StorageAnalysis.kt`, `ExplorerHome.kt`):
  - Replaced the hidden "Folder tools" toggle with a persistent, horizontally scrollable pill chip bar (`ExplorerOption`) for Sort, Grid/List view, New Folder, Multi-select, Favorite, Analyze, and Refresh.
  - Upgraded `FolderEntry` rows to two-line `ListItem` cards with 44.dp circular icon/thumbnail containers, file extension/folder subtitles, and `#80DCC0` mint size badges.
  - Fixed `NavigationDrawer` D-pad focus entry (`focusProperties { onEnter }`) so pressing Left from the Home screen always enters at `Inicio` (index 0) instead of jumping to `Favoritos`.
  - Redesigned `AppManager` ("Limpiador y espacio") and `StorageAnalysis` ("Analizador de almacenamiento") with an internal storage usage card + `VireoProgressBar`, direct one-click internal storage scanning, own app cache cleanup, pill filter tabs (`Limpieza`, `Más pesados`, `Duplicados`), and structured TV Material `ListItem` rows.
- Release packaging (`.github/workflows/build.yml`, `app/build.gradle.kts`): configured R8-minified `release` build signing with the standard debug key for direct sideloading and added `VireoExplorerTV-release` artifact upload in CI.


## Follow-up review of direct storage and listing concurrency

Reviewed from a9fc7c2. Returning to an already-computed listing or the default ordering now cancels and invalidates pending asynchronous work. Failed folder reads also invalidate the pending listing.

Direct file moves revalidate the source before attempting a filesystem rename and check cancellation before mutation. Direct folder moves verify the source parent and current move capability. If rename fails, the operation reports an error and preserves the source. The former copy-then-recursive-delete fallback could remove files added or modified during the copy. Cross-filesystem folder moves require verified source snapshots before automatic deletion can be supported.

Saved local folders now match the internal-storage root using a complete directory boundary. Direct-path APK installation and handoff to external viewers remain incomplete and need content URIs with scoped grants. No runtime or performance acceptance is claimed by this source review.

## Responsiveness follow-up

The app inventory no longer waits for cache traversal and the quick temporary-file scan before loading. Both operations retain lifecycle cancellation and storage-scan exceptions produce a visible error. Local directory writability is queried on an IO dispatcher instead of during composition. Recursive category searches request unsorted children and sort only the final result, avoiding a sort for every visited directory. Starting another search clears the previous results and read failures produce an error.

These changes remove identified work from the UI and inventory-loading paths. Runtime navigation, scan latency and frame timing still need validation on Android TV. They are not evidence that all tools or the visual design are accepted.

## Application manager interaction redesign

Applications and Cleanup have separate content areas and independent scrolling. The app inventory opens directly without waiting for, or starting, a temporary-file scan. App rows load actual package icons on demand at 96 pixels, with at most two icon tasks running concurrently. The generic Android icon is retained as a fallback when package resources are unavailable. Selecting an app exposes Open application and App information and storage. Launching prefers the TV launcher, with the regular launcher as fallback and a visible message for packages without either entry point.

These changes alter the app-management flow. They still require visual and remote-control acceptance on Android TV. Source compilation and unit tests do not establish visual quality or device latency.


## File workspace implementation

The folder screen now implements a left destination rail, a central file workspace, and a persistent details/action panel. Native focus on a file row or card selects the item displayed in the panel. The panel exposes the existing open/play, copy, move, and context-action flows. Direct access to sort, category, clipboard, multiselection, and folder operations remains available. Secondary folder tools are collapsed by default. Empty folders have a neutral details state.

Grid tiles have full-width thumbnails and larger folder symbols. Preview requests use a distinct cache key, a bounded image size, and a cancellable delay before decoding during rapid focus traversal. New preferences default to grid while an explicitly saved view preference is retained. The UI uses real file names, MIME types and sizes. It does not fabricate durations, resolutions, or folder counts. Native decoding/provider thumbnail support determines whether an image or type icon is shown.

This is repository implementation, not the generated visual concept. Pixel layout and D-pad behavior for this version still require device validation. No new APK was packaged for this change.

## Storage permissions, search and D-pad corrections

Explicit folder selection returns to Files on cancellation. Direct storage settings use system capability checks and an activity result to discard finished requests. SAF search hits retain their granted ancestry. Creation, paste and archive actions check that the destination supports creating children. External apps receive temporary read-only content URIs for APKs and documents through AndroidX FileProvider (Core 1.19.1) or the existing SAF grant.

Search scans mounted local volumes and persisted folder grants. It resumes the same traversal on the next page and reports unreadable folders and hard limits. Direct-path listings reuse the parent writability check for a directory. Search skips per-entry write checks because results cannot mutate files directly. File list and grid focus have stronger outlines, and the file action dialog suppresses repeat events and an unpaired release from the opening key.

Platform behavior reviewed on 2026-11-25 against Android SAF, all-files access, FileProvider and TV Material references. Verified the existing stable dependency versions against published Maven metadata. No measured runtime improvement is claimed.

The storage diagnostics dialog presents the official ADB test command when both Android settings activities fail to launch. Storage access state is shared by direct and SAF routes. File rows and tiles use a 3 dp focus outline with a 1.05 scale. The Android TV workflow exercises picker cancellation, D-pad focus restoration, paginated search and SMB directory listing from both variants. It records release cold startup and UI frame timings independently of any physical TV.

## Android 17 (`targetSdk = 37`), Unified AMOLED 10-Foot Shell, Complete Explorer Tools, and Multimedia/LAN Overhaul (2026-11-29)

- **Android 17 (`targetSdk = 37`) & AOT Baseline Profile (`app/build.gradle.kts`, `AndroidManifest.xml`, `themes.xml`, `baseline-prof.txt`, `SmbDiscovery.kt`, `.github/workflows/build.yml`)**:
  - Upgraded `targetSdk` to `37` (`compileSdk = 37.2`, Gradle `9.9.3`), removed deprecated status/navigation bar window color attributes from `themes.xml`, and added `androidx.profileinstaller:profileinstaller:1.4.1` with `app/src/main/baseline-prof.txt` covering startup, explorer workspace, and viewer classes.
  - Added `<uses-permission android:name="android.permission.ACCESS_LOCAL_NETWORK"/>` with API 37 contextual runtime consent in `SmbBrowser` and privacy-preserving `NsdManager` `DiscoveryRequest.FLAG_SHOW_PICKER` (`pickSmbServerViaSystem`) on Android 17+.
- **Unified Navigation Shell, Vector Provenance, & Full EN/ES Localization (`ExplorerHome.kt`, `FolderWorkspace.kt`, `FolderEntry.kt`, `AppManager.kt`, `StorageAnalysis.kt`, `SmbBrowser.kt`, `VireoTheme.kt`, `explorer_strings.xml`)**:
  - Wrapped `SmbBrowser`, `AppManager`, and `StorageAnalysis` inside the persistent `ExplorerNavigation` rail so switching between Home, Local, Network (SMB), Cleaner/Storage, Favorites, and Settings preserves consistent 10-foot spatial orientation.
  - Replaced all remaining Unicode text glyphs (`✓`, `✕`) across filter badges, track dialogs, multi-select cards, and cleaner headers with official Google Material Symbols Rounded VectorDrawables (`symbol_*.xml` from commit `10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7`), and added vector icon slots + `VireoSeekBar` to `VireoTheme.kt`.
  - Localized all hardcoded English UI strings across `MainActivity`, `FolderWorkspace`, `FolderEntry`, `MediaViewer`, `ImageViewer`, `SmbBrowser`, `StorageAnalysis`, `AppManager`, and `TvDialogs` into 1:1 `values/explorer_strings.xml` and `values-es/explorer_strings.xml`.
  - Fixed initial folder focus so opening a non-empty directory places D-pad focus directly on the first entry rather than `Back`, collapsed the right-side details panel behind an explicit header toggle, and bound TV remote hardware keys (`KEYCODE_MENU`, `KEYCODE_INFO`, `KEYCODE_PAGE_UP`/`DOWN`, `KEYCODE_CHANNEL_UP`/`DOWN`).
  - Upgraded Home with a live internal storage usage progress bar, mounted USB count, and a `Continue watching` row backed by `MediaViewer` resume entries.
- **Complete Explorer Operations, Safe Cleaner, & Native Text Viewer (`Storage.kt`, `ExplorerDialogs.kt`, `TextViewer.kt`, `ExplorerPreferences.kt`)**:
  - Protected standard Android top-level directories (`Download`, `Podcasts`, `Alarms`, `Notifications`, `Ringtones`, `Audiobooks`, `Recordings`, `DCIM`, `Movies`, `Music`, `Pictures`, `Documents`) from empty-folder cleanup candidates and added own inactive cache measurement/cleanup (`measureOwnInactiveCache` / `cleanOwnInactiveCache`, preserving active `< 5 min` staged external URIs) in `AppManager`.
  - Added multi-selection batch `Create ZIP` (`createZipBatch`) and batch `Delete`, symlink-safe bounded recursive folder deletion (`delete(recursive = true)` with explicit warning dialog), read-only `.zip` archive browsing (`inspectZip` + `ZipBrowserDialog`), detailed `PropertiesDialog` (bounded folder tree count/size, last modified timestamp, R/W access, on-demand SHA-256 checksum), `Show hidden files` preference (`ExplorerPreferences.showHidden`), and an integrated AMOLED `TextViewer` (256 KiB cap, line numbers, font scaling, Page/Channel scrolling) for `.txt`/`.log`/`.json`/`.xml`/`.md`/`.ini`/`.srt`/`.vtt` locally and over SMB.
- **Media3 Player, Edge-to-Edge Image Viewer, & Multi-Server SMB (`MediaViewer.kt`, `ImageViewer.kt`, `SmbCredentials.kt`, `SmbBrowser.kt`)**:
  - `MediaViewer`: added interactive D-pad `VireoSeekBar` scrubbing, folder playlist `Previous`/`Next`, built-in sibling subtitle picker (bypassing broken TV `OpenDocument` stubs when folder subtitles are available), and hardware remote key bindings (`CAPTIONS`, `MEDIA_AUDIO_TRACK`, `INFO`, `MEDIA_NEXT`, `MEDIA_PREVIOUS`).
  - `ImageViewer`: upgraded to true 100% fullscreen edge-to-edge rendering with translucent `#CC121212` top counter badge and bottom HUD bar, auto-hide during slideshow, and configurable slideshow interval (`3s` / `5s` / `10s`).
  - `SmbCredentials` & `SmbBrowser`: migrated SMB state into `SmbModel : AndroidViewModel` (surviving configuration changes and media/image viewer transitions), expanded Keystore-encrypted saved shares from 1 to up to 20 profiles (backward-compatible with legacy single entry), added shared Grid/List/Sort/Search controls, and enabled direct `Save to Downloads` and `Paste from clipboard` Local↔SMB transfers without requiring a system document picker.
- **Full-Bleed Minimalist Vector Launcher/Banner & OLED Semantic Icon Palette (`vireo_launcher*.xml`, `banner.xml`, `launcher_colors.xml`, `themes.xml`, `VireoTheme.kt`, `FolderEntry.kt`, `ExplorerHome.kt`, `FileThumbnail.kt`)**:
  - Replaced the legacy `#161F2C` 9-gradient launcher vector and single-density `drawable-xhdpi/banner.png` raster with 100% edge-to-edge full-bleed obsidian-emerald (`#070E0C` / `#0D1E19`) + Vireo Mint (`#80DCC0` / `#B6F7E2`) minimalist vector layers (`vireo_launcher_background.xml`, Google TV circular-safe `vireo_launcher_foreground.xml`, Android 16/17 `vireo_launcher_monochrome.xml`, legacy full-bleed `vireo_launcher.xml`, and density-independent 16:9 vector `banner.xml`), eliminating `MonochromeLauncherIcon` and `IconMissingDensityFolder` lint warnings.
  - Added centralized OLED-tuned semantic `VireoIconTone` accents (`VireoFolderTone`, `VireoUsbTone`, `VireoNetworkTone`, `VireoVideoTone`, `VireoAudioTone`, `VireoImageTone`, `VireoDocumentTone`, `VireoZipTone`, `VireoApkTone`), solid `symbol_folder_filled.xml` folder glyphs, rounded tonal icon badges on Home/List items, and 100% edge-to-edge `16:9` media/tonal card headers in Grid mode.

## Estabilización de almacenamiento y red · 2026-12-16

- **Interno y USB:** un permiso SAF de subcarpeta no se confunde con acceso a toda la unidad interna. Cuando no hay acceso a la raíz, se abre Archivos con las alternativas de conceder carpeta o acceso directo; no se abre Ajustes inesperadamente. En API 30+ la ruta de un volumen procede de `StorageVolume.directory`. No se evita ninguna restricción del proveedor u OEM.
- **Descargas SMB:** en API 29+ se usa `MediaStore.Downloads`, con `IS_PENDING` hasta comprobar tamaño y SHA-256. No requiere el permiso global de archivos. En 24–28 la escritura directa exige permiso legacy y reserva un nombre nuevo de forma exclusiva; SAF es una opción distinta y su proveedor puede dejar un archivo parcial si falla la transferencia.
- **Subidas SMB:** el archivo temporal se verifica desde el servidor y solo entonces se renombra sin sobrescribir. Un error anterior al renombrado intenta limpiar el temporal; un corte que haga incierta la respuesta del servidor no borra mediante el mismo handle un archivo que ya pudo publicarse. No se repiten automáticamente escrituras.
- **Android 17:** un servidor escogido en el selector se abre con su IP, puerto y `Network` asociados, sin solicitar permiso de toda la LAN para esa ruta. Entrada manual y búsqueda general lo conservan. El perfil cifrado mantiene el puerto, no el objeto `Network`. Si cambia la red y falla esa ruta, se indica volver a seleccionar el servidor.
- **Carpetas e imágenes por SMB:** el iterador no consume el directorio completo: se muestran hasta 5.000 entradas y un aviso explícito si hay más. No es paginación de servidor. La preparación y validación de imágenes se detalla en la sección de multimedia.
- **Verificación:** se añaden pruebas de raíz SAF, conservación del destino ante transferencias fallidas, límite de enumeración, puertos y tamaños de imágenes. El guion TV cubre navegación desde Interno sin concesión, descarga comprobada sin acceso global y subida a un segundo recurso Samba escribible. El fixture SMB de lectura se conserva. Los casos Android 17 con permiso general denegado y la experiencia de USB real requieren validación en dispositivo.

### Preparación de la prueba de descarga SMB

- En [CI del commit 743d92b](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/49933759507), los registros de API 30 y 36 muestran que Android terminó el proceso al cambiar `MANAGE_EXTERNAL_STORAGE` durante la prueba. La jerarquía de API 36 mostró el launcher. El caso no había llegado a la descarga.
- La prueba prepara el permiso antes de abrir la app. Se conservan la pulsación larga con el mando, el acceso global deshabilitado y la comprobación del contenido, incluido el salto de línea del archivo original. Una regresión comprueba el orden de preparación. El APK no cambia. Referencia: [permisos de almacenamiento para pruebas](https://developer.android.com/training/data-storage/manage-all-files#enable-testing).

### Carpetas y navegación TV · 2026-12-16

La [captura de referencia API 36](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/49939287754/artifacts/17066395487) mostró cuatro tarjetas por fila y dos filas completas en 1080p. El espacio de ilustración crecía con el ancho de la tarjeta aun para carpetas sin miniatura; SMB también repetía su ruta en la raíz y ocultaba el cambio de vista entre acciones desplazables.

- La cuadrícula adaptativa conserva los nombres de dos líneas, la vista previa local, el borde de foco y la pulsación larga nativa. La ilustración ocupa 84 dp de altura para que las tarjetas no crezcan al ensanchar la pantalla. Es una decisión de densidad de Vireo, no una medida exigida por Google. SMB reutiliza las tarjetas sin iniciar lecturas remotas para miniaturas.
- Archivos y SMB comparten un botón TV Material que indica la vista a la que cambia. En Archivos, cambiar de vista recupera la última entrada enfocada cuando sigue visible; cerrar el panel de detalles devuelve el foco a su botón. El subtítulo de SMB muestra solo los ancestros cuando no se está en la raíz.
- El guion TV comprueba con D-pad el cambio de vista en ambos sentidos en Archivos, la vuelta del foco desde Detalles, y conserva las pruebas de pulsación larga. La captura nueva y las pruebas de emulador son la evidencia de aceptación; no se infiere rendimiento solo del tamaño de las tarjetas.
- Referencias: [listas y cuadrículas en Compose para TV](https://developer.android.com/training/tv/playback/compose/lists), [restauración de foco](https://developer.android.com/develop/ui/compose/touch-input/focus/focus-restoration) y [diseño de tarjetas para TV](https://developer.android.com/design/ui/tv/guides/components/cards).


## Multimedia local y SMB: archivos grandes (2026-12-16)

- Las imágenes SMB se preparan en caché privada con bloques de 128 KiB, comprobación de longitud, reserva de espacio libre y borrado del temporal tras decodificar o cancelar. No se reserva en el heap un arreglo del tamaño del archivo ni se impone el anterior corte de 32 MiB. Android sigue limitando los formatos que puede decodificar. Se mantiene la decodificación al tamaño de la pantalla con ImageDecoder (API 28+) y BitmapFactory con EXIF en API 24–27. Las imágenes locales no requieren la copia temporal. [ImageDecoder](https://developer.android.com/reference/android/graphics/ImageDecoder).
- Se mantiene Media3 1.11.1, estable publicada y disponible en Google Maven. La candidata 1.12.0-rc01 corrige un problema concreto con MKV de HandBrake/libmkv antiguos; no se incorpora una versión preliminar sin reproducir ese archivo. El reproductor evita reasignar la sesión/superficie y el estilo de subtítulos en actualizaciones no relacionadas. Distingue errores de red/lectura, contenedor, códec y salida de audio conservando el código de Media3; e informa de pistas de audio incompatibles y bitrate cuando la pista lo publica. El acceso a `Format.averageBitrate` declara la aceptación de la API no congelada únicamente en `describeTrack`, según la [guía oficial de Lint de Media3](https://developer.android.com/media/media3/exoplayer/troubleshooting#unstable-api). No se modifican el búfer ni los decodificadores sin evidencia física. [Notas de Media3](https://developer.android.com/jetpack/androidx/releases/media3).
- CI añade en API 36 una imagen PNG válida superior a 32 MiB y un MP4 disperso que contiene muestras reales por encima de 5 GiB (tabla `co64`). La prueba con mando exige decodificar la imagen, renderizar el vídeo, saltar y observar que la reproducción avanza. El MP4 prueba posiciones de 64 bits sin transferir 5 GiB; no sustituye una prueba de caudal o HDR en TV física.

### Lectura secuencial y casos SMB independientes

- En [API 36, commit `cca8e59`](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/49952100536/job/153969607684), el visor superó el tiempo de espera con «Loading image…». Para preparar imágenes, la lectura secuencial usa ahora el [flujo nativo de SMBJ 0.15.0](https://github.com/hierynomus/smbj/blob/v0.15.0/src/main/java/com/hierynomus/smbj/share/FileInputStream.java), con tamaño de lectura negociado y una solicitud adelantada. El temporal sigue escribiéndose con bloques de 128 KiB. El flujo y su archivo remoto se cierran juntos; Media3 conserva la lectura por posición de 64 bits. El registro anterior no separa la duración de transferencia y decodificación; no demuestra una mejora medida.
- El guion inicia por separado el PNG y el vídeo, así un fallo en uno no oculta el otro. La prueba de subida espera el portapapeles y cada pantalla antes del siguiente Back, según el patrón de [espera de estado de UI de Android](https://developer.android.com/training/testing/other-components/ui-automator). Mantiene las comprobaciones de contenido final y limpieza del temporal remoto.

[En CI, `4a8e0aa`](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/49956810684) pasó compilación, Lint y API 24/28/30. En API 36 pasaron el vídeo con salto superior a 5 GiB y la subida validada. El PNG SMB siguió en «Loading image…» al alcanzar 60 segundos; el artefacto no mostró en qué fase se detuvo. El visor ahora distingue lectura, decodificación y error de lectura, con porcentaje basado en bytes escritos cuando conoce el tamaño. No se aumentó el plazo de CI. Se compara el mismo PNG local y remoto en el emulador, con registro de fases, para separar lector SMB y decodificador de Android sin cambiar el archivo de prueba.

[CI de `625d642`, API 36](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/49961803385/job/154001373888): la fase de decodificación por SMB empezó a los 1,6 s y el PNG se mostró a los 59,2 s. Localmente, el mismo PNG superó los 60 s. El coste observado no es el transporte SMB. La muestra contiene 33 MiB en un bloque auxiliar de un PNG de 320×180; no representa el coste normal de todos los PNG grandes. El APK de instrumentación compara por separado [BitmapFactory](https://developer.android.com/reference/android/graphics/BitmapFactory#decodeFileDescriptor(java.io.FileDescriptor)) y [BitmapRegionDecoder](https://developer.android.com/reference/android/graphics/BitmapRegionDecoder) con los mismos bytes, verificando dimensiones y píxeles frente al PNG sin el bloque auxiliar. Se mantiene el caso del visor, con el mismo plazo y sin cambiar su decodificador.

### Limpiador local: revisión y borrado

El análisis muestra candidatos y archivos grandes sin leer su contenido. El muestreo y SHA-256 de duplicados solo se ejecutan al abrir esa pestaña, sobre el mismo inventario; los límites y fallos de lectura se muestran. El presupuesto de duplicados y la comparación exacta antes de eliminar se conservan.

El borrado desde el limpiador rechaza la operación si falta el permiso del sistema o la revisión está desactualizada: por ruta local se contrasta fecha, dispositivo/inodo y tipo con [Os.lstat](https://developer.android.com/reference/android/system/Os#lstat(java.lang.String)); por [SAF](https://developer.android.com/training/data-storage/shared/documents-files) se exige fecha del proveedor, tamaño, tipo y capacidad de borrado. Si no hay metadatos no se ofrece el borrado rápido. Una carpeta de SAF no se elimina desde el limpiador porque la comprobación de que esté vacía no es atómica con la eliminación del proveedor. No se promete una garantía transaccional para archivos SAF.

La selección masiva solo incluye carpetas locales vacías y metadatos de miniaturas, no instaladores, copias ni descargas parciales. La caché propia pide confirmación y deja las áreas de imágenes y exportaciones a sus gestores. Se excluyen enlaces y archivos recientes. Referencia: [archivos privados y caché de Android](https://developer.android.com/training/data-storage/app-specific). El caso Android TV de limpieza ahora verifica una sustitución de igual tamaño entre selección y confirmación, además de cancelar y borrar el archivo específicamente revisado.

### Revisión del limpiador: límites, consentimiento y resultados

- Android 8.1 (API 27) o posterior incorpora mtime y ctime de alta precisión al sello local, según [StructStat](https://developer.android.com/reference/android/system/StructStat). El limpiador exige un SHA-256 completo para el borrado rápido de archivos directos en API 24–26 y documentos SAF en todas las versiones: solo captura hasta 128 candidatos de 64 KiB como máximo por análisis, con tamaño validado y lectura acotada, apertura local sin seguir el enlace final y metadatos SAF contrastados tras la lectura. Los otros archivos siguen visibles en el analizador; la gestión ordinaria está en Archivos. La comparación de duplicados mantiene su contraste byte a byte. Esto no convierte comprobación y eliminación en una operación atómica; SAF tampoco garantiza esa semántica con [DocumentsContract](https://developer.android.com/reference/android/provider/DocumentsContract).
- En API 24–26 el sello local no usa el inodo: el daemon FUSE de almacenamiento emulado asigna `st_ino` con un contador y lo regenera tras `FUSE_FORGET` ([AOSP `system/core/sdcard`, android-7.0.0_r1](https://github.com/aosp-mirror/platform_system_core/blob/android-7.0.0_r1/sdcard/sdcard.c)), mientras mtime y ctime proceden del sistema de archivos real. Ese reciclaje hacía fallar de forma intermitente el segundo borrado de la prueba de TV en API 24 ([CI de `5e8b5fe`](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/50048195268/job/154292713292)) con «File metadata changed; scan again». En esas versiones se conserva el dispositivo y la revisión sigue exigiendo tamaño, fechas y SHA-256 completo del contenido. API 27+ mantiene dispositivo/inodo. Limitación conocida: un dispositivo API 27–28 sin sdcardfs puede rechazar (nunca aceptar indebidamente) un borrado si el inodo FUSE cambia; requiere volver a analizar.
- El análisis corta el inventario de carpetas anchas dentro de su presupuesto. En API 26+ lee entradas directas con [Files.newDirectoryStream](https://developer.android.com/reference/java/nio/file/Files#newDirectoryStream(java.nio.file.Path)); en API 24–25 File.list todavía entrega un arreglo de nombres, pero solo se consultan metadatos dentro del límite. SAF cierra el cursor al alcanzar el límite; no controla cuánto trabajo hace el proveedor para prepararlo. Una carpeta truncada no se clasifica como vacía.
- Duplicados muestra archivos que quedaron sin verificar. El análisis ordinario no gasta todo el presupuesto en un solo archivo de un grupo; la opción explícita lleva el máximo de lectura completa de 512 MiB a 1 GiB. Las coincidencias de prefijo no se presentan como duplicados confirmados. Los grupos que exceden incluso el presupuesto ampliado siguen marcados como sin verificar.
- Los fallos de lote quedan visibles junto a sus archivos. No se reutiliza el consentimiento de una selección fallida. El resumen muestra tamaño lógico eliminado, no espacio físico recuperado. La limpieza de caché informa recorridos o eliminaciones parciales y mantiene excluidas las rutas manejadas por los visores.

El recorrido del limpiador enlaza Arriba de la primera fila habilitada con «Eliminar seleccionados» mediante [focusProperties](https://developer.android.com/develop/ui/compose/touch-input/focus/change-focus-behavior). El enlace solo existe mientras la acción esté disponible. La prueba de TV exige foco explícito con el mando y comprueba que el diálogo abre en Cancelar antes de aceptar un borrado.

### Portapapeles de Archivos a SMB

Pegar en SMB copia archivos locales únicamente. Una selección de Mover no inicia una copia ni elimina el origen; el aviso indica cómo cambiar a Copiar. En una selección mixta se conservan las carpetas. Se retiran del portapapeles solo los archivos publicados y verificados mediante la ruta SMBJ existente; si hay fallo o cancelación quedan el archivo no confirmado y los que no se intentaron. Una selección más reciente no se sobrescribe. El mensaje indica cuántos archivos se verificaron y pide revisar el destino antes de reintentar una subida de resultado incierto. No cambian permisos, protocolo, política de no sobrescritura ni dependencias.

### Cierre del selector SMB de Android 17

El [contrato de NsdManager](https://developer.android.com/reference/android/net/nsd/NsdManager) entrega `onServiceInfoCallbackUnregistered` cuando el usuario cierra el selector sin elegir, y desregistra automáticamente después de entregar el servicio elegido con `FLAG_SHOW_PICKER`. Antes, la cancelación del usuario dejaba suspendida la solicitud hasta 120 s. Ahora esa notificación finaliza sin selección ni error, el primer resultado es definitivo y salir de la pantalla cancela su propia solicitud. Se conservan la IP, el puerto, la red seleccionada y el acceso acotado al servicio sin solicitar permiso general. Los casos de cierre, error y cancelación se prueban simulando los callbacks del sistema; falta verificar el selector en un dispositivo Android TV con API 37.

### Retirada del almacenamiento USB

Desde API 30 se observa el volumen con [StorageManager.StorageVolumeCallback](https://developer.android.com/reference/android/os/storage/StorageManager#registerStorageVolumeCallback(java.util.concurrent.Executor,android.os.storage.StorageManager.StorageVolumeCallback)); API 24–29 conserva los avisos del sistema, incluida la retirada inesperada. La suscripción se limpia al dejar de observar y el inventario se actualiza en IO. Solo se invalida un volumen extraíble conocido que deja de estar montado; un volumen de solo lectura sigue visible y los otros discos no se interrumpen. Se rastrea la ruta directa o el UUID en los documentos del proveedor de almacenamiento de Android, sin revocar permisos SAF.

Al retirar el USB mientras se navega, el explorador cancela el listado y las transferencias activas de esa carpeta, cierra diálogos y vistas dependientes, y vuelve a Archivos en la lista de USB. El foco vuelve al control nativo de búsqueda, que no depende de una fila extraíble. La pertenencia por ruta, UUID y proveedor se comprueba en JVM. La recepción del evento, la recuperación del foco con mando y las operaciones abiertas al desconectar requieren pruebas con un USB físico.

### Actualización de carpetas locales en pantalla

[Android FileObserver](https://developer.android.com/reference/android/os/FileObserver) avisa de altas, bajas, movimientos y escrituras cerradas para la carpeta directa visible, sin sondeos, dependencias ni permisos nuevos. Usa el constructor File desde API 29 y el de ruta en API 24–28. La observación termina al cambiar de carpeta o dejar de estar visible; se agrupan las ráfagas antes de volver a leer. Al regresar a la app se vuelve a leer una vez la carpeta directa con acceso vigente. Los proveedores SAF, SMB, la acción manual Actualizar y la retirada de USB conservan sus rutas. El caso de CI crea y elimina un archivo desde fuera de Vireo sin pulsar Actualizar y comprueba que el mando conserva el foco en el archivo que ya estaba seleccionado.

### Reconexión SMB recordada con permiso por servicio en Android 17

- Al guardar un SMB elegido con el selector de Android, se añade el nombre y tipo DNS-SD al perfil cifrado de Android Keystore. No se guarda el objeto de red ni se migra a ciegas un perfil antiguo por IP. Ambas entradas, «Reconectar recurso guardado» y la fila de Guardados, comparten el mismo flujo.
- Conforme al [ejemplo oficial de redescubrimiento de NsdManager](https://developer.android.com/reference/android/net/nsd/NsdManager), se comprueba `checkPermissionForService`. Si sigue autorizado, se resuelve sin mostrar el selector y se conecta usando la red y el puerto de la respuesta actual. Si se revocó, se abre el selector nativo filtrado literalmente por el nombre recordado. Atrás cancela sin abrir otro permiso. Un timeout, error o servicio no disponible tampoco habilita la conexión general.
- Si cambia la IP o el puerto, la contraseña guardada no se usa: se abre el cuadro con el destino actual, un aviso y la contraseña vacía. Si el servicio devuelto no coincide, se rechaza la respuesta. Cambiar el host en un cuadro abierto desde el selector no convierte la operación en conexión manual. DNS-SD no autentica criptográficamente el servidor; verifica el destino antes de introducir la contraseña.
- Los perfiles manuales y anteriores conservan su recorrido. Para convertir uno antiguo, vuelve a seleccionar el servidor con el selector de Android y guarda la conexión de nuevo. Un perfil creado con el selector no pide acceso a toda la LAN y no se degrada a una conexión manual en un dispositivo anterior a Android 17. No se añaden permisos ni dependencias.

#### Validación de la reconexión SMB en Android TV 17 (API 37)

**Evidencia disponible (2026-12-17).** [CI del commit `9584ebb`](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/50092799659): compilación y cuatro trabajos de Android TV (API 24, 28, 30 y 36) aprobados. Los cuatro abrieron nuevamente un recurso SMB manual guardado después de forzar el cierre, y actualizaron una carpeta local sin perder el foco del mando. Las pruebas JVM comprueban las decisiones de permiso, destino y cierre de callbacks. Ninguno de esos resultados ejecuta el selector de API 37.

**Prueba de dispositivo: pendiente.** No hubo una TV API 37 accesible. Los catálogos oficiales de [Android TV](https://dl.google.com/android/repository/sys-img/android-tv/sys-img2-3.xml) y [Google TV](https://dl.google.com/android/repository/sys-img/google-tv/sys-img2-3.xml), consultados el 17 de diciembre, no anunciaban una imagen API 37. No se sustituye esta prueba por un emulador de teléfono.

**Procedimiento de aceptación**

1. Usa una TV de pruebas con API 37 (verifica con `adb shell getprop ro.build.version.sdk`). Descarga el [APK minificado de pruebas del mismo commit](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/50092799659/artifacts/17134312306). Tiene firma de pruebas y el mismo identificador de paquete: no sobrescribas ni desinstales una instalación pública. Prepara un Samba de pruebas con un archivo conocido y un anuncio DNS-SD `_smb._tcp` en la misma LAN.
2. Sin conceder el [permiso de acceso general a la LAN](https://developer.android.com/privacy-and-security/local-network-permission), elige el servidor con el mando, abre el archivo y guarda la conexión. Fuerza el cierre y vuelve a abrir desde Guardados. Debe poder leer el mismo archivo sin abrir el selector ni pedir el permiso general.
3. Si esa TV permite retirar la concesión individual desde los ajustes del sistema, retírala sin borrar datos de Vireo. Al reconectar, espera el selector filtrado por el servicio guardado; pulsa Atrás con el mando y comprueba que la pantalla sigue respondiendo. Si el firmware no ofrece ese control, registra este caso como no ejecutado; revocar el permiso general o borrar los datos de Vireo no equivale a revocar esa concesión.
4. Con el mismo nombre y tipo de servicio, anuncia otra IP o puerto. Sin introducir credenciales, comprueba que Vireo muestra el destino nuevo con la contraseña vacía; el registro del Samba de pruebas no debe mostrar un intento de autenticación con la contraseña guardada.
5. Registra modelo, compilación del sistema, SHA del código y SHA-256 del APK, junto al resultado de cada caso, sin incluir credenciales ni direcciones de uso privado.

#### Auditoría de la rama `maintenance/tv-stability` (2026-12-17)

- **Carpetas locales:** un cambio externo detectado por `FileObserver` recarga solo el listado (`folderChanges`), tras 500 ms sin eventos. Ya no incrementa `revision`, que forma parte de la clave de miniaturas y recalcula capacidad, espacio libre y búsqueda; antes, un escritor ajeno en la carpeta abierta volvía a decodificar todas las miniaturas visibles. Limitación: si otro proceso sobrescribe un archivo con el mismo tamaño, su miniatura no se renueva hasta la siguiente recarga completa (volver a la app, Actualizar o una operación propia).
- **Selector NSD (API 37):** la [referencia de `NsdManager.ServiceInfoCallback`](https://developer.android.com/reference/android/net/nsd/NsdManager.ServiceInfoCallback) indica que `onServiceUpdated` se notifica «until NsdManager.unregisterServiceInfoCallback is called». La retirada automática tras elegir un servicio solo aparece en comentarios del ejemplo de [`NsdManager`](https://developer.android.com/reference/android/net/nsd/NsdManager), que también declara seguro desregistrar varias veces en SDK extension 22+. El callback se desregistra ahora siempre tras el primer resultado.
- **Identidad del servicio:** la referencia no documenta el formato de `NsdServiceInfo.getServiceType()`. Se aceptan puntos inicial y final, se compara el nombre sin distinguir mayúsculas (como `DiscoveryRequest.Builder.setServiceNameFilter`) y las peticiones usan siempre `_smb._tcp`, el formato documentado de `DiscoveryRequest.getServiceType()`.
- **Perfiles guardados:** un perfil ilegible se omite sin ocultar los demás.
- **Portapapeles SMB:** si una selección más reciente sustituyó a la pulsada, no se muestra «0 archivos subidos».
- Pendiente igual que antes: el recorrido API 37 no se ejecuta en CI ni en dispositivo.

### Reproductor: lectura SMB y controles (2026-12-18)

- **Bloqueo en «Cargando búfer…» por SMB:** medido por el propietario con ADB en una TV con Wi-Fi: unas 300 peticiones/s de 156 bytes y 123 KB/s con un MKV 1080p. Causa confirmada en el código de SMBJ 0.15.0: cada `File.read` es una petición SMB2 READ firmada. `SmbDataSource` lee ahora con `File.getInputStream()` (bloques de hasta 1 MiB con la siguiente petición en vuelo). `SmbRangeReaderTest` cubre los límites del rango y el fin de archivo prematuro. CI añade 4 ms de retardo a las respuestas SMB del loopback. Pendiente: medir de nuevo en la TV que reportó el fallo.
- **Controles del reproductor:** rediseño según [PLAYER.md](PLAYER.md#player-controls-layout-2026-12-18). Se eliminan la tarjeta de controles en dos filas, los botones deshabilitados permanentes, «CC S/M/L», «Subtítulo externo» y «Cerrar pistas»; el tamaño y los archivos de subtítulos pasan al panel de subtítulos. Las pruebas de TV buscan los botones de transporte por descripción de contenido. Aceptación visual en TV física pendiente.

## Visor de imágenes: controles (2026-12-18)
Barra de botones FlowRow con texto sustituida por barra de iconos TV Material con degradados, nombre de la acción enfocada y paso de imagen con Izquierda/Derecha cuando el HUD está oculto. tests/tv_runtime.py usa content-desc para Zoom +, Pan, Rotate y Back. Pendiente: aceptación visual en TV real y CI tv-runtime.

## Reproductor: audio no compatible y métricas (2026-12-18)
Aviso persistente cuando ninguna pista de audio es reproducible en la TV, y pistas no compatibles mostradas deshabilitadas. El panel Info muestra el tiempo hasta el primer fotograma, la velocidad de lectura activa y el búfer (segundos y bytes). tv_runtime imprime líneas `METRICS` con estos valores y el PSS de la app. No se limita el búfer: queda pendiente de datos. El decodificador FFmpeg queda pendiente de decisión del dueño (licencia LGPL y compilación nativa).

## Reproductor: frecuencia de pantalla y fluidez (2026-12-18)
Ajuste de la frecuencia de la TV a la del vídeo según la guía oficial de frame rate: Surface.setFrameRate desde la app y cambio no continuo solo en vídeos de 10 minutos o más cuando el usuario eligió "Siempre". Contadores de fotogramas perdidos y de fps de vídeo frente a Hz de pantalla en Info y en METRICS. Corregida la lectura del allocator (Media3 1.11 solo expone getAllocator(PlayerId)). Pendiente: validación física en TV.

## Revisión de vídeo y limpieza (2026-12-18)
Media3 1.11.1 estable según https://developer.android.com/jetpack/androidx/releases/media3. Se conserva minSdk 24, target 37 y compile 37.2. Sin permisos ni dependencias nuevos. Véanse PLAYER y APP_MANAGEMENT para las rutas vigentes. La revisión elimina la reserva de espacio como método de limpieza. Un búfer de hash por análisis y actualizaciones de progreso por porcentaje. Se comprueban el contenido y la copia conservada antes de solicitar el borrado. El ensayo de API 24 reconoce exclusivamente el aviso de ConfigUpdater observado en 50267954085. Validación física HDMI, HDR, SMB y caché de fabricante pendiente.

## Exploración con mando (2026-12-18)
Compose Foundation 1.13.1 y TV Material 1.1.0, sin cambios de dependencias. Menú lateral superpuesto, carpetas horizontales, miniaturas 16:9, foco menta y rutas abreviadas. Paginación según filas visibles en local y SMB. Al volver de una subcarpeta SMB se busca su nombre en el nuevo listado. Se conserva Pegar cuando hay archivos en el portapapeles. Referencias en UI.md. Pruebas nuevas de límites, rutas y mando. Pendiente de comprobación visual y de ejecución en TV.

## Identidad del lanzador de TV (2026-12-18)
Se usa la carpeta azul con la firma circular del propietario. PNG fuente de 1254 × 1254, SHA-256 `247051f5301715835316379e518d3e8c8679d8806fe47e4219e65703750f8afd`. El ajuste centra la carpeta sin alterar la proporción. El nombre se mantiene en la etiqueta del sistema.

- Android 7 y 7.1 usan iconos cuadrados de 80 a 320 px. Desde API 26, icono adaptativo de 108 dp por capa con fondo negro. La firma forma parte del original. Android TV no usa iconos temáticos.
- Banner 16:9. Desde el 2026-12-22 sale del generador de VireoPlayTV; véase más abajo.
- Verificadas las dimensiones de 15 PNG y el encaje circular de los símbolos en cinco densidades. Pendiente de verificar en un lanzador físico.
- https://developer.android.com/design/ui/tv/guides/system/tv-app-icon-guidelines
- https://developer.android.com/develop/ui/compose/system/icon_design_adaptive

## Foco del limpiador y pausa HDMI (2026-12-18)
En la [ejecución 50274551364](https://github.com/ReinierTutoriales/VireoExplorerTV/actions/runs/50274551364), API 28, 30 y 36 mostraron el inventario sin la pestaña Applications. El foco inicial ahora se solicita en la pestaña activa y deja de depender de la carga y composición de la primera fila. Al abrir duplicados se retiran el foco y el controlador Atrás del padre. La prueba de TV exige mando para entrar, volver de duplicados y abrir el análisis. Guarda capturas de las tres vistas.

Durante el cambio HDMI, la pausa temporal de Media3 ya no invierte la acción del mando. La pausa explícita cancela la reanudación automática. Se añaden casos unitarios para pausa, cambio de modo y fin del vídeo. Queda pendiente la comprobación física del cambio de frecuencia.

Se mantienen SDK 37.2, Media3 1.11.1 y Foundation 1.13.1. Las bibliotecas directas coinciden con Google Maven y Maven Central. Se mantiene la excepción de Kotlin 2.4.21 frente a 2.5.0 descrita en UPSTREAM_VERIFICATION.md para Gradle 9.9.3. Referencias de Android sobre [foco](https://developer.android.com/develop/ui/compose/touch-input/focus/request-focus), [frecuencia](https://developer.android.com/media/optimize/performance/frame-rate) y [MediaStore](https://developer.android.com/reference/android/provider/MediaStore).

## Acceso parcial a multimedia (2026-12-18)
En API 34 o posterior el limpiador solo consideraba los tres permisos completos. Ahora admite la selección visual de Android, permite modificarla y vuelve a consultar MediaStore al regresar con acceso parcial. Descarta confirmaciones obsoletas al cambiar los permisos. La verificación del espacio recuperado excluye las categorías donde una fila puede desaparecer por un cambio de selección. Pruebas de permisos de API 29 a 35 y referencia oficial en PERMISSIONS.md.

## Soporte y actualizaciones
La pestaña Soporte permite consultar bajo demanda la [última publicación estable](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) del repositorio. La consulta se ejecuta en IO con límites de conexión y lectura. Se compara la etiqueta numérica con BuildConfig.VERSION_NAME, también usado en Ajustes. Se comprobó la etiqueta 0.1.2 y su APK en GitHub. La descarga y la instalación quedan a cargo del usuario.

Los enlaces a versiones, incidencias y aportes voluntarios de PayPal usan [ACTION_VIEW](https://developer.android.com/guide/components/intents-common#Browser). Los tres QR se generaron localmente con qrcode 8.3.1 y se decodificaron con ZXing para verificar los destinos. No se incluye ninguna biblioteca QR en la app. La prueba de mando recorre los destinos y regresa al inicio sin abrir enlaces externos.

## Unidades USB y particiones (2026-12-18)

El listado usa [StorageManager](https://developer.android.com/reference/android/os/storage/StorageManager) desde API 24 y contrasta los nombres de [MediaStore](https://developer.android.com/reference/android/provider/MediaStore#getExternalVolumeNames(android.content.Context)) desde API 29. También muestra volúmenes físicos secundarios sin la marca de extraíble. Cada partición expuesta por Android tiene una fila propia. La identificación de hardware mediante [USB Host](https://developer.android.com/develop/connectivity/usb/host) distingue una memoria conectada de un volumen montado. No se abre el dispositivo en modo USB directo.

La ruta procede de [StorageVolume](https://developer.android.com/reference/android/os/storage/StorageVolume) desde API 30. En API 24 a 29 se comprueba con StorageManager la pertenencia de la raíz. Sin lectura directa se puede usar el [selector de carpetas](https://developer.android.com/training/data-storage/shared/documents-files). Se muestran las carpetas externas autorizadas aunque falte el UUID. Se consultan los datos de [StatFs](https://developer.android.com/reference/android/os/StatFs) en IO y se bloquean acciones de escritura en particiones de solo lectura. Las notificaciones y el botón Actualizar vuelven a consultar el sistema.

Los [formatos multimedia](https://developer.android.com/media/platform/supported-formats) se clasifican por MIME y extensión. Para documentos externos de tipo genérico se consulta [MimeTypeMap](https://developer.android.com/reference/android/webkit/MimeTypeMap). La reproducción depende del contenedor, Media3 y los decodificadores disponibles. No se añaden permisos, controladores ni dependencias. Se mantiene el SDK 37.2 y el catálogo de la rama.

La prueba de TV cubre el acceso desde Inicio, Actualizar y Atrás sin acceso global. En hardware queda verificar conexión en caliente, retirada durante una copia, particiones con etiquetas iguales y lectura/escritura por sistema de archivos. Android decide qué particiones monta y qué formatos admite cada TV. La aplicación no formatea discos.

## Lectura USB opcional y reconexión (2026-12-18)

En Inicio → USB, las unidades montadas siguen usando el acceso de Android. Desde API 30, las unidades recientes desconectadas aparecen por UUID si el sistema las recuerda. Al reconectar se vuelven a ofrecer carpetas recientes que coinciden con la ruta montada o con una concesión SAF de ese volumen. Se conserva el historial de la aplicación sin conceder permisos nuevos.

**Leer USB directamente** pide permiso de Android para un dispositivo concreto. La app usa USB Host con SCSI transparente, Bulk-Only Transport y la primera unidad lógica. Reclama la interfaz con `force=false` y la libera al terminar cada operación. Un controlador del sistema puede mantener ocupada la interfaz incluso sin montar la partición. En ese caso se ofrece el selector del sistema. UAS y otras unidades lógicas requieren la vía del sistema.

La lectura directa reconoce tablas MBR con particiones lógicas y GPT con comprobación del CRC de cabecera y tabla. Admite sectores lógicos de 512 a 4096 bytes, FAT32, exFAT y archivos ordinarios NTFS con datos residentes o extensiones simples. No admite BitLocker, NTFS comprimido, cifrado o disperso, ni flujos alternativos. Los límites incluyen 256 particiones, 10000 entradas por directorio, 64 niveles de navegación y 16 MiB de entradas por directorio FAT. Los formatos desconocidos se remiten al selector del sistema.

Al elegir un archivo se pide confirmación para copiarlo a Descargas. La copia usa la verificación de tamaño y SHA-256 existente. Desde API 29 se publica con MediaStore tras verificarla. La vía directa no formatea, modifica ni monta el disco. Para reproducir un archivo por esta vía primero se guarda la copia.

Se probaron en JVM cuatro imágenes de 96 MiB creadas con FATtools 1.1.23 (MBR y GPT con FAT32 y exFAT). En cada una se recuperó un archivo de 198913 bytes con nombre Unicode en una subcarpeta. Se verificaron también 25 archivos de una imagen NTFS de 128 MiB creada con mkntfs y ntfscp. Los bytes se compararon con los originales. Estas herramientas de prueba no se distribuyen. Las pruebas unitarias incluyen corrupción de tablas, lecturas cortas, direcciones de 64 bits, cancelación y registros NTFS inválidos. Falta comprobar la solicitud de permiso, el mando y la conexión física en Android TV y Google TV.

## Lista de carpetas compartidas SMB (2026-12-22)

- Con el recurso en blanco, "Conectar" pide la lista al servidor (`SmbShares.kt`, smbj-rpc) y la muestra para elegir. Escribir el nombre sigue funcionando.
- Se ocultan impresoras, recursos administrativos (`C$`, `IPC$`) y los terminados en `$`. Un usuario o contraseña rechazados tienen su propio mensaje.
- Atrás en la lista vuelve al formulario con los datos escritos. La contraseña de la consulta se borra al terminar.
- Validado en local contra Samba 4.19 con firma obligatoria y la interfaz real en Robolectric: contraseña incorrecta, lista, foco en la primera carpeta y apertura. 151 tests, lint sin errores, `assembleDebug` y `assembleRelease`. `tests/tv_runtime.py` elige el recurso de la lista en la variante release.
- Sin contraseña decide el servidor: con usuario se prueba esa cuenta; con el usuario vacío, `guest` o `invitado`, también el acceso de invitado y el anónimo. Si no admite a nadie sin contraseña, el mensaje lo dice.
- La firma SMB es opcional solo sin contraseña, incluso si el servidor la anuncia como obligatoria pero admite invitados sin ella (`acceptUnsignedGuest`). Un invitado no tiene clave para firmar: alguien en la red local podría alterar los datos sin que la app lo note. Con contraseña la firma sigue siendo obligatoria y, si el servidor degrada la cuenta a invitado, se rechaza con un mensaje propio.
- Comprobado contra Samba 4.19 (lista y lectura): sin usuario, `invitado`, usuario desconocido, cuenta con contraseña vacía, cuenta con contraseña, contraseña omitida y contraseña incorrecta, con `map to guest = Bad User` (firma opcional y obligatoria) y con `guest ok = no`.
- Pendiente: TV física, Windows y NAS reales. Windows 11 24H2 rechaza por defecto el acceso de invitados ([Microsoft](https://learn.microsoft.com/en-us/windows-server/storage/file-server/enable-insecure-guest-logons-smb2-and-smb3)).

## Escáner SMB: límites corregidos (2026-12-22)

- Los servidores aparecen en cuanto responden y la tarjeta muestra el porcentaje; antes la lista del escaneo salía entera al final.
- Redes grandes: hasta la /20 propia (4093 direcciones), empezando por la /24 de la TV; antes, por encima de /22 solo se miraba la /24.
- Los equipos de la /24 que no contestan en 450 ms tienen un segundo intento de 1,5 s (NAS en reposo, Wi-Fi con ahorro de energía).
- Con una VPN activa se escanea la red Wi-Fi o Ethernet, no la del túnel. Si la VPN bloquea la red local, tampoco se podrá conectar.
- Nombre del equipo también desde el saludo SMB (desafío NTLM, con SMBJ y sesión anónima) cuando fallan NetBIOS y DNS inverso.
- Los servicios mDNS se resuelven durante la búsqueda: muestran su IP y no se duplican con el mismo equipo escaneado. Antes de API 34 se resuelven de uno en uno, como exige `NsdManager`.
- El escaneo usa su propio límite de 64 hilos y no bloquea las operaciones de archivos. Al elegir un servidor, el foco pasa al primer dato que falta.
- Validado en local: 148 tests, lint sin errores, `assembleDebug` y `assembleRelease`; sondeo y nombre comprobados contra un Samba 4.19 con NetBIOS desactivado.
- Pendiente: TV física, VPN y red real mayor que /24.
- Fuentes: [NsdManager](https://developer.android.com/reference/android/net/nsd/NsdManager), [ConnectivityManager](https://developer.android.com/reference/android/net/ConnectivityManager), [limitedParallelism](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/-coroutine-dispatcher/limited-parallelism.html).

## Correcciones de la revisión: SMB, reproductor, plurales y MainActivity (2026-12-22)

- SMB: `SmbModel.startTransfer` centraliza las siete operaciones remotas y usa `TransferKeepAlive`, el mismo servicio en primer plano `dataSync` que las copias locales. Un trabajo cancelado al desconectar ya no borra el siguiente. La copia desde USB directo también lo usa. Los avisos de borrado remoto están traducidos.
- Reproductor: los subtítulos de la parte baja suben con `translationY` la altura real de los controles; los colocados más arriba no se mueven (`isBottomCue`). El D-pad no sale del panel abierto (`focusProperties.onExit`) y al cerrarlo el foco vuelve al botón que lo abrió. Las acciones secundarias son iconos que muestran su etiqueta con el foco, sin desplazamiento horizontal ni recorte.
- Plurales en los cinco mensajes restantes, con `files_count`, `folders_count`, `deleted_count` y `failed_count`.
- `MainActivity.kt` pasa de 2283 a menos de 1000 líneas: `FolderScreen`, `FolderDialogs`, `EntryActionsDialog`, `FilesPage`, `FavoritesPage`, `TransfersPage` y `SettingsPage`. Es un traslado sin cambios de comportamiento.
- Validado en local con Robolectric, sin añadir dependencias: foco del panel, retorno y etiquetas a 1080p con fuente normal y al 130 %; navegación por las páginas, abrir una carpeta, su menú contextual y borrar un archivo. Pendiente: subtítulos sobre vídeo real, transferencia SMB larga fuera de la app y TV física.
- Fuentes: [foco en Compose](https://developer.android.com/develop/ui/compose/touch-input/focus/change-focus-behavior), [servicios dataSync](https://developer.android.com/develop/background-work/services/fgs/service-types#data-sync).

## Actualizador integrado (2026-12-22)

Antes, «Abrir versión» de Soporte solo abría la página de la release con `ACTION_VIEW`. En las TV sin navegador fallaba y, con navegador, la instalación quedaba fuera de la app. Ahora `AppUpdate.kt` descarga `VireoExplorerTV-<tag>.apk` desde las descargas de releases de este repositorio, comprueba el tamaño y el SHA-256 que GitHub publica en el campo `digest` del asset, y verifica con `getPackageArchiveInfo` que es este paquete con un `versionCode` mayor. Después lo instala con una sesión de `PackageInstaller`. `UpdateInstallReceiver` (no exportado) abre la confirmación del sistema y comunica el resultado a la pantalla. Si falta el permiso de orígenes desconocidos se abre `ACTION_MANAGE_UNKNOWN_APP_SOURCES`. Se eliminaron `html_url` y los textos de «Abrir versión».

- Las releases 0.1.6 y 0.1.7 están firmadas con el mismo certificado (SHA-256 `B6:42:66:16:…:31:A3`), así que la actualización sobre una instalación anterior es válida.
- Las versiones instaladas hasta la 0.1.7 tienen el actualizador antiguo: hay que instalar a mano una vez la primera versión que incluya este cambio.
- Validado: `assembleDebug`, `lintDebug` sin errores y `ReleaseApkTest`/`SupportScreenTest`. Falta probar descarga e instalación en una TV física.
- Pantalla de Soporte rehecha: una sola acción de actualización (buscar o instalar según el estado) en lugar de dos filas y una píldora duplicada; `LazyColumn` con claves y tipos estables; textos con `maxLines` y elipsis; el QR ocupa el alto que queda (máx. 240 dp, proporción 1:1), así que el panel ya no se recorta. `SupportContent` es sin estado. Capturas con Robolectric (gráficos nativos, solo en local, sin añadir dependencias) a 1280×720 y 1920×1080, en español e inglés y con escala de fuente 1,3: nada se recorta. Se eliminaron `support_new`, `support_status_current` y `support_status_new`.
- [PackageInstaller](https://developer.android.com/reference/android/content/pm/PackageInstaller) y [assets de releases](https://docs.github.com/en/rest/releases/assets), consultados el 2026-12-22.

## Logo unificado de Vireo (2026-12-22)

El propietario aprobó un mismo logo para las tres apps: anillo con una V plegada y un play, seguido del resto del nombre en blanco. Desde el 2026-12-23 la insignia hace de letra V, las letras son «ireoExplorer» y debajo va «TV» en cuatro colores, en lugar de «Android TV». Las letras están dibujadas con un trazo redondo propio, sin fuente; tamaño, grosor y márgenes son iguales en las tres apps. Todo sale de `scripts/build-brand-assets.py`; `--check` comprueba los recursos y solo necesita Python.

- Banner: `drawable/banner.xml`, vector de 160 × 90 dp, opaco hasta los bordes. El nombre y «TV» van en tres líneas para que la insignia ocupe 144 de las 180 unidades de alto (antes 88) y el texto llegue a unas 10 unidades del borde.
- Icono adaptativo: anillo de 70 dp. La [guía de iconos para TV](https://developer.android.com/design/ui/tv/guides/system/tv-app-icon-guidelines) indica que los 72 dp centrales nunca se recortan. Antes de API 26, anillo de 47 dp en un vector de 48 dp, sin los detalles finos.
- README: `assets/brand/vireoexplorer-readme.svg`, de 1280 × 480 con esquinas transparentes.
- Los degradados en vectores requieren API 24, el mínimo de la app.
- Falta comprobarlo en una TV física.

## Publicación automática de versiones (2026-12-20)
`signed-apk.yml` añade el job `release`, que depende de la firma. Solo se ejecuta cuando la firma produce un APK desde `main` cuyo `versionName` aún no tiene etiqueta. Antes de publicar comprueba `BUILD.txt` contra el commit y verifica `SHA256SUMS`. Después crea la release con el APK, `SHA256SUMS`, `BUILD.txt` y notas generadas por GitHub. El permiso `contents: write` queda limitado a ese job y la clave de firma no llega a él. Un merge sin cambio de versión no publica nada.

## Funcionamiento del explorador (2026-12-20)
Auditoría funcional sobre `main` 701e7eb; el propietario aprobó las 11 mejoras y una verificación de origen menos estricta.
- Mover y copiar archivos dentro de una misma concesión SAF usa `DocumentsContract.moveDocument`/`copyDocument` si el proveedor anuncia `FLAG_SUPPORTS_MOVE`/`FLAG_SUPPORTS_COPY`. Si falla sin dejar destino, vuelve a la copia verificada.
- La copia verificada relee el destino completo; al mover ya no relee el origen, sino que compara nombre, tamaño y fecha de modificación antes de borrarlo.
- `copyDirectory` lista cada carpeta sin ordenar ni calcular permisos de escritura y lleva en memoria los nombres de cada destino recién creado, en lugar de consultar el destino por cada archivo.
- `TransferService` (`dataSync`) mantiene vivo el proceso durante copias, movimientos, borrados y ZIP de más de 1,5 s (ver PERMISSIONS.md).
- El progreso muestra elemento, bytes sobre el total y porcentaje cuando el total se conoce. El total de las carpetas copiadas se mide antes con `inspectTree`.
- Pegar y borrar en lote siguen tras un fallo e informan de cuántos y cuáles fallaron; los que fallan quedan en el portapapeles. El borrado es cancelable entre elementos.
- Tras crear, renombrar o borrar, el foco va al elemento nuevo, renombrado o vecino en vez de saltar al primero.
- La clave de miniaturas es URI, tamaño y fecha de modificación; ya no depende del contador global de operaciones.
- Las carpetas SAF se recargan solas al observar la URI de notificación de su cursor de hijos, con el cursor abierto mientras la carpeta está visible y la app en STARTED.
- Orden por fecha (más recientes y más antiguos) en carpetas locales, SAF y SMB.
- Miniaturas en API 24–28: `DocumentsContract.getDocumentThumbnail` para SAF, `BitmapFactory` muestreado para imágenes locales y `MediaMetadataRetriever` para vídeo local.

Pruebas: `ExplorerOperationsTest` (orden por fecha, foco tras borrar y porcentaje). Pendiente: capturas, prueba en TV física de mover y copiar en pendrive SAF, salir de la app durante una copia larga y el refresco SAF con otra app escribiendo.

## Valores oficiales de TV Material en toda la interfaz (2026-12-20)
- Fuente verificada el 2026-12-20: `androidx/tv/tv-material` (`tokens/TypeScaleTokens.kt`, `tokens/ShapeTokens.kt`, `ListItemDefaults.kt`, `ButtonDefaults.kt`, `NavigationDrawerItemDefaults.kt`).
- Tipografía: se elimina la escala propia de `VireoTheme` (titleLarge 19, headlineMedium 26, labelLarge 13 sp…) y se usa la oficial (22, 28, 14 sp…).
- Foco: se eliminan las sobrescrituras de color de foco (`surfaceVariant` / `primaryContainer`, apenas distinguibles sobre #121212) y de escala (1.01–1.04) en explorador, inicio, SMB, limpieza, soporte y navegación; se heredan los valores oficiales (`inverseSurface` con contenido oscuro, escala 1.05 en elementos de lista y 1.1 en botones).
- Texto secundario, de acento y de error dentro de elementos enfocables sigue el color de contenido enfocado (`vireoMutedContent`, `vireoAccentContent`, `vireoErrorContent`) para seguir siendo legible sobre el foco claro; en reposo conserva los tonos AMOLED.
- Formas: radios alineados con los tokens oficiales (medium 12 dp para tarjetas y paneles, small 8 dp para elementos de lista, miniaturas y campos); se eliminan los radios sueltos de 14, 16 y 20 dp.
- Sin declaraciones ni recursos sin uso detectados en producción tras el cambio.
- Pendiente: capturas 720p/1080p y validación en TV física del foco y la legibilidad.

## Limpieza rápida y desinstalación (2026-12-21)
- Pestaña Limpieza: una tarjeta "Limpieza rápida" con el espacio usado, lo que se puede liberar y un único botón "Limpiar todo" con una confirmación. Borra temporales, registros, papelera y carpetas vacías sin cambios desde hace 24 h (con la revisión de borrado de `cleanCandidate`), la caché inactiva de Vireo y, en API 30+ con acceso total, abre `ACTION_CLEAR_APP_CACHE` para la caché de las demás apps. Sin ese acceso, ofrece `ACTION_MANAGE_STORAGE`.
- Se eliminan las filas separadas de caché propia y caché del sistema, su diálogo y sus textos.
- Aplicaciones: "Desinstalar" para apps de usuario mediante `ACTION_DELETE` y `REQUEST_DELETE_PACKAGES`.
- Fuente: https://developer.android.com/training/data-storage/app-specific#query-free-space (consultada 2026-12-21).
- Pruebas: `QuickCleanTest`; `tests/tv_runtime.py` comprueba que la limpieza rápida borra un temporal antiguo y conserva uno reciente y un archivo normal. Pendiente: TV física.
- Auditoría de referencia (2026-12-21): SD Maid SE (filtros sin root y modo de un toque, GPL-3: solo comportamiento, sin código) y Files by Google (tarjeta de archivos basura). Se añaden miniaturas `.thumbnails`, `LOST.DIR`, restos de Windows y Mac (`desktop.ini`, `._*`) y APK de apps ya instaladas a la misma versión o superior. El resultado del análisis se conserva hasta limpiar o cambiar el acceso; ya no se repite en cada regreso a la app.

## Descubrimiento SMB por escaneo de red (2026-12-21)
- Causa: «Buscar servidores en la red» usaba solo mDNS/DNS-SD (`NsdManager`, `_smb._tcp`). Windows, la mayoría de routers con USB y muchos NAS no anuncian ese servicio, así que la lista quedaba vacía y había que teclear la IP.
- Referencia de comportamiento: X-plore, CX File Explorer y VLC (exploración NetBIOS/LAN) combinan anuncio y sondeo de la subred. No hay API de Android para enumerar hosts SMB; se usan `ConnectivityManager`/`LinkProperties` y `Network.bindSocket` (API 22+), sin dependencias nuevas.
- `SmbLanScan.kt`: sondea TCP 445 en la subred IPv4 propia (prefijo /22–/30; si no, la /24 propia), 64 conexiones en paralelo con 450 ms de espera. Nombra cada host abierto con una consulta NetBIOS de estado de nodo (UDP 137, RFC 1002) o, si no responde, DNS inverso.
- mDNS y escaneo corren en paralelo. Los hosts del escaneo cuyo nombre ya anuncia mDNS se omiten. Un host escaneado abre el diálogo de conexión con su IP sin resolver. «Sin servidores» solo si ambas vías terminan vacías; «Error» solo si ambas fallan.
- Permiso nuevo: `ACCESS_NETWORK_STATE` (normal). En API 37 el escaneo sigue detrás de `ACCESS_LOCAL_NETWORK` (ver PERMISSIONS.md).
- Pruebas: `SmbLanScanTest` (subredes, paquete NBSTAT, análisis de respuesta, fusión). Ensayo en emulador «SMB LAN discovery»: Samba del host sin Avahi en 10.0.2.2; se omite cuando 10.0.2.2 queda fuera de la subred del emulador (API 30+ con ruta por router). Pendiente: TV física con servidor Windows y NAS, y subredes /16 corporativas (solo se explora la /24 propia).

## Rendimiento de arranque y navegación: Baseline Profiles generados (2026-12-21)
- Auditoría de la interfaz: la rejilla y la lista de archivos ya usan `key` y `contentType` estables, miniaturas cancelables con `loadThumbnail` en IO y recolección ligada al ciclo de vida. La carencia medible era el perfil AOT: `app/src/main/baseline-prof.txt` tenía 12 reglas escritas a mano con comodines, sin cubrir los recorridos reales ni generar un perfil de arranque.
- Se adopta el flujo oficial: módulo `:baselineprofile` (`com.android.test`, plugin `androidx.baselineprofile` 1.5.0, Macrobenchmark y UiAutomator). `BaselineProfileGenerator` recorre arranque, carpeta interna con desplazamiento, red local y limpiador. Genera el Baseline Profile y el Startup Profile (`includeInStartupProfile`). `dexLayoutOptimization` coloca las clases de arranque en el DEX primario.
- `StartupBenchmark` mide el arranque en frío (`StartupTimingMetric`, 10 iteraciones) y los fotogramas del recorrido (`FrameTimingMetric`, 5 iteraciones), sin compilación AOT frente a con el perfil.
- CI: nuevo trabajo `baseline-profile` en el emulador Google TV API 36 (`tests/run_baseline_profile.sh`). Imprime el perfil generado y las métricas en el registro. Los tiempos de emulador son orientativos; la referencia es un dispositivo físico.
- Perfil incorporado (0.1.6): `baseline-prof.txt` y `startup-prof.txt` (19 570 reglas cada uno) copiados del trabajo `baseline-profile` de la ejecución 50887882602 sobre `64b00f1`. Se retira `app/src/main/baseline-prof.txt`, cuyas 12 reglas con comodines quedan cubiertas por las clases medidas.
- Métricas de esa ejecución (emulador Google TV API 36, orientativas): arranque en frío `timeToInitialDisplayMs` mediana 838,7 ms sin perfil frente a 793,3 ms con perfil (mín. 724,2/735,3; máx. 909,1/1049,6). Recorrido: `frameOverrunMs` P50 44,4→39,1, P90 70,7→68,7, P99 126,0→104,7; `frameDurationCpuMs` P99 101,9→93,5. La dispersión del emulador no permite afirmar una mejora; falta medir en un dispositivo físico.
- Dependencias: Kotlin 2.5.0 y Media3 1.11.2 (ver UPSTREAM_VERIFICATION.md). Verificado localmente: `assembleDebug`, `testDebugUnitTest`, `lintDebug`, `assembleRelease`, `:tv-test:assembleDebug` y `:baselineprofile:assembleBenchmarkRelease`.

En la ejecución 50826794429 falló la instrumentación del perfil y solo se conservó el registro del emulador. El recorrido usa ahora carpetas de prueba, el mando y las dos tarjetas de inicio para distinguir la pantalla principal de la carpeta Internal. Si falla la instrumentación se guardan los informes de Gradle y logcat. Se comprueban los dos archivos generados según la [guía de Android](https://developer.android.com/topic/performance/baselineprofiles/create-baselineprofile).

El informe 50836798741 mostró que no apareció «Applications». La ejecución 50842316328 confirmó que el foco no llegó a «Cleaner». El perfil abre el menú con el mando y activa la fila de «Cleaner» con la acción de accesibilidad de Android. La pulsación sobre el texto no abrió la pantalla en 50845226184. La prueba independiente `cleanup_review` exige el mando sin pulsación táctil. Para medir fotogramas se conserva la actividad abierta en la preparación. Solo la prueba de arranque usa el modo frío, que cierra el proceso después de la preparación en [Macrobenchmark 1.5.0](https://dl.google.com/dl/android/maven2/androidx/benchmark/benchmark-macro/1.5.0/benchmark-macro-1.5.0-sources.jar).

## Reproductor: una sesión por carpeta (2026-12-21)
- Antes: cada archivo de la carpeta creaba y liberaba su propio ExoPlayer y su MediaSession. Al terminar no pasaba al siguiente, y el idioma, los subtítulos desactivados, la velocidad y el formato se reiniciaban en cada archivo.
- Ahora: un solo ExoPlayer con la lista de la carpeta (local, SAF y SMB), con avance automático y precarga de 5 s del siguiente archivo. La posición de cada archivo se guarda en cada cambio y por encima del 95 % se guarda como visto. El idioma elegido pasa a los siguientes archivos. El modo *scrubbing* se activa al mantener pulsado avance o retroceso. Media3 1.11.2 conserva las muestras de pistas todavía no seleccionadas. En la ejecución 50831710119 el filtrado descartaba el único subtítulo MKV antes de elegirlo en local y SMB. Véanse [la implementación de la versión usada](https://github.com/androidx/media/blob/1.11.2/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/source/DefaultMediaSourceFactory.java) y [el cambio posterior de comportamiento](https://developer.android.com/jetpack/androidx/releases/media3).
- SMB: la fuente SMB ya autorizaba todos los archivos reproducibles y subtítulos de la carpeta; no cambia.
- Pruebas: `ResumePositionTest`; ensayo en emulador «playlist next» con la tecla Siguiente, en local y en SMB. Pendiente en TV física: transición de un episodio al siguiente sin cortes, cambio de frecuencia de pantalla entre archivos y la fluidez del *scrubbing* en 4K.

## Reproductor: barra de avance con destino y salto al soltar (2026-12-22)
- Antes: cada pulsación de izquierda o derecha sobre la barra hacía un `seekTo` inmediato. Mantener pulsado encadenaba muchas búsquedas, y en SMB cada una reabre la lectura en otra posición. La barra medía 22 dp y el tiempo usaba `labelLarge`.
- Ahora: `VireoSeekBar` mueve un destino. Se ve como un tramo atenuado, el indicador y una etiqueta con la hora de destino y el desplazamiento. El reproductor salta una sola vez al soltar la tecla o al salir el foco de la barra. Con foco, la barra crece a 28 dp con una pista de 10 dp y un indicador mayor. El tiempo usa `titleLarge`. El modo *scrubbing* queda solo para las teclas de avance y retroceso del mando.
- Pruebas: `SeekStepTest`; ensayo en emulador «seek bar commits on release» (arriba y derecha desde Play, en local y SMB). Pendiente: capturas 720p/1080p de la etiqueta de destino y TV física con tecla mantenida.

## Explorador: auditoría de rendimiento y fallos (2026-12-23)
- Foco: `FolderScreen` leía el elemento enfocado en su propia composición, así que cada movimiento del mando recomponía la pantalla entera (barra, filtros, avisos). Ahora el elemento enfocado se calcula al pulsar Menú o Info y dentro del panel de detalles. Medido con Robolectric (API 29, 1080p, `android.software.leanback`, 40 entradas, 6 pulsaciones abajo): 6 → 0 recomposiciones de `FolderScreen`; las entradas recompuestas son solo las que entran en pantalla. Menú sigue abriendo las acciones del elemento enfocado.
- Listados locales: `entryFromFile` pedía tipo, tamaño y fecha con tres `stat` además de `access`. En API 26+ usa `Files.readAttributes` (un `statx`/`stat`); API 24-25 y los errores vuelven a `java.io.File`. Afecta a listado, búsqueda, tamaño de carpeta, copia, ZIP y análisis. `strace` en JVM/Linux con 5.002 entradas: 20.036 → 10.038 llamadas; tiempo 15-23 ms → 8 ms. No medido en Android (FUSE). Prueba: `FileFactsTest`.
- Miniaturas: un archivo cuya miniatura fallaba se volvía a decodificar cada vez que su tarjeta entraba en pantalla. Ahora se recuerda el fallo (512 claves, por uri+tamaño+fecha) hasta Actualizar o hasta que el sistema pide memoria. Sin prueba automática: la lógica está dentro del composable.
- ZIP: la extracción listaba la carpeta destino antes de cada entrada (N listados para N entradas). La carpeta raíz la crea la propia extracción, así que los nombres se controlan en memoria (`ExtractedNames`, sin distinguir mayúsculas). Prueba: `ZipPathsTest`.
- Borrar carpeta: `runCatching` alrededor de `inspectTree` atrapaba también la cancelación. Ahora solo los fallos reales abren el diálogo sin medición.
- Gradle 9.9.3 → 9.9.4 en CI (estable según services.gradle.org). Compilación debug y release, 159 tests y lint (0 errores, 25 avisos previos) verificados en local.
- Menú de acciones de un archivo: era una fila de hasta nueve botones que se partía en dos líneas, con el foco inicial en «Atrás», Abrir sin icono y Borrar con el mismo estilo que Abrir. Ahora es una lista vertical de `DenseListItem` de TV Material: foco inicial en Abrir, arriba/abajo recorre las acciones en orden, Atrás del mando cierra, iconos Material Symbols ya incluidos y Borrar al final con el par de color de error. Mismas etiquetas, así que el ensayo de emulador no cambia. Capturas Robolectric 1080p antes y después (no se suben al repositorio).
- Perfiles de arranque y base regenerados con el job baseline-profile de la ejecución 51300870733 (código final de esta rama, 19.818 reglas). Esa ejecución: tv-runtime 35/34/38/33 PASS en API 30/24/36/28; arranque con perfil mediana 1.023,5 ms frente a 1.043,8 ms sin él (el emulador oscila más que esa diferencia, no es una medida de mejora).
- Pendiente: TV física.

## 2026-12-29 · File transfers and deletion review

Based on 1ead636. Single and batch deletion now share a cancellable review. The app refuses incomplete scans and checks each folder against the reviewed entries before removing its children. The review keeps a digest per folder instead of every entry, so it has no limit on files or folders. It stops at depth 32 or at a folder it cannot read, and then nothing is deleted. Android providers do not offer atomic compare-and-delete. Another process can still change an item between verification and removal, and a stopped operation may leave earlier deletions in effect.

Browsing shows the rows a provider has loaded so far with a loading notice, and reloads when the provider announces more. Deleting, copying, archiving and name checks still refuse incomplete SAF listings. Transfer progress uses reported bytes for completed items, removes skipped or failed items from known totals and leaves incomplete estimates indeterminate.

Checked the [DocumentsContract source](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/provider/DocumentsContract.java), SDK 37.2 API surface, [Gradle release](https://services.gradle.org/versions/current), [Google Maven](https://dl.google.com/dl/android/maven2/) and [Maven Central](https://repo.maven.apache.org/maven2/) metadata. The catalog already matched the stable versions found, including AGP 9.5.3, Kotlin 2.5.0, Compose 1.13.1 and Media3 1.11.2. No new dependencies or permissions.

Cleanup now preserves thread interruption, propagates VM errors and records installer cleanup failures as suppressed exceptions. Local Gradle 9.9.4 with JDK 21 passed :app:testDebugUnitTest (166 tests), :app:assembleDebug and :app:lintDebug (0 errors, 25 warnings and 1 hint). Python discovery passed 14 tests. Verified the debug APK signature using apksigner. No connected TV or emulator was available for runtime, D-pad, USB, provider, SMB or visual checks. Production signing and release validation remain separate.

Follow-up on the same branch: a verified move deletes the source using the metadata read at the start of the transfer, so a file changed after it was cut no longer ends up duplicated. A guest session that smbj rejects for signing no longer discards the server name. Recursive SAF deletion checks the tree grant once instead of once per file. The test counts above predate this follow-up; its validation is the CI run of the pull request. Slow providers, SMB guest servers and deletion speed were not tested on a device.

## 2026-12-29 · Options and update audit

Every screen, dialog and Settings option was read against its consumers, and these faults were fixed:

- Updates: `UpdateModel` owns the check, the download and the hand-off to `PackageInstaller`. Leaving the screen no longer cancels a download. The installation continues by itself after the install permission is granted, also when Android 11 ends the app for that change and the user opens it again. "Check for updates" always asks GitHub again. A download can be cancelled and shows a progress bar, a verified file is not downloaded twice, and failures say what to do (space, incompatible copy, connection).
- Notices and errors are drawn above the lists. As the first list row they could be off screen, and in Settings they moved the rows and dropped the focus.
- Back from the update screen opened in Settings returns to the row that opened it.
- The image slideshow counts its interval from the moment the image is shown, so slow network images are not skipped, and it keeps the screen on.
- A failure while deleting one saved SMB connection no longer ends the app.
- Name conflicts, the conflict selector and the failures of ZIP contents, text preview, SHA-256 and storage analysis are localized. Focus moves to Back when the SHA-256 button disappears.

Published releases 0.1.9 (12) and 0.1.10 (13) were downloaded: sizes and SHA-256 match the GitHub digests and both carry the same signing certificate, so one can update the other.

When the GitHub API refuses a query because the public address used up its 60 anonymous requests an hour, the app reads the version from the releases/latest redirect and the digest from the published SHA256SUMS. Both follow the [documented release links](https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases) and have no API quota. A shared address is common in homes, and it blocked the check in CI run 52516344729.

On Android 7.0 the update check always failed with "Trust anchor for certification path not found" (CI run 52520197582): GitHub now serves Let's Encrypt certificates and that version lacks the ISRG roots. `network_security_config.xml` adds ISRG Root X1 and X2 for github.com and githubusercontent.com only, as the [network security configuration guide](https://developer.android.com/privacy-and-security/security-config) describes. SHA-256 fingerprints: X1 `96bcec06…08c6`, X2 `69729b8e…1470`.

New emulator checks: `settings options` (each option with the D-pad, focus, restart and effect on a real folder), `update check` (latest release) and `update install` (a build marked 0.0.1 finds, downloads and verifies the published release, opens the system installer, handles its cancellation and explains a refused signature). The refusal is expected there because CI signs with a debug key. A successful update with the production key was not run. Their results are those of the pull request run. Known limits: other internal technical errors remain in English, and no physical TV was available.
