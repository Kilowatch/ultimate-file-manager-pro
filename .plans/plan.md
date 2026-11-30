# Implementation Plan: Interactive Mobile Browser Toolbar & More Menu Quick Guide

## Goals
Implement the Mobile-only, global one-time, on-demand replayable interactive walkthrough specified in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and refined in [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
- Auto-launch once globally across standalone **Local**, **SD/USB**, **Network**, and **Online Cloud** browsers on Mobile (never on Android TV, never in picker/chooser modes).
- Walk through up to **12 ordered steps** across two seamless phases:
  - **Phase 1 (Top Bar):** Search → View Mode → Sort → New File / Folder → Refresh / Index *(conditional, context-specific copy)* → More.
  - **Phase 2 (Open More Menu):** New Tab → Twin Window → Flat View *(conditional on indexed drives)* → Copy Folder Path → Safely Remove Drive *(conditional on removable drives)* → Settings.
- Provide safe non-navigating, non-destructive preview taps on Steps 1–5 and all More-menu items, live opening of the More menu on Step 6, dynamic skipping of hidden/unavailable controls, rotation state preservation, Settings Backup compatibility, and on-demand replay via **"Quick Guide"** above **Settings** in the More menu.

## Architecture Overview
Follows the **UFM Interactive Guide Standard** (`.claude/skills/guide/SKILL.md`), modeled on `tabs/TabGuide*.kt`, placed in a shared package `za.kilowatch.ultimatefilemanager.guide` so both `FileBrowserActivity` (Local & SD/USB) and `NetworkBrowserActivity` (Network & Online Cloud) use a single engine with zero duplication.

### Key Architectural Decision: In-Activity Phase 2 More-Menu Host
A standard Android `PopupWindow` renders in a separate `TYPE_APPLICATION_PANEL` window above the Activity's root view. If used during Phase 2:
1. `TabGuideSpotlightView` (inside the Activity root) would draw *behind* the popup, making per-item spotlight cutouts impossible.
2. Anchoring a `skydoves:balloon` (`PopupWindow`) to a view inside another `PopupWindow` risks `WindowManager.BadTokenException`.
3. Tapping Balloon buttons could accidentally dismiss the `PopupWindow`.

**Solution:** During Phase 2 of the guide, `BrowserGuideController` inflates the exact same `R.layout.popup_header_options_menu` layout into a dedicated in-activity `FrameLayout` (`@+id/guideMenuOverlayContainer`, `elevation="14dp"`) placed directly **beneath** `TabGuideSpotlightView` (`@+id/browserGuideSpotlight`, `elevation="16dp"`) in both `activity_file_browser.xml` and `activity_network_browser.xml`.
- Positioned at the exact same drop-down coordinates below `btnOptionsToggle` (respecting LTR and RTL).
- `TabGuideSpotlightView` cleanly dims inactive rows and cuts a pulsing spotlight hole around each individual menu item.
- `Balloon` anchors to the Activity window token (zero `BadTokenException`) and flips above (`showAlignTop`) when near the bottom edge so lower items (`Safely Remove Drive`, `Settings`) never clip.
- Outside the guide, normal `showMobileOptionsPopupMenu()` and `showMobileNetworkOptionsPopupMenu()` continue using their standard `PopupWindow` unchanged (with the new `menuItemQuickGuide` replay row added).

### Component Reuse
- **Reuses `TabGuideSpotlightView`** (already hardware-accelerated `Path.Op.DIFFERENCE`, zero allocations in `onDraw()`, selective `passThroughRect` touch pass-through, `ic_touch_app` animated pointer respecting `ValueAnimator.areAnimatorsEnabled()`).
- **Reuses `R.layout.layout_tab_guide_callout`** (already `UFMStandard` frosted-glass `bg_dialog_glass`, `bg_storage_badge`, `bg_btn_icon_frosted`, Material 3 Expressive buttons ≥48dp).
- **Reuses `com.github.skydoves:balloon:1.7.6`** (existing dependency; never upgrade to 2.x).
- **Reuses `@drawable/ic_help`, `@drawable/ic_touch_app`, `@drawable/ic_check`** (zero new icon registration churn).
- **Reuses `"ufm_prefs"`** (already registered in `SettingsBackupManager.kt`, so backup/restore works automatically).

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideStep.kt` — Step Definitions
- **What:** Pure Kotlin enums `BrowserGuidePhase` (`TOP_BAR`, `MORE_MENU`), `BrowserGuideContext` (`LOCAL_OR_SD`, `NETWORK_OR_CLOUD`), and `BrowserGuideStep` (12 ordered entries).
- **Key details:**
  - Zero `android.util.Log` calls (plain-JUnit safe).
  - `titleRes(context)`, `descriptionRes(context)`, `hintRes(context)` helpers return context-specific string resources for `REFRESH_OR_INDEX` (`"Re-index Storage"` on `LOCAL_OR_SD`, `"Refresh Folder"` on `NETWORK_OR_CLOUD`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideStateMachine.kt` — Pure-Kotlin State Machine
- **What:** Deterministic state machine managing active filtered steps, phase transitions, preview tap idempotency, Back press handling, replay mode, and rotation restoration.
- **Key details:**
  - Zero Android framework imports and zero `android.util.Log` calls.
  - `start(activeSteps: List<BrowserGuideStep>, isReplay: Boolean, initialIndex: Int = 0): Boolean`
  - `currentStep()`, `currentPhase()`, `isMoreMenuRequired()`, `stepNumber()`, `totalSteps()`, `isFirstStep()`, `isLastStep()`
  - `next(): TransitionResult`, `previous(): TransitionResult`, `handleBackPress(): BackAction`, `skip()`
  - `onPreviewTap(step: BrowserGuideStep): Boolean` — fires once per step for Steps 1–5 and all `MORE_MENU` steps.
  - `onMoreButtonTapped(): Boolean` — fires on `MORE` and advances directly to the first `MORE_MENU` step.
  - `shouldMarkSeenOnDismiss(): Boolean` — returns `!isReplay` (Q4: both Skip and Back-on-Step-1 mark seen on first run; replay never mutates persisted state).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuidePreferences.kt` — Global Persistence
- **What:** Reads/writes `browser_guide_seen` (`Boolean`, default `false`) in `"ufm_prefs"`.
- **Key details:** Automatically included in `SettingsBackupManager.kt` export/import (no backup schema version bump needed).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideController.kt` — Spotlight + Balloon + Phase 2 Coordinator
- **What:** Orchestrates `BrowserGuideStateMachine`, `TabGuideSpotlightView`, in-activity `guideMenuOverlayContainer`, and `skydoves:balloon:1.7.6` across both browser Activities via a `BrowserGuideHost` interface.
- **Key details:**
  - `BrowserGuideHost` interface: `guideContext`, `isEligibleForAutoStart()`, `resolveTopBarTarget(step)`, `isFlatViewVisible()`, `isSafelyRemoveVisible()`.
  - Builds the filtered `activeSteps` list dynamically from currently visible top-bar views and conditional More-menu flags (`isFlatViewVisible()`, `isSafelyRemoveVisible()`).
  - `maybeStartFirstRun()`, `startReplay()`, `interceptTopBarClick(step): Boolean`, `onBackPressed(): Boolean`, `saveInstanceState(outState)`, `restoreInstanceState(savedInstanceState)`, `dismiss(markSeen: Boolean)`.
  - Inflates `R.layout.popup_header_options_menu` into `guideMenuOverlayContainer` when entering Phase 2, positioned below `btnOptionsToggle` (RTL-safe), wiring each row to `onPreviewTap(step)` (non-navigating & non-destructive).
  - Narrow exception catches (`WindowManager.BadTokenException`, `IllegalStateException`, `IllegalArgumentException`) around Balloon show/dismiss.
  - `OnLayoutChangeListener` on `spotlightView` re-anchors menu container, cutout, and Balloon on resize/rotation; cleaned up in `dismiss()`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideStateMachineTest.kt` — Plain-JUnit Unit Tests
- **What:** Comprehensive pure-Kotlin JUnit tests for `BrowserGuideStateMachine` and `BrowserGuideStep`.
- **Key details:** Covers 12-step (indexed + removable), 10-step (network/cloud), 9-step (non-indexed non-removable), customized hidden icons, Phase 1 ↔ Phase 2 transitions (`isMoreMenuRequired`), `onPreviewTap` idempotency, `onMoreButtonTapped`, `handleBackPress`, `shouldMarkSeenOnDismiss` (first run vs replay), and rotation `initialIndex` restore.

---

## Files to Modify

### `app/src/main/res/layout/popup_header_options_menu.xml` — Add Replay Entry
- **What:** Add `menuItemQuickGuide` (`LinearLayout`, `visibility="gone"` by default, `@drawable/ic_help`, `@string/browser_guide_menu_item` = `"Quick Guide"`) directly above `menuItemSettings`.
- **Key details:** Matches `menuItemTabGuide` styling exactly; `visibility="gone"` ensures `TabbedBrowserActivity` is completely unaffected. Verified no overrides exist in `app/src/foss/res/layout/`.

### `app/src/main/res/layout/activity_file_browser.xml` — Add Guide Overlay Views
- **What:** Add `FrameLayout` (`@+id/guideMenuOverlayContainer`, `match_parent`, `visibility="gone"`, `elevation="14dp"`) and `za.kilowatch.ultimatefilemanager.tabs.TabGuideSpotlightView` (`@+id/browserGuideSpotlight`, `match_parent`, `visibility="gone"`, `elevation="16dp"`) as the last two children of root `ConstraintLayout`.
- **Key details:** Mobile layout only; `activity_file_browser_tv.xml` is untouched.

### `app/src/main/res/layout/activity_network_browser.xml` — Add Guide Overlay Views
- **What:** Add the same `guideMenuOverlayContainer` (`elevation="14dp"`) and `browserGuideSpotlight` (`elevation="16dp"`) as the last two children of root `ConstraintLayout`.
- **Key details:** Mobile layout only; `activity_network_browser_tv.xml` is untouched.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` — Integrate Guide (Local & SD/USB)
- **What:** Wire `BrowserGuideController` (`BrowserGuideContext.LOCAL_OR_SD`) on Mobile (`!isTv`).
- **Key details:**
  - `isEligibleForAutoStart()` returns `false` when `isTv`, `isAnyPicker` (reusing the existing picker check at lines 800–805), selection mode is active, or a protected-folder/permission prompt is showing.
  - `isFlatViewVisible()` matches lines 7796–7800 (`currentDir.absolutePath == rootPath && UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)`).
  - `isSafelyRemoveVisible()` matches line 7823 (`isRemovableStorage`).
  - Add `if (browserGuideController?.interceptTopBarClick(BrowserGuideStep.*) == true) return@setOnClickListener` to `btnSearchToggle`, `btnViewToggle`, `btnSort`, `btnCreateNew`, `btnRefreshIndex`, and `btnOptionsToggle`.
  - In `showMobileOptionsPopupMenu()` (line 7755), set `menuItemQuickGuide` to `View.VISIBLE` and on click dismiss `popupWindow` + call `browserGuideController?.startReplay()`.
  - Trigger `browserGuideController?.maybeStartFirstRun()` after initial directory load completes (and restore via `restoreInstanceState` on rotation).
  - Intercept Back press at the top of `onBackPressedDispatcher` callback (line 2077); hook `onSaveInstanceState` (line 829) and `onDestroy` (line 821).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` — Integrate Guide (Network & Online Cloud)
- **What:** Wire `BrowserGuideController` (`BrowserGuideContext.NETWORK_OR_CLOUD`) on Mobile (`!isTv`).
- **Key details:**
  - `isEligibleForAutoStart()` returns `false` when `isTv`, any picker flag (lines 275–290) is true, selection mode is active, or an error/scope-guide/connection dialog is visible.
  - `isFlatViewVisible()` = `false`; `isSafelyRemoveVisible()` = `false`.
  - Add `interceptTopBarClick(...)` to `btnSearchToggle`, `btnViewToggle`, `btnSort`, `btnCreateNew`, `btnRefresh`, and `btnOptionsToggle`.
  - In `showMobileNetworkOptionsPopupMenu()` (line 2909), set `menuItemQuickGuide` to `View.VISIBLE` and on click dismiss `popupWindow` + call `browserGuideController?.startReplay()`.
  - Trigger `browserGuideController?.maybeStartFirstRun()` after initial directory load succeeds; hook Back press, `onSaveInstanceState`, and `onDestroy`.

### `app/src/main/res/values/strings.xml` — Add Localizable Strings
- **What:** Add `browser_guide_menu_item` (`"Quick Guide"`) and title/description/hint strings for all 12 steps (including separate Local/SD `"Re-index Storage"` and Network/Online `"Refresh Folder"` strings for Step 5).
- **Key details:** Final implementation task runs `python -u translate_strings.py verify` to sync all locale `strings.xml` files.

---

## Data Model
- **SharedPreferences:** `"ufm_prefs"` → key `"browser_guide_seen"` (`Boolean`, default `false`).
- **Saved Instance State Bundle Keys:**
  - `"browser_guide_active"` (`Boolean`)
  - `"browser_guide_step_index"` (`Int`)
  - `"browser_guide_is_replay"` (`Boolean`)

## Dependencies
- **No new dependencies.** Reuses existing `libs.skydoves.balloon` (`com.github.skydoves:balloon:1.7.6`, Apache-2.0, View-based) and AndroidX/Material 3 components. Zero GMS/proprietary dependencies across `google`, `amazon`, and `foss`.

## Test Plan
1. **Plain-JUnit Unit Tests:** `./gradlew testMobileGoogleDebugUnitTest` running `BrowserGuideStateMachineTest` covering all step combinations (9 / 10 / 11 / 12 steps), hidden icon skipping, Phase 1 ↔ Phase 2 transitions, preview tap idempotency, Back press, first-run vs replay seen-state rules, and rotation restoration.
2. **Build Verification:** `./gradlew assembleMobileGoogleDebug` (and verify no FOSS resource conflicts).
3. **Translation Sync:** `python -u translate_strings.py verify`.
4. **On-Device Manual Verification (in `/test`):**
   - First-run auto-launch on Local, SD/USB (removable + indexed), Network, and Online Cloud.
   - Confirm global once-only behavior across all 4 sources.
   - Confirm Refresh/Index shown only when visible, Flat View only on indexed root, Safely Remove Drive only on removable drives (and tapping it never unmounts).
   - Confirm replay from More → Quick Guide, Back-from-New-Tab closes More menu, rotation preserves step + open More menu, picker mode suppresses guide, and Android TV never triggers guide.

## Risks & Mitigations
- **Balloon clipping on lower More-menu items (`Safely Remove Drive`, `Settings`):** → Measure available vertical space below the target row inside `spotlightView`; dynamically flip to `showAlignTop` (`ArrowOrientation.BOTTOM`) when remaining space below is `< 190dp`.
- **Network / Cloud async load delay or auth error modal:** → Trigger `maybeStartFirstRun()` only in the successful directory-loaded path when `!isFinishing && !isDestroyed && !isErrorStateVisible`, preventing overlap with connection/auth dialogs.
- **Toolbar icon visibility changing dynamically (e.g., `btnRefreshIndex` updated after index state resolves):** → Resolve active steps at `start()` time from live `View.visibility == View.VISIBLE` state, and guard `renderCurrentStep()` so any newly hidden target skips cleanly instead of crashing.
- **More menu position drift in RTL or split-screen:** → Position `guideMenuOverlayContainer`'s child menu dynamically from `btnOptionsToggle`'s measured bounds in `spotlightView` (clamped within screen width with 8dp margin) and recalculate inside `OnLayoutChangeListener`.
