# Task List: In-Place File & Folder Encryption with UFM Thumbnail and Passkey Management

## Setup
- [x] [T001] [P] Create custom UFM-branded encrypted file vector icon `app/src/main/res/drawable/ic_file_ufm_encrypted.xml` — needed by icon provider, customization, and file adapter.
- [x] [T002] Add all new English string resources to `app/src/main/res/values/strings.xml` (`icon_file_ufm_encrypted`, passkey setup/replace/remove, no-recovery warning, folder mode options, encrypt/decrypt progress & errors, toolbar icon label, Settings Security passkey row).

## Foundation
- [x] [T003] [P] Implement `app/src/main/java/za/kilowatch/ultimatefilemanager/security/UfmFileCrypto.kt` — pure-JVM chunked AES-256-GCM streaming engine (`UFMENC1\0` header with flags, 16B salt, 12B base nonce, 260,000 PBKDF2 iterations, UTF-8 original filename; `CharArray` passphrase + `finally` zeroing; fail-fast chunk 0 auth; no `android.util.Log`).
- [x] [T004] [P] Implement `app/src/main/java/za/kilowatch/ultimatefilemanager/security/UfmPasskeyManager.kt` — `EncryptedSharedPreferences` (`ufm_passkey_prefs`) store with 4-char minimum validation, `CharArray` zeroing, PBKDF2 hash verification for Replace/Remove, and excluded from `SettingsBackupManager.kt`.
- [x] [T005] [P] Create unit tests `app/src/test/java/za/kilowatch/ultimatefilemanager/security/UfmFileCryptoTest.kt` covering `UfmFileCrypto` (small, empty, >128 KB multi-chunk round-trip, zipped-folder flag, original filename restoration, wrong passkey `AEADBadTagException`, truncated/tampered stream rejection, cancellation) and `UfmPasskeyManager` (min-length, set/verify/replace/remove, wrong current passkey); verify tests fail on injected wrong-key/tamper defects before trusting green pass.

## Feature Implementation
- [x] [T006] Register `ic_file_ufm_encrypted` and `.ufmenc` extension in `FileTypeIconProvider.kt`, `IconCustomizationManager.kt`, `IconCustomizationActivity.kt`, and `IconPackExportActivity.kt` so `.ufmenc` files render the UFM encrypted thumbnail in list and grid views and support icon customization/export.
- [x] [T007] [P] Implement `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt` — `Dispatchers.IO` orchestrator for Local & SAF (`SafTreeManager` / `SafFile`), handling mixed-selection filtering, **Zip & Encrypt** (via `ArchiveManager.compress`) vs **Encrypt All Files Individually**, default delete-after-verified-encryption, name-collision resolution, permanent decrypt (with auto-extract for zipped folders), and single-tap temporary decrypt-and-open vs **Un-encrypt**.
- [x] [T008] Create `UFMStandard` glass dialog layouts (Mobile + TV pairs) with full Android TV D-pad focus (`selector_tv_button`, `selector_tv_card`, `tv_button_text_selector`), Selected/Checked (`2dp` accent border), and Unfocused (frosted glass + bright white text) states:
  - `dialog_ufm_passkey.xml` & `dialog_ufm_passkey_tv.xml`
  - `dialog_ufm_encrypt_options.xml` & `dialog_ufm_encrypt_options_tv.xml`
  - `dialog_ufm_decrypt_prompt.xml` & `dialog_ufm_decrypt_prompt_tv.xml`
  - `dialog_ufm_crypto_progress.xml` & `dialog_ufm_crypto_progress_tv.xml`
- [x] [T009] Implement `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoDialogs.kt` wiring the Mobile/TV dialogs for Passkey Setup (with no-recovery warning), Folder Mode + Delete Originals options, Always-Prompt Decrypt (including single-tap **Un-encrypt** checkbox), Settings Passkey Manager (Set / Replace / Remove with current passkey verification), and Progress/Cancel.
- [x] [T010] [P] Add single combined `KEY_ENCRYPT_DECRYPT` / `ACTION_ENCRYPT_DECRYPT` to `ToolbarIconsPreferenceManager.kt`, `ToolbarIconsActivity.kt` (Security section + Quick Bar), and `FloatingQuickActionBar.kt` (`hasEncryptedFiles`, `hasUnencryptedFiles`, `allowInPlaceCrypto` in `SelectionState`).
- [x] [T011] [P] Wire Encrypt / Decrypt Tools FAB, Floating Quick Action Bar, and single-tap `.ufmenc` opening in `FileBrowserActivity.kt` (Standalone) and `FileBrowserFragment.kt` (Tabbed & Twin Window, self-contained with zero Activity casts), and ensure `NetworkBrowserActivity.kt` and `NetworkBrowserFragment.kt` set `allowInPlaceCrypto = false` and omit the action.
- [x] [T012] Add `cardEncryptionPasskey` to `activity_settings.xml` (`layoutSectionSecurity`) and add `layoutSectionSecurity` with `cardEncryptionPasskey` to `activity_settings_tv.xml` (using `selector_tv_card`); wire status display and `InPlaceCryptoDialogs.showSettingsPasskeyManager(...)` in `SettingsActivity.kt` (visible on both Mobile and TV).

## Polish & Testing
- [x] [T013] Audit `app/src/*/res/` (especially `app/src/foss/res/` and `app/src/tv/res/`) to confirm no stale overrides conflict with `activity_settings.xml`, `activity_settings_tv.xml`, or `ic_file_ufm_encrypted.xml`.
- [x] [T014] Run unit tests: `./gradlew testGoogleMobileDebugUnitTest`.
- [x] [T015] Build affected flavour variants one by one:
  - `./gradlew assembleGoogleMobileDebug`
  - `./gradlew assembleGoogleTvDebug`
  - `./gradlew assembleFossMobileDebug`
  - `./gradlew assembleAmazonMobileDebug`
- [x] [T016] Run `python -u translate_strings.py verify` to sync translations for all new English strings.
