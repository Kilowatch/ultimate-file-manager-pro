# Security Audit: Duplicate Finder & Storage Analyzer Enhancements (Issue #81)

## Audit Mode
Pipeline — files created and modified in the current implementation cycle (per `tasks.md`), plus `AndroidManifest.xml`, `res/xml/network_security_config.xml`, and `app/proguard-rules.pro`.

## Scope
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/PerceptualImageHasher.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DuplicateCleanerUiHelper.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerEngine.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DuplicateRetentionManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerViewModel.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FolderDuplicateFinderViewModel.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/AnalyzerDuplicateAdapter.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FolderDuplicateFinderActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt`
- `app/src/main/res/layout/dialog_duplicate_*.xml`, `fragment_analyzer_list.xml`, `activity_storage_analyzer*.xml`, `activity_folder_duplicate_finder*.xml`, `item_analyzer_duplicate_file*.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/network_security_config.xml`, `app/proguard-rules.pro`

## Summary
The Issue #81 implementation is **clean** with **zero Critical, High, or Medium vulnerabilities**. All duplicate detection (Size + Name, MD5 Content Hash, and 64-bit dHash Perceptual Similarity) runs 100% offline on-device, all new Room queries use parameterized `@Query` bindings, preferences store only non-sensitive UI settings with `allowBackup="false"`, and both host Activities (`StorageAnalyzerActivity` and `FolderDuplicateFinderActivity`) are non-exported (`android:exported="false"`).

## Findings

### 🔴 Critical
None.

### 🟠 High
None.

### 🟡 Medium
None.

### 🔵 Low
- **[DuplicateCleanerUiHelper.kt:408]** `openDuplicateFile` grants `FLAG_GRANT_READ_URI_PERMISSION or FLAG_GRANT_WRITE_URI_PERMISSION` on the `FileProvider` URI passed to external `ACTION_VIEW` apps (matching existing `StorageAnalyzerActivity.openLargeFile`). — *Fix: Grant `FLAG_GRANT_READ_URI_PERMISSION` only if external write access is not required for previewing duplicates.*

### ℹ️ Informational
- **[StorageAnalyzerEngine.kt:647]** `MessageDigest.getInstance("MD5")` is used strictly for non-cryptographic file-content deduplication (not for passwords, authentication, or integrity/security verification).
- **[AndroidManifest.xml:192, 429, 434, 760]** `allowBackup="false"`, `StorageAnalyzerActivity` and `FolderDuplicateFinderActivity` are `android:exported="false"`, and `UfmFileProvider` is `android:exported="false"` with `grantUriPermissions="true"`.
- **[network_security_config.xml:14-23]** `cleartextTrafficPermitted="false"` globally (only `localhost` / `127.0.0.1` exempted) and only system trust anchors are configured.

## Checklist Coverage
- **Credentials & Secrets:** Clean (no hardcoded keys, tokens, or secrets).
- **Data Storage:** Clean (non-sensitive preferences only in `prefs_duplicate_retention`; `allowBackup="false"`).
- **Network Security:** Clean (zero network calls; strict `network_security_config.xml`).
- **Android Component Security:** Clean (`exported="false"` on both Activities and `UfmFileProvider`).
- **Permissions:** Clean (no new permissions declared).
- **Input Validation & Injection:** Clean (parameterized Room `@Query` bindings; strict decimal/overflow validation in `computeCustomSizeBytes`; no `Runtime.exec`/`ProcessBuilder`).
- **Cryptography:** Informational only (MD5 used solely for content deduplication).
- **Logging & Diagnostics:** Clean (no sensitive data logged).
- **R8 / ProGuard:** Clean (no new rules or blanket wildcards added).

## Verdict
**Clean — no Critical or High findings** (1 Low, 3 Informational).

## Next Step
Pipeline: run `/verify` to confirm the implementation satisfies all requirements in `.plans/spec.md`.
