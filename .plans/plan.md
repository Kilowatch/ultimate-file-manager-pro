# Implementation Plan: Download Manager & P2P Notice Dialog Scrollability and Action Accessibility

## Goals
Fix the reported Galaxy S24 Ultra issue where the mobile **Download Manager & P2P Notice** dialog overflows vertically and hides the **Agree & Continue** / **Cancel** buttons below the "I understand" checkbox. Success criteria from [spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Full notice, checkbox, **Agree & Continue**, and **Cancel** are visible and tappable with no clipping at default settings.
- Disclosure content scrolls smoothly with **Agree & Continue** / **Cancel** always pinned and tappable at large/largest font scales, display zoom, landscape orientation, split-screen, and long translations.
- Checking the "I understand" checkbox enables **Agree & Continue** and completes acknowledgement.
- Review-only mode (`showLegalNoticeDialog`) keeps **Understood** always visible and tappable.

## Architecture Overview
The mobile layout `app/src/main/res/layout/dialog_download_legal_gate.xml` is currently a single vertical `LinearLayout` (`lines 5–281`) with no scroll container. When font scaling, display zoom, landscape height, or long translated strings exceed the dialog window's available height, `AlertDialog` clips the bottom of the layout — hiding `btnLegalContinue` (`line 259`) and `btnLegalCancel` (`line 272`) below `cardLegalAgree` (`line 214`).

By contrast, the Android TV layout `app/src/main/res/layout/dialog_download_legal_gate_tv.xml` (`lines 66–317`) already wraps its content in an `androidx.core.widget.NestedScrollView` with action buttons pinned outside the scroll view.

The fix restructures `dialog_download_legal_gate.xml` to follow the same pinned-footer scrollable-body pattern used by `dialog_add_favorite.xml` (`lines 98–105`) and `dialog_download_legal_gate_tv.xml`:
1. Keep the root vertical `LinearLayout` (`layout_width="match_parent"`, `layout_height="wrap_content"`, `bg_dialog_glass`).
2. Move the **header** (icon + title + subtitle), **disclosure card** (3 P2P notice sections), and **acknowledgement checkbox card** (`cardLegalAgree`) inside an `androidx.core.widget.NestedScrollView` with:
   - `android:layout_width="match_parent"`
   - `android:layout_height="0dp"`
   - `android:layout_weight="1"`
   - `android:fillViewport="false"`
   - `android:scrollbars="vertical"`
   - `android:fadeScrollbars="false"` (ensures a visible scrollbar cue whenever content overflows; Android automatically hides the scrollbar when content fits)
3. Keep a subtle top divider or spacing above the pinned **action button container** (`btnLegalContinue` and `btnLegalCancel`), which stays **outside** the `NestedScrollView` at the bottom of the root `LinearLayout` so buttons are guaranteed never to be clipped or pushed off-screen.
4. Preserve all existing view IDs (`cardLegalAgree`, `checkLegalAgree`, `btnLegalContinue`, `btnLegalCancel`), styling, colors, and string references.

### Why put Header + Disclosure Card + Checkbox inside the `NestedScrollView`?
- On normal phones (default font/display settings), the entire content fits inside the viewport with zero scrolling — visually identical to before.
- On extreme heights (e.g., landscape phone with 2x font scale or split-screen), pinning the header or checkbox outside the scroll view could still exceed available height and push `btnLegalContinue` off-screen. Putting everything except the action buttons inside the `NestedScrollView` maximizes scrollable area and guarantees the buttons remain reachable in every viewport configuration.

### Subtle `AlertDialog` Window Sizing Check
Inside `LinearLayout` with `layout_height="wrap_content"`, a child with `layout_height="0dp"` and `layout_weight="1"` relies on the dialog container passing an `AT_MOST` height constraint (which `AlertDialog`'s `AlertDialogLayout` / `FrameLayout` content frame provides). During verification we will verify both short and tall mobile configurations; if `AlertDialog` leaves excess blank space or fails to constrain height on Android 14–16 (S24 Ultra), we can additionally apply a defensive window height check in `DownloadLegalGateHelper.kt` (`maxHeight` capped to a percentage of `displayMetrics.heightPixels` or `WindowMetrics` minus insets).

## Files to Create
None.

## Files to Modify

### `app/src/main/res/layout/dialog_download_legal_gate.xml` — Make mobile P2P notice scrollable with pinned action buttons
- **What:** Wrap the header (`lines 16–56`), disclosure `MaterialCardView` (`lines 59–210`), and `cardLegalAgree` (`lines 213–250`) inside an `androidx.core.widget.NestedScrollView` (`layout_height="0dp"`, `layout_weight="1"`, `scrollbars="vertical"`, `fadeScrollbars="false"`), keeping the action button `LinearLayout` (`lines 253–279`) pinned below it.
- **Key details:**
  - Move `android:padding="24dp"` off the root `LinearLayout` onto the scroll child (with `paddingHorizontal="24dp"`, `paddingTop="24dp"`, `paddingBottom="16dp"`) and the pinned footer container (`paddingHorizontal="24dp"`, `paddingTop="12dp"`, `paddingBottom="20dp"`) so the scrollbar sits cleanly along the right edge of the dialog glass card and scrolled content clips neatly against the footer.
  - Add a `1dp` divider (`@color/mobile_file_divider`) between the `NestedScrollView` and the pinned button footer so there is clear visual separation when content is scrolled behind the footer.
  - Preserve `cardLegalAgree` (`android:id="@+id/cardLegalAgree"`), `checkLegalAgree` (`android:id="@+id/checkLegalAgree"`), `btnLegalContinue` (`android:id="@+id/btnLegalContinue"`), and `btnLegalCancel` (`android:id="@+id/btnLegalCancel"`).
  - No resource overrides exist in `app/src/foss/res/` or other flavours (verified via workspace scan: only `app/src/main/res/layout/dialog_download_legal_gate.xml` and `app/src/main/res/layout/dialog_download_legal_gate_tv.xml`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadLegalGateHelper.kt` — No required change (optional defensive guard)
- **What:** No signature or behavioral changes required. All view IDs remain identical in both `checkAndGate()` (`lines 41–44`) and `showLegalNoticeDialog()` (`lines 115–117`).
- **Key details:** Keep `DownloadLegalGateHelper.kt` untouched unless manual/emulator verification reveals that `MaterialAlertDialogBuilder` with `R.style.UFM_Dialog` needs an explicit vertical margin or height cap for edge-to-edge / cutout insets.

### `CHANGELOG.md` — Document fix under current top version header
- **What:** Add a single `### Fixed` bullet during `/implement` (no version bump, per repo rules).

## Data Model
None.

## Dependencies
None (`androidx.core.widget.NestedScrollView` is already used throughout the app, including `dialog_download_legal_gate_tv.xml` and `dialog_add_favorite.xml`).

## Test Plan
- **Build & existing unit tests:**
  - Verify resource compilation and unit tests pass: `.\gradlew.bat testGoogleDebugUnitTest` (or `compileGoogleDebugKotlin` + `testGoogleDebugUnitTest`).
- **Manual / emulator verification matrix (covering all FRs and edge cases):**
  - Default portrait phone (standard font & display scale): Full notice, checkbox, **Agree & Continue**, and **Cancel** fit without unnecessary scrolling.
  - Large / largest font scale + increased display zoom (simulating Samsung Galaxy S24 Ultra report): Scrollbar appears, header + 3 disclosure points + checkbox scroll smoothly all the way to the bottom, and **Agree & Continue** / **Cancel** stay pinned and tappable at all times.
  - Landscape orientation & split-screen mode on mobile: Buttons remain visible and tappable; user can scroll to and tap the checkbox, enabling **Agree & Continue**.
  - Acknowledgement flow: **Agree & Continue** is disabled initially, enables immediately upon checking `cardLegalAgree`, persists acceptance, and dismisses the dialog.
  - Review-only flow (`DownloadLegalGateHelper.showLegalNoticeDialog`): Checkbox and **Cancel** are hidden; **Understood** stays pinned and dismisses the dialog.
  - Long localization check (e.g., German or Russian): Text wraps cleanly inside the scrollable area without pushing action buttons off-screen.

## Risks & Mitigations
- **Risk:** `LinearLayout` `height="wrap_content"` with a `layout_height="0dp" layout_weight="1"` `NestedScrollView` could behave unexpectedly inside certain `AlertDialog` themes if the parent height spec is `UNSPECIFIED`.
  - **Mitigation:** Verify layout measurement on an actual device/emulator; if `UNSPECIFIED` occurs, switch to an explicit max-height calculation or `ConstraintLayout` with `app:layout_constrainedHeight="true"`.
- **Risk:** Scrollbar might be missed when content overflows only slightly (e.g., just the bottom half of the checkbox clipped).
  - **Mitigation:** Set `android:fadeScrollbars="false"` and add a `1dp` divider above the pinned footer so overflow is visually unmistakable.
- **Risk:** Touching `strings.xml` would trigger translation cleanup across all locales.
  - **Mitigation:** No strings are modified in this fix.
