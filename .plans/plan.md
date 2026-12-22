# Implementation Plan: Android TV Media Manager Edit Mode Toolbar Overlap Fix

## Goals
Satisfy all requirements in `.plans/spec.md` for Android TV Media Manager edit (selection) mode:
- Entering edit mode on Android TV hides the normal header bar (`headerLayout`), category chips (`chipImages`, `chipVideos`, `chipAudio`), and view tabs (`tabMediaItems`, `tabMediaAlbums`), leaving only the 72dp selection toolbar (`layoutSelectionBar`) at the top with zero visual overlap.
- Media content (`recyclerItems`, `recyclerAlbums`, `recyclerDrillDown`, `layoutEmpty`) begins cleanly below the selection toolbar (or below `layoutSearchRow` if search is open) with no clipping, overlap, or phantom spacing.
- Exiting edit mode restores `headerLayout` and restores `layoutControls` only when not inside an album drill-down (`activeAlbumFolderPath == null`), preserving active category/tab selections and search state.
- Hidden controls are unreachable via D-pad or accessibility during edit mode, and all selection/normal-mode controls remain compliant with the Android TV Focus, Selected/Checked, and Unfocused Readability standards.
- Mobile Media Manager behavior remains completely unchanged.

## Architecture Overview
The overlap bug has two cooperating causes in the Android TV layout and controller:
1. **Missing ConstraintLayout `Barrier` in `activity_media_gallery_tv.xml`:**
   - `layoutSearchRow` is constrained to `app:layout_constraintTop_toBottomOf="@id/headerLayout"`.
   - `layoutSelectionBar` (included from `view_tv_selection_header.xml`) is anchored independently to `parent` top with a translucent glass background (`@drawable/bg_tv_selection_header`, `#24FFFFFF`).
   - When `MediaGalleryActivity.updateEditModeUI()` sets `layoutHeaderNormal.visibility = View.GONE` (which maps to `headerLayout` on TV), `headerLayout` collapses to height `0dp` at `y=0`. ConstraintLayout then pulls `layoutSearchRow` (gone) and `layoutControls` straight up to `y=0` — directly underneath `layoutSelectionBar`.
   - **Fix:** Mirror the proven `Barrier` pattern already used in `app/src/main/res/layout/activity_file_browser_tv.xml` (lines 157–169):
     - Add `barrier_top_bar` referencing `headerLayout,layoutSelectionBar` (bottom).
     - Add `barrier_header` referencing `headerLayout,layoutSelectionBar,layoutSearchRow` (bottom).
     - Constrain `layoutSearchRow` top to `barrier_top_bar` bottom.
     - Constrain `layoutControls` and `recyclerDrillDown` top to `barrier_header` bottom.
     - Keep `recyclerItems`, `recyclerAlbums`, and `layoutEmpty` constrained top to `layoutControls` bottom (when `layoutControls` is `GONE`, its bottom collapses cleanly to `barrier_header` bottom).
2. **`layoutControls` stays visible during edit mode on TV in `MediaGalleryActivity.kt`:**
   - `updateEditModeUI()` currently only toggles `layoutHeaderNormal` and `layoutHeaderSelection`.
   - **Fix:** In `updateEditModeUI()`, when `isTv` is `true`, set:
     ```kotlin
     layoutControls.visibility = if (!active && activeAlbumFolderPath == null) View.VISIBLE else View.GONE
     ```
     Because `View.GONE` removes the view from layout, D-pad focus traversal, and screen-reader accessibility trees, category chips and view tabs are fully hidden and unfocusable during edit mode, and automatically restored when edit mode exits outside album drill-down.

### Search Row Decision (FR-05)
Keeping `layoutSearchRow` anchored below `barrier_top_bar` means if search is open when entering edit mode, it sits cleanly below `layoutSelectionBar` with zero overlap and preserves the user's filter query and visible search context without introducing extra state flags to hide/restore search.

### Focus Transition Handling (NFR-02 / D-pad UX)
Track `private var wasTvSelectionActive = false` (or check `layoutHeaderSelection.visibility == View.VISIBLE` prior to updating) inside `updateEditModeUI()`:
- On TV transition `false -> true`: if focus is currently on a view that is about to become `GONE` (inside `headerLayout` or `layoutControls`), move focus cleanly to `btnCloseSelection` (or `btnSelectAll`) so D-pad focus never drops to nothing.
- On TV transition `true -> false`: if focus is currently inside `layoutSelectionBar`, restore focus to `btnSelectMode` (if visible/focusable) so the user lands back on a predictable control.
- Do not touch focus when `active` did not change (e.g., toggling individual items in edit mode).

## Files to Create
None.

## Files to Modify
### `app/src/main/res/layout/activity_media_gallery_tv.xml`
- **What:** Introduce top-bar and header ConstraintLayout barriers matching `activity_file_browser_tv.xml` so `layoutSearchRow`, `layoutControls`, and `recyclerDrillDown` never collapse behind `layoutSelectionBar`.
- **Key details:**
  - After the `<include layout="@layout/view_tv_selection_header" ... />` (lines 109–116), add:
    - `androidx.constraintlayout.widget.Barrier` with `android:id="@+id/barrier_top_bar"`, `app:barrierDirection="bottom"`, `app:constraint_referenced_ids="headerLayout,layoutSelectionBar"`.
    - `androidx.constraintlayout.widget.Barrier` with `android:id="@+id/barrier_header"`, `app:barrierDirection="bottom"`, `app:constraint_referenced_ids="headerLayout,layoutSelectionBar,layoutSearchRow"`.
  - Change `layoutSearchRow` (line 127): `app:layout_constraintTop_toBottomOf="@id/headerLayout"` → `app:layout_constraintTop_toBottomOf="@id/barrier_top_bar"`.
  - Change `layoutControls` (line 168): `app:layout_constraintTop_toBottomOf="@id/layoutSearchRow"` → `app:layout_constraintTop_toBottomOf="@id/barrier_header"`.
  - Change `recyclerDrillDown` (line 280): `app:layout_constraintTop_toBottomOf="@id/layoutSearchRow"` → `app:layout_constraintTop_toBottomOf="@id/barrier_header"`.
  - `recyclerItems` (line 248), `recyclerAlbums` (line 264), and `layoutEmpty` (line 338) remain `app:layout_constraintTop_toBottomOf="@id/layoutControls"`.
- **Flavour check:** Confirmed no override exists in `app/src/foss/res/` or `app/src/tv/res/` for `activity_media_gallery_tv.xml` or `view_tv_selection_header.xml`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt`
- **What:** Hide `layoutControls` while edit mode is active on TV and restore it cleanly on exit when not in album drill-down; handle D-pad focus transitions when entering/exiting edit mode on TV.
- **Key details:**
  - In `updateEditModeUI()` (lines 1204–1266):
    - Capture `val wasSelectionVisible = layoutHeaderSelection.visibility == View.VISIBLE` before updating visibility.
    - When `isTv`:
      - Set `layoutControls.visibility = if (!active && activeAlbumFolderPath == null) View.VISIBLE else View.GONE`.
      - When `active && !wasSelectionVisible`: if `currentFocus` is inside `layoutHeaderNormal` or `layoutControls` (or null), post focus request to `btnSelectAll` (if visible) or `btnCloseSelection`.
      - When `!active && wasSelectionVisible`: if `currentFocus` is inside `layoutHeaderSelection` (or null), post focus request to `btnSelectMode` (if non-null and visible).
  - Mobile branch (`!isTv`) is completely untouched.

### Verification of Existing TV Selection Header Styling (`view_tv_selection_header.xml`)
- Already uses `selector_tv_icon_btn` / `selector_tv_button` / `selector_tv_button_danger` and `tv_button_text_selector` / white text+icon on danger button, with `wireTvIconFocusTint(btnCloseSelection)` called in `MediaGalleryActivity.kt:348`. No edits required unless visual inspection during testing reveals any contrast or Colorblind Palette gap.

## Data Model
None. No new SharedPreferences, database columns, or intent extras.

## Dependencies
None. Uses existing `androidx.constraintlayout.widget.Barrier` already in the project and used in `activity_file_browser_tv.xml`.

## Test Plan
1. **Build Verification:** Run the Google mobile debug Gradle build (`./gradlew :app:assembleGoogleMobileDebug` or project's standard TV/debug variant) to verify XML resource compilation and Kotlin compilation succeed cleanly.
2. **TV Manual Verification (on Android TV / emulator):**
   - **FR-01 / FR-02 (Images, Videos, Audio):** Enter edit mode via header `btnSelectMode` and via long-press on an item. Verify `headerLayout`, `chipImages`, `chipVideos`, `chipAudio`, `tabMediaItems`, `tabMediaAlbums` are all hidden, only `layoutSelectionBar` is visible at the top, zero text/icon overlap occurs, and the first row of items starts cleanly below the 72dp selection bar.
   - **FR-01 / FR-02 (Albums tab):** Switch to Albums tab, enter edit mode. Verify identical clean layout with zero overlap.
   - **FR-03 (Exit & Restore):** Exit edit mode via `X` (`btnCloseSelection`), remote `Back`, deselecting the last item, and completing a Copy/Move/Delete action. Verify `headerLayout` and `layoutControls` reappear with the previously active category chip and tab still selected.
   - **FR-04 (Album Drill-Down):** Open an album, enter edit mode, then exit edit mode. Verify no overlap during edit mode and verify `layoutControls` remains hidden after exit while the album header returns.
   - **FR-05 (Search Active):** Open search, enter a filter query, enter edit mode, then exit edit mode. Verify `layoutSearchRow` sits cleanly below `layoutSelectionBar` without overlapping it and the filter query remains intact.
   - **FR-06 (TV Focus, Selection & Unfocused Readability):** Navigate across all visible selection toolbar actions (`X`, `Select All`, `Copy`, `Move`, `Rename`, `Delete`, `More`) and back into the list with D-pad; confirm yellow focus fill with dark text/icons when focused, crisp white text/icons on frosted glass when unfocused, accent surface + border on selected chips/tabs after exiting edit mode, and Colorblind Palette compatibility.
   - **Edge Cases:** Single vs. multi-item selection (`Rename` visibility toggle), rapid enter/exit toggling, verifying hidden controls cannot receive D-pad focus.
   - **Mobile Regression:** Verify Mobile Media Manager edit mode behavior is unchanged.

## Risks & Mitigations
- **Risk:** `ConstraintLayout` `Barrier` may include height of `GONE` views if `app:barrierAllowsGoneWidgets` is accidentally enabled.
  - → **Mitigation:** Do not set `barrierAllowsGoneWidgets="true"` (default in ConstraintLayout is `true`, wait — actually when all referenced views except one are `GONE`, `Barrier` in `ConstraintLayout` tracks the bottom of the visible view at `72dp`; verified directly by the identical `barrier_top_bar` in `activity_file_browser_tv.xml` lines 157–162).
- **Risk:** Calling `requestFocus()` synchronously inside `updateEditModeUI()` before the newly `VISIBLE` view has been laid out could fail to move focus.
  - → **Mitigation:** Use `post { ... }` after guarding against `isFinishing || isDestroyed`, and only fire on actual state transitions (`active != wasSelectionVisible`).
- **Risk:** Inside `updateEditModeUI()`, checking `currentFocus` descendant relationship could NPE if `currentFocus` is `null`.
  - → **Mitigation:** Use a small null-safe helper `isViewInside(view: View?, ancestor: View): Boolean` walking `.parent`.
