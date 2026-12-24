# Task List: Fix Smart Bookmarks Saving Browser Preview/Favicon Instead of Web URL (Issue #102)

## Foundation
- [x] [T001] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/util/BookmarkShareClassifier.kt` — pure-Kotlin (zero Android framework / `android.util.Log` imports) classifier (`BookmarkShareKind`, `ShareClassification`, `classify()`, `extractUrlFromText()`, `isValidWebUrl()`, and canonical `isBrowserPackage()`) implementing FR-01 and NFR-04.
- [x] [T002] [P] Add `clonePreviewThumbnail()` to `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/util/BookmarkFileCloner.kt` — safely reads a shared preview URI with a 5 MB byte cap, downsamples to max 400px JPEG into `filesDir/bookmarks/thumbnails/preview_fallback_<uuid>.jpg`, and cleans up partial files on any error/SecurityException.

## Feature Implementation
- [x] [T003] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/db/BookmarkRepository.kt` — update `enrichBookmarkAsync(bookmark, fallbackPreviewPath)` to retain `fallbackPreviewPath` as `faviconPath` only when both scraping and existing bookmark have no thumbnail/favicon, and delete `fallbackPreviewPath` on disk whenever superseded (including duplicate-URL updates and exceptions); delegate `isBrowserPackage()` to `BookmarkShareClassifier.isBrowserPackage()`.
- [x] [T004] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkReceiverActivity.kt` — forward `incomingIntent.action` and `incomingIntent.type` to `BookmarkQuickSaveBottomSheet.newInstance(...)` and delegate URL extraction to `BookmarkShareClassifier.extractUrlFromText()`.
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkQuickSaveBottomSheet.kt` — accept `shareAction` and `shareMimeType`, route default title derivation, async title pre-fetch, and `performSave()` via `BookmarkShareClassifier.classify()`, capture `fallbackPreviewPath` via `BookmarkFileCloner.clonePreviewThumbnail()` before dismissing when `hasFallbackPreviewUri == true`, pass it to `repo.enrichBookmarkAsync(saved, fallbackPreviewPath)`, and remove the duplicate "saved" toast.
- [x] [T006] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkHubActivity.kt` and `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkReaderActivity.kt` — guard `Intent.ACTION_VIEW` browser launches with `BookmarkShareClassifier.isValidWebUrl(url)` (silently no-op on non-`http`/`https` schemes).

## Code Review
- [x] [T007] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval).

## Polish & Testing
- [x] [T008] [P] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/bookmarks/BookmarkShareClassifierTest.kt` covering all FR-01 classification scenarios (`text/plain` + URL + preview URI, `null` MIME + URL + preview URI, `*/*` + URL + 1 URI, `*/*` + URL + 2 URIs, `image/jpeg` + URL caption, `application/pdf` + URL caption, `ACTION_SEND_MULTIPLE` + URL, pure URL, pure file, plain text, empty) and NFR-04 `isValidWebUrl()` checks; confirm the test fails if the old URI-first defect is simulated, then run `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.bookmarks.BookmarkShareClassifierTest"` and verify all tests pass.
- [x] [T009] ~~Build debug APK (`./gradlew assembleMobileGoogleDebug`) and verify zero compilation errors.~~ *(Skipped per user request)*
- [x] [T010] Update `CHANGELOG.md` under the current top version header (`### Fixed`) with a single batched entry for Issue #102 (no version bump).
