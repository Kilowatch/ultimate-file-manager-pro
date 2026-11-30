# Security Audit: v2.2.9 — Android 17 Local Network Access, Windows 11 NFS Compatibility & First-Run Setup Wizard Improvements

## Audit Mode
Pipeline — files created and modified in the current implementation cycle (per `.plans/tasks.md`), plus `AndroidManifest.xml`, `network_security_config.xml`, and `proguard-rules.pro`.

## Scope
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/network_security_config.xml`
- `app/proguard-rules.pro`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalNetworkPermissionManager.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkInterfaceUtils.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NfsDiscovery.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LibNfsClient.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/DlnaDiscovery.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingDiscovery.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShareManagerActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShareEditActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/PremiumShareActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/PremiumShareTvActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/DevicePairingActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/TvPairingActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaHostActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppearanceActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/BaseOnboardingStepActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingHiddenFilesActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/WelcomeActivity.kt`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- `app/src/main/res/layout/item_banner_local_network_permission_tv.xml`
- `app/src/main/res/layout/activity_onboarding_appearance*.xml`
- `app/src/main/res/layout/dialog_smb_scan_tv.xml`, `dialog_smb_shares_tv.xml`

## Summary
The security audit is **clean** with zero Critical, High, Medium, or Low vulnerabilities. Android 17 `ACCESS_LOCAL_NETWORK` enforcement is now consistently applied across all local-network entry points without unsolicited prompts, the new `OnboardingAppearanceActivity` is properly non-exported (`android:exported="false"`), `LibNfsClient.encodeNfsExportPath()` mitigates URL query-parameter injection in NFS export paths, `network_security_config.xml` enforces cleartext-off by default (loopback-only exception), and `android:allowBackup="false"` remains enforced.

## Findings

### 🔴 Critical
*(None)*

### 🟠 High
*(None)*

### 🟡 Medium
*(None)*

### 🔵 Low
*(None)*

### ℹ️ Informational
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/network/LibNfsClient.kt:216 & NfsDiscovery.kt:429]** Local LAN IP addresses and NFS export names are logged via `Log.i` (pre-existing diagnostic logging pattern, no passwords/secrets are logged; `proguard-rules.pro` does not strip `Log.i`). — *Context: Acceptable for LAN troubleshooting; consider gating verbose mount URL logs behind `BuildConfig.DEBUG` in a future hardening pass if desired.*

## Checklist Coverage
- **Credentials and Secrets:** Clean — no hardcoded secrets, tokens, or credentials.
- **Data Storage:** Clean — `android:allowBackup="false"` (`AndroidManifest.xml:167`); only non-sensitive UI/permission booleans/ints stored in SharedPreferences.
- **Network Security:** Clean — `network_security_config.xml` disables cleartext globally except `localhost`/`127.0.0.1` and trusts only system CAs; `ACCESS_LOCAL_NETWORK` gated on all LAN entry points.
- **Android Component Security:** Clean — `OnboardingAppearanceActivity` is `android:exported="false"` (`AndroidManifest.xml:206-208`).
- **Permissions:** Clean — `ACCESS_LOCAL_NETWORK` justified by FR-01–FR-08 and requested contextually.
- **Input Validation and Injection:** Clean — `LibNfsClient.encodeNfsExportPath()` encodes `?`, `&`, `#`, `%`, `+`, and spaces in NFS export paths, preventing libnfs URL parameter injection.
- **Cryptography:** Clean — no cryptographic code modified.
- **Logging and Diagnostics:** Clean (1 Informational note on pre-existing LAN IP/export `Log.i` diagnostics; zero credentials logged).
- **Session and Authentication:** Clean — Windows anonymous NFS fallback (`uid=-2, gid=-2`) is strictly limited to shares with blank username.

## Verdict
**Clean — no blocking findings** (0 Critical, 0 High, 0 Medium, 0 Low; 1 Informational).

## Next Step
Pipeline: Run `/verify` to confirm the implementation satisfies all requirements and success criteria in `.plans/spec.md`.
