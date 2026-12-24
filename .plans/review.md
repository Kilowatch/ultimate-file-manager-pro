# Code Review: Fix Smart Bookmarks Saving Browser Preview/Favicon Instead of Web URL (Issue #102)

## Summary
The implementation cleanly isolates share-intent classification into pure-Kotlin `BookmarkShareClassifier`, adds bounded fallback preview capture in `BookmarkFileCloner`, wires fallback retention/cleanup into `BookmarkRepository.enrichBookmarkAsync()`, and guards `ACTION_VIEW` browser launches against non-`http(s)` schemes. No Critical issues were found; one Major resource-cleanup edge case on coroutine cancellation, two Minor issues (structured concurrency `CancellationException` handling and trailing punctuation in URL extraction), and one Suggestion (preserving alpha transparency for PNG favicons) were identified and applied.

## Findings

### 🔴 Critical
None.

### 🟠 Major
- **[BookmarkQuickSaveBottomSheet.kt:245-268]** If `viewLifecycleOwner.lifecycleScope` is cancelled after `clonePreviewThumbnail()` writes a fallback file to disk but before `repo.enrichBookmarkAsync()` takes ownership of it, the `preview_fallback_*.png/.jpg` file would remain orphaned in `filesDir/bookmarks/thumbnails/`. — *Suggested fix: Track ownership and delete `fallbackPreviewPath` if `enrichBookmarkAsync()` is not reached (e.g., on `CancellationException` or error).*

### 🟡 Minor
- **[BookmarkRepository.kt:251 & BookmarkFileCloner.kt:91]** `catch (e: Exception)` catches `kotlinx.coroutines.CancellationException` without rethrowing, violating Kotlin structured concurrency best practices. — *Suggested fix: Explicitly rethrow `CancellationException` (after deleting any partial `destFile` in `clonePreviewThumbnail`).*
- **[BookmarkShareClassifier.kt:26-62]** `extractUrlFromText()` can include trailing sentence punctuation (e.g., `.`, `,`, `;`, or unmatched `)`) when a URL is embedded inside prose like `"Check https://example.com/post."`. — *Suggested fix: Trim trailing sentence punctuation and unmatched closing parentheses before validating the candidate URL.*

### 🔵 Suggestions
- **[BookmarkFileCloner.kt:79-85]** Browser favicons frequently use alpha transparency (PNG/WebP/ICO). Compressing them unconditionally as JPEG turns transparent backgrounds solid black on the Bookmark Hub squircle card. — *Suggested fix: Compress as PNG (`preview_fallback_<uuid>.png`) when `bmp.hasAlpha()` is true, and JPEG otherwise.*

## Checklist Coverage
- **Kotlin Correctness:** Clean (zero `!!`, explicit nullability, pure value types).
- **Coroutines & Flow:** 1 Major + 1 Minor finding (cancellation cleanup and `CancellationException` rethrow — applied).
- **XML Views, Layouts & UFMStandard:** N/A (no layouts modified; existing Mobile/TV layouts untouched).
- **Android Lifecycle & Architecture:** Clean (no Activity casts, URI read occurs before `dismiss()` / `finishAndRemoveTask()`).
- **Performance:** Clean (5 MB stream cap + `BitmapFactory` `inSampleSize` downsampling to 400px on `Dispatchers.IO`).
- **UFM Conventions, Flavours & R8:** Clean (no `foss`/`tv` overrides affected, no new strings/icons/deps/R8 rules).
- **Tests:** `BookmarkShareClassifier` has zero `android.util.Log` or Android framework imports; unit tests scheduled in T008.

## Verdict
Approve with minor fixes (all 4 findings applied immediately as pre-approved under `/implement`).
