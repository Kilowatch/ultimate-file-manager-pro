# Security Audit: TV Connection Stability, Standby Reliability & Cold-Launch Fallback

## Audit Mode
Pipeline — files created and modified in the current implementation cycle (`.plans/tasks.md`), plus manifests, `network_security_config.xml`, and `proguard-rules.pro`.

## Scope
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingDiscovery.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingServer.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TvServerForegroundService.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TvShareClient.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/LastLocationManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabSessionManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/MainActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/WelcomeActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/DevicePairingActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/util/TvBatteryOptimizationHelper.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/TvBackgroundServerPreferenceManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- `app/src/tv/AndroidManifest.xml`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/network_security_config.xml`, `app/proguard-rules.pro`

## Summary
Across the newly implemented TV connection stability, rediscovery, cold-launch fallback, and battery-guidance changes, **1 High** and **1 Low** finding were introduced (both in the UDP rediscovery / foreground-service layer). Several **High**, **Medium**, and **Low** pre-existing findings were also observed incidentally in `PairingServer.kt`, `SettingsBackupManager.kt`, `AndroidManifest.xml`, and `proguard-rules.pro` and are flagged separately below.

---

## Findings

### 🔴 Critical
None identified.

---

### 🟠 High

#### Current Implementation Cycle
1. **[RESOLVED — PairingDiscovery.kt:151-225, PairingManager.kt:483-520, TvShareClient.kt:39-61]** Unauthenticated UDP `UFM_RESOLVE` spoofing persists hijacked `lastIp` before TLS pin verification — *Resolved: Both `pingOrRediscoverDevice()` and `withRediscoveryRetry()` now reject null/blank `certFingerprint` on already-paired devices and only persist `lastIp = newIp` after the pinned TLS connection (`pingDevice` or `LanHttpsClient` request) succeeds.*

#### Pre-Existing (Not Introduced by Current Changes)
2. **[Pre-Existing — PairingServer.kt:796-842, 844-1126]** Path traversal / arbitrary filesystem read & write in `PairingServer.isPathAllowed()` — When `!DeviceUtils.isTvDevice(context)` is false (always on Android TV), non-StorageVolume paths outside `dataDir` fall through to `return true` (line 841), and `startsWith` checks lack `File.separator` boundaries. — *Fix: Fail-closed (`return false`) and restrict explicitly to mounted `StorageVolume` roots + `File.separator` boundaries.*
3. **[Pre-Existing — PairingServer.kt:1466-1476, 1529, 1548, 1567]** Unvalidated `downloadDir` / `saveDir` in TV Download Manager endpoints — `handleTvDownloadSettings` and download add endpoints do not call `isPathAllowed()`. — *Fix: Validate with hardened `isPathAllowed()`.*
4. **[Pre-Existing — PairingServer.kt:620-691]** IP-only auth fallback and unauthenticated legacy token auto-upgrade — If `X-UFM-DeviceId` is omitted, auth falls back to `lastIp == requesterIp`, and if `authToken.isNullOrEmpty()`, a fresh token is minted without credential verification. — *Fix: Require `X-UFM-DeviceId` + valid Bearer token; require re-pairing if `authToken` is missing.*
5. **[Pre-Existing — SettingsBackupManager.kt:984-998]** Path traversal in `performRestore()` for `icon_files` — `File(context.filesDir, relPath)` is written without `..` / canonical prefix validation (unlike `shader_files`). — *Fix: Enforce allowlist prefix and `canonicalFile.path.startsWith(allowedDir.canonicalFile.path + File.separator)`.*

---

### 🟡 Medium (Pre-Existing)
6. **[Pre-Existing — PairingServer.kt:167-170]** Fail-open cleartext HTTP fallback in `startSecure()` if `SSLContext` setup throws.
7. **[Pre-Existing — PairingServer.kt:353-361 & PairedDevice.kt:27-61]** Unvalidated `deviceId` / `deviceName` commas in `/pair` can corrupt CSV storage in `UFM_Pairing_Prefs`.
8. **[Pre-Existing — PairingDiscovery.kt:91]** Unvalidated port range (`1..65535`) in `discoverDevices()`.
9. **[Pre-Existing — SettingsBackupManager.kt:68-73, 190-213]** Hardcoded static key for V2 legacy backup encryption (V3 properly uses PBKDF2WithHmacSHA256).
10. **[Pre-Existing — SettingsBackupManager.kt:462, 782-800]** `s3AccessKey` exported in `online_storages` backup JSON and blocklist-based `SharedPreferences` restore.
11. **[Pre-Existing — AndroidManifest.xml:225-227, 1131-1139]** `NetworkBrowserActivity` and `WelcomeActivity` are `android:exported="true"`.

---

### 🔵 Low
12. **[RESOLVED — TvServerForegroundService.kt:137-139, 216-224]** *(Current cycle)* `serviceExecutor` is not shut down in `onDestroy()`. — *Resolved: Added `serviceExecutor.shutdownNow()` in `onDestroy()`.*
13. **[Pre-Existing — proguard-rules.pro:318-320]** `-keepclassmembers class **.R$string` and broad third-party `-keep class X.** { *; }` rules conflict with R8 policy.
14. **[Pre-Existing — PairingManager.kt:164-182]** Non-atomic dual-store persistence in `saveDevices()`.
15. **[Pre-Existing — LastLocationManager.kt:172-184, 409-447]** `TYPE_GENERIC_ACTIVITY` relies on `isRecordableGenericActivity()` package check rather than re-enforcing allowlist before `Class.forName`.
16. **[Pre-Existing — SettingsBackupManager.kt:1082-1088]** Unsanitized suffix in `fixIconPathsInPrefs`.

---

### ℹ️ Informational
- **Credentials & Secrets:** No hardcoded keys, tokens, or private keys in source or resources. `authToken` and `certFingerprint` are stored in `EncryptedSharedPreferences` (`SecureTokenStore`) and never logged.
- **Network Security Config & Manifest:** `cleartextTrafficPermitted="false"` (loopback-only exception), `android:allowBackup="false"`, `TvServerForegroundService` has `android:exported="false"`, and no restricted battery permissions were added (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` was intentionally omitted in favor of `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`).
- **Component & Intent Security:** All new/updated navigation and settings Intents are explicit, and `PAIRING_UPDATED` receivers use `RECEIVER_NOT_EXPORTED` on API 33+.

---

## Checklist Coverage
- **Clean in Current Cycle:** Credentials & Secrets, Data Storage & Logging, Manifest & Permissions, Component & Intent Security, Session & Auth Token handling.
- **Had Findings in Current Cycle:** Network Security (UDP `UFM_RESOLVE` IP persistence before TLS pin verification — **High**), Service Lifecycle (`serviceExecutor` shutdown — **Low**).
- **Had Pre-Existing Findings:** `PairingServer.kt`, `SettingsBackupManager.kt`, `AndroidManifest.xml`, `proguard-rules.pro`, `LastLocationManager.kt` (`TYPE_GENERIC_ACTIVITY`).

## Verdict
**Conditional — Current Cycle Clean** — Finding #1 (High) and Finding #12 (Low) in the current implementation cycle have been resolved. Pre-existing findings (#2–#11, #13–#16) are outside the current cycle and documented for follow-up. Ready to proceed to `/verify`.

## Next Step
Run `/verify` to confirm spec compliance.
