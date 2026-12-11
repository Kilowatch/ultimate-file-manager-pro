# Implementation Plan: In-Place File & Folder Encryption with UFM Thumbnail and Passkey Management

## Goals
Deliver in-place passphrase-based encryption and decryption for files, multi-selections, and folders in Local & SAF storage across Standalone, Tabbed, and Twin Window browsers (Mobile and Android TV, all store flavours), featuring:
- `.ufmenc` authenticated encrypted file format with original filename preserved in the header.
- Folder encryption choice: **Zip & Encrypt** (single `.zip.ufmenc` archive) or **Encrypt All Files Individually** (preserving directory hierarchy), deleting originals by default after verified encryption.
- Dedicated UFM-branded encrypted thumbnail/icon (`ic_file_ufm_encrypted`) in list and grid views, registered in `IconCustomizationManager`.
- Secure on-device passkey storage with 4+ character validation, explicit no-recovery warning, mandatory passkey prompt on decrypt (plus **Un-encrypt** checkbox on single-tap), and **Set / Replace / Remove** management in Settings -> Security (requiring current passkey before Replace/Remove).
- Single combined **Encrypt / Decrypt** toggle in `ToolbarIconsActivity` synchronized across `FileBrowserActivity`, `FileBrowserFragment`, and `FloatingQuickActionBar` (omitted in Network/Cloud browsers).
- Full Android TV D-pad navigation and Focused / Selected / Unfocused readability compliance.

Matches [spec.md](file:///F:/Share/UFM/.plans/spec.md) (FR-01–FR-09, NFR-01–NFR-04) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md) (Q1–Q10).

## Architecture Overview
1. **Streaming Chunked AEAD Engine (`UfmFileCrypto`)**: Pure-JVM `javax.crypto` (`PBKDF2WithHmacSHA256`, 260,000 iterations, 256-bit key + 64 KB chunked `AES/GCM/NoPadding` with header/chunk-index AAD). Operates on `InputStream` / `OutputStream` so it works identically for Local `File` and SAF `SafTreeManager` streams, detects wrong passkeys on chunk 0, prevents truncation attacks, and keeps memory usage constant (~64 KB) for multi-GB files.
2. **Secure Passkey Store (`UfmPasskeyManager`)**: Uses `EncryptedSharedPreferences` (`AES256_SIV` keys, `AES256_GCM` values, `MasterKey.KeyScheme.AES256_GCM`) matching `AppSecurityManager.kt` (`L91-110`). Stores the remembered passphrase for quick encryption and a PBKDF2-HMAC-SHA256 hash (`$iterations:$saltHex:$hashHex`) for constant-time verification when replacing/removing in Settings. Excluded from `SettingsBackupManager`.
3. **In-Place Orchestrator & Dialogs (`InPlaceCryptoManager`, `InPlaceCryptoDialogs`)**: Coordinates background `Dispatchers.IO` encryption/decryption, folder zipping/extraction via `ArchiveManager`, SAF/Local file creation/deletion via `SafFile` / `SafTreeManager`, collision handling, progress/cancellation UI, and `UFMStandard` glass dialogs (with `_tv.xml` variants).
4. **Thumbnail & Icon Pipeline**: Registers `ic_file_ufm_encrypted` across `FileTypeIconProvider`, `IconCustomizationManager`, `IconCustomizationActivity`, and `IconPackExportActivity`. `FileAdapter` routes `.ufmenc` through `IconCustomizationManager.applyFileIcon` in both list and grid views.
5. **Toolbar & Quick Action Sync**: Adds `KEY_ENCRYPT_DECRYPT` / `ACTION_ENCRYPT_DECRYPT` to `ToolbarIconsPreferenceManager`, `ToolbarIconsActivity`, `FloatingQuickActionBar`, `FileBrowserActivity`, and `FileBrowserFragment` (omitted from `NetworkBrowserActivity` / `NetworkBrowserFragment`).

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/UfmFileCrypto.kt` — Chunked AES-256-GCM File Encryption Engine
- **What:** Pure-JVM streaming encryption/decryption for `.ufmenc` files with header metadata.
- **Key details:**
  - Magic `"UFMENC1\0"` (8 bytes), flags (1 byte, `FLAG_ZIPPED_FOLDER = 0x01`), salt (16 bytes), base nonce (12 bytes), PBKDF2 iterations (4 bytes = `260_000`), original filename length (2 bytes) + UTF-8 filename bytes.
  - Accepts `CharArray` for passphrases and zeros out sensitive `CharArray` / derived key `ByteArray` buffers in `finally` blocks.
  - `encryptStream(input, output, passphrase: CharArray, originalFileName, isZippedFolder, onProgress, isCancelled)`
  - `readHeader(input): UfmEncHeader` (validates magic/version without decrypting)
  - `decryptStream(input, output, passphrase: CharArray, onProgress, isCancelled): UfmEncHeader` (verifies chunk 0 immediately; throws `AEADBadTagException` on wrong passkey or tampering).
  - Free of `android.util.Log` so plain JUnit tests run cleanly.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/UfmPasskeyManager.kt` — Secure Passkey Storage & Validation
- **What:** Manages the user's remembered encryption passkey in `EncryptedSharedPreferences` (`ufm_passkey_prefs`).
- **Key details:**
  - `MIN_PASSPHRASE_LENGTH = 4`
  - Uses `CharArray` for passphrase handling and zeros out temporary buffers in `finally` blocks.
  - `hasPasskey(context): Boolean`
  - `getPasskey(context): CharArray?`
  - `setPasskey(context, passphrase: CharArray)` (stores encrypted passphrase + PBKDF2 hash)
  - `verifyPasskey(context, candidate: CharArray): Boolean` (constant-time `MessageDigest.isEqual`)
  - `replacePasskey(context, currentPassphrase: CharArray, newPassphrase: CharArray): Boolean`
  - `removePasskey(context, currentPassphrase: CharArray): Boolean`

### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt` — In-Place Encrypt/Decrypt Orchestrator
- **What:** Executes file, multi-file, and folder encryption/decryption in Local & SAF storage with progress, cancellation, collision handling, and `ArchiveManager` integration.
- **Key details:**
  - `encryptSelection(activity, files, currentDirPath, folderMode, deleteOriginals, passphrase, onProgress, onComplete)`
  - `decryptSelection(activity, files, currentDirPath, passphrase, deleteEncryptedAfter, onProgress, onComplete)`
  - `decryptSingleToTempAndOpen(activity, file, passphrase, unencryptPermanently, onComplete)` (used on single-tap of `.ufmenc`; if `unencryptPermanently == false`, decrypts to `cacheDir` and routes to `FileViewerRouter.openFile`; if `true`, permanently decrypts in-place and removes `.ufmenc`).
  - Uses `SafTreeManager.openInputStream` / `openOutputStream` / `delete` / `deleteRecursively` when `SafTreeManager.isSaf(context, file)` is true, and atomic `.tmp` + rename for local files.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoDialogs.kt` — UFMStandard Glass Dialogs (Mobile & TV)
- **What:** Hosts the glass dialogs for Passkey Setup, Folder Encryption Mode, Decrypt Passkey Prompt (with **Un-encrypt** checkbox on single-tap), Settings Passkey Management (Set / Replace / Remove with current passkey verification + no-recovery warning), and Progress/Cancel.
- **Key details:** Uses `MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)`, transparent window, embedded buttons, `OutlinedBox` `TextInputLayout` with `password_toggle`, and `isTv` layout switching.

### `app/src/main/res/drawable/ic_file_ufm_encrypted.xml` — UFM Encrypted File Icon
- **What:** Custom vector drawable showing a UFM-branded file/shield lock badge for `.ufmenc` files in list and grid views.

### Dialog Layouts (Mobile + TV Pairs)
- `app/src/main/res/layout/dialog_ufm_passkey.xml` & `dialog_ufm_passkey_tv.xml` — Passkey setup / Settings Set-Replace-Remove dialog with explicit no-recovery warning banner, `TextInputLayout` fields, and `selector_tv_button` / `tv_button_text_selector` on TV.
- `app/src/main/res/layout/dialog_ufm_encrypt_options.xml` & `dialog_ufm_encrypt_options_tv.xml` — Folder mode glass option cards (**Zip & Encrypt** vs **Encrypt All Files Individually**) + **Delete originals after encryption** toggle card.
- `app/src/main/res/layout/dialog_ufm_decrypt_prompt.xml` & `dialog_ufm_decrypt_prompt_tv.xml` — Always-prompt decrypt dialog with saved-passkey quick-confirm / manual entry + **Un-encrypt** checkbox on single-tap.
- `app/src/main/res/layout/dialog_ufm_crypto_progress.xml` & `dialog_ufm_crypto_progress_tv.xml` — Indeterminate/determinate progress bar, current filename, item counter, and Cancel button.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/security/UfmFileCryptoTest.kt` — Unit Tests
- **What:** JUnit 4 tests for `UfmFileCrypto` (round-trip small/large/multi-chunk files, zipped-folder flag, original filename preservation, wrong passkey rejection, truncated/tampered stream rejection, cancellation) and `UfmPasskeyManager` (Robolectric tests for set, verify, replace, remove, min-length validation).

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/FileTypeIconProvider.kt`
- **What:** Map `"ufmenc"` extension to `R.drawable.ic_file_ufm_encrypted` in `iconForExtension()` (`L27-135`) and `"file_ufm_encrypted"` in `fileTypeIdForExtension()` (`L208-261`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationManager.kt`
- **What:** Add `R.drawable.ic_file_ufm_encrypted` to `ALL_BUILTIN_ICONS` (`L37-45`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationActivity.kt`
- **What:** Register `"file_ufm_encrypted"` in `buildFileTypeIcons()` (`L588-612`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconPackExportActivity.kt`
- **What:** Add `"file_ufm_encrypted"` to the `"file_types"` export list in `loadCategories()` (`L109-115`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsPreferenceManager.kt`
- **What:** Add `KEY_ENCRYPT_DECRYPT = "pref_icon_encrypt_decrypt"` and `ACTION_ENCRYPT_DECRYPT = "encrypt_decrypt"`; add deduplication in `filterItemsForBottomSheet()` (`L131-148`) mapping `"encrypt", "decrypt"` -> `ACTION_ENCRYPT_DECRYPT`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsActivity.kt`
- **What:** Add single combined `KEY_ENCRYPT_DECRYPT` toggle in Security section (`L119-129`), `ACTION_ENCRYPT_DECRYPT` in `getQuickActionDef()` (`L175-218`), and `KEY_ENCRYPT_DECRYPT` in `mapPrefKeyToQuickAction()` (`L220-262`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt`
- **What:** Add `hasEncryptedFiles: Boolean = false`, `hasUnencryptedFiles: Boolean = false`, and `allowInPlaceCrypto: Boolean = false` to `SelectionState`; filter and bind `ACTION_ENCRYPT_DECRYPT` (showing Decrypt when all selected are `.ufmenc`, Encrypt otherwise; hidden when `allowInPlaceCrypto == false`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`
- **What:**
  - In `buildSelectionToolActions()` (`L3260+`) & `handleQuickActionClick()` (`L3760+`): add contextual `"encrypt"` / `"decrypt"` / `ACTION_ENCRYPT_DECRYPT` wired to `InPlaceCryptoDialogs` / `InPlaceCryptoManager` when `KEY_ENCRYPT_DECRYPT` is enabled.
  - In `updateSelectionBar()` (`L4173-4238`): pass `hasEncryptedFiles`, `hasUnencryptedFiles`, `allowInPlaceCrypto = true` to `FloatingQuickActionBar.SelectionState`.
  - In `openFile()` (`L6200`): intercept `.ufmenc` extension before `ProtectedFileOpener.openFile()` and launch `InPlaceCryptoDialogs.showSingleTapDecryptDialog(...)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`
- **What:**
  - Mirror the exact same `buildSelectionToolActions()` (`L1918+`), `handleQuickActionClick()` (`L2504+`), `updateSelectionBar()` (`L2925-3050`), and `openFile()` (`L3719`) handling as `FileBrowserActivity.kt`.
  - Self-contained within the fragment (zero `(activity as? FileBrowserActivity)` casts; executes in-pane in Twin Window mode).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` & `NetworkBrowserFragment.kt`
- **What:** Verify `allowInPlaceCrypto = false` in `SelectionState` and omit `ACTION_ENCRYPT_DECRYPT` from `buildSelectionToolActions()` / `handleQuickActionClick()` so the Local & SAF-only action does not appear in Network/Cloud browsers.

### `app/src/main/res/layout/activity_settings.xml`, `app/src/main/res/layout/activity_settings_tv.xml`, & `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- **What:**
  - Add `cardEncryptionPasskey` inside `layoutSectionSecurity` in `activity_settings.xml` (`L6591`).
  - Add `layoutSectionSecurity` containing `cardEncryptionPasskey` in `activity_settings_tv.xml` (using `selector_tv_card` and `setupTvCardFocus`).
  - Wire `cardEncryptionPasskey` in `SettingsActivity.kt` (separate from `setupSecuritySettings()` TV early-return at `L3707-3710` so TV users still see `cardEncryptionPasskey`) to show status and launch `InPlaceCryptoDialogs.showSettingsPasskeyManager(...)`.

### `app/src/main/res/values/strings.xml`
- **What:** Add all new English strings (`icon_file_ufm_encrypted`, passkey management, no-recovery warnings, folder mode options, encrypt/decrypt progress/error messages, toolbar icon label). Run `python -u translate_strings.py verify` after implementation.

## Data Model
- **`.ufmenc` Binary Header**:
  - `magic`: `ByteArray(8)` = `"UFMENC1\0"`
  - `flags`: `Byte` (`0x01` = zipped folder)
  - `salt`: `ByteArray(16)`
  - `baseNonce`: `ByteArray(12)`
  - `iterations`: `Int` (`260_000`)
  - `originalNameLen`: `UShort` (2 bytes)
  - `originalName`: `String` (UTF-8)
- **`ufm_passkey_prefs` (`EncryptedSharedPreferences`)**:
  - `key_passphrase_enc`: `String` (remembered passphrase)
  - `key_passphrase_hash`: `String` (`"$iterations:$saltHex:$hashHex"`)
- **`toolbar_icons_prefs`**:
  - `pref_icon_encrypt_decrypt`: `Boolean` (default `true`)

## Dependencies
- No new third-party dependencies required! Reuses existing `androidx.security:security-crypto:1.1.0`, `net.lingala.zip4j:zip4j:2.11.5` (via `ArchiveManager`), `kotlinx-coroutines`, and standard JVM `javax.crypto`.

## Test Plan
- **Unit Tests (`UfmFileCryptoTest.kt`):**
  - Encrypt & decrypt small, empty, and multi-chunk (>128 KB) streams; verify byte-for-byte equality and restored `originalFileName` + `isZippedFolder` flag.
  - Verify wrong passphrase fails immediately on chunk 0 with `AEADBadTagException`.
  - Verify truncated or byte-flipped `.ufmenc` payload fails authentication.
  - Verify `UfmPasskeyManager` min-length validation (<4 chars rejected), set/verify/replace/remove flows, and wrong current passkey rejection.
- **Build & Translation Verification:**
  - `./gradlew testGoogleMobileDebugUnitTest`
  - `./gradlew assembleGoogleMobileDebug assembleGoogleTvDebug assembleFossMobileDebug`
  - `python -u translate_strings.py verify`
- **Manual Verification:**
  - Mobile & Android TV: Encrypt single file, multi-file, mixed selection, and folder (both Zip & Encrypt and Encrypt All Files Individually) in Standalone, Tabbed, and Twin Window Local/SAF browsers; verify `ic_file_ufm_encrypted` thumbnail in list & grid views; test single-tap decrypt with & without **Un-encrypt** checked; test Settings Passkey Set / Replace / Remove; test Toolbar Icons show/hide & Quick Action Bar; verify TV D-pad focus/selected/unfocused states.

## Risks & Mitigations
- **Large file OOM or slow UI** → Chunked 64 KB AES-GCM streaming on `Dispatchers.IO` with progress callback and cancellation check per chunk.
- **Data loss if encryption fails mid-way** → Write to temporary `.tmp` file first, verify stream completion, and delete original only after output is finalized and flushed.
- **SAF `DocumentFile` overhead on deep folders** → Reuse `SafTreeManager.openInputStream` / `openOutputStream` / `deleteRecursively` and handle SAF name collisions cleanly.
- **TV focus/readability regressions** → Use `selector_tv_button`, `selector_tv_card`, `tv_button_text_selector`, and `TvFocusHelper` consistently across all `_tv.xml` layouts.
