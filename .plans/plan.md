# Implementation Plan: Fix Smart Bookmarks Saving Browser Preview/Favicon Instead of Web URL (Issue #102)

## Goals
Satisfy all Success Criteria in `.plans/spec.md`:
1. Sharing a web URL from any browser (Chrome, Firefox, Edge, Brave, Samsung Internet, etc.) that attaches a favicon/preview image URI via **"Bookmark with UFM"** classifies and saves the bookmark as a **Web Link** (`BookmarkContentType.LINK`) with `url` preserved and `filePath = null`.
2. Tapping the saved Web Link bookmark opens **Reader Mode** if `cachedArticleText` is present, or opens the validated `http://` / `https://` URL in the default browser — never opening the favicon in the image viewer.
3. Standard web metadata/favicon scraping runs on save; if scraping succeeds in fetching a thumbnail or favicon, any temporary fallback preview image is deleted from disk (zero orphaned files). If scraping fails to fetch both thumbnail and favicon (e.g., offline or blocked site), the locally captured fallback preview image is retained as `faviconPath`.
4. Genuine non-text media/file shares (`image/*`, `video/*`, `audio/*`, `application/*`, or `ACTION_SEND_MULTIPLE`) continue saving as File/Media bookmarks even if the share text contains a URL.
5. Only a single "saved" confirmation toast is shown when saving a Web Link bookmark.
6. Works consistently on Mobile and Android TV across all store flavours (`google`, `amazon`, `foss`), with no regressions to Android TV focus/readability (no layout changes required).

## Architecture Overview
### Root Cause
In `BookmarkReceiverActivity.kt` (lines 43–68), incoming `ACTION_SEND` intents extract both `extractedUrl` (from `Intent.EXTRA_TEXT`) and `sharedUris` (from `Intent.EXTRA_STREAM` / `ClipData` / `intent.data`). Modern Android browsers attach a favicon or link-preview `content://` URI to `text/plain` share intents so Android's system Sharesheet can render a visual preview.

In `BookmarkQuickSaveBottomSheet.kt` (`performSave()`, lines 238–308), branch 1 checks `if (sharedUris.isNotEmpty())` **before** checking `sharedUrl`. As a result, any browser share that includes a preview URI is cloned via `BookmarkFileCloner.cloneStream()` as a `BookmarkContentType.IMAGE` with `url = null` and `filePath = <cloned favicon>`. When tapped in `BookmarkHubActivity.handleItemClick()` (lines 939–958), the bookmark hits branch 2 (physical cloned file) and opens the favicon in `FileViewerRouter` (image viewer).

### Design Decisions
1. **Pure-Kotlin Share Classifier (`BookmarkShareClassifier.kt`)**:
   - Centralize share classification (`WEB_LINK`, `MEDIA_FILES`, `TEXT_NOTE`, `EMPTY`), URL extraction, `http`/`https` URL validation, and canonical browser package detection in a pure Kotlin object with **zero Android framework or `android.util.Log` imports** so it can be thoroughly unit-tested with plain JUnit.
   - Classification rules:
     - `ACTION_SEND_MULTIPLE` with `uriCount > 0` → `MEDIA_FILES`.
     - Valid web URL present + `uriCount == 0` → `WEB_LINK` (`hasFallbackPreviewUri = false`).
     - Valid web URL present + `uriCount > 0`:
       - If intent MIME type is `null`, blank, or starts with `text/` → `WEB_LINK` (`hasFallbackPreviewUri = true`).
       - If intent MIME type is `*/*` AND `uriCount == 1` → `WEB_LINK` (`hasFallbackPreviewUri = true`) regardless of source package (handles unlisted browsers and ROMs that omit `callingPackage`/`referrer`).
       - Otherwise (explicit non-text MIME type such as `image/*`, `video/*`, `audio/*`, `application/*`, or `*/*` with multiple URIs) → `MEDIA_FILES`.
     - No web URL + `uriCount > 0` → `MEDIA_FILES`.
     - Plain text present → `TEXT_NOTE`.
     - Otherwise → `EMPTY`.
2. **Eager Bounded Fallback Preview Capture (`BookmarkFileCloner.clonePreviewThumbnail`)**:
   - Android revokes temporary `FLAG_GRANT_READ_URI_PERMISSION` as soon as `BookmarkReceiverActivity` calls `finishAndRemoveTask()`. Therefore, when a `WEB_LINK` share has a fallback preview URI, `BookmarkQuickSaveBottomSheet.performSave()` captures a downsampled JPEG copy (`maxDimPx = 400`, streaming byte cap `5 MB`) into `filesDir/bookmarks/thumbnails/preview_fallback_<uuid>.jpg` **before** dismissing the sheet and handing off to `BookmarkRepository.enrichBookmarkAsync()`.
   - Any `SecurityException`, non-image stream, decode failure, or oversized stream is safely ignored (returns `null`) without blocking the Web Link save.
3. **Fallback Lifecycle & Cleanup (`BookmarkRepository.enrichBookmarkAsync`)**:
   - `enrichBookmarkAsync(bookmark, fallbackPreviewPath)` runs `BookmarkMetadataScraper.scrape(context, url)` on `Dispatchers.IO`.
   - If the bookmark already has a `thumbnailPath` or `faviconPath` (e.g., duplicate URL update), or if scraping returns a `thumbnailPath` or `faviconPath`, `fallbackPreviewPath` is deleted from disk immediately.
   - If scraping fails to obtain both `thumbnailPath` and `faviconPath` (or throws), and the bookmark has neither, `fallbackPreviewPath` is persisted on `faviconPath` (which `BookmarkAdapter.loadThumbnail()` renders cleanly inside `bg_squircle_file_bubble` with `FIT_CENTER`, and `BookmarkRepository.deleteBookmark()` automatically deletes upon bookmark removal).
4. **URL Scheme Guard (`BookmarkHubActivity.openInBrowser` & `BookmarkReaderActivity`)**:
   - Validate `BookmarkShareClassifier.isValidWebUrl(url)` (`http` or `https` scheme with non-blank host) before launching `Intent.ACTION_VIEW` to enforce NFR-04.
5. **No New Layouts or Dependencies**:
   - No UI layout changes are needed on Mobile or Android TV; existing Quick Save and Hub UI (including TV focus/readability states) remain intact.
   - Checked `app/src/foss` and `app/src/tv`: no bookmark source or layout overrides exist in flavour source sets.

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/util/BookmarkShareClassifier.kt` — Pure share-intent classification & URL validation
- **What:** Classifies incoming share payloads into `WEB_LINK`, `MEDIA_FILES`, `TEXT_NOTE`, or `EMPTY`, extracts `http`/`https` URLs from shared text, validates web URLs, and maintains the canonical set of Android browser package names.
- **Key details:**
  - `enum class BookmarkShareKind { WEB_LINK, MEDIA_FILES, TEXT_NOTE, EMPTY }`
  - `data class ShareClassification(val kind: BookmarkShareKind, val url: String?, val hasFallbackPreviewUri: Boolean)`
  - `fun classify(action: String?, mimeType: String?, extractedUrl: String?, plainText: String?, uriCount: Int): ShareClassification`
  - `fun extractUrlFromText(text: String?): String?`
  - `fun isValidWebUrl(url: String?): Boolean`
  - `fun isBrowserPackage(pkg: String?): Boolean`
  - Zero Android framework imports (pure JVM / Kotlin stdlib + `java.net.URI` / `java.util.regex.Pattern`) for plain JUnit execution.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/bookmarks/BookmarkShareClassifierTest.kt` — Unit tests for share classification & URL validation
- **What:** Plain JUnit 4 tests covering all classification scenarios, URL extraction/validation edge cases, and browser package detection.
- **Key details:** Tests `text/plain` + URL + favicon URI, `null` MIME + URL + favicon URI, `*/*` + URL + single URI from browser, `image/jpeg` + URL in caption, `ACTION_SEND_MULTIPLE` + URL, pure file share, pure text note, empty payload, malformed/non-http URLs (`file://`, `javascript:`, `content://`).

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkReceiverActivity.kt` — Pass share action & MIME type, delegate URL extraction
- **What:** Forward `incomingIntent.action` and `incomingIntent.type` to `BookmarkQuickSaveBottomSheet.newInstance(...)` and use `BookmarkShareClassifier.extractUrlFromText(rawText)`.
- **Key details:**
  - Lines 49, 61–69: Pass `shareAction = action` and `shareMimeType = incomingIntent.type` into `BookmarkQuickSaveBottomSheet.newInstance(...)`.
  - Lines 111–121: Replace local `extractUrlFromText()` with `BookmarkShareClassifier.extractUrlFromText(rawText)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkQuickSaveBottomSheet.kt` — Use classifier for title, save routing, fallback preview capture, and fix duplicate toast
- **What:** Route `performSave()` and default title derivation through `BookmarkShareClassifier`, capture bounded fallback preview thumbnail for `WEB_LINK` shares that include a URI, pass it to `enrichBookmarkAsync`, and remove the duplicate toast.
- **Key details:**
  - Add fields `private var shareAction: String? = null` and `private var shareMimeType: String? = null` and parameters in `newInstance(...)` (lines 310–333).
  - Compute `classification = BookmarkShareClassifier.classify(shareAction, shareMimeType, sharedUrl, sharedText, sharedUris.size)`.
  - `onViewCreated()` (lines 94–119):
    - When `classification.kind == BookmarkShareKind.WEB_LINK`, do not fall back to `sharedUris.firstOrNull()?.lastPathSegment` for `defaultTitle`; use `initialTitle` or domain/site name.
    - Only run the async title pre-fetch when `classification.kind == BookmarkShareKind.WEB_LINK`.
  - `performSave()` (lines 228–308):
    - Switch on `classification.kind`:
      - `WEB_LINK`: If `classification.hasFallbackPreviewUri && sharedUris.isNotEmpty()`, capture `fallbackPreviewPath = BookmarkFileCloner.clonePreviewThumbnail(context, sharedUris.first())`. Save `BookmarkEntity` with `url = url`, `filePath = null`, `contentType = BookmarkContentType.LINK`. Call `repo.enrichBookmarkAsync(saved, fallbackPreviewPath)`. Show **one** `Toast.makeText(...)` (remove duplicate toast currently on lines 281 and 284).
      - `MEDIA_FILES`: Existing `sharedUris` cloning loop unchanged.
      - `TEXT_NOTE`: Existing `sharedText` save unchanged.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/util/BookmarkFileCloner.kt` — Add bounded fallback preview thumbnail cloner
- **What:** Add `suspend fun clonePreviewThumbnail(context: Context, uri: Uri, maxBytes: Long = 5L * 1024 * 1024, maxDimPx: Int = 400): String?`.
- **Key details:**
  - Runs on `Dispatchers.IO`.
  - Reads bytes from `context.contentResolver.openInputStream(uri)` up to `maxBytes` (aborts and returns `null` if stream exceeds `maxBytes` or cannot be opened).
  - Decodes bounds via `BitmapFactory.decodeByteArray(..., inJustDecodeBounds = true)`, validates `outWidth > 0 && outHeight > 0`, computes `calculateInSampleSize(bounds, maxDimPx, maxDimPx)`, decodes downsampled `Bitmap`, compresses as JPEG (quality 85) into `File(getThumbnailDir(context), "preview_fallback_${UUID.randomUUID()}.jpg")`, recycles bitmap, and returns `absolutePath`.
  - Catches `Exception` / `SecurityException` / `OutOfMemoryError`, deletes any partial output file, and returns `null`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/db/BookmarkRepository.kt` — Fallback preview lifecycle & canonical browser package list
- **What:** Update `enrichBookmarkAsync()` to accept `fallbackPreviewPath: String? = null` with automatic retention-on-failure and cleanup-on-success, and delegate `isBrowserPackage()` to `BookmarkShareClassifier.isBrowserPackage()`.
- **Key details:**
  - Line 171 (`isBrowserPackage`): Delegate to `BookmarkShareClassifier.isBrowserPackage(pkg)`.
  - Lines 237–253 (`enrichBookmarkAsync`):
    - Add parameter `fallbackPreviewPath: String? = null`.
    - Helper to safely delete `fallbackPreviewPath` if non-null.
    - After `BookmarkMetadataScraper.scrape(context, url)`:
      - Determine `resolvedThumb = meta.thumbnailPath ?: bookmark.thumbnailPath`.
      - Determine `resolvedFavicon = meta.faviconPath ?: bookmark.faviconPath`.
      - If `resolvedThumb == null && resolvedFavicon == null && !fallbackPreviewPath.isNullOrBlank()`:
        - Use `fallbackPreviewPath` as `resolvedFavicon`.
      - Else:
        - Delete `fallbackPreviewPath` (it is superseded by scraped or existing artwork).
      - Update bookmark in DAO.
    - In `catch (e: Exception)`:
      - If `bookmark.thumbnailPath.isNullOrBlank() && bookmark.faviconPath.isNullOrBlank() && !fallbackPreviewPath.isNullOrBlank()`, persist `bookmark.copy(faviconPath = fallbackPreviewPath)` in DAO; otherwise delete `fallbackPreviewPath`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkHubActivity.kt` — Guard browser intent scheme
- **What:** Validate `BookmarkShareClassifier.isValidWebUrl(url)` in `openInBrowser(item)` (lines 970–975) before starting `Intent.ACTION_VIEW`.
- **Key details:** Prevents non-`http`/`https` schemes from being passed to `ACTION_VIEW` (NFR-04).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkReaderActivity.kt` — Guard browser intent scheme
- **What:** Validate `BookmarkShareClassifier.isValidWebUrl(url)` in `btnOpenInBrowser` click listener (line 119) before starting `Intent.ACTION_VIEW`.

## Data Model
- **No Room schema or migration changes required.** `BookmarkEntity` already has `url: String?`, `filePath: String?`, `thumbnailPath: String?`, `faviconPath: String?`, and `contentType: String`.
- **No SharedPreferences changes** (no `SettingsBackupManager` update needed).
- **No new string resources or drawable icons** (no translation sync or icon registration needed).

## Dependencies
- None. Uses existing Kotlin stdlib, AndroidX, Coroutines, and Room dependencies.

## Test Plan
### Automated Unit Tests
- Run `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.bookmarks.BookmarkShareClassifierTest"`
- Verify:
  - FR-01: `text/plain` + URL + preview URI → `WEB_LINK` (`hasFallbackPreviewUri = true`)
  - FR-01: `null` MIME + URL + preview URI → `WEB_LINK` (`hasFallbackPreviewUri = true`)
  - FR-01: `*/*` + URL + 1 URI (any or null source package) → `WEB_LINK` (`hasFallbackPreviewUri = true`)
  - FR-01: `*/*` + URL + 2 URIs → `MEDIA_FILES`
  - FR-01: `image/jpeg` + URL in caption + 1 URI → `MEDIA_FILES`
  - FR-01: `application/pdf` + URL in caption + 1 URI → `MEDIA_FILES`
  - FR-01: `ACTION_SEND_MULTIPLE` + URL + 2 URIs → `MEDIA_FILES`
  - FR-01: URL only (no URIs) → `WEB_LINK` (`hasFallbackPreviewUri = false`)
  - FR-01: Plain text only → `TEXT_NOTE`
  - NFR-04: `isValidWebUrl` accepts `http://` and `https://` with valid host, rejects `file://`, `content://`, `javascript:`, blank/malformed strings.
- Run build check: `./gradlew assembleMobileGoogleDebug` (and verify compilation across flavours if needed).

### Manual Verification (Mobile & Android TV)
1. **Browser share with favicon/preview (Chrome & Firefox):** Share a web page → **"Bookmark with UFM"** → Save. Verify:
   - Single "saved" toast appears.
   - Bookmark appears in Smart Bookmarks Hub with domain subtitle (not file size) and scraped thumbnail/favicon.
   - Tapping the bookmark opens Reader Mode (if article text cached) or the URL in the default browser — never the image viewer.
   - No orphaned `preview_fallback_*.jpg` file remains in `files/bookmarks/thumbnails/` after scraping succeeds.
2. **Offline browser share with preview:** Enable airplane mode → share a web page from Chrome → **"Bookmark with UFM"** → Save. Verify:
   - Bookmark saves immediately as a Web Link with the URL.
   - Captured preview image is displayed as the bookmark's favicon/thumbnail.
   - Re-enable network and tap bookmark → opens the URL in the default browser.
   - Delete bookmark → confirm fallback file is deleted from `files/bookmarks/thumbnails/`.
3. **Media share with URL in caption:** Share an image (`image/*`) with a URL in the caption text → **"Bookmark with UFM"** → Save. Verify it saves as an Image bookmark and opens in the image viewer on tap.
4. **Android TV:** Verify Bookmark Hub D-pad navigation and dialogs remain compliant with Focused (yellow), Selected/Checked, and Unfocused readability standards.

## Risks & Mitigations
- **Temporary URI permission revocation before fallback capture:** Capturing `clonePreviewThumbnail()` inside `BookmarkQuickSaveBottomSheet.performSave()` *before* `dismiss()` / `finishAndRemoveTask()` guarantees the grant is still valid. If a caller never granted read permission, `SecurityException` is caught and returns `null` cleanly.
- **Oversized or non-image preview URI causing OOM or disk bloat:** Enforcing a `5 MB` read cap + `BitmapFactory` `inSampleSize` downsampling to `400px` bounds both RAM and disk usage, and `enrichBookmarkAsync()` deletes the fallback file whenever scraping succeeds or the bookmark already has artwork.
- **Browsers sending `*/*` instead of `text/plain` when attaching a preview:** Handled by the `mimeType == "*/*" && uriCount == 1` rule in `BookmarkShareClassifier` (works for all browsers including unlisted ones and ROMs that omit `callingPackage`), while explicit `image/*`, `video/*`, `audio/*`, `application/*`, and multi-URI shares still preserve file shares.
- **Plain JUnit test failure from Android `Log`:** Keeping `BookmarkShareClassifier` free of `android.util.Log` and Android framework types ensures fast, reliable JVM unit tests.
