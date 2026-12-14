# Implementation Plan: Consolidate Image Information Entry Points in Media Viewers

## Goals
Consolidate image information access in both **Image Viewer** and **Slideshow** (Mobile & Android TV, all store flavours) to a single entry point — the **top toolbar Info icon (`btnInfo`)** — while removing the three redundant entry points (Overflow menu `Info`, Tools sheet `Image Info`, and Tools sheet `Properties` in viewers only), preserving `FilePropertiesBottomSheet` in all non-viewer browser screens, and maintaining full Android TV D-pad focus and readability compliance.

## Architecture Overview
- **Image Viewer (`ImageViewerActivity`)**: Already has `btnInfo` in both `activity_image_viewer.xml` and `activity_image_viewer_tv.xml`. Remove `menuItemInfo` (and its trailing divider) from `popup_viewer_options_menu.xml` and `showOverflowMenu()`, shift TV initial focus in `showOverflowMenu()` to the first visible item (`itemShare`), and remove `onInfo` from `ViewerFileActionsHelper.Callbacks`.
- **Slideshow (`SlideShowActivity`)**: Add `btnInfo` to the top header in both `activity_slideshow.xml` and `activity_slideshow_tv.xml`, wire `btnInfo` click and TV focus tinting (`wireHeaderButton(R.id.btnInfo)`), pause auto-advance via `pausePlaybackForDialog()` when opening `ImageInfoDialog` and resume via `resumePlaybackAfterDialog()` on dismiss, remove `menuItemInfo` (and `dividerShare`) from `popup_slideshow_options_menu.xml` and `showOverflowMenu()`, and shift TV initial focus in `showOverflowMenu()` to the first visible item (`itemShare` if visible, else `itemPdf` if visible, else `itemSpeed`).
- **Image Info Dialog (`ImageInfoDialog`)**: Add an optional `onDismiss: (() -> Unit)? = null` callback to `ImageInfoDialog.show(...)` and attach `setOnDismissListener { onDismiss?.invoke() }` to the created `AlertDialog` so `SlideShowActivity` reliably resumes auto-advance when the dialog closes.
- **Viewer Tools Sheet (`ViewerFileActionsHelper`)**: `ViewerFileActionsHelper` is used exclusively by `ImageViewerActivity` and `SlideShowActivity`. Remove the `"image_info"` and `"properties"` action entries from `buildSingleFileToolActions(...)` and remove the now-unused `onInfo` property from `ViewerFileActionsHelper.Callbacks`. Non-viewer screens (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`, `FlatViewActivity`, `SearchActivity`, `RecentFilesActivity`) invoke `FilePropertiesBottomSheet` directly and remain untouched.

## Files to Create
None.

## Files to Modify

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageInfoDialog.kt`
- **What:** Add optional `onDismiss` callback support to `ImageInfoDialog.show(...)`.
- **Key details:**
  - Update `show(...)` (lines 32–40) to accept `onDismiss: (() -> Unit)? = null` and pass it to `showDialog(...)` (line 119).
  - In `showDialog(...)` (lines 160–170), call `dialog.setOnDismissListener { onDismiss?.invoke() }` before `dialog.show()`.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ViewerFileActionsHelper.kt`
- **What:** Remove `"image_info"` and `"properties"` entries from the viewer Tools sheet and remove `Callbacks.onInfo`.
- **Key details:**
  - Remove `val onInfo: () -> Unit` from `Callbacks` (line 58).
  - Remove the `"image_info"` action block (lines 515–524) and `"properties"` action block (lines 526–537) from `buildSingleFileToolActions(...)`.
  - Remove unused `FilePropertiesBottomSheet` import (line 37) if no longer referenced in this file.

### 3. `app/src/main/res/layout/popup_viewer_options_menu.xml`
- **What:** Remove `menuItemInfo` and its immediately following divider.
- **Key details:**
  - Delete `menuItemInfo` (`LinearLayout`, lines 11–41) and the unnamed `1dp` divider `View` below it (lines 43–48), leaving `menuItemShare` as the first item in the popup.

### 4. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt`
- **What:** Remove Overflow `menuItemInfo` handling and `Callbacks.onInfo`, and update TV initial focus in `showOverflowMenu()`.
- **Key details:**
  - Keep `findViewById<View>(R.id.btnInfo)?.setOnClickListener { showImageInfo() }` (line 122) as the sole entry point.
  - In `showOverflowMenu()` (lines 652–701):
    - Remove `val itemInfo = popupView.findViewById<View>(R.id.menuItemInfo)` (line 652) and its `setOnClickListener` (lines 663–666).
    - Update `onInfo = { showImageInfo() }` removal in `ViewerFileActionsHelper.Callbacks(...)` (line 683).
    - Update TV initial focus (line 701) from `if (isTv) itemInfo.requestFocus()` to `if (isTv) itemShare.requestFocus()` (since `itemShare` is always visible in `popup_viewer_options_menu.xml`).

### 5. `app/src/main/res/layout/activity_slideshow.xml`
- **What:** Add `btnInfo` to the mobile Slideshow top toolbar (`@+id/toolbar`).
- **Key details:**
  - Insert a `FrameLayout` `@+id/btnInfo` (`44dp × 44dp`, `layout_marginEnd="8dp"`, `background="@drawable/bg_icon_circle"`, `contentDescription="@string/viewer_menu_info"`, `clickable="true"`, `focusable="true"`) containing an `ImageView` (`22dp × 22dp`, `layout_gravity="center"`, `src="@drawable/ic_about"`, `app:tint="@color/mobile_icon_tint"`) between `@+id/btnSlideshowPlayPause` (lines 85–102) and `@+id/btnMore` (lines 105–120).

### 6. `app/src/main/res/layout/activity_slideshow_tv.xml`
- **What:** Add `btnInfo` to the TV Slideshow top header (`@+id/layoutTvHeader`).
- **Key details:**
  - Insert an `ImageView` `@+id/btnInfo` (`52dp × 52dp`, `layout_marginStart="8dp"`, `padding="12dp"`, `src="@drawable/ic_about"`, `contentDescription="@string/viewer_menu_info"`, `clickable="true"`, `focusable="true"`, `focusableInTouchMode="false"`, `background="@drawable/selector_tv_media_btn"`, `app:tint="@color/tv_icon_tint"`) in `layoutTvHeader` after `@+id/btnDeleteTv` (lines 70–82).

### 7. `app/src/main/res/layout/popup_slideshow_options_menu.xml`
- **What:** Remove `menuItemInfo` and `dividerShare` above `menuItemShare`.
- **Key details:**
  - Delete `menuItemInfo` (`LinearLayout`, lines 11–41) and `@+id/dividerShare` (lines 43–49), leaving `menuItemShare` as the first item.
  - Note: Keep the divider between `menuItemShare` and `menuItemConvertToPdf` intact; if `menuItemShare` is hidden (`!isLocal`), `SlideShowActivity` only needs to hide `menuItemShare` (no `dividerShare` above it, or rename/use the divider below `menuItemShare` if needed — verify lines 80–95 of `popup_slideshow_options_menu.xml` during `/implement` so no stray top divider appears when `menuItemShare` is `GONE`).

### 8. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`
- **What:** Wire `btnInfo` (Mobile & TV), pause/resume playback around `ImageInfoDialog`, remove Overflow `menuItemInfo` and `Callbacks.onInfo`, and update TV initial focus in `showOverflowMenu()`.
- **Key details:**
  - Add a helper `private fun showCurrentItemInfo()` that resolves `currentFile` (using the same local/SAF/network-cache resolution as `showOverflowMenu()`), calls `pausePlaybackForDialog()`, and invokes `ImageInfoDialog.show(activity = this, file = currentFile, isNetwork = !isLocal, displayPathOverride = if (!isLocal) path else null, onDismiss = { resumePlaybackAfterDialog() })`.
  - In `initViews()` (around line 487): wire `findViewById<View>(R.id.btnInfo)?.setOnClickListener { showCurrentItemInfo() }`.
  - In `setupTvImageActions()` (lines 676–680): add `wireHeaderButton(R.id.btnInfo)` so focus tint switches between `iconTint` and `blackIcon` (Colorblind Palette compliant).
  - In `showOverflowMenu()` (lines 1680–1750):
    - Remove `menuItemInfo` click listener (lines 1680–1690).
    - Remove `dividerShare` reference if `dividerShare` was the top divider above `menuItemShare` (or ensure no leading divider is visible when `menuItemShare` is `GONE`).
    - Remove `onInfo = { ... }` from `ViewerFileActionsHelper.Callbacks(...)` (lines 1731–1738).
    - Update TV initial focus (line 1750) to focus the first visible item (`itemShare` if visible, else `itemPdf` if visible, else `menuItemSlideshowSpeed`).

## Data Model
No database, SharedPreferences, or network model changes.

## Dependencies
No new dependencies.

## Test Plan
- **Automated Unit / Robolectric Tests:**
  - Run `./gradlew testGoogleDebugUnitTest` (ensuring `LastLocationManagerTest` and `FilePropertiesLocationTest` continue to pass).
  - Add/update unit tests if applicable to verify `ViewerFileActionsHelper` action list no longer includes `"image_info"` or `"properties"` (or verify via Gradle build + Robolectric test).
- **Build Verification:**
  - Run `./gradlew assembleGoogleDebug assembleFossDebug` (or `compileGoogleDebugKotlin` / `compileFossDebugKotlin`) to verify all flavours compile cleanly with zero unused-reference or resource errors.
- **Manual Verification:**
  - **Image Viewer (Mobile & TV):** Verify `btnInfo` opens `ImageInfoDialog`; verify Overflow menu has no `Info` item and TV focus lands on `Share`; verify Tools sheet has neither `Image Info` nor `Properties`.
  - **Slideshow (Mobile & TV):** Verify `btnInfo` appears in top header, opens `ImageInfoDialog` for both images and videos, pauses auto-advance while open, and resumes on dismiss; verify Overflow menu has no `Info` item and Tools sheet has neither `Image Info` nor `Properties`.
  - **File Browser / Network Browser:** Verify `Properties` (`FilePropertiesBottomSheet`) still works normally.

## Risks & Mitigations
- **Stray divider in `popup_slideshow_options_menu.xml` when `Share` is hidden (`!isLocal`):** Check the divider IDs in `popup_slideshow_options_menu.xml` during implementation so hiding `menuItemShare` also hides the divider *below* `menuItemShare` rather than leaving a top/double divider.
- **Auto-advance not resuming if `ImageInfoDialog.show` exits early:** Only call `pausePlaybackForDialog()` after confirming `currentFile != null` and `!isFinishing && !isDestroyed`, and invoke `onDismiss` from `AlertDialog.setOnDismissListener`.
- **TV focus trap / missing tinting on `btnInfo`:** Use `selector_tv_media_btn`, `tv_icon_tint`, `focusable="true"`, `focusableInTouchMode="false"`, and `wireHeaderButton(R.id.btnInfo)` in `SlideShowActivity`.
