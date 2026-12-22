# Code Review: Android TV Media Manager Edit Mode Toolbar Overlap Fix

## Summary
The diff across `activity_media_gallery_tv.xml` and `MediaGalleryActivity.kt` cleanly fixes the root cause (missing `ConstraintLayout` `Barrier` causing content to collapse underneath the translucent `layoutSelectionBar`, plus `layoutControls` remaining visible during TV edit mode). One minor performance/clarity issue and three small suggestions were identified around focus handoff scoping, defensive guards, and method readability. All findings are approved for fixing prior to running T005.

*(Note: Lines 380–386 on `fabPaste` in `activity_media_gallery_tv.xml` were pre-existing working-tree changes unrelated to this task and were left untouched.)*

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- **[MediaGalleryActivity.kt:1217-1218]** `wasSelectionVisible` and `focusedBefore = currentFocus` are read unconditionally on every `updateEditModeUI()` call, including on Mobile (`!isTv`) where they are never used. — *Suggested fix: Read them only when `isTv` is true.*
- **[MediaGalleryActivity.kt:1284-1295]** Inside the `post { ... }` callbacks, `target.requestFocus()` and `btnSelectMode?.requestFocus()` do not re-check `isAttachedToWindow && visibility == View.VISIBLE` (which could change between posting and the next frame during rapid enter/exit toggling or album navigation). — *Suggested fix: Guard both `isAttachedToWindow` and `visibility == View.VISIBLE` inside the posted block.*

### 🔵 Suggestions
- **[MediaGalleryActivity.kt:1280-1299]** Extract the transition-only TV focus handoff into a dedicated `updateTvEditModeFocus(...)` helper so `updateEditModeUI()` stays concise and easier to read.
- **[MediaGalleryActivity.kt:1291-1297]** When exiting edit mode on TV (`wasSelectionVisible && !active`), if `btnSelectMode` is null or not visible, fall back to focusing the currently active `RecyclerView` (`recyclerDrillDown`, `recyclerItems`, or `recyclerAlbums`) so focus is never stranded.
- **[MediaGalleryActivity.kt:1204-1211]** Simplify `isViewInside` with idiomatic Kotlin traversal (`var current: View? = view`) without the redundant `?: return false` on the variable initializer.

## Checklist Coverage
- **Kotlin Correctness:** Findings noted (2 minor, 1 suggestion). No `!!` assertions, no raw `Exception` catches, no blocking calls on main thread.
- **Coroutines & Flow:** Clean (no coroutine changes in diff).
- **XML Views, Layouts & UFMStandard:** Clean — `barrier_top_bar` and `barrier_header` exactly match `activity_file_browser_tv.xml`.
- **Android Lifecycle & Architecture:** Clean — `post` blocks check `!isFinishing && !isDestroyed`; minor `isAttachedToWindow` guard recommended above.
- **Performance:** Minor unnecessary `currentFocus` lookup on Mobile noted above.
- **UFM Conventions, Flavours & R8:** Clean — no overrides in `app/src/foss/res/` or `app/src/tv/res/`, no new/modified strings, no R8 changes.
- **Tests:** Build verification (T005) and device/manual verification (T006) pending.

## Verdict
Approve with minor fixes (applying all minor findings and suggestions now before T005).
