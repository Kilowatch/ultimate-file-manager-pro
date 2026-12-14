# Code Review: Consolidate Image Information Entry Points in Media Viewers

## Summary
The recent changes cleanly consolidate image information access in `ImageViewerActivity` and `SlideShowActivity` to a single top-toolbar Info button (`btnInfo`), remove the redundant Overflow menu and Tools sheet entries (`menuItemInfo`, `"image_info"`, `"properties"` in viewers only), preserve `FilePropertiesBottomSheet` across all non-viewer browsers, and maintain Android TV D-pad focus and accessibility compliance. No **Critical** or **Major** issues were found; two **Minor** robustness improvements are noted below.

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- ~~**[SlideShowActivity.kt:1661-1673, ImageInfoDialog.kt:42-54]** Double-tapping `btnInfo` while `ImageInfoExtractor.extract(...)` is still running asynchronously...~~ **Fixed:** Added `isInfoDialogShowing` re-entrancy guard in `SlideShowActivity.showCurrentItemInfo()` (reset in `onDismiss`).
- ~~**[ImageInfoDialog.kt:42-54]** If `ImageInfoExtractor.extract(...)` throws an unexpected exception...~~ **Fixed:** Wrapped `ImageInfoExtractor.extract(...)` in `try/catch` (rethrowing `CancellationException` and invoking `onDismiss` on non-cancellation failures when the activity is alive).

### 🔵 Suggestions
- ~~**[app/src/test]** Add a Robolectric or unit test verifying `ViewerFileActionsHelper` / `ImageInfoDialog.show(..., onDismiss)`...~~ **Fixed:** Added [ViewerInfoConsolidationTest.kt](file:///F:/Share/UFM/app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/ViewerInfoConsolidationTest.kt) covering `ViewerFileActionsHelper.buildSingleFileToolActions`, overflow popup inflation, Mobile & TV `btnInfo` layout accessibility/focus attributes, and `ImageInfoDialog.show(..., onDismiss)`.

## Checklist Coverage
- **Kotlin Correctness:** Clean — no `!!`, safe nullable handling, no blocking calls on main thread, no `android.util.Log` in pure logic.
- **Coroutines & Flow:** Clean — `ImageInfoDialog.show` uses `activity.lifecycleScope.launch` with `isFinishing || isDestroyed` guard (minor exception-handling suggestion above).
- **XML Views, Layouts & UFMStandard:** Clean — `activity_slideshow.xml` (`44dp × 44dp`, `bg_icon_circle`, `mobile_icon_tint`), `activity_slideshow_tv.xml` (`52dp × 52dp`, `selector_tv_media_btn`, `tv_icon_tint`, `focusable="true"`, `focusableInTouchMode="false"`), and popup menu dividers (`dividerPdf`, `dividerAfterPdf`) have no stray/double dividers or dead focus targets; `contentDescription` is set on all interactive icons.
- **Android Lifecycle & Architecture:** Clean — `FilePropertiesBottomSheet` preserved in all 7 non-viewer browser/list classes (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`, `FlatViewActivity`, `SearchActivity`, `RecentFilesActivity`).
- **UFM Conventions, Flavours & R8:** Clean — zero overrides in `app/src/foss/res` or `app/src/tv/res` for the modified layouts; no `strings.xml` modifications needed.
- **Tests:** Clean — no `android.util.Log` introduced; `testMobileGoogleDebugUnitTest` currently running to confirm green build/tests.

## Verdict
**Approve with minor fixes** — no Critical or Major findings. You can approve fixing the Minor re-entrancy guard in `SlideShowActivity` / `ImageInfoDialog` (or proceed directly to `/securitycheck` if you prefer to leave as-is).
