# Implementation Plan: Image Viewer, Image Editor & File Actions Improvements

## Goals
Deliver all 7 items in `.plans/spec.md` and `.plans/clarifications.md` across **both UFM Viewer (`ImageViewerActivity`) and UFM Slideshow (`SlideShowActivity`)**, on **Mobile and Android TV**, across **all store flavours (Google Play, Amazon, FOSS)**, in the agreed phased sequence:
1. **Bug 1:** Lock image pan/drift at default zoom, clamp panning to image edges when zoomed in, and hand off edge swipes cleanly to `ViewPager2` paging.
2. **Feature 1:** Smooth animated double-tap to zoom centered on tap point and double-tap to reset, consistent with pinch-to-zoom and sensible zoom limits.
3. **Feature 5:** Redesign UFM Viewer to adopt UFM Slideshow's clean button-bar layout (viewer-appropriate buttons only), add horizontal sibling-image swipe paging to UFM Viewer, add a compact 3-dot (⋮) overflow menu (**Info, Share, Convert to PDF, Tools**) where **Tools** opens the full `FileToolsBottomSheet` (Mobile) / `TvSelectionActionDrawer` (TV), and share action handlers with long-press.
4. **Feature 2:** Add an Image Info / EXIF Metadata dialog displaying file details and available EXIF fields (hiding missing fields cleanly), with tap-to-copy GPS, "Open in Maps", and an EXIF Tools shortcut.
5. **Feature 4:** Add a safe Save Prompt dialog ("Save as copy" with auto-incrementing non-conflicting names, "Replace original" with destructive confirmation, "Cancel") with EXIF preservation, Local & SAF support, read-only/remote guard, MediaStore refresh, and an "Unsaved changes" guard on Back/swipe.
6. **Bug 2:** Preserve HEIC format on save when device HEIC encoding is supported (`androidx.heifwriter:heifwriter:1.2.0`), or warn the user before saving as a JPG copy with "Replace original" disabled when HEIC encoding is unsupported.
7. **Feature 3:** Add a full-featured **Text** annotation tool to the image editor (add, drag, resize, rotate, color, font size, Bold/Italic, curated system fonts, edit/delete placed items, full-resolution WYSIWYG baking on save, and TV D-pad controls).

---

## Architecture Overview

To eliminate code duplication between `ImageViewerActivity` (UFM Viewer) and `SlideShowActivity` (UFM Slideshow), all new and fixed capabilities are extracted into shared, focused helper classes in `za.kilowatch.ultimatefilemanager.viewer`:

```
ImageViewerActivity ──┐
                      ├──► ImageZoomGestureController + ImageZoomMath (Bug 1, Feature 1)
SlideShowActivity   ──┤──► ViewerFileActionsHelper + FileToolsBottomSheet / TvSelectionActionDrawer (Feature 5)
                      ├──► ImageInfoDialog + ImageInfoExtractor (Feature 2)
                      ├──► ImageSaveDialog + ImageSaveHelper + HeicEncoderHelper (Feature 4, Bug 2)
                      └──► DrawingOverlayView + TextAnnotation + TextAnnotationDialog (Feature 3)
```

### Key Architectural Decisions
1. **Pure-Kotlin Math & Logic Separation (Plain JUnit 4 Testability):**
   - `ImageZoomMath`, `ImageSaveNaming`, `ImageInfoFormatter`, `HeicCapabilityCheck`, and `TextAnnotationMath` contain zero `android.util.Log` or Android UI framework calls so they run directly on plain JUnit 4 (`./gradlew testMobileGoogleDebugUnitTest`) without Robolectric overhead.
2. **Unified `ViewPager2` Touch Handoff (`ImageZoomGestureController`):**
   - Replaces both `ImageViewerActivity.setupTouchHandling()` (L464–517) and `SlideShowActivity.ZoomTouchListener` (L1725–1901).
   - Instead of toggling `viewPager.isUserInputEnabled` blindly (which broke pinch-start and prevented edge-pan handoff), the controller keeps `ViewPager2` enabled unless drawing/crop/text edit mode is active, and calls `imageView.parent?.requestDisallowInterceptTouchEvent(...)` dynamically:
     - At default zoom (`scale <= fitScale * 1.01f`): never pans; single-finger drags call `requestDisallowInterceptTouchEvent(false)` so `ViewPager2` handles horizontal swipes with zero image drift. Multi-finger pinch calls `requestDisallowInterceptTouchEvent(true)`.
     - When zoomed in: pans within strictly clamped bounds `[viewSize - scaledContent, 0]`; if the user drags horizontally while already at the left/right edge, calls `requestDisallowInterceptTouchEvent(false)` so `ViewPager2` smoothly hands off to the adjacent page.
   - Tracks `activePointerId`, handles `ACTION_POINTER_UP`, and refreshes `lastTouchX/Y` during `scaleDetector.isInProgress` so lifting a finger never causes a jump.
   - Double-tap uses a `220ms` `ValueAnimator` (`FastOutSlowInInterpolator`) interpolating `(scale, tx, ty)` smoothly around `(tapX, tapY)` (to `min(fitScale * 2.5f, maxScale)`) or back to `(fitScale, fitTx, fitTy)` while preserving `rotationDegrees`.
3. **UFM Viewer Redesign & Sibling Paging (`ImageViewerActivity`):**
   - Replaces the static `imageContainer` in `activity_image_viewer.xml` / `activity_image_viewer_tv.xml` with a `ViewPager2` backed by a lightweight `ImagePagerAdapter` reusing `item_slideshow_image.xml` (`ImageView` + `DrawingOverlayView` + `ProgressBar`).
   - Discovers sibling images in the same local/SAF folder asynchronously (sorted with `NaturalSort.byName`, mirroring `SlideShowActivity.discoverSiblingMedia()`) when opened from a normal folder path; gracefully stays 1-page for external `content://` URIs or downloaded network cache files.
   - Mobile layout adapts `activity_slideshow.xml`: Top glass header (`btnBack`, `txtTitle`/`txtInfo`, `btnInfo`, `btnMore`) + bottom glass photo action bar (`btnRotateLeft`, `btnRotateRight`, `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, `btnImageSave`).
   - TV layout adapts `activity_slideshow_tv.xml` / `activity_image_viewer_tv.xml`: Top TV header (`btnBack`, `btnInfo`, `btnMore`, `txtTitle`/`txtInfo`) + bottom D-pad control bar (Pan L/U/D/R, Zoom +/-, Rotate L/R, Fit/Reset, Draw, Crop, Text, Save).
4. **Compact 3-Dot Menu & Full Tools Parity (`ViewerFileActionsHelper`):**
   - `popup_viewer_options_menu.xml` provides 4 compact items: **Info**, **Share**, **Convert to PDF** (hidden for GIF/network), and **Tools**.
   - `popup_slideshow_options_menu.xml` adds **Info**, **Share**, and **Tools** alongside existing **Convert to PDF** and **Slideshow Speed**.
   - Selecting **Tools** builds the full single-file `List<FileToolsBottomSheet.ActionItem>` (matching `FileBrowserActivity.buildSelectionToolActions()` when Floating Quick Action Bar is disabled — unfiltered!) and presents:
     - **Mobile:** `FileToolsBottomSheet.newInstance(actions, file.name, subtitle)` (existing 4-column glass grid).
     - **Android TV:** `TvSelectionActionDrawer` with `TvSelectionActionPartitioner` categories, returning focus to `btnMore` on dismiss.
   - Long-press in both viewers delegates to the same `ViewerFileActionsHelper` callbacks.
5. **HEIC Encoding via `androidx.heifwriter:heifwriter:1.2.0` + Atomic Save & EXIF Copy:**
   - `DngDecodeHelper.writableOutputExtension()` is updated with a helper distinguishing natively writable formats (`jpg/jpeg/png/webp/jxl`) from HEIC (`heic/heif/hif`) which is writable iff `HeicEncoderHelper.isHeicEncodingSupported()`.
   - `ImageSaveHelper` renders into a temp file first (applying `rotationDegrees`, scaled drawing bitmap, full-res WYSIWYG text annotations, and crop rect), copies EXIF tags via `androidx.exifinterface.media.ExifInterface` (setting `TAG_ORIENTATION = ORIENTATION_NORMAL` since pixels are baked upright), then atomically writes to Local or SAF (`SafTreeManager.openOutputStream(..., "wt")`), cleans up temp files in `finally`, and calls `MediaScannerNotifier.scanFile()`.
6. **WYSIWYG Normalized Text Annotations (`TextAnnotation` + `DrawingOverlayView`):**
   - Each `TextAnnotation` stores `(normX, normY)` and `fontSizeFraction` relative to the displayed image rect (`imageDisplayRect: RectF`) rather than screen pixels.
   - `DrawingOverlayView.drawTextAnnotations(canvas, targetRect, showSelectionChrome)` is called both during on-screen `onDraw()` (with `targetRect = imageDisplayRect`, `showSelectionChrome = true`) and during `ImageSaveHelper` export (with `targetRect = RectF(0f, 0f, bmpW, bmpH)`, `showSelectionChrome = false`) — guaranteeing exact placement, scale, and rotation on every screen size and resolution.
7. **Strict Android TV 3-State Focus & Colorblind Compliance:**
   - Every new TV layout (`dialog_image_info_tv.xml`, `dialog_image_save_prompt_tv.xml`, `dialog_text_annotation_tv.xml`, `layout_text_style_bar_tv.xml`, updated `activity_image_viewer_tv.xml` and `activity_slideshow_tv.xml`) uses `selector_tv_button` / `selector_tv_button_danger` / `selector_tv_media_btn`, `app:backgroundTint="@null"`, `android:textColor="@color/tv_button_text_selector"`, `ColorblindPalette`-aware focus tinting, and `state_checked` accent-tinted surfaces with 2dp borders for Bold/Italic/Color/Font chips — verified by the existing `TvFocusStandardAuditTest`.

---

## Files to Create

### Pure Logic & Shared Helpers (`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/`)
- **`ImageZoomMath.kt`** — Pure-Kotlin zoom/pan/edge-handoff/double-tap calculation functions (no Android framework dependencies; plain JUnit 4 testable).
- **`ImageZoomGestureController.kt`** — Shared touch/scale/double-tap/animator/TV-pan-zoom controller used by both `ImageViewerActivity` and `SlideShowActivity`.
- **`ViewerFileActionsHelper.kt`** — Unified handler for Share, Rename, Delete, Transfer (Copy/Move), Convert to PDF, EXIF Tools, and full single-file **Tools** (`FileToolsBottomSheet` on Mobile, `TvSelectionActionDrawer` on TV) shared by UFM Viewer & UFM Slideshow.
- **`ImageInfoExtractor.kt`** — Coroutine metadata loader wrapping `ExifPrivacyManager.readFullDetails()`, `ExifInterface`, and `DngDecodeHelper.readDimensions()`, plus pure-Kotlin EXIF formatting helpers (aperture, shutter speed, focal length, GPS, orientation-aware dimensions).
- **`ImageInfoDialog.kt`** — UFMStandard glass dialog (`R.style.UFM_Dialog`, `bg_dialog_glass`) displaying available file/EXIF metadata, hiding missing fields, with Copy GPS, Open in Maps, and EXIF Tools shortcut.
- **`HeicEncoderHelper.kt`** — Platform HEIC encoding capability probe (`Build.VERSION.SDK_INT >= 28` + `MediaCodecList` HEIC/HEVC encoder check) and `HeifWriter` encoder wrapper.
- **`ImageSaveHelper.kt`** — Pure copy-naming resolver (`<name>_edited.<ext>`, `_edited_2`, ...) + full-resolution edit compositor (rotation + drawing + text + crop), EXIF copier, atomic Local/SAF writer, temp-file cleanup, and `MediaScannerNotifier` integration.
- **`ImageSaveDialog.kt`** — UFMStandard Save Prompt dialog ("Save as copy", "Replace original" + destructive confirmation dialog, "Cancel", HEIC unsupported JPG-only warning mode, remote/read-only local-copy-only mode, and "Unsaved changes" Save/Discard/Cancel dialog).
- **`TextAnnotation.kt`** — Data model (`TextAnnotation`, `TextFontFamily`), normalized coordinate/hit-test/transform math, and shared WYSIWYG `Canvas` renderer.
- **`TextAnnotationDialog.kt`** — UFMStandard dialog for entering/editing annotation text (works on Mobile and Android TV on-screen keyboard).

### Layouts (`app/src/main/res/layout/`)
- **`popup_viewer_options_menu.xml`** — Compact 3-dot glass overflow menu for UFM Viewer (**Info, Share, Convert to PDF, Tools**).
- **`dialog_image_info.xml`** & **`dialog_image_info_tv.xml`** — Mobile & TV glass dialogs for Image Info / EXIF Metadata.
- **`dialog_image_save_prompt.xml`** & **`dialog_image_save_prompt_tv.xml`** — Mobile & TV glass dialogs for Save Prompt (including HEIC warning banner, copy filename preview, Replace Original, Cancel).
- **`dialog_text_annotation.xml`** & **`dialog_text_annotation_tv.xml`** — Mobile & TV glass dialogs for adding/editing text annotation content.
- **`layout_text_style_bar.xml`** & **`layout_text_style_bar_tv.xml`** — Compact Mobile & TV text styling bar (Add/Edit/Delete, Color swatches, Font size, Bold/Italic toggle chips, Font style picker, plus TV D-pad nudge/rotate/resize controls).

### Unit Tests (`app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/`)
- **`ImageZoomMathTest.kt`** — Plain JUnit 4 tests for default-zoom lock, pan clamping, edge-handoff detection, double-tap zoom/reset math, and rotation dimension swap.
- **`ImageSaveHelperTest.kt`** — Plain JUnit 4 tests for non-conflicting copy naming (`_edited`, `_edited_2`, `_edited_3`), HEIC capability fallback decision matrix, and remote/read-only save constraints.
- **`ImageInfoFormatterTest.kt`** — Plain JUnit 4 tests for EXIF formatting (aperture, shutter speed, ISO, focal length, GPS, missing/corrupt values) and orientation-aware dimension swapping.
- **`TextAnnotationMathTest.kt`** — Plain JUnit 4 tests for normalized image-rect mapping, hit-testing with rotation, scale bounds, and empty-text rejection.

---

## Files to Modify

- **`gradle/libs.versions.toml`** & **`app/build.gradle.kts`**
  - Add `androidx.heifwriter:heifwriter:1.2.0` (`heifwriter = "1.2.0"`).
- **`URL/UFMTerms.html`**, **`app/src/main/res/values/strings.xml`** (`tc_opensource` + new feature strings), **`PolicyViewBuilder.kt`**, **`app/src/main/res/raw/licenses.json`**
  - Register `AndroidX HeifWriter` (Apache 2.0) per UFM's new-dependency checklist, and add all new localized UI strings (then run `python -u translate_strings.py` to populate/verify non-English `values-*/strings.xml` without altering any existing English keys).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelper.kt`**
  - Add `HEIC_EXTENSIONS` helper and update `writableOutputExtension(sourceExt, heicSupported)` so HEIC preserves `.heic`/`.heif` when supported and only falls back to `.jpg` when unsupported.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DrawingOverlayView.kt`**
  - Add `imageDisplayRect: RectF`, `isTextMode`, text annotation list & selection state, drag/pinch/rotate/handle touch handling, TV nudge/resize/rotate methods, `hasUnsavedEdits()`, and `renderTextAnnotationsToCanvas(...)`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt`**
  - Migrate to `ViewPager2` + sibling image discovery + `ImageZoomGestureController`.
  - Wire redesigned header (`btnInfo`, `btnMore`) and bottom photo bar (`btnRotateLeft`, `btnRotateRight`, `btnDrawToggle`, `btnCropToggle`, `btnTextToggle`, `btnImageSave`) + `layout_text_style_bar`.
  - Wire `ViewerFileActionsHelper` (3-dot menu, Tools sheet/drawer, long-press), `ImageInfoDialog`, `ImageSaveDialog` + `ImageSaveHelper`, and Back/swipe unsaved-changes guard.
- **`app/src/main/res/layout/activity_image_viewer.xml`** & **`activity_image_viewer_tv.xml`**
  - Redesign to adopt `activity_slideshow.xml` / `activity_slideshow_tv.xml` header & bottom button bar with `ViewPager2`, `btnInfo`, `btnMore`, `btnTextToggle`, and included `layout_text_style_bar`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`**
  - Replace `ZoomTouchListener` with shared `ImageZoomGestureController` (fixing Bug 1 & Feature 1).
  - Replace inline `saveImage()` with `ImageSaveDialog` + `ImageSaveHelper` (fixing Bug 2 & Feature 4) and add unsaved-changes guard.
  - Wire `btnTextToggle` + `layout_text_style_bar` (Feature 3), `ImageInfoDialog` (Feature 2), and updated 3-dot overflow menu with **Info, Share, Convert to PDF, Slideshow Speed, Tools** via `ViewerFileActionsHelper` (Feature 5).
- **`app/src/main/res/layout/activity_slideshow.xml`**, **`activity_slideshow_tv.xml`**, **`popup_slideshow_options_menu.xml`**
  - Add `btnTextToggle` / `btnTextToggleTv`, `layout_text_style_bar`, and **Info / Share / Tools** items in the slideshow overflow menu.
- **`CHANGELOG.md`**
  - Add batched entry under current top version header at the end of `/implement` (no version bump).

*(Verified: `app/src/foss/res/` has no viewer or dialog overrides, and no new File Browser FAB/Quick Action or Icon Pack icons are added — existing drawables `ic_about`, `ic_font_size`, `ic_more_vert`, `ic_share`, `ic_tune`, `ic_exif_cleaner`, `ic_copy`, `ic_delete`, `ic_edit`, `ic_crop`, `ic_save`, `ic_rotate_left`, `ic_rotate_right` are reused cleanly.)*

---

## Data Model

```kotlin
// ImageZoomMath.kt
data class ZoomState(
    val scale: Float,
    val fitScale: Float,
    val translateX: Float,
    val translateY: Float,
    val rotationDegrees: Float = 0f
)

// ImageInfoExtractor.kt
data class ImageMetadataInfo(
    val fileName: String,
    val displayPath: String,
    val width: Int?,
    val height: Int?,
    val fileSizeBytes: Long?,
    val dateTaken: String?,
    val dateModifiedMs: Long?,
    val cameraMakeModel: String?,
    val aperture: String?,
    val shutterSpeed: String?,
    val iso: String?,
    val focalLength: String?,
    val gpsDisplay: String?,
    val gpsLat: Double?,
    val gpsLon: Double?,
    val canOpenExifTools: Boolean
)

// ImageSaveHelper.kt
enum class SaveMode { SAVE_AS_COPY, REPLACE_ORIGINAL }
data class SaveCapability(
    val targetExtension: String,
    val isHeicFallbackToJpg: Boolean,
    val canReplaceOriginal: Boolean,
    val replaceDisabledReason: String? = null
)

// TextAnnotation.kt
enum class TextFontFamily { SANS, SERIF, MONOSPACE, CONDENSED, CURSIVE }
data class TextAnnotation(
    val id: Long,
    var text: String,
    var normX: Float,
    var normY: Float,
    var fontSizeFraction: Float,
    var rotationDeg: Float,
    var color: Int,
    var fontFamily: TextFontFamily,
    var isBold: Boolean,
    var isItalic: Boolean
)
```

---

## Dependencies
- **`androidx.heifwriter:heifwriter:1.2.0`** (Official AndroidX Jetpack library, Apache 2.0, ~25 KB, zero native `.so` libraries): Required to encode bitmaps into `.heic` files on Android 9+ (API 28+) devices that have a platform HEVC/HEIC `MediaCodec` encoder (FR-23). Works identically on Google Play, Amazon, and FOSS (F-Droid) flavours. No blanket R8 keep rules needed (audit bundled AAR consumer rules during implementation).

---

## Test Plan

### Automated Unit Tests
Run via Gradle:
```powershell
.\gradlew.bat testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.ImageZoomMathTest" --tests "za.kilowatch.ultimatefilemanager.viewer.ImageSaveHelperTest" --tests "za.kilowatch.ultimatefilemanager.viewer.ImageInfoFormatterTest" --tests "za.kilowatch.ultimatefilemanager.viewer.TextAnnotationMathTest" --tests "za.kilowatch.ultimatefilemanager.settings.TvFocusStandardAuditTest"
```
- **Bug 1 & Feature 1 (`ImageZoomMathTest`):** Verify default-zoom lock, pan clamping on X/Y, edge-handoff trigger at left/right boundaries, double-tap zoom around arbitrary tap points, double-tap reset preserving rotation, and min/max scale bounds.
- **Feature 2 (`ImageInfoFormatterTest`):** Verify aperture, shutter speed, ISO, focal length, GPS formatting, orientation-swapped dimensions, and null/corrupt EXIF graceful omission.
- **Feature 4 & Bug 2 (`ImageSaveHelperTest`):** Verify `_edited` → `_edited_2` → `_edited_3` conflict resolution, HEIC supported vs unsupported capability matrix (`canReplaceOriginal == false` on fallback), and remote/read-only save constraints.
- **Feature 3 (`TextAnnotationMathTest`):** Verify normalized image-rect mapping across different display/bitmap aspect ratios, rotated hit-testing, scale clamping, and empty text validation.
- **Android TV Compliance (`TvFocusStandardAuditTest`):** Verify all new and updated `*_tv.xml` layouts pass the automated TV 3-state focus & readability audit.
- **Build Verification:** Assemble debug builds across Mobile & TV and check FOSS flavour compilation (`assembleMobileGoogleDebug`, `assembleTvGoogleDebug`, `assembleMobileFossDebug`).

### Manual Verification Checklist (Per Item, Mobile & Android TV)
1. **Bug 1:** Swipe horizontally/vertically at default zoom in both UFM Viewer and UFM Slideshow → zero drift, clean paging; pinch-zoom in → pan clamped strictly to edges; swipe past edge → hands off to next/previous image.
2. **Feature 1:** Double-tap off-center → smooth zoom centered on tap; double-tap again → smooth fit reset; pinch-zoom cannot shrink below fit or zoom infinitely.
3. **Feature 5:** Verify UFM Viewer redesigned top header & bottom bar (no Slideshow-only buttons); open 3-dot (⋮) menu → verify Info, Share, Convert to PDF, Tools; press **Tools** → verify full `FileToolsBottomSheet` (Mobile) / `TvSelectionActionDrawer` (TV); verify long-press still works identically.
4. **Feature 2:** Open Info on photo with full EXIF + GPS, photo with no EXIF, and rotated portrait photo → verify accurate dimensions, hidden missing fields, Copy GPS, Open in Maps, and EXIF Tools shortcut.
5. **Feature 4:** Edit a local and SAF image → Save → verify Save Prompt ("Save as copy" creates `_edited` / `_edited_2`, "Replace original" requires destructive confirmation, "Cancel" preserves edits), EXIF preserved, Back/swipe with edits shows "Unsaved changes", remote image restricts to local copy.
6. **Bug 2:** Edit a `.heic` image → on HEIC-capable device saves `.heic` via Save Prompt; when HEIC encoding is unavailable, warns before saving as JPG copy and disables "Replace original".
7. **Feature 3:** Add multiple text annotations, drag/pinch-resize/rotate (Mobile) and D-pad nudge/resize/rotate (TV), change color/size/Bold/Italic/font style, edit and delete placed text, save and re-open full-res output to verify exact position/scale/rotation.

---

## Risks & Mitigations
- **Risk: High-megapixel OOM during edit save (50MP+ photos).**
  → *Mitigation:* Decode with safe software allocation, recycle intermediate bitmaps (`drawingBmp`, pre-crop `srcBmp`) immediately after compositing, and catch `OutOfMemoryError` with temp-file cleanup and user-facing error message without losing in-progress edits.
- **Risk: Text annotation misalignment between screen and saved bitmap (letterboxing or rotation).**
  → *Mitigation:* Compute exact `imageDisplayRect` from the `ImageView` matrix and store all `TextAnnotation` coordinates normalized to `[0f..1f]` within `imageDisplayRect`; use the exact same renderer for screen preview and bitmap export.
- **Risk: HEIC `HeifWriter` failing at runtime on buggy OEM HEVC encoders despite advertising codec support.**
  → *Mitigation:* Wrap `HeifWriter` encoding in a `try/catch`; if encoding fails at runtime, delete the partial temp file and surface the JPG-copy fallback prompt instead of crashing or corrupting the original.
- **Risk: `TvFocusStandardAuditTest` failure from static text colors on new TV dialog/bar buttons.**
  → *Mitigation:* Use `@drawable/selector_tv_button`, `app:backgroundTint="@null"`, and `@color/tv_button_text_selector` on all TV buttons and run `TvFocusStandardAuditTest` during verification.
- **Risk: `ViewPager2` swipe accidentally discarding unsaved edits.**
  → *Mitigation:* Disable `ViewPager2` user input while Draw/Crop/Text mode is active, and intercept Back press (and page-change requests when edits exist) with the "Unsaved changes" dialog.
