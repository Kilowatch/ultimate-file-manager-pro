# Implementation Plan: TV Connection Stability, Standby Reliability & Cold-Launch Fallback

## Goals
Deliver all requirements and success criteria defined in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. **Cold-Launch Unreachable TV Fallback (FR-01, NFR-01):** When mobile launches with "Resume Last Location" (or saved tabs / Twin Window) pointing to a TV share that is unreachable within a **2-second** timeout, fall back cleanly to the Main Menu (or reset only the unreachable TV pane in Twin Window) with an informative toast/snackbar.
2. **Recoverable Browsing Error State (FR-02):** Add **Retry** and **Return to Main Menu** buttons to the `Connection Failed` empty state across all container modes (Standalone, Tabbed, Twin Window) for all connection failures (TV and Network).
3. **TV Background Server & Standby Stability (FR-03):** Fix the post-2.2.8 Android TV 14 (`LEAP-S1`, `BRAVIA 4K AE2`) and Android TV 11 (`NVIDIA SHIELD`) dropout issues by hardening `PairingServer` UDP/HTTP socket resilience, adding `ConnectivityManager.NetworkCallback` recovery in `TvServerForegroundService`, and ensuring `LocalNetworkPermissionManager` never blocks TV server startup.
4. **Android TV Battery / Energy-Saver Exemption & Guidance (FR-04, FR-07):** Add a `UFMStandard` TV dialog (one-time prompt when background server is enabled and battery optimization exemption is missing, with "Don't ask again") plus a Settings action row to reopen it anytime, with Sony Bravia / Android 14 TV tips.
5. **Mobile-Side TV Rediscovery & Paired TVs Status (FR-05, FR-06):** Upgrade `PairingDiscovery.resolveDeviceIp()`, add `PairingManager.pingOrRediscoverDevice()`, wire automatic rediscovery on resume / connection failure / Connect tap across `StorageBrowserActivity`, `DevicePairingActivity`, and `TvShareClient`, and silently update saved `lastIp` by `deviceId`.

---

## Architecture Overview

### 1. Cold-Launch Reachability & Fallback Pipeline
- **Root Cause Found:**
  - `LastLocationManager.isNetworkStorageAvailable()` (`LastLocationManager.kt:531-546`) only checks if `PairingManager.getPairedDevice(pairedDeviceId) != null` (saved config), never live network reachability.
  - `TabSessionManager.validateAndPrune()` (`TabSessionManager.kt:158-165`) never checks `PairingManager` for `ShareType.TV` tabs, causing TV tabs to be pruned; and `LastLocationManager.resolveStartIntent()` (`LastLocationManager.kt:398-403`) collapses single-tab sessions without passing `EXTRA_PAIRED_DEVICE_ID`.
  - `LastLocationManager.resolveStartIntent()` for `TYPE_TWIN_WINDOW` (`LastLocationManager.kt:422-424`) performs no validation, and `TwinWindowActivity.onCreate()` (`TwinWindowActivity.kt:351`) checks only `isShareValid()` (config only) for Pane 2.
- **Design:**
  - Introduce a suspend/async reachability check helper `PairingManager.pingOrRediscoverDevice(device, timeoutMs = 2000L)` (2s total budget: quick HTTPS `pingDevice` + UDP `resolveDeviceIp` fallback if needed).
  - Because `MainActivity.onCreate()` and `WelcomeActivity.navigateToDefaultStartScreen()` run on the UI thread, add an asynchronous `LastLocationManager.resolveStartIntentAsync(context, onResolved)` (running the 2s TV check on `Dispatchers.IO` with `withTimeoutOrNull(2000L)` while showing a brief splash/loading state, or keeping `resolveStartIntent` for non-TV paths) so we never block the main thread or trigger ANRs.
  - If the restored TV is unreachable:
    - **Standalone (`TYPE_NETWORK_BROWSER`):** Reset `LastLocationManager` to `recordStorageBrowser(context)` and launch `StorageBrowserActivity` with `EXTRA_STORAGE_UNAVAILABLE_REDIRECT = true` (showing a clear TV-unreachable snackbar/toast).
    - **Tabbed (`TYPE_TABBED_BROWSER`):** Fix `TabSessionManager.validateAndPrune()` to recognize `PairingManager` TV shares; during cold-launch restore, prune any unreachable TV tab. If no valid tabs remain, fall back to `StorageBrowserActivity` with redirect snackbar; if 1 valid tab remains and it is a TV share, pass `EXTRA_PAIRED_DEVICE_ID` properly.
    - **Twin Window (`TYPE_TWIN_WINDOW`):** Keep Pane 1 intact; if Pane 2 (`TwinWindowPreferenceManager`) is a TV share that is unreachable within 2s, reset only Pane 2 to `defaultPane2` local storage (`setupLocalPane`) and display a toast/snackbar explaining the TV pane was reset.

### 2. Recoverable `Connection Failed` Empty State (All Browsers)
- **Root Cause Found:**
  - `activity_network_browser.xml` and `activity_network_browser_tv.xml` have `layoutEmpty` with `imgEmptyIcon`, `txtEmptyState`, and `cardScopeErrorGuide`, but no action buttons.
  - `fragment_network_browser.xml`, `fragment_network_browser_tv.xml`, and `fragment_network_browser_compact.xml` lack `txtEmptyState` (in compact) and lack `imgEmptyIcon` / action buttons; `NetworkBrowserFragment.loadDirectory()` only shows a snackbar on error instead of `layoutEmpty`, and `btnRefresh` is hidden in Twin Window mode.
- **Design:**
  - Add a button row (`btnRetryConnection`, `btnReturnMainMenu`) inside `layoutEmpty` in all 5 layouts (using `UFMStandard` pill/frosted buttons on mobile and `selector_tv_button_yellow` / `selector_tv_button` with `tv_button_text_selector` on TV).
  - Ensure `fragment_network_browser_compact.xml` also includes `txtEmptyState` and the compact button row so Twin Window vertical split has full recovery UI.
  - In `NetworkBrowserActivity` and `NetworkBrowserFragment`:
    - On connection errors (`isConnectionError` / `TimeoutCancellationException` / IO failures when `currentFiles` is empty or directory load fails), show `layoutEmpty` with the appropriate error text and make `btnRetryConnection` + `btnReturnMainMenu` visible.
    - On `btnRetryConnection`: for TV shares, trigger `pingOrRediscoverDevice` (to pick up any new IP) before calling `loadDirectory()`; for other network/cloud shares, call `loadDirectory()`.
    - On `btnReturnMainMenu`:
      - In `NetworkBrowserActivity`: clear `LastLocationManager` to Main Menu (`recordStorageBrowser`) if `isTaskRoot`, launch `StorageBrowserActivity` (`CLEAR_TOP | SINGLE_TOP`), and `finish()`.
      - In `NetworkBrowserFragment`: invoke a new callback `onExitToMainMenu: (() -> Unit)?` (no Activity casts!). `TabbedBrowserActivity` wires it to `exitToMainMenuAndFinish()`; `TwinWindowActivity` wires it to `showInPaneRootPicker(index)` (or exits Twin Window if requested) while keeping the other pane intact.

### 3. TV Background Server & Android 14 Standby Resilience
- **Root Cause Found:**
  - `PairingServer.startUdpListener()` (`PairingServer.kt:464-544`) runs once in `init` inside `GlobalScope.launch(Dispatchers.IO)` and permanently exits its `while (isListeningUdp)` loop (`isListeningUdp = false` in `finally`) if `socket.receive()` throws during TV standby/Wi-Fi sleep or interface bounce.
  - `TvServerForegroundService` (`TvServerForegroundService.kt`) has no `ConnectivityManager.NetworkCallback` to restart the UDP listener / reacquire `MulticastLock` / verify `PairingServer` is alive when the TV wakes or regains network.
  - `PairingServer` uses `NanoHTTPD.SOCKET_READ_TIMEOUT` (5000ms) with default `ServerSocketFactory` and no `SO_KEEPALIVE` / `SO_REUSEADDR` tuning or server health watchdog.
  - `LocalNetworkPermissionManager.hasPermission()` (added post-2.2.8 in `5b50bb8b`) gates `PairingServer.startSecure()` and `startUdpListener()`; we must verify it always returns `true` on Android TV <= 16 and never silently aborts `TvServerForegroundService` startup.
- **Design:**
  - Refactor `PairingServer.startUdpListener()` with a supervised retry loop (exponential backoff 1s -> 2s -> 5s on transient `SocketException`/`IOException` while `isRunning`, re-acquiring `MulticastLock` cleanly) and add an idempotent `ensureUdpListenerRunning()` method.
  - Add a `ConnectivityManager.NetworkCallback` inside `TvServerForegroundService` (registered in `onCreate()`, unregistered in `onDestroy()`) that calls `UfmApplication.instance.ensurePairingServerRunning()` and `pairingServer.ensureUdpListenerRunning()` whenever `onAvailable` / `onCapabilitiesChanged` fires after standby wake.
  - Add a lightweight `PairingServer.isAlive()` check (`wasStarted && isAlive`) so `ensurePairingServerRunning()` recreates/restarts `PairingServer` if NanoHTTPD's accept thread ever died.
  - Ensure `TvServerForegroundService.onCreate()` sets `isRunning = true` *after* `ServiceCompat.startForeground(...)` succeeds (and resets on failure), and logs `ForegroundServiceStartNotAllowedException` safely on API 31+/34+.

### 4. Android TV Battery / Energy-Saver Exemption & Guidance (`UFMStandard`)
- **Design:**
  - Add `<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />` to `app/src/main/AndroidManifest.xml` (or `app/src/tv/AndroidManifest.xml` — verify Play Console policy: since it's only used on TV when the user enables/uses the TV background server, declaring it in `app/src/tv/AndroidManifest.xml` or checking `PowerManager.isIgnoringBatteryOptimizations` first).
  - Extend `TvBackgroundServerPreferenceManager.kt` with `isBatteryPromptDismissed(context)` / `setBatteryPromptDismissed(context, Boolean)` (and register the new key in `SettingsBackupManager.kt`).
  - Create a reusable helper `TvBatteryOptimizationHelper.kt` and a `UFMStandard` TV dialog layout `dialog_tv_battery_guidance_tv.xml` (`bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window, `selector_tv_button_yellow` / `selector_tv_button`, `tv_button_text_selector`, D-pad focusable):
    - Explains why Android TV 14 / Sony Bravia Energy Saver & battery optimization can drop background transfers.
    - **Primary button:** "Disable Battery Optimization" -> launches `Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (falling back to `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` or `ACTION_APPLICATION_DETAILS_SETTINGS` if the TV OEM strips the direct intent).
    - **Secondary button:** "Don't Ask Again" -> persists `setBatteryPromptDismissed(true)` and closes.
    - **Close button:** "Later".
  - Trigger automatically (one-time) on TV `StorageBrowserActivity.onResume()` / `TvPairingActivity` when `TvBackgroundServerPreferenceManager.isEnabled` && `PairingManager.hasPairedDevices()` && `!isIgnoringBatteryOptimizations` && `!isBatteryPromptDismissed`, and add a Settings card/row under TV Settings in `SettingsActivity` to reopen the guidance dialog anytime.

### 5. Mobile-Side TV Rediscovery & Paired TVs Status
- **Design:**
  - **`PairingDiscovery.resolveDeviceIp()` (`PairingDiscovery.kt:123-173`):**
    - Add `LocalNetworkPermissionManager.hasPermission(context)` guard.
    - Send up to 3 staggered `UFM_RESOLVE:<deviceId>` UDP probes (at 0ms, 400ms, 900ms) to both `getBroadcastAddress(context)` and `255.255.255.255` within the `timeoutMs` budget so single-packet drops during TV wake-up don't fail.
  - **`PairingManager.pingOrRediscoverDevice(device, timeoutMs = 2000L)` (`PairingManager.kt`):**
    - Try `pingDevice(device)` with short connect/read timeout (e.g., 1000ms).
    - If it fails, call `PairingDiscovery.resolveDeviceIp(context, device.deviceId, timeoutMs = 1500)`.
    - If a new IP is found, update `device.lastIp = newIp` via `addOrUpdateDevice(device)` and re-ping once. Return `Pair(isOnline, updatedDevice)`.
  - **`StorageBrowserActivity.onResume()` (`StorageBrowserActivity.kt:1532-1567`):**
    - Replace `pingDevice(device)` with `pingOrRediscoverDevice(device)` for non-manually-disconnected devices so TVs that woke up or changed IP are automatically rediscovered and shown on the Main Menu.
  - **`DevicePairingActivity` (`DevicePairingActivity.kt`):**
    - Call `refreshList()` in `onResume()`.
    - In `refreshList()`, probe **all** non-manually-disconnected paired devices (both `isConnected == true` and `isConnected == false`) using `pingOrRediscoverDevice(device)` so `VML Bravia 7` / `LEAP-S1` automatically flip from red (`Connect`) to green (`Disconnect`) when they come online or change IP.
  - **`TvShareClient` (`TvShareClient.kt`):**
    - On `ConnectException` / `SocketTimeoutException`, look up `PairedDevice` by ID/host, attempt `PairingDiscovery.resolveDeviceIp()` once, update `share.host` / `PairedDevice.lastIp` if changed, and retry the request once.

---

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/TvBatteryOptimizationHelper.kt` — TV Battery & OEM Guidance Helper
- **What:** Checks `PowerManager.isIgnoringBatteryOptimizations`, builds and shows the `UFMStandard` TV battery/Bravia Energy Saver guidance dialog, and launches the appropriate Android settings intent with safe fallbacks.
- **Key details:** `shouldShowPrompt(context)`, `showGuidanceDialog(activity, fromSettings: Boolean)`, `openBatterySettings(context)`.

### `app/src/main/res/layout/dialog_tv_battery_guidance_tv.xml` — TV Battery & Bravia Guidance Dialog Layout
- **What:** `UFMStandard` TV glass dialog (`650dp` width, `@drawable/bg_dialog_glass`, `28dp` padding) with title, explanation + Sony Bravia / Android 14 Energy Saver tips, and D-pad focusable `MaterialButton`s (`selector_tv_button_yellow`, `selector_tv_button`, `tv_button_text_selector`).

---

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/LastLocationManager.kt`
- **What:** Add `resolveStartIntentAsync(context, onResult)` with a **2-second** TV reachability check (`pingOrRediscoverDevice`); fix `TYPE_TABBED_BROWSER` single-tab collapse to pass `EXTRA_PAIRED_DEVICE_ID` for TV shares; validate `TYPE_TWIN_WINDOW` Pane 2 TV reachability.
- **Key details:** Lines 305–470, 531–546.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/MainActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/WelcomeActivity.kt`
- **What:** Use `LastLocationManager.resolveStartIntentAsync` when `startScreenId == ID_LAST_OPENED` so the 2s TV reachability check runs off the main thread before launching the destination.
- **Key details:** `MainActivity.kt:38-66`, `WelcomeActivity.kt:542`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabSessionManager.kt`
- **What:** Update `validateAndPrune()` (`lines 158-165`) to also check `PairingManager.getInstance(context).getPairedDevice(tab.shareId) != null` so valid TV tabs are not pruned, and add an async `pruneUnreachableTvTabs(context)` helper for cold launch.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- **What:** In `onCreate()` (`lines 343-358`), if Pane 2 is a TV share, verify live reachability within 2s (off main thread or via intent extra from `LastLocationManager`) and reset only Pane 2 to `defaultPane2` local storage with a snackbar if unreachable; wire `NetworkBrowserFragment.onExitToMainMenu` in `setupNetworkPane()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`
- **What:** Wire `NetworkBrowserFragment.onExitToMainMenu` (`lines 2896-2905`) to `exitToMainMenuAndFinish()` (`lines 2748-2758`).

### `app/src/main/res/layout/activity_network_browser.xml`, `activity_network_browser_tv.xml`, `fragment_network_browser.xml`, `fragment_network_browser_tv.xml`, `fragment_network_browser_compact.xml`
- **What:** Add `btnRetryConnection` and `btnReturnMainMenu` inside `layoutEmpty` (and add `txtEmptyState` to `fragment_network_browser_compact.xml`), following mobile frosted pill and TV `selector_tv_button_yellow` / `selector_tv_button` focus standards.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` & `NetworkBrowserFragment.kt`
- **What:** Show `layoutEmpty` + `btnRetryConnection` + `btnReturnMainMenu` on all connection errors (`isConnectionError` / network/TV failures); add `onExitToMainMenu` callback on `NetworkBrowserFragment`; trigger TV IP rediscovery on Retry for `ShareType.TV`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingServer.kt`
- **What:** Make `startUdpListener()` resilient with supervised retries and `MulticastLock` re-acquisition on transient socket errors; add `ensureUdpListenerRunning()` and `isServerAlive()`; verify `LocalNetworkPermissionManager` does not block TV server startup.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TvServerForegroundService.kt`
- **What:** Register `ConnectivityManager.NetworkCallback` to revive `PairingServer` and its UDP listener when Wi-Fi/Ethernet reconnects after standby; harden `isRunning` state around `ServiceCompat.startForeground` on API 34+.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingDiscovery.kt`, `PairingManager.kt`, `TvShareClient.kt`
- **What:** Multi-probe UDP `resolveDeviceIp()` with permission check; `pingOrRediscoverDevice()` helper; automatic IP-rediscovery fallback in `TvShareClient` on connection failure.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/DevicePairingActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`
- **What:** Call `refreshList()` in `DevicePairingActivity.onResume()` and probe all non-manually-disconnected devices with `pingOrRediscoverDevice()`; use `pingOrRediscoverDevice()` in `StorageBrowserActivity.onResume()`; trigger `TvBatteryOptimizationHelper.showGuidanceDialog` once on TV when eligible.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/TvBackgroundServerPreferenceManager.kt`, `SettingsActivity.kt`, `SettingsBackupManager.kt`, `app/src/tv/AndroidManifest.xml`, `app/src/main/res/values/strings.xml`
- **What:** Add `battery_prompt_dismissed` pref + backup registration; add TV Settings row to open battery/Bravia guidance; add `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` to `app/src/tv/AndroidManifest.xml`; add translatable strings (and clean up any modified keys across `values-*/strings.xml`).

---

## Data Model
- **`TvBackgroundServerPreferenceManager` (`ufm_tv_server_prefs`):**
  - New boolean key `tv_battery_prompt_dismissed` (default `false`).
  - Registered in `SettingsBackupManager.kt` (`getAvailableBackupItems()` and `parseBackupContent()`).
- **`PairedDevice` (`PairingManager`):**
  - Existing `lastIp` field updated in-place via `addOrUpdateDevice()` when `PairingDiscovery.resolveDeviceIp()` discovers a new IP for an existing `deviceId`.

---

## Dependencies
- No new third-party dependencies required. Uses standard Android `PowerManager`, `ConnectivityManager.NetworkCallback`, `Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, and existing `NanoHTTPD` / `DatagramSocket` / Kotlin Coroutines.

---

## Test Plan
- **Unit Tests (JUnit):**
  - `LastLocationManager` & `TabSessionManager`: verify `validateAndPrune` preserves valid TV shares, cold-launch unreachable TV (2s timeout) falls back to `StorageBrowserActivity` with `EXTRA_STORAGE_UNAVAILABLE_REDIRECT`, single-tab TV collapse passes `EXTRA_PAIRED_DEVICE_ID`, and Twin Window resets only unreachable Pane 2.
  - `PairingManager`: verify `pingOrRediscoverDevice` updates `lastIp` when `resolveDeviceIp` returns a new IP for the same `deviceId`.
- **Build & Lint:**
  - Run `./gradlew testDebugUnitTest` and `./gradlew assembleGoogleDebug assembleFossDebug` (and TV variant if configured).
  - Run `python -u translate_strings.py verify` for string resources.
- **Manual On-Device Verification (Target Matrix: `NVIDIA SHIELD` Android TV 11, `LEAP-S1` Android TV 14, `Sony BRAVIA 4K AE2` Android TV 14 + Mobile):**
  - Force-close mobile while on an offline TV share -> reopen app -> verify fallback to Main Menu within ~2s with toast/snackbar.
  - Disconnect TV while browsing in Standalone, Tabbed, and Twin Window -> verify **Retry** and **Return to Main Menu** buttons work.
  - Put TV into standby and wake / renew IP -> verify mobile `StorageBrowserActivity` and `DevicePairingActivity` auto-rediscover and flip status to green (`Disconnect`).
  - Verify Android TV battery/Bravia guidance dialog D-pad focus (`selector_tv_button_yellow` / `selector_tv_button`), "Don't ask again", and Settings row.

---

## Risks & Mitigations
- **Sony Bravia / OEM Standby Kills Process Despite `connectedDevice` FGS:** Android apps cannot override proprietary TV firmware Energy Saver modes in code → Mitigated by `ConnectivityManager.NetworkCallback` recovery on wake + `UFMStandard` TV battery/Bravia guidance dialog & Settings row.
- **Play Console Policy on `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`:** Declaring this permission in the mobile manifest can trigger Play Console review flags → Mitigated by declaring it in `app/src/tv/AndroidManifest.xml` (or using `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` fallback if needed) so mobile APKs are unaffected.
- **Cold-Launch 2s Timeout Blocking UI Thread:** Blocking `onCreate()` for 2s on the main thread causes ANRs → Mitigated by running `resolveStartIntentAsync` on `Dispatchers.IO` with `withTimeoutOrNull(2000L)`.
