# Code Review: Separate Favorite Folder Navigation from Last Opened Location

## Summary
The diff is focused, minimal, and faithful to [plan.md](file:///F:/Share/UFM/.plans/plan.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md). All external Favorite shortcut launch paths carry `EXTRA_FROM_FAVORITE_SHORTCUT = true`, legacy shortcuts continue working via `intent.hasExtra("favId")`, both standalone browsers skip `recordCurrentLocation()`, and broken-Favorite redirects propagate the isolation extra to `StorageBrowserActivity`. There are **0 Critical** and **0 Major** findings; **2 Minor** findings and **1 Suggestion** are noted below and ready to apply before `T007`.

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- **[NetworkBrowserActivity.kt:702-751]** Duplicated `StorageBrowserActivity` missing-share redirect block across 3 branches (missing `shareId`, missing online share, missing network share) — copy-pasted redirect logic increases drift risk when propagating `EXTRA_FROM_FAVORITE_SHORTCUT`. — *Suggested fix: extract a small local helper `redirectToStorageBrowserUnavailable()` inside `onCreate()` (or private method on `NetworkBrowserActivity`) and call it from all 3 branches.*
- **[LastLocationManager.kt:436-441]** `CreateShortcutActivity` was added to `isRecordableGenericActivity()` (line 283) but omitted from `resolveStartIntent()`'s stale-entry self-heal guard (lines 436–441). — *Suggested fix: add `className == "za.kilowatch.ultimatefilemanager.shortcuts.CreateShortcutActivity"` alongside `FavoriteShortcutActivity` for symmetry.*

### 🔵 Suggestions
- **[LastLocationManager.kt:35-46]** Replace the inline `"favId"` literal inside `isFromFavoriteShortcut()` with a documented `const val LEGACY_EXTRA_FAV_ID = "favId"` constant so the backward-compatibility contract is explicit in one place.

### Verified Non-Issues
- **`StorageBrowserActivity.onResume()` keeping `EXTRA_FROM_FAVORITE_SHORTCUT` after showing the snackbar:** Intentional — if the user stays on the redirected home screen and backgrounds the app, their previously saved **Last Opened Location** stays intact. Navigating into any folder/storage from the home screen launches a new `Activity` without the extra, automatically resuming normal tracking.
- **`NetworkBrowserActivity.btnReturnMainMenu` (line 1225):** Explicitly calls `recordStorageBrowser(this)` on user-initiated return to the main menu, matching FR-08.
- **No flavour/resource/string changes:** All edits are in `app/src/main/java` shared across Google, Amazon, and FOSS flavours.

## Checklist Coverage
- **Kotlin Correctness:** Clean (no `!!`, no raw catches, no main-thread blocking). 1 suggestion for constant naming.
- **Coroutines & Flow:** N/A (no coroutine changes).
- **XML Views, Layouts & UFMStandard:** N/A (no layout changes).
- **Android Lifecycle & Architecture:** Clean (relies on `activity.intent` preserved across viewer returns, backgrounding, and process death; no leaks or Fragment Activity casts).
- **Performance:** Clean (`isFromFavoriteShortcut` is a constant-time boolean + map key lookup).
- **UFM Conventions, Flavours & R8:** Clean (no new dependencies, icons, tiles, prefs, strings, or R8 rules). 1 minor symmetry fix in `resolveStartIntent()`.
- **Tests:** Pending `T007` and `T008` (executed immediately after this review).

## Verdict
**Approve with minor fixes** — apply the 2 minor fixes and 1 suggestion, then proceed to `T007`–`T009`.
