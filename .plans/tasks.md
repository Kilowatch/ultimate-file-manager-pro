# Task List: Dynamic Twin Window Resizing (Mobile & Tablets)

## Setup
- [x] [T001] Add `twin_window_resize_handle_desc` string resource (`"Drag to resize panes, double-tap to reset"`) to `app/src/main/res/values/strings.xml`

## Foundation
- [x] [T002] [P] Create `TwinWindowSplitPolicy.kt` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/` with `DEFAULT_RATIO`, `MIN_RATIO`, `MAX_RATIO`, `computeBounds()`, `clampRatio()`, and `applyDragDelta()` (pure Kotlin, no `android.util.Log`) — foundation for drag math and clamping
- [x] [T003] [P] Add `horizontal_split_ratio` and `vertical_split_ratio` keys with `getSplitRatio(context, isVertical)` and `setSplitRatio(context, isVertical, ratio)` to `TwinWindowPreferenceManager.kt` using existing `editAsync` (`twin_window_prefs` is already registered in `SettingsBackupManager.kt`)

## Feature Implementation
- [x] [T004] Add centered `dividerHandle` (`FrameLayout` `96dp × 32dp` containing `40dp × 4dp` `@drawable/bg_drag_handle` pill with `contentDescription`) constrained to `splitGuideline` in `app/src/main/res/layout/activity_twin_window.xml`
- [x] [T005] Add centered `dividerHandle` (`FrameLayout` `32dp × 96dp` containing `4dp × 40dp` `@drawable/bg_drag_handle` pill with `contentDescription`) constrained to `splitGuideline` in `app/src/main/res/layout/activity_twin_window_vertical.xml`
- [x] [T006] Verify no layout overrides for `activity_twin_window.xml` or `activity_twin_window_vertical.xml` exist across `app/src/*/res/` (`foss`, `tv`, `mobile`, `google`, `amazon`)
- [x] [T007] [P] Update `TwinWindowActivity.kt` to restore saved split ratio on `onCreate` (non-TV), replace `SwipeState` / `attachSwipeListener` / `onSwipeUp` / `onSwipeDown` / `applyState` with `setupDividerResize(isVerticalSplit)` (drag + double-tap reset to `0.5f` + persist on `ACTION_UP`/`ACTION_CANCEL`), toggle `dividerHandle` in the IME insets listener, restore saved split ratio in `collapsePanes()`, and re-clamp in `onConfigurationChanged()`

## Polish & Testing
- [x] [T008] Create `TwinWindowSplitPolicyTest.kt` in `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/` covering `computeBounds`, `clampRatio`, and `applyDragDelta` (including edge cases and zero-container fallback)
- [x] [T009] Create `TwinWindowPreferenceManagerTest.kt` in `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/` using Robolectric to verify default `0.5f`, independent horizontal/vertical persistence, and clamping
- [x] [T010] Run unit tests via `.\gradlew.bat testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.TwinWindowSplitPolicyTest" --tests "za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManagerTest"` and build mobile debug APK (`.\gradlew.bat assembleMobileGoogleDebug`)
- [x] [T011] Run `python -u translate_strings.py verify` to sync translations
