# Task List: Android TV UFM Built-in Elevated Access (Direct Local ADB Without PIN)

## Setup
- [x] [T001] Add TV-specific UFM Built-in string resources (`elevated_ufm_tv_*`) to `app/src/main/res/values/strings.xml` without modifying any existing Mobile string keys — Done when all 15 TV title, description, state, button, toast, and setup-guide strings are defined cleanly.

## Foundation
- [x] [T002] [P] Update `LocalElevatedAdbManager.kt` to support Android TV / Fire TV below Android 11 (`isSupported(context)`), route TV `ensureConnected(context)` directly to `127.0.0.1:5555` (5s timeout, skipping Wireless Debugging mDNS/port scans), and add `connectTvDirect(context)` with a 45-second cancellable interactive timeout that triggers Android TV's native RSA prompt, bootstraps `UfmShellDaemon`, and only calls `markPaired(context)` on success — Blocking for all UI and shell callers.
- [x] [T003] [P] Update `ElevatedAccessProbe.kt` (`SystemElevatedAccessProbe.supportsLocalAdb()`) and `ShizukuShellWrapper.kt` (`isLocalAdbReady()`) to pass `context` to `LocalElevatedAdbManager.isSupported(context)` — Required for compilation and pre-Android 11 TV elevated backend resolution.

## Feature Implementation
- [x] [T004] Add setup-step IDs (`txtSetupStep1`, `txtSetupStep2`, `txtSetupStep3`) to `app/src/main/res/layout/activity_elevated_access_tv.xml` and audit TV focus/unfocused button & toggle readability in `activity_elevated_access_tv.xml` and `item_elevated_manager_tv.xml` (ensuring yellow focus highlight + dark text/icons, unfocused selected/checked accent state with 2dp border on `layoutAppAccess`, and bright white text on frosted glass when unfocused, respecting Colorblind Palette).
- [x] [T005] Check all flavour resource source sets (`app/src/*/res/`, especially `app/src/foss/res/`) for any overrides of `activity_elevated_access_tv.xml`, `item_elevated_manager_tv.xml`, or elevated strings and verify consistency across Google, Amazon, and FOSS flavours.
- [x] [T006] [P] Update `ElevatedAccessRenderer.kt` to accept `isTv: Boolean`, render TV-specific title/description/state strings for `ElevatedManager.UFM_BUILTIN`, render the 2-button TV layout (**Connect / Cancel / Enable / Reconnect / Disable** + **Open Developer Options**, hiding **Forget / Re-pair**), and sync `refs.appAccessLayout.isSelected` for unfocused checked state on TV.
- [x] [T007] [P] Update `ElevatedAccessActivity.kt` to pass `this` to `LocalElevatedAdbManager.isSupported(this)` and `isTv` to `ElevatedAccessRenderer`, replace the `AdbPairingTvActivity` launch on TV with inline `startTvDirectLocalAdb()` (guarded against overlapping clicks, cancellable via **Cancel** button and Back key via `onBackPressedDispatcher`), update TV hero/service-info/setup-guide text for `UFM_BUILTIN`, and use TV-accurate toasts on connect/reconnect.

## Polish & Testing
- [x] [T008] Update `app/src/test/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessResolverTest.kt` to add unit tests covering TV / pre-Android 11 `localAdbSupported = true` state transitions (`NOT_PAIRED` → `SEARCHING_PAIRING` → `CONNECTED` → `DISABLED` → `NOT_RUNNING`) and `waitingForPorter` suppression when UFM Built-in is connected.
- [x] [T009] Run unit tests (`./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessResolverTest" --tests "za.kilowatch.ultimatefilemanager.network.LocalAdbDiscoveryFilterTest"`) and verify all tests pass.
- [ ] [T010] Build debug APKs one variant at a time (`./gradlew assembleGoogleDebug`, then `./gradlew assembleAmazonDebug`, then `./gradlew assembleFossDebug`) and verify zero compilation or resource errors across all store flavours.
- [ ] [T011] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump) documenting direct PIN-free local ADB activation for UFM Built-in Elevated Access on Android TV & Fire TV.
- [ ] [T012] Run `python -u translate_strings.py verify` to sync translations.
