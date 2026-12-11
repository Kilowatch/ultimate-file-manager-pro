# Implementation Plan: Android TV UFM Built-in Elevated Access (Direct Local ADB Without PIN)

## Goals
Deliver all success criteria from [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. On Android TV and Fire TV (including pre-Android 11 devices), activating **UFM Built-in Elevated Access** connects directly to local ADB on `127.0.0.1:5555` (no Wireless Debugging PIN screen, no 6-digit code, no notification permission prompt).
2. Triggering the TV's native **"Allow USB/Network debugging?"** RSA prompt immediately bootstraps the persistent `UfmShellDaemon` once approved and closes the transient ADB socket (matching Porter/Shizuku behavior across app restarts until reboot).
3. All TV labels, status text, hero copy, setup guide steps, and card buttons use TV-accurate ADB / Developer Options wording (2 buttons: primary action + Open Developer Options, plus the Allow App Access toggle), while Mobile Wireless Debugging remains 100% unchanged.
4. Interactive TV connection displays inline awaiting-approval feedback with a 45-second timeout and immediate Cancel / Back-button cancellation; background auto-reconnects stay fast (5 seconds).
5. Full Android TV D-pad focus, unfocused selected/checked, and unfocused frosted-glass readability compliance (respecting Colorblind Palette) across all store flavours (Google Play, Amazon / Fire TV, FOSS / F-Droid).

---

## Architecture Overview

```mermaid
flowchart TD
    A["TV User clicks Connect on UFM Built-in"] --> B["ElevatedAccessActivity.startTvDirectLocalAdb()"]
    B --> C["LocalElevatedAdbManager.connectTvDirect(ctx)"]
    C --> D["Set pairingActive = true (UI shows inline Waiting for TV approval + Cancel)"]
    D --> E{"Existing UfmShellDaemon alive?"}
    E -- Yes --> I["Mark paired & enabled -> CONNECTED"]
    E -- No --> F["Connect AdbConnection to 127.0.0.1:5555 (45s timeout, cancellable)"]
    F --> G{"TV RSA prompt approved?"}
    G -- "Approved" --> H["Bootstrap UfmShellDaemon & close ADB socket"]
    H --> I
    G -- "Denied / ADB Off / Timeout / Cancelled" --> J["Close socket, pairingActive = false, do NOT mark paired -> Show TV error toast"]
```

### Key Architectural Decisions
1. **Form-factor-aware support gate:** Update `LocalElevatedAdbManager.isSupported(context: Context)` from `Build.VERSION.SDK_INT >= Build.VERSION_CODES.R` to `Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || DeviceUtils.isTvDevice(context)`. This unlocks UFM Built-in on pre-Android 11 Android TV / Fire TV while keeping Mobile gated to Android 11+.
2. **Direct loopback TCP ADB on TV (`127.0.0.1:5555`):** `io.github.muntashirakon.adb.AdbConnection` (already used by `AdbManager` for TV port-5555 connections) auto-negotiates classic RSA `A_AUTH` on port 5555. On TV, `LocalElevatedAdbManager` skips Wireless Debugging mDNS (`_adb-tls-connect._tcp`) and ephemeral port scanning and connects directly to `127.0.0.1:5555`.
3. **Reuse existing `ServiceState.SEARCHING_PAIRING` for inline connecting state:** Keeping `ElevatedAccessResolver` pure and form-factor-agnostic means `LocalAdbState.SEARCHING_PAIRING` maps cleanly to `ServiceState.SEARCHING_PAIRING` on both platforms. On TV, `ElevatedAccessRenderer` and `ElevatedAccessActivity` render it with TV copy (*"Waiting for TV approval…"* + **Cancel** button).
4. **Add new `elevated_ufm_tv_*` string keys (never modify existing mobile keys):** Preserves all existing Mobile translations untouched while adding dedicated TV string resources verified with `python -u translate_strings.py verify`.
5. **No new Activity or dependencies:** All UI changes live inside the existing single `ElevatedAccessActivity` + `activity_elevated_access_tv.xml` + `item_elevated_manager_tv.xml` pair.

---

## Files to Create
None. All changes integrate cleanly into the existing Elevated Access and Local ADB modules.

---

## Files to Modify

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalElevatedAdbManager.kt` — TV Direct Local ADB Support
- **What:** Enable pre-Android 11 support on TV, add direct `127.0.0.1:5555` TV connection with 45s interactive timeout, and route TV `ensureConnected()` directly to port 5555.
- **Key details:**
  - Add constants:
    - `private const val TV_LOCAL_ADB_HOST = "127.0.0.1"`
    - `private const val TV_LOCAL_ADB_PORT = 5555`
    - `private const val TV_INTERACTIVE_CONNECT_TIMEOUT_MS = 45_000L`
  - Change `isSupported(context: Context): Boolean`:
    ```kotlin
    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || DeviceUtils.isTvDevice(context)
    ```
  - Update internal callers (`isPaired`, `refreshState`, `tryReconnectExistingDaemon`, `ensureConnected`, `ensureConnectedBlocking`) to pass `context` to `isSupported(context)`.
  - Parameterize `tryConnectAdbEndpoint(context, host, port, timeoutMs = CONNECT_TIMEOUT_MS)` and `connectAndBootstrapDaemon(context, host, port, expectedEpoch, timeoutMs = CONNECT_TIMEOUT_MS)` so interactive TV connect uses `45_000L` while background reconnects keep `5_000L`.
  - In `ensureConnected(context)`: when `DeviceUtils.isTvDevice(context)` is true, after `tryReconnectExistingDaemon(context)`, attempt `connectAndBootstrapDaemon(context, TV_LOCAL_ADB_HOST, TV_LOCAL_ADB_PORT, startEpoch, CONNECT_TIMEOUT_MS)` directly and return without running `_adb-tls-connect._tcp` NSD/mDNS or localhost ephemeral port probing.
  - Add `suspend fun connectTvDirect(context: Context): Boolean`:
    - Runs on `Dispatchers.IO`, serialized with `connectMutex` and guarded against overlapping interactive attempts.
    - Sets `pairingActive = true` and calls `refreshState(context)` before attempting connection.
    - Checks `tryReconnectExistingDaemon(context)` first; if not already alive, calls `connectAndBootstrapDaemon(context, TV_LOCAL_ADB_HOST, TV_LOCAL_ADB_PORT, startEpoch, TV_INTERACTIVE_CONNECT_TIMEOUT_MS)`.
    - On success: saves `KEY_LAST_CONNECT_HOST = "127.0.0.1"`, `KEY_LAST_CONNECT_PORT = 5555`, calls `markPaired(context)`, sets `_state.value = LocalAdbState.CONNECTED`, returns `true`.
    - In `finally`: resets `pairingActive = false` and calls `refreshState(context)` (never calls `markPaired` on failure or cancellation).
  - Security: `TV_LOCAL_ADB_HOST` is hardcoded `"127.0.0.1"` and still passes through `LocalAdbIpFilter.isLocalDeviceAddress` inside `tryConnectAdbEndpoint` (NFR-01).

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessProbe.kt` — Pass Context to `isSupported`
- **What:** Update `SystemElevatedAccessProbe.supportsLocalAdb()` (line 126-127) to call `LocalElevatedAdbManager.isSupported(context)`.

### 3. `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ShizukuShellWrapper.kt` — Pass Context to `isSupported`
- **What:** Update `isLocalAdbReady()` (line 131) to call `LocalElevatedAdbManager.isSupported(ctx)` so pre-Android 11 Android TV / Fire TV devices use UFM Built-in as Priority 1 elevated backend.

### 4. `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessRenderer.kt` — TV Labels & 2-Button Layout
- **What:** Accept `private val isTv: Boolean = false` in constructor and render TV-specific labels, status text, and 2-button actions for `ElevatedManager.UFM_BUILTIN` while keeping Mobile identical.
- **Key details:**
  - `bindIdentity(manager)`: when `manager.isBuiltIn && isTv`, set `title` to `R.string.elevated_ufm_tv_builtin_title` and `description` to `R.string.elevated_ufm_tv_builtin_desc`.
  - `bindStateLine(state)`: when `state.manager.isBuiltIn && isTv`, map:
    - `NOT_PAIRED` → `R.string.elevated_ufm_tv_state_not_connected`
    - `SEARCHING_PAIRING` → `R.string.elevated_ufm_tv_state_connecting`
    - `NOT_RUNNING` → `R.string.elevated_ufm_tv_state_adb_off`
    - `CONNECTED` → `R.string.elevated_ufm_tv_state_connected`
    - `DISABLED` → `R.string.elevated_ufm_state_disabled`
  - `bindButtons(state)`: when `manager.isBuiltIn && isTv`:
    - `NOT_PAIRED` / fallback: `actionButton` = `R.string.elevated_ufm_tv_btn_connect` ("Connect"), `downloadButton` = GONE, `openButton` = `R.string.elevated_ufm_tv_btn_open_dev_options` ("Open Developer Options").
    - `SEARCHING_PAIRING`: `actionButton` = `R.string.cancel` ("Cancel"), `downloadButton` = GONE, `openButton` = GONE.
    - `DISABLED`: `actionButton` = `R.string.elevated_ufm_btn_enable` ("Enable"), `downloadButton` = GONE, `openButton` = `R.string.elevated_ufm_tv_btn_open_dev_options`.
    - `NOT_RUNNING`: `actionButton` = `R.string.elevated_ufm_btn_reconnect` ("Reconnect"), `downloadButton` = GONE, `openButton` = `R.string.elevated_ufm_tv_btn_open_dev_options`.
    - `CONNECTED`: `actionButton` = `R.string.elevated_ufm_btn_disable` ("Disable"), `downloadButton` = GONE, `openButton` = `R.string.elevated_ufm_tv_btn_open_dev_options`.
  - `bindAppAccess(state)`: update `refs.appAccessLayout.isSelected = isAllowed` on TV so the unfocused toggle row visibly highlights its active/checked state (NFR-03).

### 5. `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessActivity.kt` — TV Direct Connect Flow, Hero Copy, Setup Guide & Back Cancellation
- **What:** Replace the `AdbPairingTvActivity` launch on TV with inline direct local ADB connection, update TV hero & setup guide copy, add Back-button cancellation, and preserve D-pad focus.
- **Key details:**
  - Add `private var tvConnectJob: kotlinx.coroutines.Job? = null`.
  - Update `buildManagerCards()` (line 317): call `LocalElevatedAdbManager.isSupported(this)` and pass `isTv = isTv` to `ElevatedAccessRenderer`.
  - Add optional `setupStep1`, `setupStep2`, `setupStep3` (`TextView?`) to `ElevatedAccessScreenRefs` (resolved from `R.id.txtSetupStep1/2/3`, null-safe for mobile layout).
  - Register `onBackPressedDispatcher.addCallback`: if `tvConnectJob?.isActive == true`, cancel `tvConnectJob` and consume Back; otherwise disable callback and finish normally.
  - Cancel `tvConnectJob` in `onDestroy()`.
  - Update `startLocalAdbPairing()` (line 715):
    - When `isTv` is true, call `startTvDirectLocalAdb()` instead of launching `AdbPairingTvActivity`.
    - `startTvDirectLocalAdb()`: guard against overlapping presses (`if (tvConnectJob?.isActive == true) return`), set `ElevatedAccessPreferenceManager.setLocalAdbEnabled(this, true)`, launch `tvConnectJob` calling `LocalElevatedAdbManager.connectTvDirect(applicationContext)`, show TV-accurate Toast on success (`R.string.elevated_ufm_tv_connected_toast`) or failure (`R.string.elevated_ufm_tv_connect_failed_toast`), and call `refresh()`.
  - Update `onManagerAction()` for `SEARCHING_PAIRING` when `isTv`: cancel `tvConnectJob` cleanly and call `refresh()`.
  - Update `reconnectLocalAdb()`: on TV, reuse `startTvDirectLocalAdb()` (or show `elevated_ufm_tv_connected_toast` / `elevated_ufm_tv_connect_failed_toast`) so reconnecting after reboot or when ADB debugging was off gives TV-accurate feedback and allows 45s if Android TV re-prompts for RSA trust.
  - Update `renderHero()` & `renderServiceInfo()`: when `isTv && hero.manager.isBuiltIn`, use TV-specific strings for `heroAppName`, `statusTitle`, `statusDescription`, `enableButton`, `servicePermissionValue`, and update `setupStep1/2/3` to the 3 TV ADB setup steps (restoring `shizuku_step_1/2/3` when hero is a third-party manager).

### 6. `app/src/main/res/layout/activity_elevated_access_tv.xml` — Setup Guide Step IDs & TV Focus Audit
- **What:** Add `android:id="@+id/txtSetupStep1"`, `txtSetupStep2`, `txtSetupStep3` to the 3 setup guide `TextView`s inside `cardSetupGuide` (lines 382–407).
- **Key details:** Verify `btnRecheckStatus`, `btnShizukuEnable`, and `btnBack` comply with NFR-03 (yellow focus highlight + dark text/icons when focused; bright white text on frosted glass when unfocused).

### 7. `app/src/main/res/layout/item_elevated_manager_tv.xml` — Unfocused Selected/Checked Toggle Styling Audit
- **What:** Verify `layoutAppAccess` (`selector_tv_list_item` / selected state) and action buttons (`btnManagerAction`, `btnManagerDownload`, `btnManagerOpen`) comply with NFR-03 (Focused yellow + dark text, Unfocused Checked/Selected accent surface + 2dp border + white text, Unfocused frosted glass + white text). If `selector_tv_list_item` does not include a `state_selected="true"` accent-tinted surface + 2dp border state, use or add a dedicated TV toggle-row selector drawable that respects Colorblind Palette.

### 8. `app/src/main/res/values/strings.xml` — New TV-Only String Resources
- **What:** Add new English string keys (without modifying any existing Mobile keys):
  - `elevated_ufm_tv_builtin_title` — `UFM Built-in (ADB)`
  - `elevated_ufm_tv_builtin_desc` — `Built-in elevated access via local ADB — no third-party app or PIN required`
  - `elevated_ufm_tv_state_not_connected` — `Not Connected`
  - `elevated_ufm_tv_state_connecting` — `Waiting for TV approval…`
  - `elevated_ufm_tv_state_adb_off` — `ADB Debugging Off`
  - `elevated_ufm_tv_state_connected` — `Connected (Local ADB)`
  - `elevated_ufm_tv_desc_connecting` — `Connecting to local ADB on this TV. Approve the "Allow debugging?" prompt if it appears.`
  - `elevated_ufm_tv_desc_adb_off` — `Could not reach local ADB. Enable USB or Network Debugging in Developer Options and reconnect.`
  - `elevated_ufm_tv_btn_connect` — `Connect`
  - `elevated_ufm_tv_btn_open_dev_options` — `Open Developer Options`
  - `elevated_ufm_tv_connected_toast` — `Connected to local ADB`
  - `elevated_ufm_tv_connect_failed_toast` — `Could not connect. Enable USB / Network Debugging in Developer Options and approve the TV prompt.`
  - `elevated_ufm_tv_setup_step_1` — `1. Enable USB / Network Debugging in Developer Options`
  - `elevated_ufm_tv_setup_step_2` — `2. Select Connect on UFM Built-in`
  - `elevated_ufm_tv_setup_step_3` — `3. Approve "Allow debugging?" on your TV`
- **Verification:** Run `python -u translate_strings.py verify` after adding the new keys (no existing English strings modified, so no non-English key deletions required).

### 9. `app/src/test/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessResolverTest.kt` — Unit Tests
- **What:** Add unit tests covering TV / pre-Android 11 `localAdbSupported = true` transitions (`NOT_PAIRED` → `SEARCHING_PAIRING` → `CONNECTED` → `DISABLED` → `NOT_RUNNING`) and ensuring `waitingForPorter` is suppressed when UFM Built-in is connected.

### 10. `CHANGELOG.md` — Batched Entry (No Version Bump)
- **What:** Add a `### Fixed` / `### Changed` entry under the current top version header describing direct PIN-free local ADB activation for UFM Built-in Elevated Access on Android TV & Fire TV (including pre-Android 11 support).

---

## Data Model
No new SharedPreferences files, database tables, or backup entries are added.
- Reuses existing `local_adb_device_state` preferences (`local_adb_paired`, `local_adb_last_connect_host`, `local_adb_last_connect_port`, `local_adb_daemon_port`, `local_adb_daemon_token`) and `ElevatedAccessPreferenceManager.isLocalAdbEnabled(context)`.
- On TV, `local_adb_paired` represents "previously authorized via TV RSA prompt and successfully connected" (only set **after** a real connection succeeds).

---

## Dependencies
None. Uses existing `io.github.muntashirakon:libadb-android` already bundled in the project.

---

## Test Plan
1. **Unit Tests (JVM):**
   - Run `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessResolverTest" --tests "za.kilowatch.ultimatefilemanager.network.LocalAdbDiscoveryFilterTest"`.
2. **Compilation across flavours:**
   - Run `./gradlew assembleGoogleDebug` (and verify `assembleAmazonDebug` / `assembleFossDebug` compile cleanly with zero missing resource or signature issues).
3. **Strings Verification:**
   - Run `python -u translate_strings.py verify`.
4. **Manual Verification on Android TV / Google TV (Android 11–14+):**
   - Open Settings → Elevated Access on TV.
   - Verify UFM Built-in card shows **"UFM Built-in (ADB)"**, **"Not Connected"**, **Connect** + **Open Developer Options** (no "Wireless Debugging" or "Pair" PIN wording), and left-column Setup Guide shows the 3 TV ADB steps.
   - Click **Connect** with ADB Debugging enabled → verify no PIN screen opens, card/hero switches inline to **"Waiting for TV approval…"** with **Cancel**, TV's native **"Allow USB/Network debugging?"** dialog appears, and approving it transitions to **Connected (Local ADB)** with **Disable** + **Open Developer Options** + **Allow App Access** switch.
   - Force-close and reopen UFM → verify UFM Built-in re-attaches automatically without re-prompting.
   - Test with ADB Debugging off and with dismissing/cancelling the TV prompt → verify clean error message, no corrupt connected state, and Back-button cancellation.
   - Verify D-pad focus highlight (yellow + dark text), unfocused checked toggle state, and unfocused button readability on frosted glass.
   - Spot-check Mobile Elevated Access to confirm Wireless Debugging PIN pairing is completely unchanged.

---

## Risks & Mitigations
- **Risk:** Some Android TV builds have USB debugging enabled over USB only, without TCP port 5555 listening until Network Debugging is toggled on.
  - **Mitigation:** Connection fails fast with `ConnectException` (not waiting 45s when port 5555 actively refuses), immediately showing the clear TV error toast guiding the user to enable USB / Network Debugging in Developer Options, plus the direct **Open Developer Options** button on the card.
- **Risk:** Repeated D-pad Enter presses while waiting for the TV authorization dialog could spawn duplicate connections.
  - **Mitigation:** Guard `startTvDirectLocalAdb()` with `if (tvConnectJob?.isActive == true) return` and serialize inside `LocalElevatedAdbManager.connectMutex`.
- **Risk:** Rebuilding views or changing button visibility during `SEARCHING_PAIRING` → `CONNECTED` could lose D-pad focus on TV.
  - **Mitigation:** Cards are rebound in-place (never rebuilt), and `btnManagerAction` stays visible across all states (`Connect` → `Cancel` → `Disable` / `Reconnect`), keeping focus stable on the action button.
- **Risk:** Changing `isSupported()` signature breaks callers.
  - **Mitigation:** All 4 call sites (`LocalElevatedAdbManager`, `ElevatedAccessProbe`, `ElevatedAccessActivity`, `ShizukuShellWrapper`) were audited and are updated together in one pass.
