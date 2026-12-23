# Code Review: Fix Vertically Stretched Folder Tiles in Grid View

## Summary
Reviewed all files created/modified in tasks `T001`–`T007` (`SquareFrameLayout.kt`, `item_file_grid.xml`, `item_file_grid_overlay.xml`, `FileNameDisplayHelper.kt`, `FileAdapter.kt`, `NetworkFileAdapter.kt`). The core architectural fix (`SquareFrameLayout` + deterministic `LinearLayout` / `SquareFrameLayout` replacing `ConstraintLayout` with `verticalBias=0.5` drift) is clean, minimal, and preserves every view ID and TV focus behavior. The review found **0 Critical**, **1 Major**, **2 Minor**, and **1 Suggestion** — all pre-approved by the user to be fixed before running `T008`.

## Findings

### 🔴 Critical
_None._

### 🟠 Major
- **[FileNameDisplayHelper.kt:232-235]** `textView.minLines = 2` is applied unconditionally for all `isGrid == true` calls, including **Overlay** mode (`item_file_grid_overlay.xml`) — in Overlay mode, the card height is already fixed to a 1:1 square by `SquareFrameLayout`, so forcing `minLines = 2` on short filenames stretches the `@drawable/gradient_bottom_shadow` band upward and unnecessarily covers extra thumbnail/icon area. — *Suggested fix: Gate `minLines = 2` on `GridTextPositionPreferenceManager.isBelow(context) && textView.maxLines > 1`, using `minLines = 1` for Overlay mode and single-line truncation modes.*

### 🟡 Minor
- **[FileAdapter.kt:1475-1495 & NetworkFileAdapter.kt:1071-1091]** Duplicated defensive grid height/margin/outline block across both adapters, plus per-`bind()` allocation of an anonymous `ViewOutlineProvider` and unconditional `card.invalidateOutline()` even when `card.radius` has not changed. — *Suggested fix: Cache the applied radius on the card (skipping `outlineProvider` allocation and `invalidateOutline()` when unchanged) and reuse the shared logic via a small helper in `ViewStyleManager`.*
- **[item_file_grid.xml:40 & item_file_grid_overlay.xml:40]** Decorative `imgClipboardBadge` is missing `android:contentDescription="@null"` (unlike the other corner badge icons updated during this refactor). — *Suggested fix: Add `android:contentDescription="@null"` to `imgClipboardBadge` in both grid layouts.*

### 🔵 Suggestions
- **[FileAdapter.kt:1499 & NetworkFileAdapter.kt:1095]** Guard `txtName.textSize` updates against the already-applied pixel size (via `TypedValue.applyDimension`) to avoid redundant `requestLayout()` passes on recycled grid items during fast scroll, and explicitly set `android:minLines="1"` on `txtFileName` in `item_file_grid_overlay.xml` for clarity.

## Checklist Coverage
- **Kotlin Correctness:** Clean (no `!!`, safe null handling, no blocking calls, no raw `Exception` catches).
- **Coroutines & Flow:** N/A (no coroutine code added/modified).
- **XML Views, Layouts & UFMStandard:** 1 Minor (`imgClipboardBadge` `contentDescription`). Zero `ConstraintLayout` references remain in grid item layouts.
- **Android Lifecycle & Architecture:** Clean (no Activity casts, no leaked references).
- **Performance:** 1 Minor (`ViewOutlineProvider` per-bind allocation) + 1 Suggestion (`textSize` layout guard).
- **UFM Conventions, Flavours & R8:** Clean (verified zero flavour overrides across `app/src/*/res/`; zero R8 or string changes).
- **Tests:** Clean (`SquareFrameLayout` has zero `android.util.Log` calls).

## Verdict
**Approve with fixes applied** — proceed to fix all findings (Major, Minor, and Suggestion) before running `T008`–`T011`.
