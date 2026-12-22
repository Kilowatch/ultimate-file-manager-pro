# Task List: Android TV Media Manager Edit Mode Toolbar Overlap Fix

## Setup
- [x] [T001] Confirm no flavour resource overrides exist in `app/src/*/res/` (including `app/src/foss/res/` and `app/src/tv/res/`) for `activity_media_gallery_tv.xml` or `view_tv_selection_header.xml` — Done when verified that only `app/src/main/res/layout/` copies exist.

## Foundation
- [x] [T002] [P] Add `barrier_top_bar` and `barrier_header` ConstraintLayout barriers in `app/src/main/res/layout/activity_media_gallery_tv.xml` and re-constrain `layoutSearchRow` (`top_toBottomOf="@id/barrier_top_bar"`), `layoutControls` (`top_toBottomOf="@id/barrier_header"`), and `recyclerDrillDown` (`top_toBottomOf="@id/barrier_header"`) — matches `activity_file_browser_tv.xml` and prevents content from collapsing behind `layoutSelectionBar`. Done when `layoutSearchRow`, `layoutControls`, and `recyclerDrillDown` never overlap `layoutSelectionBar` regardless of `headerLayout` visibility.

## Feature Implementation
- [x] [T003] [P] Update `updateEditModeUI()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt` so that on TV (`isTv`), `layoutControls.visibility = if (!active && activeAlbumFolderPath == null) View.VISIBLE else View.GONE` — hides category chips and view tabs during edit mode and restores them on exit only outside album drill-down. Done when Mobile (`!isTv`) behavior is unchanged and TV hides/restores `layoutControls` across Images, Videos, Audio, Albums, and Album drill-down views.
- [x] [T004] Add null-safe `isViewInside(view: View?, ancestor: View): Boolean` helper and transition-only D-pad focus handoff in `MediaGalleryActivity.updateEditModeUI()` on TV — when entering edit mode (`!wasSelectionVisible && active`) while focus is inside `layoutHeaderNormal` or `layoutControls` (or null), post focus to `btnSelectAll` (if visible) or `btnCloseSelection`; when exiting edit mode (`wasSelectionVisible && !active`) while focus is inside `layoutHeaderSelection` (or null), post focus to `btnSelectMode` (if non-null and visible). Done when focus never gets stranded on hidden controls and individual item toggling never steals focus.

## Polish & Testing
- [x] [T005] Build the Android TV Google debug variant (`./gradlew :app:assembleTvGoogleDebug -PdevAbi=arm64-v8a`) as a single Gradle command and confirm clean resource and Kotlin compilation with zero errors — `BUILD SUCCESSFUL in 6m 47s`.
- [ ] [T006] Verify on Android TV device/emulator (or list exact manual verification checklist if device unavailable): enter/exit edit mode on Images, Videos, Audio, Albums, and Album drill-down via Select button and long-press, with and without search open, verifying zero overlap, D-pad focus transitions, unfocused readability / Colorblind Palette compliance, and unchanged Mobile behavior.
