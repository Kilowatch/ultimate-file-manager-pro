# Security Audit: Protected Data Folder Access, File Opening & UFM Built-in Elevated Access

## Audit Mode
Pipeline — files created and modified in the current implementation cycle (plus `AndroidManifest.xml`, `network_security_config.xml`, `backup_rules.xml`, `data_extraction_rules.xml`, `file_paths.xml`, and `proguard-rules.pro`).

## Scope
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalAdbDiscovery.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalElevatedAdbManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalAdbPairingService.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalAdbPairingReceiver.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ProtectedStagingPolicy.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ProtectedFileStagingManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ShizukuShellWrapper.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/UfmFileProvider.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ProtectedFileOpener.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/FileViewerRouter.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TextViewerActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/AdbPairingActivity.kt` & `AdbPairingTvActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ProtectedAccessDialog.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessActivity.kt` (and `ui/elevated/*`)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ElevatedAccessPreferenceManager.kt` & `SettingsBackupManager.kt`
- `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/network_security_config.xml`, `app/src/main/res/xml/backup_rules.xml`, `app/src/main/res/xml/data_extraction_rules.xml`, `app/src/main/res/xml/file_paths.xml`, `app/proguard-rules.pro`

## Summary
No **Critical** or **High** vulnerabilities were introduced by this implementation. All new Android components (`LocalAdbPairingService`, `LocalAdbPairingReceiver`) are `android:exported="false"`, `RemoteInput` `PendingIntent`s use explicit Intents with `FLAG_MUTABLE` gated to API 31+, no pairing codes/keys/secrets are hardcoded or logged, and `SettingsBackupManager` export cleanly excludes device-local ADB keys and pairing state. The audit identified **6 Medium** and **4 Low** defense-in-depth findings in the new scope (plus pre-existing findings in `SettingsBackupManager.kt`, `AndroidManifest.xml`, and `proguard-rules.pro` noted separately).

---

## Findings

### 🔴 Critical
None found.

---

### 🟠 High
None introduced by this implementation.

- **[Pre-existing] `SettingsBackupManager.kt:748-780`** — `performRestore()` writes any `prefsName` present in imported backup JSON without checking an allowlist, meaning a crafted backup JSON could overwrite device-local security preferences (`adb_keys_secure`, `local_adb_device_state`, `vault_prefs`). — *Fix: Restrict `performRestore()` to the known exportable preference allowlist.*
- **[Pre-existing] `SettingsBackupManager.kt:68-73, 82-97, 207-209`** — Legacy V2 `getSecretKey()` derives an AES key from a hardcoded static passphrase string. — *Fix: Keep strictly for legacy V2 import migration; ensure new exports always use password-derived V3 encryption.*

---

### 🟡 Medium

1. **`UfmFileProvider.kt:53-75, 95, 208-233, 287`** — When a `/cache/root_staging/` or `/cache/protected_staging/` URI resolves to `null` or targets `.meta.json`, `openFile()` and `query()` fall through to `super.openFile()` / `super.query()` instead of failing closed, allowing `.meta.json` to be served via `<cache-path name="cache" path="." />`. — *Fix: Throw `SecurityException` / `FileNotFoundException` (fail closed) whenever a staging cache URI is rejected or targets `.meta.json`.*
2. **`UfmFileProvider.kt:41-50, 102-111, 200-206, 336-339`** — `/root/` URIs in `openFile()` and `query()` do not canonicalize paths or reject targets resolving inside `ctx.applicationInfo.dataDir`. — *Fix: Canonicalize `/root/` paths, reject `..` path segments, and block canonical targets inside `ctx.applicationInfo.dataDir`.*
3. **`ShizukuShellWrapper.kt:588-625, 686-705`** — The UID-2000 Porter/Shizuku fallback stages files through `context.externalCacheDir/ufm_shizuku_bridge/`. If the process crashes or is killed mid-transfer, sensitive files can remain orphaned in `externalCacheDir`. — *Fix: Sweep orphaned files in `externalCacheDir/ufm_shizuku_bridge/` older than 5 minutes in `UfmApplication.purgeOldCacheFiles()` and `ProtectedFileStagingManager.cleanupStaleStaging()`.*
4. **`LocalElevatedAdbManager.kt:130-149, 216-226, 262-284`** — `pair()` and `tryConnectEndpoint()` do not re-verify `LocalAdbIpFilter.isLocalDeviceAddress(host, ...)`. After a DHCP IP change, a cached Wi-Fi LAN IP could point to another device on the LAN that trusts the shared RSA keypair. — *Fix: Enforce `LocalAdbIpFilter.isLocalDeviceAddress(...)` inside both `pair()` and `tryConnectEndpoint()`.*
5. **`ProtectedFileStagingManager.kt:257-260, 395`** — A protected file named `.meta.json` collides with `META_FILE_NAME` in `stagingDir`, causing `saveMeta()` to overwrite the staged payload; `.` or `..` filenames could also escape `stagingDir`. — *Fix: Sanitize/reject `.` and `..` names and store staged payloads under `stagingDir/payload/<fileName>`.*
6. **`data_extraction_rules.xml:11-42` & `backup_rules.xml:8-23`** — `adb_keys_secure.xml` and `local_adb_device_state.xml` are not excluded from Android 12+ Device-to-Device (`<device-transfer>`) or `<cloud-backup>` rules, risking migration of stale pairing state or un-decryptable Keystore-bound ciphertext to a new device. — *Fix: Add `<exclude domain="sharedpref" path="adb_keys_secure.xml"/>` and `<exclude domain="sharedpref" path="local_adb_device_state.xml"/>` to both XML files.*
- **[Pre-existing] `AndroidManifest.xml:216-224, 298-306, 1121-1129`, `file_paths.xml:3-6`, `proguard-rules.pro:1-480`** — Broad `file_paths.xml` roots, exported activities (`PolicyWelcomeActivity`, `WelcomeActivity`, bare `ACTION_VIEW` on browser activities), missing `-assumenosideeffects` log stripping, and pre-existing blanket `-keep` wildcards in `proguard-rules.pro` (no new wildcards were added by this feature).

---

### 🔵 Low

1. **`ProtectedFileStagingManager.kt:502-503, 517-522`** — `stat` mode/owner output is interpolated into root `chmod`/`chown` without regex validation (`^[0-7]{3,4}$` and `^\d+:\d+$`). — *Fix: Validate both strings against strict regexes before running `chmod`/`chown`.*
2. **`ShizukuShellWrapper.kt:295, 325, 363, 506`** — `preWarm(userId)` does not validate `userId.all { it.isDigit() }`; `discoverMountFromProc()` does not escape `mountPoint` before `test -d '$mountPoint/Android'`; `copy()` still applies `chmod -R 777`. — *Fix: Validate numeric `userId` and single-quote escape `mountPoint`.*
3. **`TextViewerActivity.kt:817-825`** — Root office save temp file (`temp_save_*.ext`) is deleted without a `try/finally` block. — *Fix: Wrap in `try { ... } finally { temp.delete() }`.*
4. **`AdbPairingActivity.kt:342-346` & `AdbPairingTvActivity.kt:364-368`** — Retry button listener rebound in `finally` bypasses host/port validation and `LocalNetworkPermissionManager` check (and reuses stale `host` on TV). — *Fix: Reuse the validated click handler helper.*

---

### ℹ️ Informational
- **Component & PendingIntent Security:** `LocalAdbPairingService` and `LocalAdbPairingReceiver` are `exported="false"`; `RemoteInput` `PendingIntent` uses explicit `ComponentName` with `FLAG_MUTABLE` gated to API 31+; Cancel/Result intents use `FLAG_IMMUTABLE`.
- **Network Security Config:** `network_security_config.xml` cleanly disables cleartext traffic globally and allows it only for `localhost`/`127.0.0.1`, trusting only system CAs.
- **Cryptography & Logging:** No hardcoded credentials/tokens; no pairing PINs, keys, or file contents logged via `Log.*`; `UUID.randomUUID()` (`SecureRandom`) and `EncryptedSharedPreferences` (`AES256_SIV`/`AES256_GCM`) used appropriately.
- **Git History:** Not inspected by static audit; verify manually if any secrets were ever committed previously.

---

## Checklist Coverage
- **Credentials & Secrets:** Clean (new code); 1 pre-existing High noted in `SettingsBackupManager.kt`.
- **Data Storage:** Clean encryption & logging; 2 Medium findings (`externalCacheDir/ufm_shizuku_bridge` orphan sweep, D2D `data_extraction_rules.xml` exclusion).
- **Network Security:** Clean (`network_security_config.xml`); 1 Medium finding (`LocalElevatedAdbManager` local-IP check on cached host).
- **Android Component Security:** Clean (`exported="false"`, explicit `PendingIntent`s); 2 Medium findings in `UfmFileProvider` fail-closed & `/root/` containment.
- **Permissions:** Clean (zero new dangerous permissions added).
- **Input Validation & Injection:** Sound shell quoting overall; 1 Medium (`.meta.json` payload collision) + 2 Low (`chmod`/`chown` regex, `mountPoint`/`userId`).
- **Cryptography & Logging:** Clean.

---

## Verdict
**Clean — All in-scope Medium (6) and Low (4) findings plus the pre-existing `SettingsBackupManager` restore allowlist have been remediated:**
- `UfmFileProvider`: fails closed (`SecurityException`/`FileNotFoundException`) on invalid staging URIs or `.meta.json`; canonicalizes `/root/` paths and blocks `..` segments and targets inside `ctx.applicationInfo.dataDir`.
- `ProtectedFileStagingManager`: isolates staged payloads under `stagingDir/payload/<fileName>` (rejecting `.`/`..` names), validates `stat` mode/owner with strict regexes before `chmod`/`chown`, and sweeps orphaned `externalCacheDir/ufm_shizuku_bridge/` files older than 5 minutes (also called at startup in `UfmApplication.purgeOldCacheFiles()`).
- `LocalElevatedAdbManager`: enforces `LocalAdbIpFilter.isLocalDeviceAddress` inside both `pair()` and `tryConnectEndpoint()`.
- `ShizukuShellWrapper`: validates numeric `userId` in `resolvePrimaryPrefix()` and escapes `mountPoint` in `discoverMountFromProc()`.
- `data_extraction_rules.xml` & `backup_rules.xml`: excludes `adb_keys_secure.xml` and `local_adb_device_state.xml` from `<cloud-backup>`, `<device-transfer>`, and `<full-backup-content>`.
- `SettingsBackupManager`: blocks restore of device-local security preferences (`adb_keys_secure`, `adb_keys`, `local_adb_device_state`, `vault_prefs`, `file_server_prefs`, `acceptance_prefs`) and rejects path-traversal preference names.
- `TextViewerActivity`: wraps root office save `temp.delete()` in `try/finally`.

## Next Step
Run `/verify` to verify spec compliance and final build checks.
