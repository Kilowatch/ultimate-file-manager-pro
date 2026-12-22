# Task List: Android TV Image Viewer Full-Screen UX & Video Thumbnail Title Reliability

## Setup
- [x] [T001] Verify no flavour overrides exist in `app/src/*/res/` for `activity_image_viewer_tv.xml`, `item_file_grid.xml`, `item_file_grid_overlay.xml`, `gradient_bottom_shadow.xml`, and `selector_tv_card.xml`.

## Foundation
- [x] [T002] [P] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TvImageKeyPolicy.kt` (zero Android imports, no `android.util.Log`) implementing the 3-mode state machine (`TvViewMode.NORMAL`, `ZOOM`, `PAN`) with `resolveKeyAction(...)` and `resolveBackAction(...)`: `PAN` + `BACK` → `ENTER_ZOOM_MODE`; `ZOOM` + `BACK` → `RESET_AND_EXIT_ZOOM` (`NORMAL`); `NORMAL` + `BACK` → `FINISH`.
- [x] [T003] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/TvImageKeyPolicyTest.kt` covering all state combinations (`NORMAL` flip/controls/exit, `ZOOM` Up/Down/OK→PAN/Left-Right ignored/Back→reset, `PAN` 4-way pan/OK→ZOOM/Back→ZOOM, controls visible, edit mode, `BACK` never `PASS_TO_SUPER`).
- [x] [T004] Create `app/src/main/res/drawable/gradient_bottom_shadow_tv.xml` (always-dark `#E6000000` → transparent bottom gradient scrim for TV grid overlay titles) and `app/src/main/res/drawable/bg_tv_zoom_hint_pill.xml` (rounded translucent pill for transient mode hint).
- [x] [T005] Add translatable English string resources `tv_zoom_mode_hint` (`"Zoom mode — Up/Down zoom, OK to pan, Back to exit zoom"`) and `tv_pan_mode_hint` (`"Pan mode — D-pad to pan, OK or Back for zoom"`) to `app/src/main/res/values/strings.xml`.

## Feature Implementation
- [x] [T006] [P] Update `app/src/main/res/layout/activity_image_viewer_tv.xml`: convert root to `FrameLayout`, set `viewPager` to `match_parent × match_parent`, float `layoutTvHeader` at `top` (`elevation="4dp"`), wrap draw/text style bars and `HorizontalScrollView` (`scrollTvControlBar`) inside `layoutTvBottomOverlay` at `bottom` (`elevation="4dp"`), and verify all buttons comply with TV 3-state focus/selected/unfocused styling. Add transient auto-fading `TextView` (`txtTvZoomHint`, rounded pill, `accessibilityLiveRegion="polite"`).
- [x] [T007] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt` (including all `/review` fixes: preserve `tv_safe_horizontal` baseline insets, `onResume()` timer restart, `KEYCODE_BACK` delegated exclusively to `onBackPressedDispatcher`, `repeatCount > 0` guard, companion constants, smooth fade + `announceForAccessibility` hint).
- [x] [T008] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FileNameDisplayHelper.kt` to handle `isTv && isGrid` before the general `isTv` branch: cancel marquee, set `setHorizontallyScrolling(false)`, reset `scrollX = 0`, and use safe multi-line wrapping with `TruncateAt.END`/`MIDDLE` (keeping marquee intact on TV **list** views).
- [x] [T009] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt`: enforce `txtName.visibility = View.VISIBLE` and `alpha = 1f` on grid binds, remove early `if (isTv) return` in `applyGridTextColor(...)`, respect active `FileClipboard` tint, clear `txtName.background = null` in below mode, and apply crisp `#FFFFFFFF` text + `@drawable/gradient_bottom_shadow_tv` on TV overlay cards (`isTv && isGrid && !isBelow`).
- [x] [T010] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt`: mirror the TV grid title visibility, clipboard tint guard, background reset, and TV overlay white-text + `gradient_bottom_shadow_tv` scrim rules (gated strictly behind `isTv`).
- [x] [T011] Update `app/src/main/res/layout/item_file_grid_overlay.xml`: add `android:elevation="2dp"` on `txtFileName` so nothing in `frameIcon` draws over the title text.

## Polish & Testing
- [x] [T012] Run plain JUnit 4 unit tests: `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.TvImageKeyPolicyTest"` (confirm green, verifying every rule from `clarifications.md` A1–A3).
- [x] [T013] Run debug build check: `./gradlew assembleMobileGoogleDebug` (compile-verify all layout/resource/Kotlin changes).
- [x] [T014] Run `python -u translate_strings.py verify` to sync translations for `tv_zoom_mode_hint` and `tv_pan_mode_hint`.
