# Task List: TV Connection Stability, Standby Reliability & Cold-Launch Fallback

## Setup
- [x] [T001] [P] Verify no restricted battery permissions are added to manifests (use permission-free `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` / `ACTION_APPLICATION_DETAILS_SETTINGS` instead)
- [x] [T002] Add new English string resources to `app/src/main/res/values/strings.xml` for cold-launch TV fallback toast, `Retry` / `Return to Main Menu` buttons, and the TV battery / Sony Bravia Energy Saver guidance dialog & Settings row

## Foundation
- [x] [T003] [P] Upgrade `PairingDiscovery.resolveDeviceIp()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingDiscovery.kt` to check `LocalNetworkPermissionManager.hasPermission`, send 3 staggered `UFM_RESOLVE:<deviceId>` UDP probes to subnet broadcast and `255.255.255.255`, and return the fresh IP — foundational for rediscovery, cold launch, and reconnect
- [x] [T004] [P] Add `PairingManager.pingOrRediscoverDevice(device, timeoutMs = 2000L)` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingManager.kt` to ping `lastIp`, fall back to `resolveDeviceIp`, update `lastIp` via `addOrUpdateDevice`, and re-ping once — foundational for cold-launch reachability and auto-reconnect
- [x] [T005] Extend `TvBackgroundServerPreferenceManager.kt` with `isBatteryPromptDismissed` / `setBatteryPromptDismissed` (`tv_battery_prompt_dismissed`) and register the preference in `SettingsBackupManager.kt` (`getAvailableBackupItems()` and `parseBackupContent()`)

## Feature Implementation

### TV Server & Android 14 Standby Resilience
- [x] [T006] [P] Refactor `PairingServer.startUdpListener()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingServer.kt` with a supervised retry loop + `MulticastLock` re-acquisition on transient socket errors, add `ensureUdpListenerRunning()` and `isServerAlive()`, and verify `LocalNetworkPermissionManager` never blocks TV server startup
- [x] [T007] [P] Add `ConnectivityManager.NetworkCallback` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TvServerForegroundService.kt` to revive `PairingServer` and its UDP listener when Wi-Fi/Ethernet reconnects after standby, and harden `isRunning` state around `ServiceCompat.startForeground` on API 34+

### Mobile-Side Rediscovery & Paired TVs Status
- [x] [T008] Add automatic IP rediscovery fallback on `ConnectException` / `SocketTimeoutException` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TvShareClient.kt` (resolving fresh IP by device ID, updating `PairedDevice`, and retrying once)
- [x] [T009] Update `StorageBrowserActivity.onResume()` (`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`) to use `pingOrRediscoverDevice()` for non-manually-disconnected paired TVs
- [x] [T010] Update `DevicePairingActivity.kt` (`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/DevicePairingActivity.kt`) to call `refreshList()` in `onResume()` and probe all non-manually-disconnected devices (connected and disconnected) using `pingOrRediscoverDevice()`

### Cold-Launch Unreachable TV Fallback (2s Timeout)
- [x] [T011] [P] Fix `TabSessionManager.validateAndPrune()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabSessionManager.kt` to recognize `PairingManager` TV shares, and add an async helper to prune unreachable TV tabs within a 2s budget on cold launch
- [x] [T012] [P] Add `LastLocationManager.resolveStartIntentAsync(context, onResolved)` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/LastLocationManager.kt` with a 2s `pingOrRediscoverDevice` reachability check for TV shares, fix `TYPE_TABBED_BROWSER` single-tab collapse to pass `EXTRA_PAIRED_DEVICE_ID`, and validate `TYPE_TWIN_WINDOW` Pane 2 TV reachability
- [x] [T013] Update `MainActivity.kt` and `WelcomeActivity.kt` to call `LastLocationManager.resolveStartIntentAsync` when `startScreenId == ID_LAST_OPENED` so the 2s check runs off the main thread before launching
- [x] [T014] Update `TwinWindowActivity.kt` (`onCreate`) to verify Pane 2 TV reachability (or consume the preflight extra), reset only an unreachable TV Pane 2 to `defaultPane2` local storage with a snackbar (keeping Pane 1 intact), and wire `NetworkBrowserFragment.onExitToMainMenu`

### Recoverable `Connection Failed` Empty State (All Browsers)
- [x] [T015] Add `btnRetryConnection` and `btnReturnMainMenu` inside `layoutEmpty` across `activity_network_browser.xml`, `activity_network_browser_tv.xml`, `fragment_network_browser.xml`, `fragment_network_browser_tv.xml`, and `fragment_network_browser_compact.xml` (adding `txtEmptyState` to compact as well), following mobile frosted pill and TV `selector_tv_button_yellow` / `selector_tv_button` focus standards
- [x] [T016] Wire `btnRetryConnection` (with TV IP rediscovery for `ShareType.TV`) and `btnReturnMainMenu` in `NetworkBrowserActivity.kt` for all connection errors (`isConnectionError` / network / TV failures)
- [x] [T017] Update `NetworkBrowserFragment.kt` to display `layoutEmpty` + `btnRetryConnection` + `btnReturnMainMenu` on all connection errors, add `onExitToMainMenu: (() -> Unit)?` callback (no Activity casts), and wire `TabbedBrowserActivity.kt` to `exitToMainMenuAndFinish()`

### Android TV Battery / Energy-Saver Exemption & Guidance
- [x] [T018] Create `app/src/main/res/layout/dialog_tv_battery_guidance_tv.xml` (`UFMStandard` TV glass dialog with `bg_dialog_glass`, `selector_tv_button_yellow`, `selector_tv_button`, `tv_button_text_selector`, and D-pad focus)
- [x] [T019] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/util/TvBatteryOptimizationHelper.kt` to check `PowerManager.isIgnoringBatteryOptimizations`, show the `UFMStandard` guidance dialog (with Sony Bravia / Android 14 Energy Saver tips and "Don't ask again"), and launch `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` with fallback to `ACTION_APPLICATION_DETAILS_SETTINGS` (no manifest permission required)
- [x] [T020] Trigger `TvBatteryOptimizationHelper` one-time prompt on TV in `StorageBrowserActivity.onResume()` / `TvPairingActivity` when eligible, and add a TV Settings row in `SettingsActivity.kt` (plus `activity_settings_tv.xml` if needed) to reopen the guidance dialog anytime

## Polish & Testing
- [x] [T021] Verify no matching resource overrides exist or are missed across `app/src/*/res/` (especially `app/src/foss/res/`) for all modified layouts and strings
- [x] [T022] Write JUnit unit tests for `TabSessionManager.validateAndPrune` (TV share preservation), `LastLocationManager` 2s unreachable TV fallback, and `PairingManager.pingOrRediscoverDevice` IP update; verify tests fail on the defect before passing against the fix
- [x] [T023] Run `./gradlew testDebugUnitTest` and verify all unit tests pass
- [x] [T024] Run `./gradlew assembleMobileGoogleDebug` (and verify build succeeds cleanly)
- [x] [T025] Run `./gradlew assembleTvGoogleDebug` (and verify build succeeds cleanly)
- [x] [T026] Run `./gradlew assembleMobileFossDebug` (and verify build succeeds cleanly)
- [x] [T027] Run `python -u translate_strings.py verify` to sync translations
