# Implementation Plan: Android 17 Local Network Access, Windows 11 NFS Compatibility & First-Run Setup Wizard Improvements

## Goals
Satisfy all requirements and success criteria in `.plans/spec.md` and `.plans/clarifications.md`:
1. **Android 17 Local Network Access:** Enforce contextual pre-prompt rationale dialogs, system permission requests, persistent permission-required banners, and automatic recovery on resume across **all** local-network entry points (Network Shares, Add Share, SMB/NFS/DLNA scanning, Network Browser, Web Share, Device Pairing, DLNA Server) with **all dialogs strictly adhering to `UFMStandard`** on Mobile and Android TV.
2. **Windows 11 NFS Server Compatibility:** Restore `v2.1.4-FOSS` discovery, mounting, NFSv3/v4 auto-fallback, and browsing reliability for Windows 11 NFS servers (Windows Services for NFS, WinNFSd, haneWIN NFS Server).
3. **First-Run Setup Wizard Enhancements:** Add a Mobile-only **Step 1: Appearance** screen (System / Light / Dark / AMOLED Black + Material You on Android 12+, skipped on TV) and default **Show hidden files** to **ON** for fresh installs only (preserving existing preferences in Reconfigure Mode).

## Architecture Overview

```mermaid
flowchart TD
    A[Any LAN Entry Point on Android 17+] --> B{Loopback host?}
    B -- Yes --> G[Proceed with LAN Action]
    B -- No --> C{ACCESS_LOCAL_NETWORK granted?}
    C -- Yes --> H[Hide Banner & Proceed]
    C -- No --> D[Show UFMStandard Rationale Dialog]
    D -- Continue --> E[OS RequestPermission / Open App Settings if permanently denied]
    D -- Not Now / Cancel --> F[Show UFMStandard Permission Banner & Never Show 'No hosts found']
    E -- Granted --> H
    E -- Denied --> F
    F -- Return from Settings onResume --> C
```

### Key Architectural Decisions
1. **Centralized Permission + Reusable Banner Pattern:** Keep `LocalNetworkPermissionManager` as the single source of truth for API 37+ checks, rationale dialogs, and permanent-denial detection. Extract a reusable `layout_local_network_banner.xml` / `layout_local_network_banner_tv.xml` included in LAN activities so every screen shares identical `UFMStandard` frosted-glass banner visuals and behavior.
2. **`UFMStandard` Dialog Enforcement:** Every touched or new dialog (`dialog_local_network_rationale*.xml`, `dialog_smb_scan*.xml`, `dialog_nfs_scan*.xml`, `dialog_dlna_scan*.xml`, and NFS error dialogs) uses `@drawable/bg_dialog_glass`, transparent `ColorDrawable(Color.TRANSPARENT)` window background, embedded vertically stacked `MaterialButton`s (Primary over Secondary), and TV D-pad focus selectors (`selector_tv_button_yellow` / `selector_tv_button`).
3. **Subnet Resolution & NFS Compatibility Fixes:**
   - Fix `NetworkInterfaceUtils.getActiveLocalIpv4()` to prioritize `ConnectivityManager`'s active Wi-Fi/Ethernet `LinkProperties` before `NetworkInterface` enumeration, and explicitly exclude cellular/VPN interfaces (`rmnet*`, `ccmni*`, `clat*`, `v4-*`).
   - Fix `LibNfsClient` to apply `stripExportPrefix()` consistently across `listFiles`, `getFileSize`, `mkdir`, `delete`, and `rename`; percent-encode spaces/special characters in `buildNfsUrl()`; add `mountport=1058` fallback (haneWIN/WinNFSd) and anonymous UID/GID `-2` fallback (Windows Services for NFS); and allow Auto-mode NFSv4 fallback when NFSv3 returns `PATH_NOT_FOUND`.
   - Fix `NfsDiscovery.queryExports()` to also fall back to `probeNfsV4Exports()` when `nfsListExports()` returns null/empty.
4. **Wizard Step Insertion (`OnboardingAppearanceActivity`):**
   - Implement as one Activity class (`OnboardingAppearanceActivity`) extending `BaseOnboardingStepActivity` with both `activity_onboarding_appearance.xml` and `activity_onboarding_appearance_tv.xml` (satisfying the one-activity/two-layouts rule), while routing TV straight to `OnboardingViewDensityActivity` (matching the existing TV skip pattern for Left-Handed FAB and Edge Drawer).
   - Mobile wizard becomes 11 steps (Step 1 = Appearance); TV remains 8 steps.

## Files to Create

### `app/src/main/res/layout/layout_local_network_banner.xml` & `app/src/main/res/layout/layout_local_network_banner_tv.xml` — Reusable Local Network Permission Banner
- **What:** Reusable `UFMStandard` frosted-glass warning banner (`cardLocalNetBanner`, `txtBannerMessage`, `btnBannerGrant`) included by LAN activities (`NetworkShareManagerActivity`, `NetworkShareEditActivity`, `PremiumShareActivity`, `PremiumShareTvActivity`, `DevicePairingActivity`, `TvPairingActivity`, `DlnaHostActivity`).
- **Key details:** Matches `@color/mobile_glass_card` / `@color/mobile_glass_stroke` on mobile and `@color/tv_glass_white_10` / `@drawable/selector_tv_button_yellow` on TV. Hidden (`visibility="gone"`) by default.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppearanceActivity.kt` — Wizard Step 1: Appearance
- **What:** Mobile-first First-Run Setup Wizard step allowing new users to select Theme mode (`THEME_SYSTEM`, `THEME_LIGHT`, `THEME_DARK`, `THEME_AMOLED`) and toggle Material You (`MaterialYouPrefs`) on Android 12+.
- **Key details:**
  - Extends `BaseOnboardingStepActivity` (`attachBaseContext`, `enableEdgeToEdge()`, inset listeners inherited).
  - Calls `ThemeHelper.applyTheme(this)` before `super.onCreate(savedInstanceState)`.
  - Uses `activity_onboarding_appearance.xml` (mobile) and `activity_onboarding_appearance_tv.xml` (TV companion).
  - Applies selection live (`ThemeHelper.saveTheme` + `ThemeHelper.applyMode` + `MaterialYouPrefs.setEnabled` + `recreate()` when theme changes, preserving `EXTRA_RECONFIGURE_MODE`).
  - `stepIndex = 1`, `stepTitleRes = R.string.onboarding_appearance_title`.

### `app/src/main/res/layout/activity_onboarding_appearance.xml` & `app/src/main/res/layout/activity_onboarding_appearance_tv.xml` — Appearance Step Layouts
- **What:** Paired mobile and TV layouts following `activity_onboarding_hidden_files.xml` / `_tv.xml` conventions (`@drawable/bg_mobile_gradient`, `includeHeader`, `includeFooter`, live preview card, 4 glass theme option cards, and Android 12+ Material You toggle card).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/network/LocalNetworkAndNfsRegressionTest.kt` — Unit Tests
- **What:** JVM unit tests verifying:
  - `LocalNetworkPermissionManager.isLoopbackAddress()` and permission gating logic.
  - `LibNfsClient.normalizePath()`, `stripExportPrefix()`, and `buildNfsUrl()` with Windows export paths (drive letters, backslashes, spaces, trailing slashes).
  - `NetworkInterfaceUtils` interface filtering (excluding cellular/VPN interfaces).

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalNetworkPermissionManager.kt`
- **What:** Add helper to bind/update the reusable `layout_local_network_banner` (`bindBanner(...)`), refine permanent-denial messaging to mention Android 17's *Nearby devices* permission group, and ensure `showRationaleDialog()` works cleanly with both `ComponentActivity` and `Fragment` callers.

### `app/src/main/res/layout/dialog_local_network_rationale.xml` & `dialog_local_network_rationale_tv.xml`
- **What:** Verify `UFMStandard` compliance (frosted glass container, transparent window, primary-over-secondary buttons, TV D-pad focus) and ensure permanent-denial text guides users to *Settings → Permissions → Nearby devices*.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShareManagerActivity.kt` (+ `activity_network_share_manager.xml`, `activity_network_share_manager_tv.xml`)
- **What:**
  - Include `layout_local_network_banner` / `_tv`.
  - Register `ActivityResultContracts.RequestPermission()`.
  - Auto-show `UFMStandard` rationale dialog on `onCreate()` when `!LocalNetworkPermissionManager.hasPermission(this)` (once per visit); show persistent banner if declined.
  - Re-check permission in `onResume()` to auto-clear the banner when returning from Settings.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShareEditActivity.kt` (+ `activity_network_share_edit.xml`, `activity_network_share_edit_tv.xml`, `dialog_smb_scan_*.xml`, `dialog_nfs_scan_*.xml`, `dialog_dlna_scan_*.xml`)
- **What:**
  - Include `layout_local_network_banner` / `_tv` and refresh in `onResume()`.
  - Register `RequestPermission()` launcher with `pendingLocalNetAction: (() -> Unit)?` so granting permission immediately runs the requested scan/browse/test action.
  - Gate `showScanDialog()` (SMB), `showNfsScanDialog()` (NFS), `showDlnaScanDialog()` (DLNA), `showShareBrowserDialog()`, and `testConnection()` (non-loopback) with `LocalNetworkPermissionManager.checkOrRequest()` so scan dialogs NEVER show `"No hosts/servers found"` when permission is missing.
  - Audit and align all scan dialogs (`dialog_smb_scan_*`, `dialog_nfs_scan_*`, `dialog_dlna_scan_*`) and NFS error dialogs to strictly follow `UFMStandard` (including embedded primary-over-secondary `MaterialButton`s and TV D-pad focus).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/PremiumShareActivity.kt` & `PremiumShareTvActivity.kt` (+ layouts)
- **What:** Gate `WebShareServer.start()` with `LocalNetworkPermissionManager.checkOrRequest()`, add permission-required banner + retry, and auto-start/clear banner on `onResume()` when permission is granted.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/DevicePairingActivity.kt` & `TvPairingActivity.kt` (+ layouts)
- **What:** Gate `PairingDiscovery.discoverDevices()` and `PairingServer.start()` with `LocalNetworkPermissionManager.checkOrRequest()`, add permission-required banner + retry, and auto-resume on `onResume()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaHostActivity.kt` (+ layouts)
- **What:** Gate `UfmDlnaServer` startup with `LocalNetworkPermissionManager.checkOrRequest()`, add permission-required banner + retry, and auto-resume on `onResume()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/DlnaDiscovery.kt` & `PairingDiscovery.kt`
- **What:** Add `LocalNetworkPermissionManager.hasPermission(context)` early-return guard with warning log (matching `SmbDiscovery` and `NfsDiscovery`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` & `NetworkBrowserFragment.kt`
- **What:** Verify `onResume()` re-checks `LocalNetworkPermissionManager.hasPermission()` so returning from Android Settings automatically clears `cardLocalNetBanner` and reloads the share.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkInterfaceUtils.kt`
- **What:** Prioritize `ConnectivityManager.activeNetwork` (`TRANSPORT_WIFI` / `TRANSPORT_ETHERNET`) `LinkProperties` IPv4 address first, and exclude cellular/VPN interfaces (`rmnet*`, `ccmni*`, `clat*`, `v4-*`, `p2p*`, `tun*`, `dummy*`) in the `NetworkInterface` fallback loop.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NfsDiscovery.kt`
- **What:** Fall back to `probeNfsV4Exports(host)` when `nfsListExports(host)` returns null/empty (in addition to timeout/port-111-closed), and normalize Windows export paths cleanly.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LibNfsClient.kt`
- **What:**
  - Use `stripExportPrefix(share, remotePath)` consistently in `listFiles()`, `getFileSize()`, `mkdir()`, `delete()`, and `rename()`.
  - Percent-encode spaces and unsafe path characters in `buildNfsUrl()` while keeping `/` and `:` intact.
  - Add `mountport=1058` fallback (haneWIN / WinNFSd) alongside `mountport=20048` on portmapper failure.
  - Add anonymous Windows Services for NFS (`uid=-2, gid=-2`) fallback when `username` is blank and `uid=0` returns `EACCES`.
  - Allow Auto-mode fallback from NFSv3 to NFSv4 when NFSv3 returns `PATH_NOT_FOUND`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/BaseOnboardingStepActivity.kt`
- **What:**
  - Shift step indices from 1..10 to 1..11 (1 = Appearance [Mobile-only], 2 = View Density, ..., 9 = Hidden Files, 10 = App Lock, 11 = Diagnostics).
  - Update `maxSteps` (`if (isTv) 8 else 11`), `calculateDisplayStepIndex()`, `isLastStep()`, `getNextStepIntent()`, and `getPreviousStepIntent()`.
  - In `skipRemainingAndFinish()`, default `HiddenFilesManager.isShowHiddenFilesEnabled = true` on fresh installs (`!isReconfigureMode`) when skipping before Step 9, while preserving the user's saved value in Reconfigure Mode.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingHiddenFilesActivity.kt` & other `Onboarding*Activity.kt`
- **What:**
  - Shift `stepIndex` by +1 in all 10 existing `Onboarding*Activity` classes (View Density = 2, Font Size = 3, Scrolling Text = 4, Hold Duration = 5, Left-Handed FAB = 6, Edge Drawer = 7, Recycle Bin = 8, Hidden Files = 9, App Lock = 10, Diagnostics = 11).
  - In `OnboardingHiddenFilesActivity`: pre-select `showHidden = true` on fresh installs (`!isReconfigureMode`), and keep `showHidden = HiddenFilesManager.isShowHiddenFilesEnabled` in Reconfigure Mode.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/WelcomeActivity.kt`, `settings/SettingsActivity.kt`, & `AndroidManifest.xml`
- **What:**
  - Register `OnboardingAppearanceActivity` in `AndroidManifest.xml` (`android:exported="false"`).
  - Launch `OnboardingAppearanceActivity` on mobile and `OnboardingViewDensityActivity` on TV from both `WelcomeActivity` (fresh install) and `SettingsActivity` (Reconfigure Mode).

### `app/src/main/res/values/strings.xml` (+ non-English cleanup & `translate_strings.py verify`)
- **What:** Add new strings for Appearance wizard step, Android 17 Nearby Devices settings guidance, and updated Hidden Files default/security explanation. Delete any modified English string keys from `values-*/strings.xml` before running `python -u translate_strings.py verify`.

## Data Model
- No Room database schema changes.
- No new SharedPreferences files (reuses existing `ufm_local_network_prefs`, `ufm_prefs` via `ThemeHelper`, `MaterialYouPrefs`, and `HiddenFilesManager`, all already registered in `SettingsBackupManager`).

## Dependencies
- No new Gradle dependencies required. Uses existing AndroidX Activity Result API, Material 3 Expressive components, `libnfs` JNI bridge, and JUnit 4 for unit tests.

## Test Plan
1. **Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`):**
   - `LocalNetworkPermissionManager.isLoopbackAddress()` (IPv4/IPv6 localhost vs LAN IPs).
   - `LibNfsClient.stripExportPrefix()`, `normalizePath()`, and `buildNfsUrl()` with Windows paths (`/C/My Share`, `C:\Media`, `/export/`).
   - `NetworkInterfaceUtils` interface priority and cellular/VPN exclusion.
2. **Build Verification (`./gradlew assembleMobileGoogleDebug`):**
   - Clean compilation of Mobile Google Debug APK with zero errors.
3. **Manual Verification (Standard Android Device + TV Emulator/Device):**
   - Verify First-Run Setup Wizard starts on Step 1: Appearance (Mobile), applies Light/Dark/AMOLED/System + Material You live, skips Appearance on TV, and defaults Hidden Files to ON on fresh install while preserving existing preference in Reconfigure Mode.
   - Verify all modified/new dialogs (`UFMStandard`: glass background, transparent window, embedded buttons, TV D-pad focus).
   - Verify SMB/NFS/DLNA scanning and Windows 11 NFS connection/browsing.
   - Verify `python -u translate_strings.py verify` passes with zero missing keys.

## Risks & Mitigations
- **Theme `recreate()` in `OnboardingAppearanceActivity` losing Reconfigure Mode or focus:** Save `isReconfigureMode` in `intent` (preserved across `recreate()` automatically) and restore selected theme/Material You state from `ThemeHelper`/`MaterialYouPrefs` in `onCreate()`.
- **Step index off-by-one across 11 onboarding activities:** Centralize step routing and display-index mapping in `BaseOnboardingStepActivity` and verify every `Onboarding*Activity.stepIndex` sequentially from 1 to 11.
- **No physical Android 17 device locally:** Cover API 37 gating branches thoroughly with unit tests and code inspection of every `ActivityResultLauncher` + `onResume()` hook.
- **NFS fallback timeouts slowing Auto mode:** Keep fallback order fast (NFSv3 → portmapper/1058/20048 → NFSv4.2/4.1/4.0) with existing short timeouts and early exits on unreachable hosts.
