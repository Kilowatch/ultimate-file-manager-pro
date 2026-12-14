# Task List: Hide Image Editing Controls Outside Editing Mode (Issue #76)

## Setup
- [x] [T001] [P] Audit `app/src/*/res/` (including `foss` and `tv` source sets) to confirm no layout overrides exist for `activity_image_viewer*` or `activity_slideshow*` — ensures no flavour overrides silently bypass layout changes.

## Foundation
- [x] [T002] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerEditState.kt` — pure-Kotlin state holder (no `android.util.Log`) for `isEditMode`, visibility rules (`isEditButtonVisible`, `areEditControlsVisible`), and transitions (`enterEditMode`, `exitEditMode`, `onPageChanged`, `onSaveSucceeded`, `decideBackAction`).
- [ ] [T003] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerEditStateTest.kt` and verify it fails if editing controls are exposed when `isEditMode == false`, then passes against `ImageViewerEditState`.

## Feature Implementation
- [x] [T004] [P] Update `app/src/main/res/layout/activity_image_viewer.xml` — add `btnEditMode` (`44dp`, `bg_icon_circle`, `@drawable/ic_edit`, `@string/edit`) after `btnRotateRight` and set `android:visibility="gone"` by default on `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, `btnImageSave`.
- [x] [T005] [P] Update `app/src/main/res/layout/activity_image_viewer_tv.xml` — add `btnEditModeTv` (`60dp`, `selector_tv_button`, `duplicateParentState="true"`, `@color/tv_button_text_selector`, `@drawable/ic_edit`, `@string/edit`) after `btnFitReset` and set `android:visibility="gone"` by default on `btnDrawToggleTv`, `btnCropToggleTv`, `btnTextToggleTv`, `btnImageSaveTv`.
- [x] [T006] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt` — wire `btnEditMode`, integrate `ImageViewerEditState`, hide editing controls outside editing mode, handle Back to exit edit mode (prompting Save/Discard when dirty), return to viewer mode on `ImageSaveResult.Success`, reset on page switch, preserve TV focus on exit, and save/restore `isEditMode` in `onSaveInstanceState`.
- [x] [T007] [P] Update `app/src/main/res/layout/activity_slideshow.xml` — add `btnEditMode` (`44dp`, `bg_icon_circle`, `@drawable/ic_edit`, `@string/edit`) after `btnRotateRight` and set `android:visibility="gone"` by default on `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, `btnImageSave`.
- [x] [T008] [P] Update `app/src/main/res/layout/activity_slideshow_tv.xml` — add `btnEditModeTv` (`64dp`, `selector_tv_button`, `duplicateParentState="true"`, `@color/tv_button_text_selector`, `@drawable/ic_edit`, `@string/edit`) after `btnFitReset`, upgrade `btnDrawToggleTv`, `btnCropToggleTv`, `btnTextToggleTv` to `selector_tv_button` + `duplicateParentState="true"` + `@color/tv_button_text_selector` for 3-state TV compliance, and set `android:visibility="gone"` by default on `btnDrawToggleTv`, `btnCropToggleTv`, `btnTextToggleTv`, `btnImageSaveTv`.
- [x] [T009] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt` — wire `btnEditMode`, integrate `ImageViewerEditState` in `updatePageState(position)`, handle Back in `onBackPressedDispatcher` / `handleBackRequest()` to exit edit mode first, return to viewer mode on `ImageSaveResult.Success`, preserve TV focus on exit, and save/restore `isEditMode` in `onSaveInstanceState`.

## Polish & Testing
- [x] [T010] Update `CHANGELOG.md` with a single batched `### Fixed` entry under the current top version header (no version bump).
- [x] [T011] Run `.\gradlew.bat testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.ImageViewerEditStateTest"` and verify all unit tests pass.
- [x] [T012] Run `.\gradlew.bat assembleGoogleDebug` to verify compilation and resource linking across mobile and TV layouts.
