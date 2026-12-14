# Implementation Plan: Hide Image Editing Controls Outside Editing Mode (Issue #76)

## Goals
Ensure that image editing controls (**Save**, **Drawing mode**, **Crop mode**, and **Text mode**) are hidden in standard image viewing mode and only appear while the user is actively in editing mode, across both `ImageViewerActivity` and `SlideShowActivity` on both Mobile and Android TV.

## Architecture Overview
Both `ImageViewerActivity` and `SlideShowActivity` currently render `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, and `btnImageSave` (and their `*Tv` variants) as `View.VISIBLE` for all non-GIF images with no explicit editing mode gate.

We will introduce:
1. A lightweight pure-Kotlin state model (`ImageViewerEditState`) in `za.kilowatch.ultimatefilemanager.viewer` (free of `android.util.Log` so it is directly testable via plain JUnit) that computes control visibility, Edit button visibility/selection, and Back/Save/Page-change transitions.
2. An **Edit** mode toggle button (`btnEditMode` on Mobile, `btnEditModeTv` on TV) in both `ImageViewerActivity` and `SlideShowActivity` (using existing `@drawable/ic_edit` and `@string/edit` — no new icons or strings required).
3. Strict visibility synchronization so that:
   - In **Viewer Mode** (`isEditMode == false`): `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, and `btnImageSave` are `View.GONE` (and therefore unreachable by D-pad focus and TalkBack). Rotate Left/Right remain visible as viewer controls.
   - In **Editing Mode** (`isEditMode == true`): all four editing controls become `View.VISIBLE` (for non-GIF images) and `btnEditMode` reflects `isSelected = true`.
   - **Back / Exit Edit Mode / Save / Page Switch**:
     - Exiting edit mode (via `btnEditMode` or Back) checks `hasUnsavedEdits()`: if dirty, prompts Save/Discard; on Discard or clean exit, clears active overlay/modes and returns to Viewer Mode (`isEditMode = false`).
     - Saving successfully (`ImageSaveResult.Success`) clears active edits and returns to Viewer Mode (`isEditMode = false`).
     - Switching images resets `isEditMode = false`.
     - `onSaveInstanceState` / `onCreate` preserves `isEditMode` across configuration changes.
4. Full 3-state Android TV compliance (`selector_tv_button` + `duplicateParentState="true"` + `@color/tv_button_text_selector` for toggle buttons; `selector_tv_media_btn` for Save) in both `activity_image_viewer_tv.xml` and `activity_slideshow_tv.xml`.

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerEditState.kt` — Pure-Kotlin Edit Mode State Helper
- **What:** Encapsulates `isEditMode` state transitions and visibility rules (`areEditControlsVisible(isImage, isGif)`, `isEditButtonVisible(isImage, isGif)`, `onPageChanged()`, `onSaveSucceeded()`, `onBackPressed(hasUnsavedEdits)`).
- **Key details:** Pure Kotlin with zero Android framework/Log dependencies so plain JUnit tests can verify all transitions.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerEditStateTest.kt` — Unit Tests
- **What:** Tests viewer mode default visibility, entering edit mode, GIF exclusion, Back with/without unsaved edits, Save returning to viewer mode, and page switch resetting edit mode.

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt`
- **What:** Wire `btnEditMode` (`R.id.btnEditModeTv` / `R.id.btnEditMode`), integrate `ImageViewerEditState`, gate `btnDrawToggle`/`btnCropToggle`/`btnTextToggle`/`btnImageSave` behind `editState.areEditControlsVisible(...)`, update `handleBackRequest()` to exit edit mode before finishing, exit edit mode on `ImageSaveResult.Success`, and save/restore `isEditMode` in `onSaveInstanceState`.
- **Key details:** Lines 50–55, 128–140, 184–216, 230–262, 315–327, 462–476.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`
- **What:** Wire `btnEditMode` (`R.id.btnEditModeTv` / `R.id.btnEditMode`), integrate `ImageViewerEditState`, gate `btnDrawToggle`/`btnCropToggle`/`btnTextToggle`/`btnImageSave` (and `*Tv` variants) in `updatePageState(position)`, update `onBackPressedDispatcher` and `handleBackRequest()` so Back exits edit mode first, exit edit mode on `ImageSaveResult.Success`, and save/restore `isEditMode`.
- **Key details:** Lines 438–462, 642–650, 676–717, 922–935, 1037–1056.

### `app/src/main/res/layout/activity_image_viewer.xml`
- **What:** Add `btnEditMode` (`bg_icon_circle`, `@drawable/ic_edit`, `@string/edit`) after `btnRotateRight` and set `android:visibility="gone"` by default on `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, `btnImageSave`.

### `app/src/main/res/layout/activity_image_viewer_tv.xml`
- **What:** Add `btnEditModeTv` (`selector_tv_button`, `duplicateParentState="true"`, `@color/tv_button_text_selector`, `@drawable/ic_edit`, `@string/edit`) after `btnFitReset` and set `android:visibility="gone"` by default on `btnDrawToggleTv`, `btnCropToggleTv`, `btnTextToggleTv`, `btnImageSaveTv`.

### `app/src/main/res/layout/activity_slideshow.xml`
- **What:** Add `btnEditMode` (`bg_icon_circle`, `@drawable/ic_edit`, `@string/edit`) after `btnRotateRight` and set `android:visibility="gone"` by default on `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, `btnImageSave`.

### `app/src/main/res/layout/activity_slideshow_tv.xml`
- **What:** Add `btnEditModeTv` (`selector_tv_button`, `duplicateParentState="true"`, `@color/tv_button_text_selector`, `@drawable/ic_edit`, `@string/edit`) after `btnFitReset`, upgrade `btnDrawToggleTv`, `btnCropToggleTv`, `btnTextToggleTv` to `selector_tv_button` + `duplicateParentState="true"` + `@color/tv_button_text_selector` for 3-state TV focus compliance, and set `android:visibility="gone"` by default on `btnDrawToggleTv`, `btnCropToggleTv`, `btnTextToggleTv`, `btnImageSaveTv`.

### `CHANGELOG.md`
- **What:** Add a single `### Fixed` entry under the current top version header (no version bump).

## Data Model
`ImageViewerEditState`:
- `var isEditMode: Boolean` (default `false`)
- Methods for pure state transitions and visibility queries.

## Dependencies
- None (uses existing `ic_edit`, `edit` string, `selector_tv_button`, `selector_tv_media_btn`, `tv_button_text_selector`, `bg_icon_circle`, `bg_icon_circle_accent`).

## Test Plan
- Run `./gradlew testGoogleDebugUnitTest` (including `ImageViewerEditStateTest`) to verify all state transitions and visibility logic.
- Run `./gradlew assembleGoogleDebug` to verify all Kotlin and XML layout changes compile cleanly across mobile and TV resources.
- Manual verification on Mobile and Android TV (D-pad focus, selected state, unfocused readability, Back behavior, Save returning to viewer mode, GIF hiding Edit).

## Risks & Mitigations
- **Missed viewer screen:** Audited all `viewer/*.kt` and `res/layout/*.xml` for `btnDrawToggle`/`btnImageSave` and confirmed only `ImageViewerActivity` and `SlideShowActivity` contain them.
- **TV focus trap when hiding controls:** When exiting edit mode while focus is on a hidden edit button, move focus to `btnEditModeTv` if an edit button currently has focus so TV D-pad focus is never lost.
