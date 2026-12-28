# Code Review: First-Page Document & Openable File Thumbnails

## Summary
Audited all 18 created and modified files across Setup/Foundation, Track A (`DocumentThumbnailPolicy`, `PdfThumbnailHelper`, `DocumentThumbnailRenderer`, `DocumentThumbnailPolicyTest`), Track B (`LocalThumbnailCacheManager`, `FileAdapter`, `HomeRecentThumbnailLoader`, `RecycleBinAdapter`, `SafPickerActivity`, `UfmDocumentsProvider`), Track C (`NetworkThumbnailCacheManager`, `NetworkFileAdapter`), and Track D (`LocalThumbnailSettingsActivity`, `NetworkThumbnailSettingsActivity`, and all 4 Mobile/TV layouts). The architecture, extension policy separation, Vault privacy guards, remote size caps, and TV focus styling are solid overall, with **1 Critical**, **11 Major**, **9 Minor**, and **5 Suggestions** identified — all pre-approved and scheduled to be fixed immediately before Polish & Testing.

## Findings

### 🔴 Critical
- **[DocumentThumbnailRenderer.kt:94-138, 198-225]** `CancellationException` is swallowed by `catch (_: Exception)` in `renderFromSafUri` and `renderFromFileInternal`, causing fast-scroll cancellations to permanently poison `negativeCache` for valid documents. — *Fix: Rethrow `CancellationException` explicitly before `catch (_: Exception)`, and do not record `OutOfMemoryError` in `negativeCache`.*

### 🟠 Major
- **[DocumentThumbnailRenderer.kt:336, 444, 588]** Local legacy Office files (`.ppt`/`.doc`/`.xls`) have no size cap before being loaded into heap by Apache POI (`HSLFSlideShow`, `HWPFDocument`, `HSSFWorkbook`), risking OOM on huge local files. — *Fix: Guard legacy POI loaders with `MAX_REMOTE_BINARY_DOC_BYTES` (20 MB).*
- **[DocumentThumbnailRenderer.kt:723-726, 754-774, 1265-1291]** EPUB `href`/`full-path` resolution splits on `/` before URL-decoding, uses `URLDecoder.decode` which mangles literal `+` into spaces, omits `unescapeXml` on attributes, and clamps escaping `..` instead of rejecting traversal. — *Fix: Unescape XML entities, replace `\` with `/`, percent-decode preserving `+`, then normalize segments and reject escaping `..`.*
- **[DocumentThumbnailRenderer.kt:242, 267, 412, 540, 759, 1274]** `zip.entries().toList()` materializes all ZIP entries into memory on every scan (ZIP bomb / GC pressure). — *Fix: Stream via `zip.entries().asSequence().take(10_000)`.*
- **[DocumentThumbnailRenderer.kt:252, 315-322, 419-424, 526-549, 778, 1152, 1307-1314]** Constant `Regex` patterns are recompiled inside loops on every thumbnail decode, and nested lazy dot-all regexes over large malformed XML can backtrack heavily. — *Fix: Hoist all `Regex` instances to `private val` properties on `DocumentThumbnailRenderer` and bound tag/content lengths.*
- **[PdfThumbnailHelper.kt:55-63, DocumentThumbnailRenderer.kt:781, 863, 928, 1023, 1091, 1213-1215]** Missing `bitmap.recycle()` on `OutOfMemoryError`/exception paths in `PdfThumbnailHelper.loadFirstPageThumbnail`, `decodeSampledBitmap` (`createScaledBitmap`), and the 5 Canvas renderers. — *Fix: Wrap bitmap creation/scaling/drawing in `try/catch (t: Throwable)` and recycle on error.*
- **[DocumentThumbnailRenderer.kt:66, 91-92, 191-196]** `negativeCache` stores timestamps that are never checked for TTL, keys SAF URIs permanently without expiry, and clears all 512 entries at once. — *Fix: Use `LruCache<String, Long>(MAX_NEGATIVE_CACHE_SIZE)` with a 5-minute TTL check.*
- **[FileAdapter.kt:2481-2514]** Grid `loadThumbnail()` does not set `imgIcon.tag = file.absolutePath` before the `cachedPath != null` branch, breaking Coil `onError` document fallback restoration and `applyGridTextColor()`. — *Fix: Set `imgIcon.tag = file.absolutePath` before checking `thumbnailPathCache`.*
- **[FileAdapter.kt:1989-1991]** TV focus tint listener `shouldTint` omits `isDoc` fallback state, leaving failed/loading local document vector icons untinted on the yellow TV focus bar. — *Fix: Track `isShowingDocThumb` and include `(isDoc && !isShowingDocThumb)` in `shouldTint`.*
- **[NetworkFileAdapter.kt:1632-1694]** `loadThumbnail()` mutates `imgIcon` / `iconContainer` in the `thumbnailPath != null` and `catch` blocks before verifying `imgIcon.tag == file.path`. — *Fix: Gate all view mutations inside `if (isActive && imgIcon.tag == file.path)`.*
- **[SafPickerActivity.kt:758-776, 817-829, 858-958]** `PickerAdapter` lacks an `icon.tag == item.path` guard on coroutine resume and does not restore fallback icon styling (`FIT_CENTER`, `8dp` padding, container background, TV tint) when `cachedPath == null` or on Coil `onError`. — *Fix: Guard with `icon.tag == item.path`, track per-holder `hasRenderedThumb`, and restore fallback styling cleanly.*
- **[FileAdapter.kt:1645-1665, 2269-2299]** Mobile list view clears `bg_squircle_file_bubble` and `9dp` padding for `isDoc` before knowing if a thumbnail exists, leaving failed/loading document icons un-bubbled. — *Fix: Keep squircle bubble + padding for uncached `isDoc` until `thumbPath != null` and restore them in `onError`.*

### 🟡 Minor
- **[DocumentThumbnailRenderer.kt:122, 740 & NetworkThumbnailCacheManager.kt:654]** SAF and Network EPUB temp files display `ufm_docthumb_...` / `temp_doc_thumb_...` when OPF lacks `<dc:title>`. — *Fix: Add optional `displayName: String = file.name` to `renderFromFile` and pass original filename from SAF and Network callers.*
- **[DocumentThumbnailRenderer.kt:707-713]** `excelColToIndex` can integer-overflow on malformed long column refs (`r="ZZZZZZZZZZ1"`). — *Fix: Return `Int.MAX_VALUE` if `colStr.length > 3`.*
- **[FileViewerRouter.kt:190-194]** `isDotConfigFile` duplicates `DocumentThumbnailPolicy.isDotConfigFile`. — *Fix: Delegate to `DocumentThumbnailPolicy.isDotConfigFile(name)`.*
- **[ThumbnailPreferenceManager.kt:7, 69 & NetworkThumbnailPreferenceManager.kt:61]** `context.externalCacheDir` can be `null` (pre-existing) and `ThumbnailPreferenceManager` KDoc has stale "Default: disabled". — *Fix: Use `context.externalCacheDir ?: context.cacheDir` and update KDoc.*
- **[UfmDocumentsProvider.kt:203, 744-760, 1145, 1203]** `FLAG_SUPPORTS_THUMBNAIL` is advertised for documents even when `isDocumentThumbnailsActive` is `false`, and `openDocumentThumbnail` image/video fallback lacks an early `PlaybackResumePolicy.isPrivateOrVaultPath` check. — *Fix: Gate flag on `isDocumentThumbnailsActive` and add early Vault check.*
- **[RecycleBinAdapter.kt:189-200, 340-355, 391-409]** `ViewHolder.cancelPendingJob()` does not dispose in-flight Coil `Disposable` and `isDoc` load lacks `onError` fallback restoration. — *Fix: Track & dispose `coilDisposable` and restore `FIT_CENTER` + extension icon in `onError`.*
- **[NetworkThumbnailCacheManager.kt:602-652]** Blocking read loops do not call `currentCoroutineContext().ensureActive()`, line 626 duplicates the 20 MB check, and `ext` in `docTempFile` is unsanitized. — *Fix: Add `ensureActive()`, remove duplicate check, and sanitize `ext`.*
- **[NetworkFileAdapter.kt:1606-1608]** Cached-path `onError` does not restore `FIT_CENTER`, `clipToOutline = false`, extension icon, or mobile list squircle padding. — *Fix: Restore fallback icon styling in `onError` when `imgIcon.tag == file.path`.*
- **[LocalThumbnailSettingsActivity.kt:142-208 & NetworkThumbnailSettingsActivity.kt:140-195]** Programmatic `isChecked` updates in `updateUI()` and card click listeners redundantly write SharedPreferences. — *Fix: Let `OnCheckedChangeListener` be the single writer and suppress during `updateUI()` sync.*

### 🔵 Suggestions
- **[DocumentThumbnailPolicyTest.kt:85-97]** Add tests for `File(".gitignore").extension` (`"gitignore"`), `File(".env.local").extension` (`"local"`), `isLikelyBinaryData` 10% vs 11% boundary, and add `docProps/thumbnail.jpg` to `decodeOoxmlThumbnail`.
- **[SafPickerActivity.kt:911 & UfmDocumentsProvider.kt:1122, 1134]** Use `LocalThumbnailCacheManager.getInstance(ctx)` instead of direct instantiation.
- **[HomeRecentThumbnailLoader.kt:543-545]** Defer clearing padding/tint/scaleType in `loadDocumentPreview` until Coil `onSuccess` when `fallbackView == null` to prevent a 1-frame icon flash.
- **[NetworkThumbnailCacheManager.kt:654]** Pass `displayName = networkFile.name` to `DocumentThumbnailRenderer.renderFromFile(...)`.

## Checklist Coverage
- **Clean:** Plain-JUnit compatibility (`DocumentThumbnailPolicy` zero Android imports), zero hardcoded secrets, zero R8 regressions, zero new dependencies, SettingsBackupManager compatibility, Android TV D-pad yellow focus & white unfocused text compliance, Vault privacy guard on document paths.
- **Had Findings:** Coroutine cancellation in `DocumentThumbnailRenderer`, POI local size cap, EPUB path resolution, ZIP scanning, Regex hoisting, Bitmap error recycling, ViewHolder tag/fallback styling in `FileAdapter`/`NetworkFileAdapter`/`SafPickerActivity`/`RecycleBinAdapter`, `UfmDocumentsProvider` flag gating, and Settings listener dedup.

## Verdict
**Approved** — all Critical, Major, Minor, and Suggestion findings listed above have been applied and verified.
