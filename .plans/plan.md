# Implementation Plan: Resilient Missing-File Handling Across Background Local-File Read Workflows

## Goals
Eliminate uncaught `FileNotFoundException` (`ENOENT`) crashes across all background local-file read workflows (including the exact reported crash on `.opus` audio files in `error.txt`), ensure batch operations skip vanished files without leaving partial/corrupt outputs and report localized completion summaries, ensure single-file actions show friendly localized errors and prune stale entries, and maintain full Mobile + Android TV parity across Google Play, Amazon, and FOSS flavours and all browser modes (Standalone, Tabbed, Twin Window).

References all success criteria in `.plans/spec.md`:
- Zero uncaught `FileNotFoundException` crashes on vanished local files in any background read workflow.
- Batch operations skip vanished files, clean up partial outputs, complete remaining valid files, and report a localized summary.
- Single-file actions show a clear localized error and refresh/prune stale list entries across Standalone, Tabbed, Twin Window, Recents, and Search.
- Silent background maintenance workflows skip vanished files without crashes or intrusive popups.
- Android TV dialogs comply with Focused, Selected/Checked, and Unfocused readability + Colorblind Palette standards.
- Automated JUnit 4 unit tests verify missing-file classification, batch skip-and-continue, partial-output cleanup, and `CancellationException` propagation.

## Architecture Overview

### Root Cause of `error.txt`
Audit of all `FileInputStream` / `.inputStream()` call sites on `Dispatchers.IO` pinpointed the exact crash in `AudioTagManager.kt`:
- In `AudioTagManager.readTags` (L29–56) and `AudioTagManager.writeTags` (L114–144), when a local audio file (e.g., `/storage/emulated/0/Documents/Chats/PTT-20250421-WA0003.opus`) no longer exists (`!file.exists()`), `isSaf` is `false` and `canDirectRead` is `false`. Control falls into the `else` branch (intended for SAF) and executes `file.inputStream()` (`new FileInputStream(file)`) at L43 (and `targetFile.inputStream()` at L130) **outside** the `try` block.
- Two unguarded `Dispatchers.IO` coroutine callers — `FilePropertiesBottomSheet.loadAudioTagDetails` (L1577–1588) and `MusicTaggerActivity` (L307–318, L833–890) — let that `FileNotFoundException` escape uncaught and crash the process.

### Broad Hardening Architecture
1. **Pure-Kotlin Missing-File Error Classifier (`LocalFileErrorClassifier.kt`):**
   - Centralized, zero-Android-dependency classifier (`isMissingFileError(Throwable)` and `rethrowIfCancellation(Throwable)`) that walks the exception cause chain for `FileNotFoundException`, `java.nio.file.NoSuchFileException`, `ENOENT` markers, and `ErrnoException` message patterns while **never** classifying `CancellationException` as a missing file.
   - Zero `android.util.Log` imports so plain JUnit 4 unit tests can exercise it directly.
2. **Defense-in-Depth for Uncaught Background Readers:**
   - Guard `AudioTagManager.readTags` / `writeTags` + unguarded callers (`FilePropertiesBottomSheet`, `MusicTaggerActivity`).
   - Guard `DownloadChecksumVerifier.computeHash` (+ callers `DownloadManagerActivity`, `HttpTransferRechecker`), `PresentationViewerActivity.stageFileIfNeeded`, `ArchiveManager.getArchiveEntries`, `UfmFileSystemBridge`, `RCloneShareClient.openRandomAccessFile`, `S3ShareClient.openOutputStream.close`, and `UfmHttpClient.uploadFile`.
3. **Open-Source-Before-Create-Output & Per-Item Skip Pattern for Batch Workflows:**
   - Enforce opening the local source stream **before** creating destination entries/headers/remote pipes (`VaultCrypto.encryptFile`, `ArchiveManager` TAR/7z/single-stream, `InPlaceCryptoManager.encryptFolderAsZip`, `AdbPushManager.pushFile`, `FileServer` ZIP jobs) and deleting partial outputs on failure (`AppManagerActivity`, `ArchiveManager`, `DocumentScannerActivity`, `VaultBrowserActivity`, `ToolFileStagingHelper`).
   - Convert batch-aborting loops into per-item `try/catch` loops that rethrow `CancellationException`, skip missing files, track `skippedMissingCount`, and surface summaries via existing `TransferOutcomeTracker` / `TransferResultDialogHelper` (which uses `UfmDialogHelper.showConfirmation` — already `UFMStandard` glass + Android TV 3-state D-pad & Colorblind Palette compliant) or localized summary snackbars/toasts.
4. **Single-File Existence Verification & Stale Entry Pruning:**
   - Apply the proven `StorageBrowserActivity` Home Recents pattern (verify existence → show localized error → prune stale entry / refresh list) consistently across `FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`/`NetworkFileOpener`, `RecentFilesActivity`, and `SearchActivity`.

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/LocalFileErrorClassifier.kt` — Pure-Kotlin Missing-File & Cancellation Helper
- **What:** Provides `isMissingFileError(throwable: Throwable): Boolean`, `rethrowIfCancellation(throwable: Throwable)`, and `safeOpenLocalInputStream(file: File): InputStream?` (or `openOrNull` helper) plus a lightweight `BatchSkipSummary` value class (`succeededCount`, `skippedMissingCount`, `failedCount`, `skippedNames`).
- **Key details:**
  - Walks up to 10 cause-chain hops checking `FileNotFoundException`, `java.nio.file.NoSuchFileException`, and lowercase message markers (`"enoent"`, `"no such file"`, `"file not found"`, `"does not exist"`, `"nfs3err_noent"`, `"status_object_name_not_found"`).
  - Always returns `false` if any cause in the chain is `CancellationException`.
  - Zero Android framework / `android.util.Log` imports so it runs in plain JUnit 4 tests.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/util/LocalFileErrorClassifierTest.kt` — Plain JUnit 4 Unit Tests
- **What:** Tests `LocalFileErrorClassifier` and `BatchSkipSummary` across direct `FileNotFoundException`, nested `ErrnoException`-like messages (`open failed: ENOENT (No such file or directory)`), `CancellationException` propagation, non-ENOENT `IOException` (e.g., `EACCES` / `ENOSPC`), and `TransferRetryPolicy` terminal classification of `ENOENT`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/util/MissingFileResilienceTest.kt` — Plain JUnit 4 Behavioral Unit Tests
- **What:** Uses temporary directories (`TemporaryFolder`) to test real vanished-file (`ENOENT`) scenarios on:
  - `VaultCrypto.encryptFile` (verifies missing input does **not** create a 13-byte corrupt output file).
  - `DownloadChecksumVerifier.computeHash` (verifies vanished file returns `null` instead of throwing).
  - `TransferOutcomeTracker` with `FileNotFoundException` (`ENOENT` maps to `TransferErrorCategory.NOT_FOUND` and continues batch accounting).

## Files to Modify

### 1. Primary Crash Fix & Unguarded Audio / Media / Viewer Readers

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/audio/AudioTagManager.kt`
- **What:** Fix the exact `error.txt` crash in `readTags` (L29–56) and `writeTags` (L114–144).
- **Key details:**
  - Before entering the `else` branch, return `null` (in `readTags`) or `false` (in `writeTags`) immediately if `!isSaf && (!file.exists() || !file.canRead())`.
  - Wrap `openInputStream` / `file.inputStream()` inside the existing `try/catch` block so even a TOCTOU `FileNotFoundException` is caught, logged via `GoRoLog.w`, cleans up `tempFile`, and returns `null` / `false`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FilePropertiesBottomSheet.kt`
- **What:** Defense-in-depth guard around `AudioTagManager.readTags` in `loadAudioTagDetails` (L1577–1588).
- **Key details:** Wrap `readTags` in `try/catch`, rethrow `CancellationException`, and hide `layoutAudioTagDetails` on missing-file error.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/MusicTaggerActivity.kt`
- **What:** Guard `Dispatchers.IO` tag loading (L307–318) and saving (L833–890).
- **Key details:** Wrap `AudioTagManager.readTags` and `writeTags` in `try/catch` (rethrow `CancellationException`). On `isMissingFileError`, show `R.string.file_not_found` Toast on main thread for single-file actions or skip and report count for multi-file tagging.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PresentationViewerActivity.kt`
- **What:** Move `stageFileIfNeeded(file)` (L172) inside the `try/catch` block (L174–185).
- **Key details:** Rethrow `CancellationException`; show `R.string.file_not_found` if `isMissingFileError(e)`.

### 2. Transfers, Conflict Resolution, Sync, Auto-Backup & Staging

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/TransferRetryPolicy.kt`
- **What:** Add `"enoent"`, `"nfs3err_noent"`, and `"status_object_name_not_found"` to `TERMINAL_MARKERS` (L55) so vanished files fail fast instead of retrying 5 times.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`
- **What:** Fix batch-aborting `processLocalTarget` (L1810, L1885, L1902–1908).
- **Key details:** Wrap each local→local and remote→local file transfer in `try/catch` (rethrow `CancellationException`), record `outcomeTracker.recordSuccess()` / `outcomeTracker.recordSkipped()` / `outcomeTracker.recordFailure(item.name, e, destPath)` so remaining items continue and `TransferResultDialogHelper.showOutcome` displays the full summary.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- **What:** Fix silent error swallowing in local→local and `AppItem` transfers (L1720, L1743, L1903, L1922).
- **Key details:** Record `outcomeTracker.recordSuccess()` and `outcomeTracker.recordFailure(itemName, e, destPath)` in local→local and `AppItem` catch blocks (rethrow `CancellationException`), delete partial `finalDest` if XAPK zip creation fails mid-stream, and ensure `TransferResultDialogHelper.showOutcome` runs for local→local failures too.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/LocalPasteEngine.kt`
- **What:** Surface `TransferOutcomeTracker` / `TransferResultDialogHelper` (or distinct skipped-missing summary) for `performPaste` (L5531–5705) and ensure `LocalPasteEngine` classifies `ENOENT` cleanly without aborting remaining items.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SafFileTransferManager.kt`
- **What:** Track `failedCount` / `skippedMissingCount` alongside `copiedCount` (L436, L488, L605) and show localized summary Toast when any items are skipped/failed.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/SyncWorker.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/AdvancedSyncWorker.kt`
- **What:** Track `skippedMissingCount` and `failedCount` in per-file catch blocks (`SyncWorker.kt:233`, `AdvancedSyncWorker.kt:644, 771, 795, 1001`).
- **Key details:** Rethrow `CancellationException`, log missing-file skips at non-fatal warning level, and include skipped counts in the sync notification / profile status summary so users are informed when files vanished mid-sync.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/billing/AutoBackupWorker.kt`
- **What:** Wrap per-file upload in `uploadToNetworkShare` (L153–160) so a vanished backup file skips cleanly without aborting the remaining backup file upload.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/media/MediaOperationWorker.kt`
- **What:** Wrap per-output upload/copy loop (L342–355, L417–430) in `try/catch` (rethrow `CancellationException`) so one vanished output track skips cleanly while publishing remaining outputs.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/AdbPushManager.kt`
- **What:** Open local `InputStream` (L48) **before** calling `adbManager.openExec("mkdir -p ... && cat > ...")` (L37) so a missing local file never creates an empty 0-byte remote file.

### 3. Archives, Encryption / Vault, App Manager & Offline Tools

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/archive/ArchiveManager.kt`
- **What:** Prevent uncaught `FileNotFoundException` in `getArchiveEntries` (L67–94), prevent batch-abort & partial archives in compression/add loops (L468–485, L589–591, L633–635, L654–655, L1409–1417, L1456–1462, L2378).
- **Key details:**
  - `getArchiveEntries`: catch `IOException`/`FileNotFoundException` (rethrow `CancellationException`) and return empty list/failure cleanly.
  - `addFileToTar`, `addFileTo7z`, `addFilesToZipCommonsCompress`, `compressZip`: open source stream **before** `putArchiveEntry`; catch `FileNotFoundException` per file to increment an optional `AtomicInteger` / `skippedMissingCount` callback and continue instead of aborting the whole archive.
  - `compressSingleStream`: open source stream before creating `destFile`; delete partial `destFile` / `tempArchive` in `catch` blocks on fatal failure.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/VaultCrypto.kt`
- **What:** Fix 13-byte corrupt `.enc` stub bug in `encryptFile` (L71–98).
- **Key details:** Open `FileInputStream(input)` **before** opening `FileOutputStream(output)` and writing the IV; wrap in `try/catch` that deletes partial `output` before rethrowing.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/VaultActivity.kt`, `VaultBrowserActivity.kt`, `FileBrowserActivity.kt` (L6647, L7609), `FileBrowserFragment.kt` (L6295), `FlatViewActivity.kt` (L1562)
- **What:** Fix critical data-loss & batch-abort bugs on mid-folder `ENOENT` during Vault encryption/decryption.
- **Key details:**
  - Wrap per-file `VaultCrypto.encryptFile` / `decryptFile` in `try/catch` (rethrow `CancellationException`).
  - Only delete an original file if its encryption succeeded; skip `ENOENT` files and track `skippedMissingCount`.
  - Always write/update `metadata.json` for all files that succeeded (never orphan already-encrypted files), delete `.enc.tmp` on failure in `VaultBrowserActivity:246`, and show a localized summary when items were skipped.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt`
- **What:** Skip vanished files mid-batch instead of aborting all sibling workers (L160–217, L269–311, L429).
- **Key details:**
  - In `encryptSelection` / `decryptSelection`, when `isMissingFileError(e)` is true, increment `skippedCount` and continue instead of setting `aborted = true`.
  - In `encryptFolderAsZip` (L429), open `openInput` before `zos.putNextEntry` and skip vanished entries.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/AppManagerActivity.kt`
- **What:** Delete partial `outputFile` in `catch` (L481, L597) when APK/XAPK extraction fails due to `ENOENT`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolFileStagingHelper.kt` & `scanner/DocumentScannerActivity.kt`
- **What:** Guard `openInput` `content://` branch (L560) against `FileNotFoundException`, skip vanished items in multi-file `publishOutputFiles` (L296, L319, L378) with partial cleanup, and delete partial `targetFile` in `DocumentScannerActivity.kt:606` on copy error.

### 4. Checksums, Duplicate Finder & Local Servers

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadChecksumVerifier.kt`
- **What:** Wrap `FileInputStream(file)` (L63) in `try/catch (e: IOException)` returning `null` (matching its KDoc) so `DownloadManagerActivity:2331` and `HttpTransferRechecker:310` never crash on TOCTOU `ENOENT`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/checksum/ChecksumManifestVerifyDialogFragment.kt` & `ChecksumDialogFragment.kt`
- **What:** Add per-entry `try/catch` inside batch loops (`ChecksumManifestVerifyDialogFragment:190–195`, `ChecksumDialogFragment:374`).
- **Key details:** Rethrow `CancellationException`; on `isMissingFileError`, record `EntryStatus.MISSING` / `missingCount++` (or missing-file row) and continue verifying remaining files.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerEngine.kt`
- **What:** In `buildDuplicateGroups` (L461–466) and `buildDuplicateGroupsForFolder` (L535–540), skip files that throw `isMissingFileError(e)` instead of adding deleted files to `unverified`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/remote/FileServer.kt`, `server/UfmFileSystemBridge.kt`, `network/RCloneShareClient.kt`, `network/S3ShareClient.kt`, `network/UfmHttpClient.kt`
- **What:**
  - `FileServer.kt`: Wrap per-file ZIP additions (`L3460, 3637, 3644`) to open `FileInputStream` before `putNextEntry` and skip vanished files (tracking `skippedCount` on `ZipJob`); wrap `KtorResult.Stream.send` `body()` (L855) to return HTTP 404 JSON on `FileNotFoundException`.
  - `UfmFileSystemBridge.kt`: Guard `openInputStream` (L259) and wrap `openOutputStream.close` (L391) with `try/finally { tempFile.delete() }`.
  - `RCloneShareClient.kt` (L996): Move `JavaRandomAccessFile(tempFile, "r")` inside `try/catch` so `tempFile` is deleted on error.
  - `S3ShareClient.kt` (L249): Guard `FileInputStream(tempFile)` in `close()` with `try/catch` logging + `finally { tempFile.delete() }`.
  - `UfmHttpClient.kt` (L435): Guard `localFile.readBytes()` against `FileNotFoundException`.

### 5. Single-File User Actions, Stale Pruning & Localized Strings (All 4 Browsers + Recents + Search)

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` (L6451) & `FileBrowserFragment.kt` (L3910)
- **What:** Before opening a local file on single tap, check existence (without blocking UI for SAF; fast check for local `File`). If missing, show localized `R.string.file_not_found`, prune from index if applicable, and call `loadDirectory(currentDir)` to remove the stale entry.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` (L4935, L5167, L7412) & `NetworkBrowserFragment.kt` (L3968, L4200) & `NetworkFileOpener.kt` (L880)
- **What:**
  - In `performNetworkExtract` → `uploadLocalEntryToNetwork` loops, catch per-file `FileNotFoundException` / `Exception`, skip failed items, and report skipped counts in a summary snackbar instead of aborting the entire batch.
  - In single-file open error handlers, detect `isMissingFileError(e)` → show `R.string.transfer_err_not_found` (fixing the missing format arg at `NetworkBrowserActivity:7417`) and refresh directory listing to prune stale entries.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/RecentFilesActivity.kt` (L522–542) & `storage/SearchActivity.kt` (L2308–2337)
- **What:** Mirror `StorageBrowserActivity:7845–7871` — verify file existence on `Dispatchers.IO` before launching `FileViewerRouter`; if missing, remove from `RecentsRepository` / `indexingRepository`, show `R.string.home_recent_file_missing` / `R.string.file_not_found`, and refresh the displayed list.

#### `app/src/main/res/values/strings.xml`
- **What:** Add only net-new localized summary strings where existing keys do not fit (do **not** modify any existing English keys, avoiding stale translation invalidation per `.agents/AGENTS.md`):
  - `batch_completed_skipped_missing` (`"Completed (%1$d succeeded, %2$d skipped — file not found)"`)
  - `batch_all_files_missing` (`"Operation skipped — selected file(s) no longer exist"`)
  - `archive_completed_skipped_missing` (`"Archive created (%1$d file(s) skipped — no longer existed)"`)
  - `sync_completed_skipped_missing` (`"Sync completed (%1$d synced, %2$d skipped — file not found)"`)
- **Flavor check:** Confirmed `app/src/foss/res/values/strings.xml` and `app/src/tv/res/` do not override any missing-file or transfer strings.

## Data Model
- No Room schema changes or new SharedPreferences keys (therefore no `SettingsBackupManager` changes required).
- New pure-Kotlin value type `BatchSkipSummary(val succeededCount: Int, val skippedMissingCount: Int, val failedCount: Int, val skippedNames: List<String> = emptyList())` in `LocalFileErrorClassifier.kt`.
- `FileServer.ZipJob`: add `@Volatile var skippedCount: Int = 0` to expose skipped vanished files in ZIP download status JSON.

## Dependencies
- Zero new third-party dependencies. Reuses existing Kotlin coroutines, JUnit 4 (`libs.junit`), `TransferOutcomeTracker`, `TransferResultDialogHelper`, and `UfmDialogHelper`.

## Test Plan
1. **Plain JUnit 4 unit tests** (`./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifierTest" --tests "za.kilowatch.ultimatefilemanager.util.MissingFileResilienceTest" --tests "za.kilowatch.ultimatefilemanager.util.TransferOutcomeTrackerTest"`):
   - Direct & nested `FileNotFoundException` / `ENOENT` classification vs. non-missing I/O errors (`EACCES`, `ENOSPC`) vs. `CancellationException`.
   - `VaultCrypto.encryptFile` on a missing input leaves zero corrupt output file.
   - `DownloadChecksumVerifier.computeHash` on a missing file returns `null` without throwing.
   - `TransferRetryPolicy` classifies `ENOENT` / `NFS3ERR_NOENT` / `STATUS_OBJECT_NAME_NOT_FOUND` as `TERMINAL` (no retries).
   - `TransferOutcomeTracker` records `NOT_FOUND` and continues batch accounting.
2. **Compilation & Build Verification:**
   - `./gradlew :app:compileMobileGoogleDebugKotlin :app:compileMobileFossDebugKotlin :app:compileTvGoogleDebugKotlin` (and `:app:assembleMobileGoogleDebug`) to verify all Mobile, TV, and FOSS source sets compile cleanly with zero warnings/errors.
3. **Manual Verification Checklist (Mobile & Android TV):**
   - Open Properties / Music Tagger on a deleted `.opus` file → no crash, friendly error / hidden tag section.
   - Batch copy/move/archive/encrypt/vault-encrypt a folder while deleting one file mid-operation → operation completes remaining files, leaves no corrupt partial files, displays localized skipped summary.
   - Single-tap a stale file in Standalone, Tabbed, Twin Window, Recents, and Search → friendly missing-file message + stale row pruned/refreshed.
   - Verify Android TV `TransferResultDialogHelper` / confirmation summary dialogs in Focused (yellow highlight + dark text/icons), Selected/Checked, and Unfocused (frosted glass + bright white text/icons) states with Colorblind Palette enabled.

## Risks & Mitigations
- **Risk:** Accidentally swallowing `CancellationException` in new `try/catch (e: Exception)` blocks, causing cancelled operations to hang or misreport as skipped files.
  - **Mitigation:** Every new/updated `catch` block must explicitly check `LocalFileErrorClassifier.rethrowIfCancellation(e)` (or catch `CancellationException` and rethrow first).
- **Risk:** Changing `ArchiveManager` or `InPlaceCryptoManager` signatures could break callers across Mobile/TV/FOSS.
  - **Mitigation:** Use default-valued optional parameters (e.g., `skippedCounter: AtomicInteger? = null`) so all existing callers remain source-compatible while upgraded callers report exact skipped counts.
- **Risk:** Doing synchronous `file.exists()` on SAF or slow storage on the main thread during single-tap open could trigger StrictMode / ANR.
  - **Mitigation:** Perform existence checks on `Dispatchers.IO` before launching `FileViewerRouter` (matching the existing `StorageBrowserActivity` Home Recents pattern).
- **Risk:** Adding `android.util.Log` to `LocalFileErrorClassifier.kt` would break plain JUnit 4 tests (`isReturnDefaultValues` is disabled).
  - **Mitigation:** Keep `LocalFileErrorClassifier.kt` 100% pure Kotlin with zero `android.*` imports.
