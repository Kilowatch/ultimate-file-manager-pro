# Task List: Interactive Mobile Browser Toolbar & More Menu Quick Guide

## Setup
- [x] [T001] Add all English guide strings (`browser_guide_menu_item` = `"Quick Guide"`, plus titles, descriptions, and hints for all 12 steps including both `"Re-index Storage"` for Local/SD and `"Refresh Folder"` for Network/Online) to `app/src/main/res/values/strings.xml`.
- [x] [T002] Add `menuItemQuickGuide` (`visibility="gone"` by default, `@drawable/ic_help`, `@string/browser_guide_menu_item`) directly above `menuItemSettings` in `app/src/main/res/layout/popup_header_options_menu.xml`.
- [x] [T003] Add `guideMenuOverlayContainer` (`FrameLayout`, `elevation="14dp"`, `visibility="gone"`) and `browserGuideSpotlight` (`TabGuideSpotlightView`, `elevation="16dp"`, `visibility="gone"`) to `app/src/main/res/layout/activity_file_browser.xml` and `app/src/main/res/layout/activity_network_browser.xml` (Mobile layouts only).

## Foundation
- [x] [T004] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideStep.kt` defining `BrowserGuidePhase`, `BrowserGuideContext`, and the 12 ordered `BrowserGuideStep` entries with context-aware string resolvers (zero `android.util.Log` calls).
- [x] [T005] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideStateMachine.kt` implementing dynamic filtered step progression, Phase 1 ↔ Phase 2 transitions (`isMoreMenuRequired`), `onPreviewTap` idempotency, `onMoreButtonTapped`, `handleBackPress`, `shouldMarkSeenOnDismiss`, and `initialIndex` restore (pure Kotlin, zero Android imports).
- [x] [T006] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuidePreferences.kt` persisting `"browser_guide_seen"` (`Boolean`, default `false`) in `"ufm_prefs"` (Settings Backup compatible).
- [x] [T007] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideController.kt` implementing `BrowserGuideHost`, dynamic visible-step filtering, `TabGuideSpotlightView` cutout/pass-through control, in-activity Phase 2 More-menu inflation & RTL-safe drop-down positioning, `skydoves:balloon:1.7.6` callout anchoring (with bottom/top auto-flip and narrow exception catches), `OnLayoutChangeListener` re-anchoring, and `saveInstanceState`/`restoreInstanceState`.

## Feature Implementation
- [x] [T008] [P] Integrate `BrowserGuideController` (`BrowserGuideContext.LOCAL_OR_SD`) into `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` (Mobile only: `!isTv`, picker/selection/modal eligibility guard, top-bar click interception for all 6 icons, `isFlatViewVisible` & `isSafelyRemoveVisible`, More menu `"Quick Guide"` replay item, first-run trigger after initial load, Back press hook, rotation save/restore, `onDestroy` cleanup).
- [x] [T009] [P] Integrate `BrowserGuideController` (`BrowserGuideContext.NETWORK_OR_CLOUD`) into `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` (Mobile only: `!isTv`, picker/selection/error-state eligibility guard, top-bar click interception for all 6 icons, More menu `"Quick Guide"` replay item, first-run trigger after initial directory load succeeds, Back press hook, rotation save/restore, `onDestroy` cleanup).

## Polish & Testing
- [x] [T010] [P] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/guide/BrowserGuideStateMachineTest.kt` covering 12-step (indexed + removable), 10-step (network/cloud), 9-step (non-indexed non-removable), hidden toolbar icons, Phase 1 ↔ Phase 2 transitions, `onPreviewTap` idempotency, `onMoreButtonTapped`, `handleBackPress`, first-run vs replay seen-state rules, and rotation `initialIndex` restore.
- [x] [T011] Sweep all flavour resource sets (`app/src/*/res/`, especially `app/src/foss/res/`) to confirm no conflicting overrides exist for `popup_header_options_menu.xml`, `activity_file_browser.xml`, or `activity_network_browser.xml`.
- [x] [T012] Run `./gradlew testMobileGoogleDebugUnitTest assembleMobileGoogleDebug` and verify all unit tests pass and the APK builds cleanly.
- [ ] [T013] Run `python -u translate_strings.py verify` to sync translations *(deferred to user per request)*.
