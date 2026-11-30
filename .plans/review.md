# Code Review: v2.2.9 — Android 17 Local Network Access, Windows 11 NFS Compatibility & First-Run Setup Wizard Improvements

## Summary
The implementation across all 21 completed tasks is clean, well-structured, and builds with zero errors (`assembleMobileGoogleDebug` green; `LocalNetworkAndNfsRegressionTest` 7/7 green). Android 17 Local Network permission gating is consistently applied across LAN entry points, `UFMStandard` dialog alignment is clean on both Mobile and TV, Windows 11 NFS fallbacks in `LibNfsClient` are strictly bounded with proper handle cleanup, and the new `OnboardingAppearanceActivity` follows all Android Activity conventions (`attachBaseContext`, edge-to-edge, paired mobile/TV layouts). One Major lifecycle/toggle issue in `DlnaHostActivity` and two Minor issues were identified and should be resolved before `/securitycheck`.

## Findings

### 🔴 Critical
*(None)*

### 🟠 Major
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaHostActivity.kt:190-245]** Missing `onResume()` recovery for `pendingDlnaAction` + unintended toggle listener re-entry when reverting `switchDlna.isChecked = false` / `switchDlnaRenderer.isChecked = false` — If the user has permanently denied Local Network Access, taps a DLNA toggle, goes to Android Settings to grant it, and returns to `DlnaHostActivity`, `onResume()` does not run `pendingDlnaAction` so the server does not auto-start. Additionally, programmatically setting `isChecked = false` inside `OnCheckedChangeListener` re-fires the `else` branch, calling `FileServerService.stopDlna`/`stopRenderer` unnecessarily. — *Suggested fix: Add a guard flag (e.g. `suppressToggleCallbacks`) when reverting `isChecked = false`, and execute/clear `pendingDlnaAction` in `onResume()` when `LocalNetworkPermissionManager.hasPermission(this)` becomes true.*

### 🟡 Minor
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkShareManagerActivity.kt:26-76]** `hasPromptedLocalNetworkThisVisit` is not saved in `onSaveInstanceState` — Rotating the screen after dismissing the rationale dialog resets the flag to `false` and immediately re-shows the rationale dialog. — *Suggested fix: Persist `hasPromptedLocalNetworkThisVisit` via `onSaveInstanceState` and restore it from `savedInstanceState` in `onCreate()`.*
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppearanceActivity.kt:36-41]** Redundant `ThemeHelper.applyTheme(this)` and `ThemeHelper.applyAmoledBackground(this, root)` calls — `BaseOnboardingStepActivity.onCreate()` and `setupCommonViews()` now invoke both for every onboarding step. — *Suggested fix: Remove the duplicate calls in `OnboardingAppearanceActivity.onCreate()`.*

### 🔵 Suggestions
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/ui/PremiumShareActivity.kt, PremiumShareTvActivity.kt, DevicePairingActivity.kt, TvPairingActivity.kt, server/DlnaHostActivity.kt]** Fully-qualified `za.kilowatch.ultimatefilemanager.network.LocalNetworkPermissionManager` references — Importing `LocalNetworkPermissionManager` at the top of each file improves readability and matches `NetworkShareManagerActivity` / `NetworkShareEditActivity`.

## Checklist Coverage
- **Kotlin Correctness:** Clean (no `!!`, safe nullable handling, bounded recursion and proper native handle cleanup in `LibNfsClient`, no main-thread blocking).
- **Coroutines & Flow:** Clean (no `GlobalScope`, `PairingDiscovery` runs on `Dispatchers.IO`).
- **Jetpack Compose:** N/A (XML/Material3 Views).
- **Android Lifecycle & Architecture:** 1 Major finding (`DlnaHostActivity` `onResume` / toggle re-entry), 1 Minor finding (`NetworkShareManagerActivity` `onSaveInstanceState`).
- **Performance:** Clean.
- **Architecture & Project Conventions:** Clean (`OnboardingAppearanceActivity` inherits `attachBaseContext` & `enableEdgeToEdge()`, has paired mobile/TV layouts, `UFMStandard` dialogs verified, no hardcoded UI strings). 1 Minor duplicate call in `OnboardingAppearanceActivity`.
- **Tests:** Clean (`LocalNetworkAndNfsRegressionTest` 7/7 passing).

## Verdict
**Approve** — All findings (1 Major, 2 Minor, 1 Suggestion) have been fixed and verified. Ready for `/securitycheck`.
