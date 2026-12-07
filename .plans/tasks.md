# Task List: Image Viewer, Image Editor & File Actions Improvements

> Ordered according to the phased delivery sequence in `spec.md` (FR-30) and confirmed decisions in `clarifications.md`:
> **Bug 1 → Feature 1 → Feature 5 → Feature 2 → Feature 4 → Bug 2 → Feature 3**

---

## Setup

- [x] [T001] [P] Add `androidx.heifwriter:heifwriter:1.2.0` to `gradle/libs.versions.toml` and `app/build.gradle.kts` — blocking dependency for Bug 2 (native HEIC encoding on API 28+)
- [x] [T002] Audit bundled R8 consumer ProGuard rules in `androidx.heifwriter:heifwriter:1.2.0` AAR and confirm no blanket `-keep` wildcard rules are added to `app/proguard-rules.pro`
- [x] [T003] Register `AndroidX HeifWriter` (Apache 2.0) attribution in `URL/UFMTerms.html`, `app/src/main/res/values/strings.xml` (`tc_opensource`), `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PolicyViewBuilder.kt`, and `app/src/main/res/raw/licenses.json`
- [x] [T004] Add all new English string resources to `app/src/main/res/values/strings.xml` (Image Info labels, Save Prompt & destructive replace confirmation, HEIC JPG-fallback warning, Unsaved Changes dialog, Text Annotation tool controls, and Tools overflow item) without modifying existing English keys

---

## Foundation

- [x] [T005] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageZoomMath.kt` — pure-Kotlin fit-scale, pan-clamping, default-zoom lock, horizontal edge-handoff detection, and tap-centered double-tap zoom/reset math (zero `android.util.Log` or Android UI deps)
- [x] [T006] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageZoomGestureController.kt` — shared touch/pinch/double-tap (`220ms` `ValueAnimator`), `ACTION_POINTER_UP` tracking, `requestDisallowInterceptTouchEvent` `ViewPager2` handoff, `imageDisplayRect` callback, and TV D-pad pan/zoom/rotate controller
- [x] [T007] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/HeicEncoderHelper.kt` — platform API 28+ `MediaCodecList` HEIC/HEVC encoder capability probe and `HeifWriter` encoding wrapper with temp-file cleanup
- [x] [T008] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelper.kt` — add `HEIC_EXTENSIONS` and update `writableOutputExtension(sourceExt, heicSupported)` so HEIC preserves `.heic`/`.heif` when supported and reports `.jpg` fallback only when unsupported

---

## Feature Implementation

### Bug 1 & Feature 1 — Pan Lock, Clamped Pan, Edge Handoff & Double-Tap Zoom
- [x] [T009] [P] Wire `ImageZoomGestureController` into `SlideShowActivity.kt` (`ImageViewHolder`), replacing `ZoomTouchListener` (L1725–1901) so default zoom is locked with zero drift, zoomed pan is clamped to image edges with `ViewPager2` edge handoff, and double-tap animates smoothly around tap point / resets while preserving rotation

### Feature 5 — UFM Viewer Redesign, Sibling Paging, 3-Dot Overflow Menu & Full Tools
- [x] [T010] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ViewerFileActionsHelper.kt` — unified handler for Share, Rename, Delete, Transfer (Copy/Move), Convert to PDF, EXIF Tools, and full single-file **Tools** (`FileToolsBottomSheet` unfiltered on Mobile; `TvSelectionActionDrawer` on Android TV with focus return)
- [x] [T011] Create `app/src/main/res/layout/popup_viewer_options_menu.xml` (compact glass 3-dot menu: **Info, Share, Convert to PDF, Tools**) and update `app/src/main/res/layout/popup_slideshow_options_menu.xml` to include **Info, Share, Tools** alongside Convert to PDF and Slideshow Speed
- [x] [T012] [P] Redesign `app/src/main/res/layout/activity_image_viewer.xml` and `app/src/main/res/layout/activity_image_viewer_tv.xml` to adopt UFM Slideshow's clean header & bottom action bar with `ViewPager2` (Header: Back, Title/Info, Info, 3-dot More; Bottom bar: Rotate L/R, Draw, Crop, Text, Save; TV adds D-pad pan/zoom/fit controls with 3-state TV focus selectors)
- [x] [T013] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt` to use `ViewPager2` with asynchronous sibling-image discovery (`NaturalSort`), `ImageZoomGestureController`, redesigned header/bottom bar controls, compact 3-dot overflow menu, full **Tools** sheet/drawer, and shared long-press handlers
- [x] [T014] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt` overflow menu and long-press actions to delegate to `ViewerFileActionsHelper` (**Info, Share, Convert to PDF, Slideshow Speed, Tools**)

### Feature 2 — Image Info / EXIF Metadata View
- [x] [T015] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageInfoExtractor.kt` — coroutine metadata extractor over `ExifPrivacyManager.readFullDetails()`, `ExifInterface`, and `DngDecodeHelper.readDimensions()` with orientation-aware dimensions and pure-Kotlin EXIF formatters (aperture, shutter speed, ISO, focal length, GPS)
- [x] [T016] Create `app/src/main/res/layout/dialog_image_info.xml` and `app/src/main/res/layout/dialog_image_info_tv.xml` (UFMStandard glass dialog, scrollable, 3-state TV focus buttons)
- [x] [T017] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageInfoDialog.kt` — displays all available metadata, hides missing/blank fields cleanly, provides Copy GPS, "Open in Maps" intent with safe fallback, and "EXIF Tools" shortcut (`ExifToolsActivity.EXTRA_FILE_PATHS`), and wire into `ImageViewerActivity` and `SlideShowActivity`

### Feature 4 & Bug 2 — Save Prompt, EXIF Preservation, HEIC Handling & Unsaved Changes Guard
- [x] [T018] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageSaveHelper.kt` — pure non-conflicting copy naming (`<name>_edited.<ext>`, `_edited_2`, `_edited_3`), full-res edit compositor (rotation + drawing + text + crop), EXIF metadata copier (`ExifInterface`, setting `ORIENTATION_NORMAL`), atomic Local/SAF temp-file writer with error cleanup, HEIC encoding + runtime fallback handling, and `MediaScannerNotifier.scanFile()`
- [x] [T019] Create `app/src/main/res/layout/dialog_image_save_prompt.xml` and `app/src/main/res/layout/dialog_image_save_prompt_tv.xml` (UFMStandard glass dialog with HEIC warning banner, copy filename preview, Save as Copy, Replace Original, Cancel, and TV 3-state/danger button selectors)
- [x] [T020] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageSaveDialog.kt` — Save Prompt ("Save as copy", "Replace original" + destructive confirmation dialog, "Cancel"), HEIC-unsupported JPG-only warning (disabling "Replace original"), remote/read-only local-copy mode, and "Unsaved changes" (Save / Discard / Cancel) dialog
- [x] [T021] Wire `ImageSaveDialog`, `ImageSaveHelper`, and Back/swipe unsaved-changes guards into both `ImageViewerActivity.kt` and `SlideShowActivity.kt`, replacing both legacy `saveImage()` methods

### Feature 3 — Text Annotation Tool in Image Editor
- [x] [T022] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TextAnnotation.kt` — normalized `[0f..1f]` image-rect data model (`TextFontFamily`: Sans, Serif, Monospace, Condensed, Cursive + Bold/Italic), rotated hit-testing/transform math, and shared WYSIWYG `Canvas` renderer
- [x] [T023] Create `app/src/main/res/layout/dialog_text_annotation.xml`, `dialog_text_annotation_tv.xml`, and `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TextAnnotationDialog.kt` — UFMStandard dialog for adding/editing text content (Mobile & Android TV keyboard compatible)
- [x] [T024] Create `app/src/main/res/layout/layout_text_style_bar.xml` and `app/src/main/res/layout/layout_text_style_bar_tv.xml` — color swatches, font size slider/stepper, Bold/Italic toggle chips (TV `state_checked` unfocused accent border), font style picker, Edit/Delete buttons, and TV D-pad nudge/resize/rotate controls
- [x] [T025] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DrawingOverlayView.kt` — add `imageDisplayRect`, `isTextMode`, text selection/drag/pinch-resize/rotate/handle interactions, TV nudge/resize/rotate methods, `hasUnsavedEdits()`, and full-res `renderTextAnnotationsToCanvas(...)`
- [x] [T026] Wire `btnTextToggle` / `btnTextToggleTv` and `layout_text_style_bar` into `activity_slideshow.xml`, `activity_slideshow_tv.xml`, `ImageViewerActivity.kt`, and `SlideShowActivity.kt`, connecting `imageDisplayRect` from `ImageZoomGestureController` to `DrawingOverlayView`

---

## Polish & Testing

- [x] [T027] Verify flavour resource source sets (`app/src/foss/res/`, `app/src/tv/res/`) have no conflicting overrides for modified viewer/dialog layouts or strings
- [x] [T028] Create plain JUnit 4 unit tests: `ImageZoomMathTest.kt`, `ImageSaveHelperTest.kt`, `ImageInfoFormatterTest.kt`, and `TextAnnotationMathTest.kt` under `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/` (verify each test fails on defect/invalid inputs before passing on implementation)
- [x] [T029] Run unit tests including TV focus audit: `.\gradlew.bat testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.ImageZoomMathTest" --tests "za.kilowatch.ultimatefilemanager.viewer.ImageSaveHelperTest" --tests "za.kilowatch.ultimatefilemanager.viewer.ImageInfoFormatterTest" --tests "za.kilowatch.ultimatefilemanager.viewer.TextAnnotationMathTest" --tests "za.kilowatch.ultimatefilemanager.settings.TvFocusStandardAuditTest"`
- [ ] [T030] Build debug APKs one variant at a time to verify compilation across Mobile, TV, and FOSS:
  - `.\gradlew.bat assembleMobileGoogleDebug`
  - `.\gradlew.bat assembleTvGoogleDebug`
  - `.\gradlew.bat assembleMobileFossDebug`
- [x] [T031] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump) covering Added, Changed, and Fixed items
- [ ] [T032] Run `python -u translate_strings.py verify` to sync translations *(deferred to user per instruction)*
