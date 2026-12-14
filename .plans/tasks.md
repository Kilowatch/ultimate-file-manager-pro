# Task List: Consolidate Image Information Entry Points in Media Viewers

## Setup
- [x] [T001] [P] Audit flavour resource source sets (`app/src/*/res/`, including `app/src/foss/res/` and `app/src/tv/res/`) for any overrides of `activity_slideshow.xml`, `activity_slideshow_tv.xml`, `popup_viewer_options_menu.xml`, or `popup_slideshow_options_menu.xml` — ensures no flavour override silently masks `main/res/` changes.

## Foundation
- [x] [T002] [P] Add optional `onDismiss: (() -> Unit)? = null` callback to `ImageInfoDialog.show(...)` and wire `dialog.setOnDismissListener { onDismiss?.invoke() }` in `showDialog(...)` (`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageInfoDialog.kt`) — required so `SlideShowActivity` can reliably resume auto-advance when the info dialog closes.
- [x] [T003] [P] Remove `"image_info"` and `"properties"` actions from `ViewerFileActionsHelper.buildSingleFileToolActions(...)`, remove `Callbacks.onInfo`, and remove the unused `FilePropertiesBottomSheet` import (`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ViewerFileActionsHelper.kt`) — eliminates the two redundant Tools sheet entries for both viewers without affecting non-viewer browser screens.

## Feature Implementation
- [x] [T004] Remove `menuItemInfo` and its immediately following divider from `app/src/main/res/layout/popup_viewer_options_menu.xml`.
- [x] [T005] Update `ImageViewerActivity.kt` (`showOverflowMenu()`) to remove `menuItemInfo` click handling, remove `onInfo = { showImageInfo() }` from `ViewerFileActionsHelper.Callbacks(...)`, and set TV initial focus in `showOverflowMenu()` to `itemShare`.
- [x] [T006] Add `btnInfo` (`44dp × 44dp`, `@drawable/bg_icon_circle`, `@drawable/ic_about`, `@string/viewer_menu_info`) between `btnSlideshowPlayPause` and `btnMore` in `app/src/main/res/layout/activity_slideshow.xml`.
- [x] [T007] Add `btnInfo` (`52dp × 52dp`, `@drawable/selector_tv_media_btn`, `@color/tv_icon_tint`, `@drawable/ic_about`, `@string/viewer_menu_info`, `focusable="true"`, `focusableInTouchMode="false"`) to `layoutTvHeader` after `btnDeleteTv` in `app/src/main/res/layout/activity_slideshow_tv.xml`.
- [x] [T008] Remove `menuItemInfo` and `dividerShare` above `menuItemShare` from `app/src/main/res/layout/popup_slideshow_options_menu.xml`, and ensure the divider below `menuItemShare` has an ID so hiding `menuItemShare` (`!isLocal`) does not leave a leading divider.
- [x] [T009] [P] Update `SlideShowActivity.kt` to:
  - Add `showCurrentItemInfo()` resolving `currentFile` (local, SAF, or network cache), calling `pausePlaybackForDialog()`, and invoking `ImageInfoDialog.show(..., onDismiss = { resumePlaybackAfterDialog() })` for both images and videos.
  - Wire `btnInfo` click in `initViews()` and `wireHeaderButton(R.id.btnInfo)` in `setupTvImageActions()`.
  - Remove `menuItemInfo` click handling and `Callbacks.onInfo` in `showOverflowMenu()`, update divider hiding when `!isLocal`, and set TV initial focus to the first visible item (`itemShare` if visible, else `itemPdf` if visible, else `menuItemSlideshowSpeed`).

## Polish & Testing
- [x] [T010] Verify any matching resource overrides in `app/src/*/res/` (if found in T001) are updated consistently.
- [x] [T011] Run `./gradlew testGoogleDebugUnitTest` and verify all unit/Robolectric tests pass.
- [x] [T012] Run `./gradlew assembleGoogleDebug` to verify the Google flavour builds cleanly.
- [x] [T013] Run `./gradlew assembleFossDebug` to verify the FOSS flavour builds cleanly.
- [x] [T014] Verify non-viewer browser screens (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`) still retain `Properties` (`FilePropertiesBottomSheet`), and manually verify Mobile & Android TV D-pad focus and readability on Image Viewer and Slideshow.
