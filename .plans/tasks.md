# Task List: Mobile Swipe Cleaner Mode for Image Viewer & Slideshow

**References:** `.plans/spec.md`, `.plans/plan.md`, `.plans/clarifications.md` (GitHub Issue #101)

## Setup
- [x] [T001] [P] Add all new Swipe Cleaner English string resources to `app/src/main/res/values/strings.xml` (3-dot toggle, mode badges for Swipe Cleaner & Normal Mode, disable-mode button, swipe stamp labels, delete count badge, Review Activity title/subtitle/Grid-List toggle/empty/confirm strings, exit guard dialog strings, detailed How-To Guide warning & section strings, protected file & ineligible source messages, and `backup_pref_swipe_cleaner`) — *centralized upfront so all parallel tracks compile against exact string IDs*
- [x] [T002] [P] Register `SwipeCleanerReviewActivity` in `app/src/main/AndroidManifest.xml` (`exported="false"`, `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|uiMode|keyboard|keyboardHidden|navigation"`) and add shape drawables (`bg_swipe_mode_pill_active.xml`, `bg_swipe_mode_pill_normal.xml`, `bg_swipe_delete_badge.xml`)

## Foundation
- [x] [T003] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerPreferences.kt` (independent `image_viewer_swipe_cleaner_enabled` and `slideshow_swipe_cleaner_enabled` defaulting to `false`, `review_view_mode` defaulting to `"grid"` in `"swipe_cleaner_prefs"`, and `swipe_cleaner_guide_seen` in `"ufm_prefs"`) and register `"swipe_cleaner_prefs"` in `SettingsBackupManager.kt` (`getAvailableBackupItems()` mobile-only block + `parseBackupContent()` `prefsMapping`)
- [x] [T004] [P] Create pure-Kotlin `SwipeCleanerModels.kt` and `SwipeCleanerStateMachine.kt` (zero `android.util.Log` calls) supporting Keep, Queue Delete (with Protected guard), Skip (Down), Go Back Previous / multi-step Undo (Up), per-item rescue, Clear All, `applyReviewResult` (re-inserting rescued items back into the remaining swipe deck per Clarification Q4), async `reconcileDiscoveredItems`, and Deck Completion / Restart Skipped
- [x] [T005] Create plain-JUnit test suite `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerStateMachineTest.kt` covering all state machine transitions, protected-file blocking, rescue re-insertion into deck, undo stack, and async sibling reconciliation

## Feature Implementation

### Track A — Shared Swipe Cleaner UI, Review Activity & How-To Guide
> **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/*`, `app/src/main/res/layout/view_swipe_cleaner_overlay.xml`, `activity_swipe_cleaner_review*.xml`, `item_swipe_cleaner_review_*.xml`, `dialog_swipe_cleaner_guide.xml`
- [x] [T006] [P] Create `SwipeCleanerCardView.kt` implementing 60fps 4-directional card drag physics (Right = Keep, Left = Delete, Down = Skip, Up = Go Back Previous, Single Tap = Toggle Controls), colorblind-safe icon+text directional stamp overlays (`KEEP` / `DELETE` / `SKIP` / `PREVIOUS`), reduced-motion support, and programmatic button-triggered swipe animations
- [x] [T007] Create `view_swipe_cleaner_overlay.xml` and `SwipeCleanerOverlayController.kt` wiring `SwipeCleanerStateMachine`, `SwipeCleanerCardView`, next-card peek, always-visible on-screen Delete Count Badge (`queuedCount > 0`), auto-hiding bottom action bar (Previous/Undo, Delete, Skip, Keep), and Deck Completion summary card (per Clarification Q3)
- [x] [T008] [P] Create `SwipeCleanerReviewCache.kt`, `SwipeCleanerReviewAdapter.kt`, `item_swipe_cleaner_review_list.xml`, `item_swipe_cleaner_review_grid.xml`, `activity_swipe_cleaner_review.xml`, `activity_swipe_cleaner_review_tv.xml`, and `SwipeCleanerReviewActivity.kt` (`attachBaseContext`, `EdgeToEdge`, `UFMStandard` 56dp mobile glass toolbar, mobile-only TV guard, Grid default / List toggle persisted in prefs per Clarification Q1, always-visible Coil 3 image/video thumbnails, per-item remove/rescue, Clear All, final confirmation dialog honoring UFM Recycle Bin / FolderDeleteRules / ProtectedFiles rules, batch deletion via `DeleteFlowDialogHelper` + `MediaStore.Files`/`RecentsRepository` cleanup on permanent local delete, summary toast + auto-return per Clarification Q2, and Activity Result sync)
- [x] [T009] Create `dialog_swipe_cleaner_guide.xml` and `SwipeCleanerGuideDialog.kt` (`UFMStandard` `bg_dialog_glass` scrollable guide prominently warning that normal Image Viewer / Slideshow functionality is disabled when Swipe Cleaner Mode is active, detailing all 4 swipe gestures + tap-to-toggle auto-hiding controls + Review Activity + independent mode memory) plus `showPendingDeleteGuardDialog(...)` (**Review** / **Discard** / **Cancel**)

### Track B — Image Viewer Integration (Mobile Only)
> **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt`, `app/src/main/res/layout/activity_image_viewer.xml`, `app/src/main/res/layout/popup_viewer_options_menu.xml`
- [x] [T010] Update `popup_viewer_options_menu.xml` (add `#dividerSwipeCleaner`, `#menuItemSwipeCleanerToggle`, `#menuItemSwipeCleanerGuide` defaulting to `visibility="gone"`) and `activity_image_viewer.xml` (add `#swipeCleanerContainer`, visible `#txtModeBadge` for Normal Mode & Swipe Cleaner Mode, plus mobile-only `#btnDisableSwipeCleaner` and `#btnSwipeCleanerGuide` in `#toolbar`)
- [x] [T011] [P] Integrate Swipe Cleaner Mode in `ImageViewerActivity.kt` (mobile-only `!isTv` + local/SAF eligibility guard, independent `SwipeCleanerPreferences` persistence, visible mode indicator on open, disabling normal zoom/paging/edit/bottom actions while active, preserving tap-to-toggle + `ControlsTimeoutManager` auto-hide with Disable Mode button, first-run How-To Guide auto-display + `?`/3-dot replay, `SwipeCleanerReviewActivity` Activity Result sync, async `discoverSiblingImages` reconciliation, pending-queue exit/Back/disable guard dialog, and exact Normal Mode restoration when disabled)

### Track C — Slideshow Integration (Mobile Only)
> **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`, `app/src/main/res/layout/activity_slideshow.xml`, `app/src/main/res/layout/popup_slideshow_options_menu.xml`
- [x] [T012] Update `popup_slideshow_options_menu.xml` (add `#dividerSwipeCleaner`, `#menuItemSwipeCleanerToggle`, `#menuItemSwipeCleanerGuide` defaulting to `visibility="gone"`) and `activity_slideshow.xml` (add `#swipeCleanerContainer`, visible `#txtModeBadge` for Normal Mode & Swipe Cleaner Mode, plus mobile-only `#btnDisableSwipeCleaner` and `#btnSwipeCleanerGuide` in `#toolbar`)
- [x] [T013] [P] Integrate Swipe Cleaner Mode in `SlideShowActivity.kt` (mobile-only `!isTv` + writable-source eligibility guard excluding `DLNA`, independent `SwipeCleanerPreferences` persistence, visible mode indicator on open, pausing auto-advance & resetting `SurfaceView` ExoPlayer so video cards render cleanly via Coil thumbnails + video badge without clipping, preserving tap-to-toggle + `ControlsTimeoutManager` auto-hide with Disable Mode button, first-run How-To Guide auto-display + `?`/3-dot replay, `SwipeCleanerReviewActivity` Activity Result sync for local/SAF & network shares, async `discoverSiblingMedia` reconciliation, pending-queue exit/Back/disable guard dialog, and exact Normal Mode restoration when disabled)

## Code Review
- [x] [T014] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

## Polish & Testing
- [x] [T015] Run unit tests: `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerStateMachineTest"`
- [x] [T016] Run build verification: `./gradlew assembleMobileGoogleDebug`
- [x] [T017] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump)
- [x] [T018] ~~Run `python -u translate_strings.py verify` to sync translations~~ *(Skipped per user request — user will run translations)*
- [x] [T019] Stage all feature changes (excluding unrelated dirty submodules) and make a git commit
- [x] [T020] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
