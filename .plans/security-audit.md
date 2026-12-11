# Security Audit: In-Place File & Folder Encryption with UFM Thumbnail and Passkey Management

## Audit Mode
Pipeline — files created and modified in the current implementation cycle (from `.plans/tasks.md`).

## Scope
- `app/src/main/java/za/kilowatch/ultimatefilemanager/security/UfmFileCrypto.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/security/UfmPasskeyManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoDialogs.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsPreferenceManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/backup_rules.xml`
- `app/src/main/res/xml/data_extraction_rules.xml`
- `app/proguard-rules.pro`

## Summary
The cryptographic design (`UfmFileCrypto`), passkey storage (`UfmPasskeyManager`), and UI flows (`InPlaceCryptoDialogs`) are well-engineered with authenticated `AES/GCM/NoPadding`, `PBKDF2WithHmacSHA256` (260,000 iterations), `SecureRandom` per-file salts/nonces, `CharArray` memory zeroing, constant-time hash comparison, no logging of secrets, and no new permissions or exported components. Two **Medium** defense-in-depth findings were identified (Android Auto Backup / Data Extraction rules missing `ufm_passkey_prefs.xml`, and `..`/`.` filename sanitization on decrypted headers) plus one **Informational** note on temporary open-cache cleanup.

## Findings

### 🔴 Critical
- None found.

### 🟠 High
- None found.

### 🟡 Medium
- **[app/src/main/res/xml/backup_rules.xml:9-16 & app/src/main/res/xml/data_extraction_rules.xml:12-19, 33-40]** `ufm_passkey_prefs.xml` (created by `UfmPasskeyManager`) is not listed in `<full-backup-content>` or `<data-extraction-rules>` (`<cloud-backup>` and `<device-transfer>`). Although `EncryptedSharedPreferences` encrypts values with the hardware-backed Android Keystore `MasterKey`, excluding `ufm_passkey_prefs.xml` alongside `vault_prefs.xml` and `adb_keys_secure.xml` prevents encrypted credential blobs from being backed up or transferred to another device where they are unusable. — *Fix: Add `<exclude domain="sharedpref" path="ufm_passkey_prefs.xml"/>` to `backup_rules.xml` and both `<cloud-backup>` and `<device-transfer>` in `data_extraction_rules.xml`.*
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt:154, 309]** `File(header.originalFileName).name` strips directory separators, but if a maliciously crafted `.ufmenc` header (encrypted with a known passkey) sets `originalFileName` to `"."` or `".."`, `File("..").name` evaluates to `".."`, which is a relative traversal segment. — *Fix: Add a `sanitizeFileName(raw: String, fallback: String)` helper that strips `/` and `\` and rejects `"."` and `".."` (falling back to `fallback`).*

### 🔵 Low
- None found.

### ℹ️ Informational
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/security/InPlaceCryptoManager.kt:151]** `decryptSingleToTemp` writes temporarily opened files to internal `context.cacheDir/ufm_decrypted_open` (never external storage) and cleans up on error/cancellation, though successfully opened temp files remain in internal cache until OS eviction. Optionally pruning files older than e.g. 24 hours in `ufm_decrypted_open` on next open further limits temp retention.

## Checklist Coverage
- **Credentials and Secrets:** Clean — no hardcoded secrets, keys, or passphrases.
- **Data Storage:** 1 Medium finding (`backup_rules.xml` / `data_extraction_rules.xml` exclusion for `ufm_passkey_prefs.xml`). Excluded from `SettingsBackupManager` cleanly; zero `Log.*` calls in crypto/passkey classes.
- **Network Security:** N/A (feature is Local & SAF only; no network calls).
- **Android Component Security & Permissions:** Clean — no new permissions, no new exported components.
- **Input Validation & Injection:** 1 Medium finding (`"."`/`".."` guard on `header.originalFileName`).
- **Cryptography:** Clean — `AES/GCM/NoPadding`, 260,000-iteration `PBKDF2WithHmacSHA256`, `SecureRandom` per-operation salt & nonce, chunked AAD + `isFinalChunk` truncation protection, `CharArray` zeroing.
- **Logging, Diagnostics & R8:** Clean — no sensitive logging, no blanket ProGuard rules.

## Verdict
**Conditional** — 0 Critical, 0 High, 2 Medium findings. Document or fix the 2 Medium findings, then proceed to `/verify`.

## Next Step
Resolve the 2 Medium findings (with user approval) or proceed directly to `/verify`.
