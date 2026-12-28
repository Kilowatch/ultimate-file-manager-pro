# Code Review: Reliable Recent Files Refresh Fix & Custom Canvas Mode Support (Mobile)

## Summary
The lifecycle fix (`isActivityResumed` + `repeatOnLifecycle(STARTED)` + `StorageAdapter` layout-safe fallback), Main Menu return refresh, and layout-gated Settings visibility (`SettingsActivity` + `StorageIndexerActivity` + Settings Search `originalVisibilities`) compiled cleanly with zero Critical/High/Medium defects. Two parallel review passes identified **1 High**, **4 Medium**, and **4 Low** findings (primarily around Custom Canvas Undo/Redo sync, `NestedScrollView` scroll handoff, adaptive button contrast, compact `2×2` header spacing, Add Card bottom-sheet scrolling/scrollbars, Normal Mode long-press, and idle observer teardown when the canvas card is deleted). All 9 findings are pre-approved per `[T013]` and remediated in full.

---

## Findings

### 🟠 Major (High / Medium)
1. **[CustomCanvasController.kt:458-467, 502-516, 760-767]** Undo/Redo broken with `recents_canvas_card_removed` — Undoing an Add Card immediately re-inserted `RECENT_FILES` inside `renderGrid()`, and undoing/redoing a Delete left `recents_canvas_card_removed` out of sync. *Fix: Added `syncRecentsRemovedFlag(oldState, newState)` in `performUndo()` and `performRedo()` before `renderGrid()` and invoked `onHomeRecentSettingChanged?.invoke()`.*
2. **[CustomCanvasCardBinder.kt:186-215]** Nested scroll conflict between `recyclerCanvasRecentFiles` and parent `NestedScrollView` — `isNestedScrollingEnabled` defaulted to `true` and `dy` used view-local `e.y`. *Fix: Set `recycler.isNestedScrollingEnabled = false` and tracked `e.rawY`.*
3. **[CustomCanvasCardBinder.kt:150-177]** Adaptive contrast & `TileColorManager` overrides not applied to `btnCanvasRecentViewAll`, `btnHomeRecentAction`, `progressHomeRecents`, `customTitle`, `iconColor`, `showTitle`, and `showIcon`. *Fix: Loaded `TileColorManager.getTileColor(...)` and applied resolved `primaryText` / `iconColor` / title visibility.*
4. **[CanvasModels.kt:25-28 & item_canvas_card_recent_files.xml:21-95]** `S2x2` card width severely truncated the Recent Files header when `btnCanvasRecentViewAll` was visible. *Fix: Hid `btnViewAll` when `card.spanX <= 2` (tapping the card header still opens `RecentFilesActivity`).*
5. **[sheet_canvas_add_card.xml:2-359]** Adding the 5th static card pushed the non-scrollable sheet past portrait/landscape viewport height, and `rvAllMainMenuTiles` omitted `UFMStandard` §5 fading vertical scrollbars. *Fix: Wrapped sheet body in `NestedScrollView` (`fillViewport="true"`, `scrollbars="vertical"`, `fadeScrollbars="true"`) and added fading vertical scrollbars to `rvAllMainMenuTiles`.*

### 🟡 Minor (Low)
6. **[StorageBrowserActivity.kt:7509-7516 & CustomCanvasController.kt:759-767]** Background recents observation/scanning continued in Custom Canvas after the Recent Files card was deleted. *Fix: Gated `CUSTOM_CANVAS` in `shouldShowHomeRecentFiles()` on `!RecentsSettingsManager.isCanvasCardRemoved(this)` and invoked `onHomeRecentSettingChanged?.invoke()` in `onCardRemoved()`.*
7. **[CustomCanvasController.kt:591-602]** Re-enabling a hidden Recent Files card via Add Card showed a misleading `"already on your canvas"` Toast. *Fix: Captured `wasEnabled` before `setShowOnHomePageEnabled(activity, true)`.*
8. **[CustomCanvasView.kt:155-183 & HomeRecentFilesListAdapter.kt:157-170]** Normal Mode long-press on recent file rows was consumed by the row instead of entering Custom Canvas Edit Mode. *Fix: Added optional `onItemLongClick` callback on `HomeRecentFilesListAdapter` forwarding long-presses in Custom Canvas to `onCardLongPress(card)`.*
9. **[CustomCanvasController.kt:57-67 & CustomCanvasCardBinder.kt:234-281]** Missing `release()` hook on `CustomCanvasController` for `onDestroy()` / leaving Custom Canvas, and hidden `RecyclerView` retained previous `Ready` items when transitioning to `Empty`/`PermissionRequired`/`TrackingDisabled`. *Fix: Added `CustomCanvasController.release()` called in `StorageBrowserActivity.onDestroy()` and cleared `binding.adapter.submitList(emptyList())` when leaving `Ready`.*

## Verdict
**Approved — all 9 findings remediated.** Ready for unit tests (`[T014]`), mobile debug build (`[T015]`), changelog (`[T016]`), translation sync (`[T017]`), commit (`[T018]`), and Reddit post update (`[T019]`).
