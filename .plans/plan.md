# Implementation Plan: Configurable Index Indicator & Automatic Everywhere Indexing

## Goals
Deliver all success criteria from [spec.md](spec.md) and confirmed decisions from [clarifications.md](clarifications.md):
1. **Configurable Index Indicator (Lightning Bolt Badge):**
   - Disabled by default on fresh installs (including when skipping the Quick Setup Wizard).
   - Automatically preserved as **enabled** for users upgrading from previous versions (backwards compatibility).
   - Dedicated Quick Setup Wizard step (Step 10 of 12 on Mobile, Step 7 of 9 on TV — right after Hidden Files) with a live mini file/folder row preview on both Mobile and Android TV.
   - Enable/disable toggle in Settings under Browsing / Display (alongside Hidden Files) on both Mobile and Android TV, reusing `ic_lightning` and registered in Icon Customization & Icon Pack Export.
   - Controls file/folder lightning bolt badges across Standalone, Tabbed, and Twin Window browsers (all view layouts), leaving Search drive picker and Storage Indexer badges unchanged.
   - Registered in Settings Backup & Restore (backwards compatible with older backups) and fully localized.
2. **Automatic Everywhere Index Synchronization:**
   - Complete in-app mutation coverage across all local file-mutating features and browser modes (Standalone, Tabbed, Twin Window, Recycle Bin, Archive, Vault, Document Scanner, Smart Sort, Flat View, Media/Audio Tools, Viewers/Editors, Storage Analyzer).
   - Live OS monitoring while running (MediaStore + shared unmount-safe `FileObserver` watching top-level user directories and the currently open folder) + fast, throttled, silent incremental reconciliation on app launch, foreground resume, and removable volume remount.
   - Auto-refresh of open file browser views (items, badges, folder sizes) when automatic index updates affect the currently viewed folder.
   - Strict respect for indexed-only scope (never auto-indexing unindexed storages) while preserving the manual Re-index fallback.

## Architecture Overview

### Part A — Index Indicator Preference & Backwards-Compatible Defaulting
- **`IndexIndicatorPreferenceManager`** (`settings/IndexIndicatorPreferenceManager.kt`) owns SharedPreferences file `index_indicator_prefs` and key `index_indicator_enabled`.
- **Backwards Compatibility Rule:**
  - If `prefs.contains(KEY_ENABLED)` → return stored boolean.
  - If `!prefs.contains(KEY_ENABLED)`:
    - Check `PolicyAcceptanceManager.isOnboardingComplete(context)`.
    - If `true` (existing user upgrading from an older version where the key did not exist) → resolve as `true` and persist `true` so it remains stable going forward.
    - If `false` (brand-new install) → resolve as `false`.
- **Zero-Jank Scrolling (NFR-01):** An `@Volatile private var cachedEnabled: Boolean?` caches the resolved value in memory (pre-warmed on the startup background thread in `UfmApplication`, updated on `setEnabled()`, cleared via `clearCache()` after backup restore). `FileAdapter` reads the cached boolean on bind with zero disk I/O.
- **Wizard Integration:** `OnboardingIndexIndicatorActivity` extends `BaseOnboardingStepActivity` (which already provides `attachBaseContext`, `EdgeToEdge.enable`, TV D-pad focus helpers, and Reconfigure mode). Inserted at raw `stepIndex = 10` (right after `OnboardingHiddenFilesActivity` at 9), shifting `OnboardingAppLockActivity` to 11 and `OnboardingDiagnosticsActivity` to 12 (`maxSteps`: 12 on Mobile, 9 on TV). On `skipRemainingAndFinish()`, `IndexIndicatorPreferenceManager.setEnabled(this, false)` is written *before* `PolicyAcceptanceManager.setOnboardingComplete(this, true)` (guarded by `!isReconfigureMode` so reconfiguring users keep their current preference).

### Part B — Automatic Everywhere Indexing Architecture
1. **Unified Mutation & Change-Event Hub (`IndexingRepository`):**
   - Every mutation method checks `isStorageFullyIndexed(storageId)` before modifying the index, guaranteeing unindexed storages are never touched (FR-16).
   - High-level mutation helpers (`notifyFileCreatedOrModified`, `notifyFilesCreatedOrModified`, `notifyFileRenamed`, `notifyFileMoved`, `notifyPathDeleted`, `notifyPathsDeleted`, `notifyFolderChanged`) resolve `(storageId, storageType)` via `resolveStorageForPath()`, handle cross-storage moves cleanly, coalesce rapid folder changes with per-folder debouncing (500ms), and execute on `IndexingRepository`'s IO scope.
   - A `MutableSharedFlow<Set<String>>(extraBufferCapacity = 32)` (`indexChanges`) emits normalized parent folder paths whenever the DB changes (from in-app mutations, live OS watchers, or startup/resume reconciliation).
   - `reconcileAllIndexedVolumes(force: Boolean = false)` runs the existing 3-stage incremental reconcile (MediaStore delta + directory walk + deleted entry prune) for every mounted, already-indexed local volume with a 15-second cooldown throttle so rapid activity switches don't re-scan unnecessarily.
2. **Shared Unmount-Safe `FileObserver` Pool (`SharedFileObserverRegistry` + `IndexDirectoryChangeWatcher`):**
   - Promote the `private object FileObserverRegistry` inside `RecentsChangeWatcher.kt` to `internal object SharedFileObserverRegistry` in `za.kilowatch.ultimatefilemanager.indexing`, keeping `RecentsChangeWatcher.releaseVolume()` and `activeUnder()` delegating directly to it so the eject/unmount pipeline releases *both* recents and indexing inotify watches atomically.
   - Add `FileObserver.MOVED_FROM` to the watch mask and deliver `(dirPath: String, childName: String?)` to subscribers (preserving `RecentsChangeWatcher`'s dotfile filter for recents while allowing dotfiles/non-media files for indexing).
   - `IndexDirectoryChangeWatcher` watches top-level user directories (`Download`, `Documents`, `DCIM`, `Pictures`, `Music`, `Movies`, volume roots) on indexed volumes AND exposes `watchActiveFolder(folderPath)` / `unwatchActiveFolder(token)` for `FileBrowserActivity` and `FileBrowserFragment` so external changes to non-media files or subfolders in the currently viewed folder are detected within ~500ms.
   - Fix `MediaStoreChangeObserver` to guard on `repository.isStorageFullyIndexed(storageId)` and emit `indexChanges`.
3. **Foreground Resume & Volume Mount/Unmount Lifecycle (`UfmApplication`):**
   - In `ActivityLifecycleCallbacks.onActivityStarted`, when `startedActivityCount` transitions `0 → 1` (returning from background), trigger `indexingRepository.reconcileAllIndexedVolumes()` silently on `applicationScope`.
   - Register a lightweight storage mount/unmount observer (or hook existing volume mount/unmount events) to release watches on unmount and trigger incremental reconcile on remount of an indexed SD/USB volume.
4. **Live Open-Folder Refresh (`FileBrowserActivity` & `FileBrowserFragment`):**
   - Collect `UfmApplication.indexingRepository.indexChanges` while resumed; when the emitted parent folder set contains `currentDirectory.absolutePath` (debounced ~400ms), silently refresh the displayed folder's file list, indexed badges, and folder sizes.

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IndexIndicatorPreferenceManager.kt` — Index Indicator Preference Manager
- **What:** Manages the file/folder lightning bolt index indicator visibility preference with in-memory caching and backwards-compatible upgrade detection.
- **Key details:**
  - `PREFS_NAME = "index_indicator_prefs"`, `KEY_ENABLED = "index_indicator_enabled"`.
  - Pure testable resolution function `resolveDefault(hasStoredValue: Boolean, storedValue: Boolean, isOnboardingComplete: Boolean): Boolean` (no `android.util.Log` so plain-JUnit tests run cleanly).
  - `isEnabled(context)`, `setEnabled(context, enabled)`, `clearCache()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingIndexIndicatorActivity.kt` — Setup Wizard Step
- **What:** Dedicated onboarding step (raw `stepIndex = 10`) allowing users to hide or show the lightning bolt index indicator with a live mini file/folder row preview.
- **Key details:**
  - Extends `BaseOnboardingStepActivity` (inherits `attachBaseContext`, `EdgeToEdge.enable`, TV D-pad focus helpers, Reconfigure mode).
  - Switches between `R.layout.activity_onboarding_index_indicator` (mobile) and `R.layout.activity_onboarding_index_indicator_tv` (TV).
  - Defaults to `false` (Hide) on fresh install; loads `IndexIndicatorPreferenceManager.isEnabled(this)` in Reconfigure mode.
  - Updates preview lightning bolt icons (`View.VISIBLE` / `View.GONE`) immediately when toggling between option cards.

### `app/src/main/res/layout/activity_onboarding_index_indicator.xml` & `activity_onboarding_index_indicator_tv.xml` — Mobile & TV Wizard Layouts
- **What:** Paired mobile and TV layouts modeled directly on `activity_onboarding_hidden_files.xml` and `activity_onboarding_hidden_files_tv.xml`.
- **Key details:**
  - Includes `layout_onboarding_header` / `layout_onboarding_header_tv` and `layout_onboarding_footer` / `layout_onboarding_footer_tv`.
  - Top Live Preview glass card showing a sample folder (`Documents`) and file (`Holiday_Photo_2026.jpg`) with `ic_lightning` badges that toggle live.
  - Two glass option cards (`cardOptionHide` [Default] and `cardOptionShow`) with TV D-pad focus support.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/SharedFileObserverRegistry.kt` — Shared Ref-Counted FileObserver Registry
- **What:** Extracted, process-wide, ref-counted `FileObserver` registry shared by both `RecentsChangeWatcher` and `IndexDirectoryChangeWatcher`.
- **Key details:**
  - Mask includes `CREATE | MODIFY | MOVED_TO | MOVED_FROM | DELETE`.
  - Delivers `(dirPath: String, childName: String?)` callbacks.
  - Exposes `acquire`, `release`, `releaseVolume`, and `activeUnder` so eject/unmount teardown remains atomic across all watchers.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/IndexDirectoryChangeWatcher.kt` — Live Local Directory Watcher for Indexing
- **What:** Uses `SharedFileObserverRegistry` to watch top-level user directories on indexed local volumes plus any active open browser folder, coalescing bursts with a 500ms per-folder debounce before calling `IndexingRepository.notifyFolderChanged()`.
- **Key details:**
  - Respects `isStorageFullyIndexed(storageId)` and skips `.ufm_tmp` temp files.
  - Exposes `start()`, `stop()`, `refreshWatchedVolumes()`, `watchActiveFolder(path)`, `unwatchActiveFolder(token)`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/IndexIndicatorPreferenceResolverTest.kt` — Unit Tests
- **What:** Plain-JUnit unit tests verifying fresh-install default (`false`), upgrade backwards-compatibility (`true` when onboarding complete and key absent), explicit user override (`true`/`false`), and backup restore behavior.

## Files to Modify

### Part A — Index Indicator, Onboarding, Settings, Icons, Backup & Strings
- **`app/src/main/AndroidManifest.xml`** — Register `OnboardingIndexIndicatorActivity` alongside the other onboarding activities.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/BaseOnboardingStepActivity.kt`** — Update `maxSteps` (12 mobile / 9 TV), `isLastStep()` (`stepIndex == 12`), `calculateDisplayStepIndex()`, `getNextStepIntent()`, `getPreviousStepIntent()`, and `skipRemainingAndFinish()` (persist `IndexIndicatorPreferenceManager.setEnabled(this, false)` when `stepIndex < 10 && !isReconfigureMode`).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppLockActivity.kt`** — Update `stepIndex` from `10` to `11`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingDiagnosticsActivity.kt`** — Update `stepIndex` from `11` to `12`.
- **`app/src/main/res/layout/activity_settings.xml` & `activity_settings_tv.xml`** — Add `cardIndexIndicator` (with `switchIndexIndicator`, `txtIndexIndicatorSubtitle`, and `ic_lightning` icon) right below `cardHiddenFiles` in the Browsing / Display section.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`** — Bind `cardIndexIndicator` / `switchIndexIndicator`, handle toggle + subtitle update, add TV D-pad focus (`setupTvCardFocus`), refresh state in `onResume()`, and add `CardIcon(R.id.cardIndexIndicator, "settings_index_indicator", R.drawable.ic_lightning)` in `applySettingsCardIcons()`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationActivity.kt`** — Register `IconItemData("settings_index_indicator", getString(R.string.icon_settings_index_indicator), R.drawable.ic_lightning, emptyList())` in the Settings category.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconPackExportActivity.kt`** — Add `"settings_index_indicator"` to the Settings category export list.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`** — Register `"index_indicator_prefs"` in `getAvailableBackupItems()` and `parseBackupContent()`, and call `IndexIndicatorPreferenceManager.clearCache()` after restore.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt`** — Gate `imgIndexedBadge.visibility` on `IndexIndicatorPreferenceManager.isEnabled(context) && isIndexed` (line ~1603).
- **`app/src/main/res/values/strings.xml`** — Add new English strings for the wizard step, settings toggle, icon customization label, and backup label, followed by `python -u translate_strings.py verify`.

### Part B — Automatic Everywhere Indexing
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/IndexingRepository.kt`** —
  - Add `isStorageFullyIndexed(storageId)` guards to all live/mutation methods.
  - Add unified mutation API (`notifyFileCreatedOrModified`, `notifyFilesCreatedOrModified`, `notifyFileRenamed`, `notifyFileMoved`, `notifyPathDeleted`, `notifyPathsDeleted`, `notifyFolderChanged`) with per-folder 500ms debounced coalescing.
  - Expose `val indexChanges: SharedFlow<Set<String>>` emitting affected parent folder paths.
  - Add throttled `reconcileAllIndexedVolumes(force: Boolean = false)` (15s cooldown) and wire `IndexDirectoryChangeWatcher` start/stop/refresh.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/MediaStoreChangeObserver.kt`** — Guard with `repository.isStorageFullyIndexed(storageId)` before indexing, and trigger `indexChanges` emission on file/folder/delete events.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/recents/RecentsChangeWatcher.kt`** — Delegate `FileObserver` management, `releaseVolume()`, and `activeUnder()` to `SharedFileObserverRegistry` (keeping dotfile filtering for recents).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt`** —
  - Pre-warm `IndexIndicatorPreferenceManager.isEnabled(this)` on startup background thread.
  - In `ActivityLifecycleCallbacks.onActivityStarted`, trigger `indexingRepository.reconcileAllIndexedVolumes()` when transitioning `startedActivityCount` `0 → 1`.
  - Register mount/unmount broadcast handling for removable indexed volumes (`releaseVolume` on unmount/eject, `reconcileAllIndexedVolumes` + watcher refresh on mount).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` & `FileBrowserFragment.kt`** —
  - Ensure `onResume()` refreshes visible badge state if `IndexIndicatorPreferenceManager` changed.
  - Subscribe to `IndexingRepository.indexChanges` while resumed and register the active folder with `IndexDirectoryChangeWatcher.watchActiveFolder()`, auto-refreshing the current folder list/badges/sizes (debounced) when affected.
  - Audit and ensure all local create/rename/delete/paste/extract actions invoke `IndexingRepository.notify*`.
- **In-app local file-mutating features (add `IndexingRepository.notify*` hooks):**
  - `recycle/RecycleBinManager.kt` (move to bin, restore, permanent delete)
  - `archive/ArchiveManager.kt` (compress output file, extract destination folder)
  - `storage/VaultActivity.kt` & `storage/VaultBrowserActivity.kt` (encrypt/move to vault, decrypt/export from vault)
  - `scanner/DocumentScannerActivity.kt` (saved scanned PDF/image)
  - `smartsort/SmartSortEngine.kt` (organized file moves & undo)
  - `flatview/FlatViewActivity.kt` (delete, rename, move, copy)
  - `media/MediaOperationWorker.kt`, `media/FFmpegMediaHelper.kt`, `audio/AudioTagManager.kt` (output media files & tag writes)
  - `viewer/TextViewerActivity.kt`, `viewer/GifCreatorActivity.kt`, `viewer/ImageCompressActivity.kt`, `viewer/ExifToolsActivity.kt`, `viewer/MusicTaggerActivity.kt` (saved/exported local files)
  - `storage/StorageAnalyzerActivity.kt` (delete duplicates/large/junk files)

## Data Model
- **SharedPreferences (`index_indicator_prefs`):**
  - `index_indicator_enabled: Boolean` (absent on pre-existing installs → resolved as `true` if `PolicyAcceptanceManager.isOnboardingComplete(context)` else `false`).
- **Room Database (`UfmIndexingDatabase`):**
  - No schema changes or Room migrations required. Uses existing `FileIndex` / `FileIndexDao` tables and queries.
- **In-Memory Event Bus:**
  - `IndexingRepository.indexChanges: SharedFlow<Set<String>>` emitting normalized parent directory paths affected by index mutations.

## Dependencies
- No new third-party dependencies required. Uses existing Android SDK (`FileObserver`, `ContentObserver`, `SharedPreferences`), Kotlin Coroutines (`SharedFlow`, `SupervisorJob`), and existing project components (`BaseOnboardingStepActivity`, `PolicyAcceptanceManager`, `SettingsBackupManager`, `IndexingRepository`).
- No R8 / ProGuard rule changes required.

## Test Plan
- **Unit Tests:**
  - `IndexIndicatorPreferenceResolverTest`: verify fresh install (`false`), upgrade (`true`), explicit `true`/`false` overrides, and post-restore cache invalidation.
- **Build Verification:**
  - `./gradlew testMobileGoogleDebugUnitTest`
  - `./gradlew assembleMobileGoogleDebug assembleTvGoogleDebug assembleMobileFossDebug`
- **Translation Verification:**
  - `python -u translate_strings.py verify`
- **Manual / On-Device Verification (Mobile + TV):**
  - Fresh install → wizard shows Step 10/12 (Mobile) or 7/9 (TV) defaulted to Hide with working live preview; Skip with defaults leaves badge disabled; enabling in Settings immediately shows badges in Standalone, Tabbed, and Twin Window.
  - Upgrade scenario (existing `onboarding_complete = true`, no `index_indicator_prefs`) → badges remain enabled automatically; Reconfigure wizard pre-selects Show.
  - Search drive picker and Storage Indexer keep showing their lightning bolts regardless of toggle.
  - Settings Backup & Restore exports/imports `index_indicator_prefs` cleanly and imports older backups without error.
  - In-app operations (Recycle Bin, Archive extract/compress, Vault, Document Scanner, Smart Sort, Flat View, Text Editor, Media Tools, Twin Window paste/delete) immediately update search, folder sizes, and badges without manual sync.
  - External changes (creating/renaming/deleting a non-media file or folder via ADB or another app while UFM is open or backgrounded) automatically reconcile and refresh the open folder view.
  - Unindexed storages remain unindexed when files change; manual Re-index still works.

## Risks & Mitigations
- **Risk: `FileObserver` blocking removable volume eject/unmount (`vold` SIGINT).**
  - *Mitigation:* Share the existing `FileObserverRegistry` (promoted to `SharedFileObserverRegistry`) so `RecentsChangeWatcher.releaseVolume(volumePath)` atomically stops every indexing and recents watch under the unmounting volume.
- **Risk: Rapid bulk operations (e.g., extracting 5,000 files) flooding DB writes or UI refreshes.**
  - *Mitigation:* Coalesce per-folder events with a 500ms debounce in `IndexingRepository` and `IndexDirectoryChangeWatcher`, and debounce UI refresh collectors in `FileBrowserActivity` / `FileBrowserFragment` (~400ms).
- **Risk: Upgrade detection misclassifying a new install as an upgrade.**
  - *Mitigation:* Always persist `IndexIndicatorPreferenceManager.setEnabled(this, false)` (or the user's choice) in the onboarding flow *before* `PolicyAcceptanceManager.setOnboardingComplete(this, true)` is set, so only pre-existing installs have `isOnboardingComplete == true` with `index_indicator_enabled` absent.
- **Risk: `SettingsBackupManager` restore leaving stale cached boolean in memory.**
  - *Mitigation:* Call `IndexIndicatorPreferenceManager.clearCache()` at the end of `SettingsBackupManager.performRestore()`.
- **Risk: Flavour resource overrides (`app/src/foss/res/`).**
  - *Mitigation:* Audited `app/src/foss/res/` — no overrides exist for `activity_settings*.xml`, onboarding layouts, or `strings.xml` keys touched by this feature.
