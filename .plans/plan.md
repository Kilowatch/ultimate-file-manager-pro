# Implementation Plan: Mobile Swipe Cleaner Mode for Image Viewer & Slideshow

**Spec Reference:** `.plans/spec.md` (GitHub Issue #101)

## Goals
Deliver a smooth, safe, **mobile-only** Tinder-style **Swipe Cleaner Mode** for both `ImageViewerActivity` and `SlideShowActivity` that satisfies all success criteria in `.plans/spec.md`:
- Top-right 3-dot overflow menu toggle in both Image Viewer and Slideshow (mobile-only, OFF by default, remembered independently across restarts and Settings Backup & Restore).
- Immediate, unmistakable visual mode indicator on open for both **Swipe Cleaner Mode** and **Normal Mode**.
- Complete disablement of normal viewer/slideshow interactions while Swipe Cleaner Mode is active (zoom, pan, normal paging, editing, auto-advance, transfer dialog), while preserving UFM's tap-to-toggle + auto-hiding HUD (`ControlsTimeoutManager`) with a direct **Disable Swipe Cleaner Mode** control in the HUD, and restoring exact existing Normal Mode behavior when disabled.
- Responsive 60fps card gestures: **Swipe Right** = Keep, **Swipe Left** = Queue for Deletion (with `ProtectedFilesManager` guard), **Swipe Down** = Skip to Next, **Swipe Up** = Go Back to Previous (multi-step undo), **Single Tap** = Toggle auto-hiding controls.
- Persistent on-screen **delete count badge** when `queuedCount > 0` that launches a dedicated **`SwipeCleanerReviewActivity`** with **Grid & List views**, thumbnails always displayed for every queued item, per-item removal (rescue), Clear All, explicit **final confirmation** following UFM's normal deletion rules (`FolderDeleteRulesManager`, `RecycleBinSettingsManager`, `ProtectedFilesManager`, `DeleteFlowDialogHelper`), and full MediaStore/Indexing/Recents/playlist synchronization.
- Pending-queue exit guard dialog (**Review** / **Discard** / **Cancel**) whenever exiting Image Viewer/Slideshow or disabling Swipe Cleaner Mode with queued items.
- Detailed **How-To Guide** (`SwipeCleanerGuideDialog`) auto-shown on first enable (remembered in `ufm_prefs`) and replayable from `?` and the 3-dot menu, prominently stating that normal functionality is disabled while Swipe Cleaner Mode is active.

---

## Architecture Overview

### High-Level Component Diagram
```mermaid
flowchart TB
    subgraph Viewers["Mobile Viewers (ImageViewerActivity & SlideShowActivity)"]
        Toolbar["Glass Header Bar\n(Mode Badge + Info + ? Guide + 3-Dot Menu)"]
        Normal["Normal Viewer Layer\n(ViewPager2 + ImageZoomGestureController + ExoPlayer)"]
        Overlay["SwipeCleanerOverlayController\n(view_swipe_cleaner_overlay.xml)"]
        Badge["Always-Visible Delete Count Badge\n(visible when queuedCount > 0)"]
    end

    subgraph Core["Shared Swipe Cleaner Package (viewer/swipecleaner/)"]
        Prefs["SwipeCleanerPreferences\n(swipe_cleaner_prefs + ufm_prefs guide flag)"]
        SM["SwipeCleanerStateMachine\n(Pure Kotlin, 0 android.util.Log)"]
        Card["SwipeCleanerCardView\n(60fps drag, rotation, stamps, tap)"]
        Guide["SwipeCleanerGuideDialog\n(UFMStandard bg_dialog_glass)"]
        Cache["SwipeCleanerReviewCache\n(In-memory transfer cache, avoids TransactionTooLarge)"]
        Review["SwipeCleanerReviewActivity\n(Grid/List + Thumbnails + Confirm + Delete)"]
    end

    subgraph Infra["Existing UFM Deletion & Backup Infrastructure"]
        DelHelper["DeleteFlowDialogHelper"]
        Rules["FolderDeleteRulesManager + RecycleBinSettingsManager"]
        Protect["ProtectedFilesManager"]
        Backup["SettingsBackupManager"]
    end

    Toolbar --> Prefs
    Toolbar --> Guide
    Overlay --> SM
    Overlay --> Card
    Overlay --> Badge
    Badge -->|StartActivityForResult| Cache
    Cache --> Review
    Review --> DelHelper
    Review --> Rules
    Review --> Protect
    Prefs --> Backup
```

### Key Architectural Decisions
1. **Dedicated Overlay Layer (`#swipeCleanerContainer`) Above `#viewPager`:**
   - Rather than fighting `ViewPager2` and `ImageZoomGestureController` touch interception, both `activity_image_viewer.xml` and `activity_slideshow.xml` host an overlaid `FrameLayout` (`#swipeCleanerContainer`, `visibility="gone"` by default) above `#viewPager`.
   - When Swipe Cleaner Mode is enabled: `viewPager.isUserInputEnabled = false`, `#swipeCleanerContainer.visibility = View.VISIBLE`, `#viewPager.visibility = View.INVISIBLE` (preserving pager state for instant return to Normal Mode), normal `#layoutPhotoActions` / `#controlsLayout` are hidden, and in `SlideShowActivity` auto-advance (`slideshowRunnable`) and active `SurfaceView` ExoPlayer playback are paused/stopped.
   - When Swipe Cleaner Mode is disabled: `#swipeCleanerContainer.visibility = View.GONE`, `#viewPager.visibility = View.VISIBLE`, `viewPager.isUserInputEnabled = true`, and the pager jumps to the current Swipe Cleaner card's index so the user seamlessly continues in Normal Mode.
2. **Pure-Kotlin `SwipeCleanerStateMachine` (Zero `android.util.Log`):**
   - Encapsulates all deck logic (items, current index, kept IDs, skipped IDs, ordered deletion queue, multi-step history stack for Swipe Up / Undo, rescue/remove from queue, clear queue, async sibling reconciliation, and post-delete removal) with zero Android framework dependencies so plain-JUnit unit tests execute cleanly in <1s.
3. **Auto-Hiding Controls Preserved + Always-Visible Delete Count Badge:**
   - The Swipe Cleaner top HUD controls (mode badge, quick **Disable** chip, `?` guide, info, 3-dot menu) and bottom action bar (Previous/Undo, Delete, Skip, Keep) obey the Activity's existing `showControls()` / `hideControls()` / `resetHideTimer()` cycle (`ControlsTimeoutManager.loadDurationMs(this)`), toggled via single-tap on `SwipeCleanerCardView`.
   - The **on-screen Delete Count Badge** sits in its own container inside `#swipeCleanerContainer` *outside* the auto-hiding controls wrapper, so whenever `queuedCount > 0` it stays visibly anchored on screen while swiping (tapping it launches `SwipeCleanerReviewActivity`).
4. **Dedicated `SwipeCleanerReviewActivity` + In-Memory Transfer Cache:**
   - Large photo folders could easily queue hundreds of items; passing them via Intent `ParcelableArrayList` risks `TransactionTooLargeException`. We use a lightweight `SwipeCleanerReviewCache` (modeled on existing `PlaylistCache.kt`) keyed by a UUID token passed in the Intent, returning `RESULT_REMAINING_IDS` / `RESULT_DELETED_IDS` via `ActivityResultContracts.StartActivityForResult`.
   - `SwipeCleanerReviewActivity` follows UFM Activity conventions (`attachBaseContext` + `LocaleManagerWrapper`, `EdgeToEdge.enable(this)`, `UFMStandard` 56dp mobile glass toolbar, mobile-only guard that finishes immediately on TV).
   - Supports **Grid** (3-column portrait / 4-column landscape) and **List** views via `GridLayoutManager` / `LinearLayoutManager` toggle in the toolbar, persisted in `SwipeCleanerPreferences`.
   - Always renders thumbnails via Coil 3 (`SingletonImageLoader`) with video frame decoding for videos and file-type fallback icon on decode error.
   - Delegates deletion to `DeleteFlowDialogHelper.deleteLocalItemsWithRules(...)` (local/SAF) and `DeleteFlowDialogHelper.deleteNetworkItemsWithRules(...)` (Slideshow network/cloud shares), plus cleans up `MediaStore.Files` and `RecentsRepository` for permanent local deletions (matching `RecycleBinManager.kt:165-173`).
5. **Zero New `ic_*.xml` Drawables & Zero New Third-Party Dependencies:**
   - Reuses existing UFM vector drawables (`ic_check_circle`, `ic_delete`, `ic_arrow_down`, `ic_undo`, `ic_help`, `ic_about`, `ic_view_grid_medium`, `ic_view_list`, `ic_close`, `ic_warning`, `ic_photo_video`, `ic_play`, `ic_more_vert`, `ic_arrow_back`).
   - Reuses existing Coil 3, Material 3 Expressive, RecyclerView, ConstraintLayout, and Coroutines. No R8/ProGuard or third-party license changes required.

---

## Files to Create

### Setup & Foundation
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerPreferences.kt`
- **What:** Centralized SharedPreferences manager for Swipe Cleaner settings and first-run guide flag.
- **Key details:**
  - `const val PREFS_NAME = "swipe_cleaner_prefs"` (registered in `SettingsBackupManager` mobile-only block).
  - Keys in `"swipe_cleaner_prefs"`:
    - `KEY_IMAGE_VIEWER_ENABLED = "image_viewer_swipe_cleaner_enabled"` (Boolean, default `false`)
    - `KEY_SLIDESHOW_ENABLED = "slideshow_swipe_cleaner_enabled"` (Boolean, default `false`)
    - `KEY_REVIEW_VIEW_MODE = "review_view_mode"` (String: `"list"` or `"grid"`, default `"grid"`)
  - Guide-seen flag stored in `"ufm_prefs"` (already auto-backed up by `SettingsBackupManager.kt:290`):
    - `KEY_GUIDE_SEEN = "swipe_cleaner_guide_seen"` (Boolean, default `false`)
  - Methods: `isImageViewerEnabled(ctx)`, `setImageViewerEnabled(ctx, enabled)`, `isSlideshowEnabled(ctx)`, `setSlideshowEnabled(ctx, enabled)`, `isReviewGridMode(ctx)`, `setReviewGridMode(ctx, isGrid)`, `hasSeenGuide(ctx)`, `markGuideSeen(ctx)`.

### Track A — Shared Swipe Cleaner Core, Card UI, Review Activity & Guide
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerModels.kt`
- **What:** Pure-Kotlin data models (zero `android.util.Log` or Android imports) for items, actions, and snapshots.
- **Key details:**
  - `data class SwipeCleanerItem(val id: String, val displayName: String, val sizeBytes: Long, val isVideo: Boolean, val isLocal: Boolean, val isSaf: Boolean, val isProtected: Boolean = false)` (`id` = absolute path for local/SAF or remote path for network).
  - `enum class SwipeDecision { KEEP, DELETE, SKIP }`
  - `data class SwipeHistoryEntry(val itemId: String, val decision: SwipeDecision, val previousIndex: Int)`
  - `data class SwipeCleanerSnapshot(val currentItem: SwipeCleanerItem?, val nextItem: SwipeCleanerItem?, val currentIndex: Int, val totalCount: Int, val keptCount: Int, val skippedCount: Int, val queuedDeleteItems: List<SwipeCleanerItem>, val canUndo: Boolean, val isDeckComplete: Boolean)`

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerStateMachine.kt`
- **What:** Pure-Kotlin state machine managing deck progression, deletion queue, undo/previous stack, rescue, reconciliation, and post-delete sync.
- **Key details:**
  - Constructor: `SwipeCleanerStateMachine(initialItems: List<SwipeCleanerItem>, startIndex: Int = 0)`.
  - Methods:
    - `keepCurrent(): SwipeCleanerSnapshot`
    - `queueDeleteCurrent(): QueueResult` (returns `ProtectedBlocked` if `currentItem.isProtected`, else `Queued(snapshot)`)
    - `skipCurrent(): SwipeCleanerSnapshot`
    - `goBackPrevious(): UndoResult` (returns `AtStart` if history stack is empty, else `Restored(restoredEntry, snapshot)` — removes item from delete queue/kept/skipped and restores it as current card)
    - `removeFromDeleteQueue(itemId: String): SwipeCleanerSnapshot`
    - `clearDeleteQueue(): SwipeCleanerSnapshot`
    - `applyReviewResult(remainingQueuedIds: Set<String>, deletedIds: Set<String>): SwipeCleanerSnapshot` (removes `deletedIds` permanently from the deck; for any item rescued/removed in Review Activity—i.e., previously queued but absent from both `remainingQueuedIds` and `deletedIds`—re-inserts it back into the remaining swipe deck at `currentIndex` so the user can swipe it again immediately upon returning)
    - `reconcileDiscoveredItems(fullOrderedList: List<SwipeCleanerItem>): SwipeCleanerSnapshot` (merges newly discovered sibling files without losing current item, history stack, or queued deletions)
    - `restartSkippedOnly(): SwipeCleanerSnapshot` / `restartAll(): SwipeCleanerSnapshot`
    - `snapshot(): SwipeCleanerSnapshot`

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerCardView.kt`
- **What:** Custom `FrameLayout` implementing smooth 60fps 4-directional Tinder-style card drag physics, directional stamp overlays, and single-tap detection.
- **Key details:**
  - Zero allocations in `onTouchEvent` (reuses pre-allocated fields and `ViewConfiguration.get(context).scaledTouchSlop`).
  - Horizontal drag → proportional translation + rotation (up to ±14°), fades in green `"KEEP"` (right) or red `"DELETE"` (left) stamp with icon + text (colorblind-safe).
  - Vertical drag → fades in amber `"SKIP"` (down) or accent `"PREVIOUS"` (up) stamp with icon + text.
  - Thresholds: `28%` of view width horizontally, `18%` of view height vertically (or fling velocity via `VelocityTracker`).
  - Fly-off animation (200ms, respects `ValueAnimator.areAnimatorsEnabled()`) for Right/Left/Down; spring-back animation (220ms `OvershootInterpolator`) for cancel, protected-file bounce, or Swipe Up at start.
  - Tap detection: if drag distance < `touchSlop` and duration < 300ms, invokes `onCardTapped()` to toggle the auto-hiding controls.
  - Programmatic trigger methods (`animateSwipeRight()`, `animateSwipeLeft()`, `animateSwipeDown()`, `animateSwipeUp()`) for the accessible bottom action buttons.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerOverlayController.kt`
- **What:** Reusable controller embedded into both `ImageViewerActivity` and `SlideShowActivity` that binds `view_swipe_cleaner_overlay.xml` to `SwipeCleanerStateMachine`, `SwipeCleanerCardView`, Coil 3 thumbnail/image loading, delete-count badge, and deck-completion summary card.
- **Key details:**
  - Host callback interface `HostCallbacks`:
    - `onToggleControls()`
    - `onControlsInteraction()` (resets auto-hide timer)
    - `onDisableModeRequested()`
    - `onOpenGuideRequested()`
    - `onOpenReviewRequested(queuedItems: List<SwipeCleanerItem>)`
    - `onInspectCurrentItem(item: SwipeCleanerItem)`
    - `onCurrentItemChanged(item: SwipeCleanerItem?, index: Int, total: Int)`
    - `onLoadCardPreview(imageView: ImageView, item: SwipeCleanerItem)` (lets Image Viewer load local/SAF images + DNG fallback and Slideshow load local/SAF/network images & video frames cleanly)
    - `onProtectedFileBlocked(item: SwipeCleanerItem)`
  - Methods: `show(items, startIndex)`, `hide()`, `setControlsVisible(visible: Boolean, animate: Boolean)` (fades bottom action bar in sync with Activity's `showControls`/`hideControls`, while keeping the **on-screen Delete Count Badge** visible whenever `queuedCount > 0`), `reconcileItems(items)`, `applyReviewResult(remainingIds, deletedIds)`, `getQueuedCount()`, `getQueuedItems()`, `getCurrentItemId()`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerReviewCache.kt`
- **What:** In-memory session cache for passing queued `SwipeCleanerItem` lists + optional network `NetworkShare` metadata to `SwipeCleanerReviewActivity` and returning results safely without Binder `TransactionTooLargeException`.
- **Key details:**
  - `putSession(items: List<SwipeCleanerItem>, shareId: String? = null): String` (returns UUID token)
  - `getSession(token: String): ReviewSession?`
  - `putResult(token: String, remainingIds: Set<String>, deletedIds: Set<String>)`
  - `consumeResult(token: String): ReviewResult?`
  - `clearSession(token: String)`

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerReviewActivity.kt`
- **What:** Dedicated mobile-only Activity displaying all items marked for deletion, with Grid/List view toggle, always-visible thumbnails, per-item removal (rescue), Clear All, and final confirmation following UFM's normal deletion rules.
- **Key details:**
  - **UFM Activity Pattern:**
    - `attachBaseContext(newBase: Context)` → `LocaleManagerWrapper.setLocale(this, newBase)`
    - `EdgeToEdge.enable(this)` in `onCreate()` before `setContentView(...)` with `WindowInsetsCompat` padding on `#headerLayout` and `#bottomBar`.
    - Mobile-only guard: `if (DeviceUtils.isTvDevice(this)) { finish(); return }` (paired with `activity_swipe_cleaner_review_tv.xml` minimal fallback layout per the one-Activity-two-layouts convention).
  - **Toolbar (`56dp` `@color/mobile_glass_header`):** Back button (`bg_btn_icon_frosted`), title `"Review Deletions"` + subtitle `"N items • X MB"`, **Grid/List View Toggle** (`ic_view_grid_medium` / `ic_view_list`, persisted via `SwipeCleanerPreferences`), and **Clear All** button.
  - **List / Grid (`RecyclerView` with `android:scrollbars="vertical"` and `android:fadeScrollbars="true"`):**
    - Switches between `GridLayoutManager(this, spanCount)` (3 cols portrait / 4 cols landscape) and `LinearLayoutManager(this)`.
    - Always loads thumbnails via Coil 3 (`SingletonImageLoader`) for images & videos (with video badge overlay + fallback file-type icon on failure).
    - Each item has a clear **Remove (`×`)** button to rescue it from the deletion queue immediately.
  - **Final Confirmation & Execution:**
    - Bottom primary `MaterialButton` (`@style/Widget.Material3Expressive.Button`): dynamically labeled based on `FolderDeleteRulesManager.classifyLocalItems(...)` / `classifyNetworkItems(...)` (`"Move N items to Recycle Bin"` vs `"Permanently Delete N items"`).
    - Clicking opens a `UFMStandard` glass confirmation dialog (`bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window, embedded stacked primary/cancel buttons) stating exact count, total size, and whether items go to Recycle Bin or are permanently deleted.
    - Confirmed deletion executes on `Dispatchers.IO` via `DeleteFlowDialogHelper.deleteLocalItemsWithRules(...)` or `deleteNetworkItemsWithRules(...)` with a live progress dialog, followed by `MediaStore.Files` + `RecentsRepository` cleanup for permanent local deletions (matching `RecycleBinManager.kt:165-173`).
    - Sets `RESULT_OK` with `EXTRA_SESSION_TOKEN` after storing remaining/deleted IDs in `SwipeCleanerReviewCache` whenever finishing (including Back press after rescuing items!).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerReviewAdapter.kt`
- **What:** `RecyclerView.Adapter` supporting both List (`item_swipe_cleaner_review_list.xml`) and Grid (`item_swipe_cleaner_review_grid.xml`) view types, Coil 3 thumbnail loading (local, SAF, video frames, or network placeholder/cache), file size formatting, video badge, and per-item remove callback.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerGuideDialog.kt`
- **What:** Detailed `UFMStandard` glass How-To Guide dialog (`dialog_swipe_cleaner_guide.xml`), plus helper for the pending-queue exit guard dialog (`showPendingDeleteGuardDialog(...)`).
- **Key details:**
  - Uses `MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)` + `ColorDrawable(Color.TRANSPARENT)` + `bg_dialog_glass` + scrollable `NestedScrollView` (`scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`).
  - Contains 4 clear structured sections (`bg_reindex_option_card`):
    1. **Prominent Warning Card — Normal Controls Disabled:** Clearly states that normal Image Viewer / Slideshow functionality (pinch-to-zoom, normal horizontal swiping, photo editing, slideshow auto-advance) is **disabled** while Swipe Cleaner Mode is ON, and shows how to turn it off via the top-right 3-dot menu or the HUD disable button.
    2. **Gesture Reference Card:** Visual rows with icons for **Swipe Right = Keep**, **Swipe Left = Mark for Deletion**, **Swipe Down = Skip to Next**, **Swipe Up = Go Back to Previous**, and **Tap = Show / Hide Controls** (auto-hide still applies).
    3. **Review & Safety Card:** Explains that swiping left never deletes immediately—items accumulate in the on-screen **Delete Count Badge** where you can open the **Review** screen (Grid/List with thumbnails), remove items, and confirm deletion following UFM's normal Recycle Bin rules.
    4. **Independent Mode Memory Card:** Explains that Image Viewer and Slideshow remember their Swipe Cleaner Mode setting independently (both OFF by default).

#### Layouts (New)
- `app/src/main/res/layout/view_swipe_cleaner_overlay.xml` — Card deck stage (background next-card peek + foreground `SwipeCleanerCardView`), always-visible floating **Delete Count Badge** (`#btnDeleteBadge` with trash icon + count), auto-hiding bottom Swipe Cleaner action bar (`#swipeCleanerBottomBar`: Previous/Undo, Delete, Skip, Keep), and Deck Completion summary card (`#swipeCleanerSummaryCard`).
- `app/src/main/res/layout/activity_swipe_cleaner_review.xml` — Mobile Review Activity (`UFMStandard` 56dp glass header with Back, Title/Subtitle, Grid/List toggle, Clear All; `RecyclerView` with fading vertical scrollbars; empty state; bottom action bar with primary Delete button).
- `app/src/main/res/layout/activity_swipe_cleaner_review_tv.xml` — Minimal TV fallback layout (Activity finishes on TV, kept for one-Activity-two-layouts consistency).
- `app/src/main/res/layout/item_swipe_cleaner_review_list.xml` — List row: 56dp rounded thumbnail + video badge, filename, size, and Remove (`×`) button.
- `app/src/main/res/layout/item_swipe_cleaner_review_grid.xml` — Grid card: square thumbnail + video badge, top-right circular Remove (`×`) button, bottom gradient scrim with filename & size.
- `app/src/main/res/layout/dialog_swipe_cleaner_guide.xml` — Scrollable `UFMStandard` glass guide dialog with hero badge, prominent amber warning card ("Normal Functionality Disabled"), gesture rows, safety/review card, independent memory note, and embedded `"Got It"` Material 3 Expressive button.
- `app/src/main/res/drawable/bg_swipe_mode_pill_active.xml` & `bg_swipe_mode_pill_normal.xml` & `bg_swipe_delete_badge.xml` — Clean rounded glass/accent pill backgrounds (shape drawables, not `ic_*` icons).

#### Unit Tests (New)
- `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerStateMachineTest.kt` — Comprehensive plain-JUnit tests covering Keep, Queue Delete, Protected file block, Skip, Swipe Up / multi-step Undo (including undoing Delete removes from queue, undoing at start returns `AtStart`), per-item rescue, Clear All, `applyReviewResult`, async `reconcileDiscoveredItems` without clobbering state, and deck completion / restart-skipped.

---

## Files to Modify

### Setup & Foundation
#### `app/src/main/AndroidManifest.xml`
- **What:** Register `SwipeCleanerReviewActivity` (`exported="false"`, `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|uiMode|keyboard|keyboardHidden|navigation"`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
- **What:** Register `SwipeCleanerPreferences.PREFS_NAME` (`"swipe_cleaner_prefs"`) in the mobile-only `!DeviceUtils.isTvDevice(context)` block of `getAvailableBackupItems()` (L345-351) and in `parseBackupContent()` `prefsMapping` (L742-806).
- **Key details:** Additive change only — no backup format version bump.

#### `app/src/main/res/values/strings.xml`
- **What:** Add all translatable strings for Swipe Cleaner Mode (3-dot toggle, mode badges, disable-mode button, guide warning & sections, swipe stamps, delete count badge, Review Activity title/grid/list/confirm/empty states, exit guard dialog, protected file toast, ineligible source notice, `backup_pref_swipe_cleaner`).
- **Key details:** Final implementation task runs `python -u translate_strings.py verify`.

### Track B — Image Viewer Integration (Mobile Only)
#### `app/src/main/res/layout/popup_viewer_options_menu.xml`
- **What:** Add `#dividerSwipeCleaner`, `#menuItemSwipeCleanerToggle` (with icon + label + ON/OFF status badge), and `#menuItemSwipeCleanerGuide`, all defaulting to `android:visibility="gone"` so other viewers and TV are unaffected.

#### `app/src/main/res/layout/activity_image_viewer.xml`
- **What:**
  - Add `#swipeCleanerContainer` (`FrameLayout`, `visibility="gone"`) constrained full-screen above `#viewPager` and below `#toolbar`.
  - Add a compact visible mode indicator row/pill inside `#toolbar` (below `#txtInfo` or inline badge `#txtModeBadge` showing **"Swipe Cleaner"** accent pill when ON or **"Normal Mode"** subtle pill when OFF), plus mobile-only `#btnDisableSwipeCleaner` and `#btnSwipeCleanerGuide` (`?`) buttons (`visibility="gone"` in Normal Mode, `VISIBLE` in Swipe Cleaner Mode).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt`
- **What:** Wire Swipe Cleaner Mode into mobile `ImageViewerActivity` (`!isTv`).
- **Key details:**
  - Register `ActivityResultContracts.StartActivityForResult` launcher for `SwipeCleanerReviewActivity` to synchronize rescued & deleted items back into `SwipeCleanerOverlayController`, `imageList`, and `pagerAdapter` (finishing cleanly if `imageList.isEmpty()`).
  - Eligibility check: `isSwipeCleanerEligible(): Boolean` → `!isTv && !isNetwork && !(initialContentUri != null && !SafTreeManager.isSaf(this, currentFile))`.
  - In `setupMobileControls()` / `setupViewer()`: update mode badge immediately on open; if `SwipeCleanerPreferences.isImageViewerEnabled(this)` is true and eligible, enter Swipe Cleaner Mode immediately (and show brief on-open mode toast/banner); if ineligible, fall back to Normal Mode without overwriting the saved preference and inform the user briefly.
  - Entering Swipe Cleaner Mode: if `editState.isEditMode` with unsaved edits, prompt save/discard first; else disable `viewPager.isUserInputEnabled = false`, hide `#viewPager` and `#layoutPhotoActions`, show `#swipeCleanerContainer`, update mode badge + show `#btnDisableSwipeCleaner` & `#btnSwipeCleanerGuide`, auto-show `SwipeCleanerGuideDialog` if `!SwipeCleanerPreferences.hasSeenGuide(this)` (marking seen), and preserve `showControls()`/`hideControls()`/`resetHideTimer()` so normal tap toggles Swipe Cleaner HUD and auto-hides it.
  - Exiting Swipe Cleaner Mode / `handleBackRequest()` / `#btnBack`: if `queuedCount > 0`, show `SwipeCleanerGuideDialog.showPendingDeleteGuardDialog(...)` offering **Review**, **Discard**, or **Cancel** before exiting or disabling mode.
  - In `showOverflowMenu()`: when `!isTv && isSwipeCleanerEligible()`, reveal `#menuItemSwipeCleanerToggle` (reflecting current ON/OFF state) and `#menuItemSwipeCleanerGuide`.
  - In `discoverSiblingImages()`: when Swipe Cleaner Mode is active, reconcile newly discovered files into `SwipeCleanerOverlayController` without resetting current card, undo history, or delete queue.
  - Disabling Swipe Cleaner Mode: persists `SwipeCleanerPreferences.setImageViewerEnabled(this, false)`, hides `#swipeCleanerContainer`, restores `#viewPager` at current item index, restores `viewPager.isUserInputEnabled = true`, restores `#layoutPhotoActions`, updates mode badge to **Normal Mode**, and behaves identically to existing Normal Mode.

### Track C — Slideshow Integration (Mobile Only)
#### `app/src/main/res/layout/popup_slideshow_options_menu.xml`
- **What:** Add `#dividerSwipeCleaner`, `#menuItemSwipeCleanerToggle`, and `#menuItemSwipeCleanerGuide` (default `visibility="gone"`, shown only when `!isTv && isSwipeCleanerEligible()`).

#### `app/src/main/res/layout/activity_slideshow.xml`
- **What:**
  - Add `#swipeCleanerContainer` (`FrameLayout`, `visibility="gone"`) constrained full-screen above `#viewPager` and below `#toolbar`.
  - Add `#txtModeBadge` inside `#toolbar` + mobile-only `#btnDisableSwipeCleaner` and `#btnSwipeCleanerGuide` (`?`) buttons (`visibility="gone"` in Normal Mode).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`
- **What:** Wire Swipe Cleaner Mode into mobile `SlideShowActivity` (`!isTv`).
- **Key details:**
  - Register `ActivityResultContracts.StartActivityForResult` launcher for `SwipeCleanerReviewActivity` to synchronize rescued & deleted items back into `playlist`, `sizesMap`, `adapter`, and `SwipeCleanerOverlayController` (finishing cleanly if `playlist.isEmpty()`).
  - Eligibility check: `isSwipeCleanerEligible(): Boolean` → `!isTv && (isLocal || currentShare?.type != ShareType.DLNA)`.
  - On open (`onCreate` / `setupSlideshow`): update mode badge immediately; if `SwipeCleanerPreferences.isSlideshowEnabled(this)` is true and eligible, enter Swipe Cleaner Mode immediately.
  - Entering Swipe Cleaner Mode: pause `isSlideshowPlaying` (`handler.removeCallbacks(slideshowRunnable)`), pause/reset `ExoPlayer` (`resetPlayer()`) so `SurfaceView` never clips during card drags, hide `#btnSlideshowPlayPause`, `#layoutPhotoActions`, and `#controlsLayout`, disable `viewPager.isUserInputEnabled = false`, show `#swipeCleanerContainer`, load image/video thumbnails via Coil 3 (with video play-icon badge for videos), and keep `showControls()`/`hideControls()`/`resetHideTimer()` active for the Swipe Cleaner HUD.
  - Exiting / `onBackPressedDispatcher` / `#btnBack` / disabling mode: if `queuedCount > 0`, show pending-queue guard dialog (**Review** / **Discard** / **Cancel**).
  - In `showOverflowMenu()`: reveal `#menuItemSwipeCleanerToggle` (saving via `SwipeCleanerPreferences.setSlideshowEnabled(this, !enabled)`) and `#menuItemSwipeCleanerGuide` when `!isTv && isSwipeCleanerEligible()`.
  - In `discoverSiblingMedia()`: reconcile newly discovered local/SAF media into `SwipeCleanerOverlayController` if Swipe Cleaner Mode is active.
  - Disabling Swipe Cleaner Mode: persists `SwipeCleanerPreferences.setSlideshowEnabled(this, false)`, hides `#swipeCleanerContainer`, restores `#viewPager` at current item index, restores `viewPager.isUserInputEnabled = true`, restores `#btnSlideshowPlayPause` and normal image/video controls, and behaves identically to existing Normal Mode (keeping slideshow paused until user presses Play).

---

## Data Model

### SharedPreferences
- **File:** `"swipe_cleaner_prefs"` (registered in `SettingsBackupManager` mobile-only block)
  - `image_viewer_swipe_cleaner_enabled`: `Boolean` (default `false`)
  - `slideshow_swipe_cleaner_enabled`: `Boolean` (default `false`)
  - `review_view_mode`: `String` (`"grid"` or `"list"`, default `"grid"`)
- **File:** `"ufm_prefs"` (already backed up)
  - `swipe_cleaner_guide_seen`: `Boolean` (default `false`)

### In-Memory Session & State Machine
- `SwipeCleanerItem(id, displayName, sizeBytes, isVideo, isLocal, isSaf, isProtected)`
- `SwipeCleanerStateMachine` tracks:
  - `items: MutableList<SwipeCleanerItem>`
  - `currentIndex: Int`
  - `keptIds: LinkedHashSet<String>`
  - `skippedIds: LinkedHashSet<String>`
  - `queuedDeleteIds: LinkedHashSet<String>` (preserves swipe order)
  - `historyStack: ArrayDeque<SwipeHistoryEntry>` (powers Swipe Up / Previous / Undo)

---

## Dependencies
- **No new external dependencies.** Uses existing Coil 3 (`SingletonImageLoader` + video frame support), Material 3 Expressive components, `RecyclerView`, `ConstraintLayout`, `ViewPager2`, and Kotlin Coroutines.

---

## Test Plan
1. **Unit Tests (`./gradlew testMobileGoogleDebugUnitTest --tests "*.SwipeCleanerStateMachineTest"`):**
   - Verify Keep, Queue Delete, Protected-file rejection, Skip (Down), Go Back Previous / multi-step Undo (Up), Undo at start, per-item rescue, Clear All, `applyReviewResult`, async `reconcileDiscoveredItems`, and Deck Completion / Restart Skipped.
2. **Translation Verification (`python -u translate_strings.py verify`):**
   - Ensure all new English strings in `app/src/main/res/values/strings.xml` are synced across all locale `strings.xml` files.
3. **Build Verification:**
   - `./gradlew assembleMobileGoogleDebug`
   - `./gradlew assembleTvGoogleDebug` (verify TV layouts/compilation remain completely unaffected)
4. **On-Device Manual Verification (during `/test`):**
   - Independent persistence between Image Viewer and Slideshow (both OFF by default).
   - Mode badge visibility on open in both Normal Mode and Swipe Cleaner Mode.
   - All 5 interactions: Swipe Right (Keep), Swipe Left (Queue Delete), Swipe Down (Skip), Swipe Up (Go Back Previous), Single Tap (Toggle auto-hiding controls with Disable Mode button).
   - Always-visible Delete Count Badge → `SwipeCleanerReviewActivity` → Grid/List toggle, thumbnails for all items, per-item remove, final confirmation with Recycle Bin ON and Recycle Bin OFF, list sync on return.
   - Exit / Back / Disable Mode guard dialog (**Review** / **Discard** / **Cancel**) when `queuedCount > 0`.
   - First-run How-To Guide auto-display + replay via `?` and 3-dot menu, confirming clear notice that normal functionality is disabled.
   - Exact existing Normal Mode restored upon disabling Swipe Cleaner Mode.

---

## Risks & Mitigations
- **Risk: `SurfaceView` video artifacts in Slideshow card drags.**
  - *Mitigation:* Pause/reset ExoPlayer and hide `#viewPager` while Swipe Cleaner Mode is active; render video cards in `SwipeCleanerCardView` using Coil 3 video frame thumbnails + a clean video badge.
- **Risk: `TransactionTooLargeException` when launching `SwipeCleanerReviewActivity` with hundreds of queued items.**
  - *Mitigation:* Pass only a lightweight UUID session token via Intent and hold the item list in `SwipeCleanerReviewCache` (modeled on `PlaylistCache`).
- **Risk: Async `discoverSiblingImages()` / `discoverSiblingMedia()` racing with active swipes.**
  - *Mitigation:* `SwipeCleanerStateMachine.reconcileDiscoveredItems()` merges newly discovered items around the active item without resetting the current card, undo history, or deletion queue.
- **Risk: Stale MediaStore / Recents entries after permanent local deletion.**
  - *Mitigation:* After `DeleteFlowDialogHelper.deleteLocalItemsWithRules()` completes permanent local deletions, explicitly delete removed paths from `MediaStore.Files` and `RecentsRepository` (matching `RecycleBinManager.kt:165-173`).
- **Risk: Accidental impact on Android TV or other viewers sharing `popup_viewer_options_menu.xml`.**
  - *Mitigation:* Gate all Swipe Cleaner code with `!DeviceUtils.isTvDevice(this)` and default new menu rows in `popup_viewer_options_menu.xml` to `android:visibility="gone"`.
