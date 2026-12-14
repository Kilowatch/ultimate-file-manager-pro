# Code Review: Hide Image Editing Controls Outside Editing Mode (Issue #76)

## Summary
The core architecture (`ImageViewerEditState` pure-Kotlin state machine, `ImageViewerEditStateTest`, and the `btnEditMode`/`btnEditModeTv` gating across `ImageViewerActivity` and `SlideShowActivity`) is clean, well-isolated, and free of `android.util.Log` or flavour-override regressions. However, the review uncovered **1 Major** lifecycle/async-race issue (sibling discovery resetting restored or active `editState`), **4 Minor** issues (including TV focus fallback when `btnEditMode` hides, `SlideShowActivity` text-style bar/swipe lock reset on page change, TV config-change restore visibility, and accessibility placement on `btnEditMode` in `activity_slideshow.xml`), and **3 Suggestions** (including minor test coverage additions and an early-finish guard in `ImageViewerActivity.onCreate`), plus pre-existing TV focus/accessibility technical debt in `activity_slideshow_tv.xml`.

## Findings

### 🔴 Critical
None.

### 🟠 Major
- **[SlideShowActivity.kt:413-426, 1907-1917 & ImageViewerActivity.kt:152-158, 385-390, 432-447]** Async sibling discovery resets restored or active `editState` on startup — When `discoverSiblingMedia` (`SlideShowActivity`) or `discoverSiblingImages` (`ImageViewerActivity`) completes asynchronously on `Dispatchers.Main`, it calls `updatePageState(newIndex)` / `viewPager.setCurrentItem(targetIdx, false)` -> `updateHeaderForPosition(targetIdx)`, which unconditionally invokes `editState.onPageChanged()` and wipes out `isEditMode = true` restored from `savedInstanceState` (or entered by the user before discovery finished). *Suggested fix: Preserve `editState.isEditMode` (and avoid resetting edit state) when the page update / `setCurrentItem(targetIdx, false)` is an initial sibling-discovery re-indexing of the same initial file rather than a user page swipe.*

### 🟡 Minor
- **[SlideShowActivity.kt:689-725]** `updatePageState` does not hide `textStyleBarController` or reset `viewPager.isUserInputEnabled` — Unlike `ImageViewerActivity.updateHeaderForPosition`, `SlideShowActivity.updatePageState` does not call `textStyleBarController?.hide()` or `viewPager.isUserInputEnabled = true`, so switching pages while text mode is active without unsaved edits can leave the text style bar visible. *Suggested fix: Call `textStyleBarController?.hide()` and `viewPager.isUserInputEnabled = true` in `updatePageState`.*
- **[ImageViewerActivity.kt:264-270 & SlideShowActivity.kt:976-982]** TV focus stranded when `btnEditMode` / `btnEditModeTv` itself becomes `View.GONE` — If `editBtnVis == View.GONE` (e.g., swiping to a GIF or video) while `currentFocus` is `btnEditMode` or one of the 4 editing buttons, focus is left on a `GONE` view instead of moving to a visible control. *Suggested fix: Fall back to `btnPanLeft` / `btnFitReset` (or `btnBack`) when `editBtnVis != View.VISIBLE` and an edit-related button holds focus.*
- **[SlideShowActivity.kt:327, 414-433, 464-474]** TV config-change restore while `controlsVisible == false` — On TV, `controlsVisible` starts `false` and `tvImageControlBar` starts `View.GONE`. If `KEY_IS_EDIT_MODE` restores as `true`, `editState.isEditMode` is `true` while the control bar is hidden, causing the first Back press to silently exit edit mode before hiding/showing controls. *Suggested fix: Either call `showControls()` when restoring `isEditMode = true` on TV, or save/restore `controlsVisible` in `onSaveInstanceState`.*
- **[activity_slideshow.xml:302-318]** Accessibility attribute placement on new `btnEditMode` — `android:contentDescription="@string/edit"` is placed on the child `ImageView` instead of the clickable `FrameLayout` parent, and the decorative `ImageView` lacks `android:importantForAccessibility="no"`. *Suggested fix: Move `contentDescription` to the `FrameLayout` and add `android:importantForAccessibility="no"` on the child `ImageView`.*

### 🔵 Suggestions
- **[ImageViewerEditStateTest.kt:18-29, 82-90]** Expand unit test edge-case assertions — Explicitly assert `areEditControlsVisible(isImage = false, isGif = false)`, `restore(false, true, false)`, `restore(true, false, false)`, and `ImageViewerEditState(initialEditMode = true)`.
- **[ImageViewerActivity.kt:152-158, 346-348]** Early-finish guard in `onCreate` — Guard `savedEditMode` restoration with `if (isFinishing) return` after `setupViewer()` in case `EXTRA_FILE_PATH` was missing.
- **[activity_slideshow_tv.xml:39, 54, 68, 82, 248-442, 569-693]** Pre-existing TV focus contrast & accessibility debt — Pre-existing non-edit buttons in `activity_slideshow_tv.xml` use `selector_tv_media_btn` with static `@color/tv_icon_tint` (white-on-yellow in night mode when focused) and place `contentDescription` on child `ImageView`s; our newly added/modified edit controls (`btnEditModeTv`, `btnDrawToggleTv`, `btnCropToggleTv`, `btnTextToggleTv`, `btnImageSaveTv`) already follow the 3-state `selector_tv_button` / `tv_button_text_selector` standard.

## Checklist Coverage
- **Kotlin Correctness & Pure-JUnit Safety:** Clean (`ImageViewerEditState.kt` has zero Android/Log dependencies; `ImageViewerEditStateTest.kt` uses plain JUnit4).
- **Flavour Resource Sweep:** Clean (no overrides in `amazon`, `foss`, `google`, `mobile`, `nonfoss`, or `tv`).
- **XML Views, Layouts & UFMStandard:** Clean on `activity_image_viewer.xml`, `activity_image_viewer_tv.xml`, and `activity_slideshow_tv.xml` recent edits; 1 Minor accessibility item on `activity_slideshow.xml`.
- **Android Lifecycle & Architecture:** 1 Major (async sibling discovery resetting `editState`) and 3 Minor items in `ImageViewerActivity.kt` / `SlideShowActivity.kt`.

## Verdict
**Approved (All findings fixed)** — Fixed the 1 Major async sibling-discovery race (`lastSelectedPath` guard in `ImageViewerActivity` and `SlideShowActivity`), all 4 Minor findings (`SlideShowActivity.updatePageState` textStyleBar/swipe reset, TV focus fallback when `btnEditMode` hides, TV `showControls()` on edit-mode restore, and `activity_slideshow.xml` `btnEditMode` accessibility attributes), and both actionable Suggestions (`ImageViewerEditStateTest` edge-case assertions and `if (isFinishing) return` guard in `ImageViewerActivity.onCreate`). Ready for `/securitycheck`.
