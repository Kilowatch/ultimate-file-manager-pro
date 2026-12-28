# Specification: Mobile Swipe Cleaner Mode for Image Viewer & Slideshow

**Reference:** GitHub Issue #101 — *[Feature] Tinder-style swipe to keep or delete files and photos*

## Overview
Add an optional, **mobile-only** Tinder-style **Swipe Cleaner Mode** to both the **Image Viewer** (`ImageViewerActivity`) and the **Slideshow** (`SlideShowActivity`). Users can enable or disable Swipe Cleaner Mode from the top-right 3-dot overflow menu in each screen; it is **off by default** and remembered **independently** for Image Viewer and Slideshow. While enabled, normal viewer/slideshow interactions (zoom, pan, normal paging, editing, auto-advance) are disabled in favor of a swipe-card cleaner workflow—swipe right to keep, swipe left to queue for deletion, swipe down to skip to the next item, swipe up to go back to the previous item, and normal tap to toggle the auto-hiding controls (which include file info/properties and a quick way to disable Swipe Cleaner Mode)—with instant multi-step undo, an on-screen delete-count badge that opens a dedicated **Swipe Cleaner Review Activity** (supporting Grid and List views, thumbnails for every queued item, per-item removal, and final confirmation following UFM's normal Recycle Bin / deletion rules), an exit prompt whenever queued items remain, a clear visual mode indicator whenever either screen opens, and a detailed how-to guide that explicitly explains how the mode works and that normal functionality is disabled while it is active. Once disabled, both screens behave identically to how they do today.

## Platform & Flavour Scope
- **Platforms:** Mobile only (explicitly excluded from Android TV; gated with `!DeviceUtils.isTvDevice(this)`)
- **Store Flavours:** All mobile flavours (Google Play, Amazon, FOSS / F-Droid)
- **Viewer Screens:** `ImageViewerActivity` (photos/images) and `SlideShowActivity` (mixed photos & videos)

## User Stories
- As a mobile UFM user sorting through large photo folders, I want to toggle a Tinder-style Swipe Cleaner Mode from the top-right 3-dot menu in Image Viewer or Slideshow so that I can rapidly keep, skip, or queue unwanted photos and videos for deletion.
- As a mobile UFM user, I want Image Viewer and Slideshow to each remember my Swipe Cleaner Mode setting independently (both off by default) so I can keep Slideshow in normal playback mode while using Image Viewer for photo cleanup, or vice versa.
- As a mobile UFM user opening Image Viewer or Slideshow, I want a clear visual indicator showing whether I am in **Swipe Cleaner Mode** or **Normal Mode** so I never accidentally assume the wrong gestures are active.
- As a mobile UFM user, I want a detailed How-To Guide explaining every gesture, the Review Tray, Undo, and clearly stating that normal viewer/slideshow functionality is disabled while Swipe Cleaner Mode is enabled so there is zero confusion.
- As a mobile UFM user, I want swiping left to stage items safely in a Review Tray with instant Undo and a final confirmation before moving items to Trash (or permanently deleting when Recycle Bin is disabled) so I never lose a photo by accident.

## Functional Requirements

### 1. Mode Toggle, Independent Persistence & Eligibility
- **FR-01 (3-Dot Menu Toggle — Image Viewer):** On mobile, add a **Swipe Cleaner Mode** toggle item to the top-right 3-dot overflow menu (`#btnMore` → `popup_viewer_options_menu.xml`) in `ImageViewerActivity` showing its current ON/OFF state.
- **FR-02 (3-Dot Menu Toggle — Slideshow):** On mobile, add a **Swipe Cleaner Mode** toggle item to the top-right 3-dot overflow menu (`#btnMore` → `popup_slideshow_options_menu.xml`) in `SlideShowActivity` showing its current ON/OFF state.
- **FR-03 (Off by Default):** Swipe Cleaner Mode MUST be **disabled (`false`) by default** on fresh installs and upgrades in both `ImageViewerActivity` and `SlideShowActivity`.
- **FR-04 (Independent Persistence):** Enabling or disabling Swipe Cleaner Mode in `ImageViewerActivity` MUST persist across sessions independently of `SlideShowActivity`, and vice versa (separate preference keys for Image Viewer and Slideshow).
- **FR-05 (Mobile-Only Isolation):** On Android TV (`DeviceUtils.isTvDevice(this) == true`), Swipe Cleaner Mode MUST NOT be shown in any menu, MUST NOT activate even if a backup from a mobile device is restored, and MUST NOT alter TV layouts (`activity_image_viewer_tv.xml`, `activity_slideshow_tv.xml`) or D-pad key policies.
- **FR-06 (Source Eligibility Guard):** Swipe Cleaner Mode MUST only be available when the current media source supports deletion:
  - **Image Viewer:** Eligible for local storage and SAF images; unavailable (menu item hidden or disabled with clear explanation) for read-only / temporary cache sources (`cacheDir` network/archive/protected staged copies) and external `content://` URIs that are not SAF.
  - **Slideshow:** Eligible for local, SAF, and writable network/cloud shares; unavailable for read-only shares such as `ShareType.DLNA`.
  - If the user has Swipe Cleaner Mode saved as ON, and opens an ineligible read-only item, the screen MUST fall back gracefully to Normal Mode for that session without overwriting the saved preference and inform the user briefly.

### 2. Visible Mode Indicator on Open & During Session
- **FR-07 (On-Open Mode Indicator — Both Modes):** Whenever a mobile user opens `ImageViewerActivity` or `SlideShowActivity` (for an eligible source), the UI MUST clearly and visibly indicate which mode is active:
  - **When Swipe Cleaner Mode is ON:** Immediately launch into Swipe Cleaner Mode with a persistent, high-contrast mode badge/pill in the top bar (e.g., **"Swipe Cleaner Mode"** with a distinct accent pill + icon) AND a brief non-intrusive mode status banner/toast on open confirming Swipe Cleaner Mode is active (and reminding that normal controls are disabled).
  - **When Normal Mode is active (OFF):** Display a clear, tasteful mode badge/chip in the top bar (e.g., **"Normal Mode"** pill/subtitle indicator while the top bar is visible on open) so the user can immediately tell at a glance they are in Normal Mode and not Swipe Cleaner Mode.
- **FR-08 (Mode Switch Feedback):** Toggling Swipe Cleaner Mode ON or OFF via the top-right 3-dot menu MUST immediately update the mode badge/indicator and transition the screen cleanly between Normal Mode and Swipe Cleaner Mode without restarting the Activity.

### 3. Normal Functionality Disabled While Swipe Cleaner Mode Is Active
- **FR-09 (Image Viewer Normal Controls Disabled):** While Swipe Cleaner Mode is active in `ImageViewerActivity`, normal Image Viewer functionality MUST be disabled:
  - Pinch-to-zoom, double-tap zoom, pan, normal `ViewPager2` horizontal scrolling, photo editing (draw/text/rotate/crop), bottom `#layoutPhotoActions`, and long-press transfer dialog are all disabled/hidden.
  - If the user is currently in Edit Mode (`editState.isEditMode`) with unsaved edits and attempts to enable Swipe Cleaner Mode, prompt to save/discard edits first (or exit Edit Mode cleanly) before switching.
  - Once Swipe Cleaner Mode is disabled, `ImageViewerActivity` MUST immediately restore and behave identically to its standard Normal Mode (pinch-to-zoom, double-tap zoom, normal `ViewPager2` paging, `#layoutPhotoActions`, editing, long-press transfer, and normal auto-hiding HUD).
- **FR-10 (Slideshow Normal Controls Disabled):** While Swipe Cleaner Mode is active in `SlideShowActivity`, normal Slideshow functionality MUST be disabled:
  - Slideshow auto-advance timer (`isSlideshowPlaying` / `slideshowRunnable`), normal `ViewPager2` horizontal scrolling, photo editing, bottom `#layoutPhotoActions` and video scrub/playback control bar, and long-press transfer dialog are all disabled/hidden.
  - Once Swipe Cleaner Mode is disabled, `SlideShowActivity` MUST immediately restore and behave identically to its standard Normal Mode (normal paging, editing, photo/video control bars, auto-hiding HUD, and playback controls — keeping slideshow paused until the user resumes playback).
- **FR-11 (Controls Visibility, Tap-to-Toggle & Auto-Hide in Swipe Cleaner Mode):** While in Swipe Cleaner Mode, controls MUST follow UFM's existing tap-to-toggle and auto-hide behavior (`ControlsTimeoutManager.loadDurationMs(this)`):
  - **On open:** Controls start visible (showing the **"Swipe Cleaner Mode"** indicator badge, progress counter `current / total`, a direct **Disable Swipe Cleaner Mode** control in the HUD alongside the **How-To Guide (`?`)** button and **3-dot overflow menu (`#btnMore`)**, and the bottom Swipe Cleaner action bar + Review Tray pill) and then **auto-hide** after the user's configured controls timeout so the image/video can be viewed full-screen while swiping.
  - **Normal Tap:** A single tap on the card toggles the Swipe Cleaner controls visible/hidden (and resets the auto-hide timer when shown), matching existing viewer/slideshow behavior.
  - **Auto-hide pause during modals:** Auto-hide pauses while dialogs (Review Tray, File Properties, How-To Guide, overflow menu) are open and resumes when dismissed.

### 4. Swipe-Card Cleaner Gestures, Action Controls & Undo
- **FR-12 (Card Deck Presentation):** Display the current item as a draggable foreground card with a subtle next-card peek behind it, showing the image (or video preview/frame in Slideshow), with file name and compact file size/index metadata shown in the controls HUD.
- **FR-13 (Swipe Right — Keep):** Dragging the card right past the threshold (or tapping the accessible **Keep** action button) animates a green **"KEEP"** stamp/tint overlay, flies the card off-screen to the right, records the item as Kept, and advances to the next card.
- **FR-14 (Swipe Left — Queue for Deletion):** Dragging the card left past the threshold (or tapping the accessible **Delete** action button) animates a red **"DELETE"** stamp/tint overlay, flies the card off-screen to the left, **adds the item to the in-memory Review Tray without deleting it yet**, and advances to the next card.
  - **Protected Files Guard:** Before queueing a local file for deletion, check `ProtectedFilesManager.isOrContainsProtected(context, path)`. If protected, bounce the card back to center and show a clear message that protected files cannot be deleted.
- **FR-15 (Swipe Down — Skip to Next):** Dragging the card downward past the threshold (or tapping the accessible **Skip** action button) animates a neutral/amber **"SKIP"** stamp/tint overlay, flies the card off-screen downward, leaves the item untouched (neither kept nor queued for deletion), and advances to the next card.
- **FR-16 (Swipe Up — Go Back to Previous):** Dragging the card upward past the threshold (or tapping the **Previous / Undo** action button) navigates back to the previous item—reversing the most recent swipe action (Keep, Queue for Deletion, or Skip), animating the previous card back onto the deck, and removing it from the deletion queue if it had been marked for deletion. When already at the first item (no previous history), the card springs back cleanly with a subtle hint.
- **FR-16a (Single Tap — Toggle Controls):** A normal single tap on the card toggles the Swipe Cleaner HUD controls (top bar with mode badge, disable-mode button, File Properties/Info button, `?` guide, 3-dot menu, and bottom Swipe Cleaner action bar) with standard auto-hide (`ControlsTimeoutManager`), just as in Normal Mode.
- **FR-17 (Multi-Step Undo):** Provide a clearly visible **Undo** button in the Swipe Cleaner action bar (disabled when history is empty):
  - Tapping Undo reverses the most recent swipe action (Keep, Queue for Deletion, or Skip), animates the previous card back onto the top of the deck, and removes the item from the Review Tray if it had been queued for deletion.
  - Supports multi-step undo across the current session stack with zero file I/O.
- **FR-18 (Deck Completion State):** When the user reaches the end of all cards in the deck, display a clean session summary card showing counts of **Kept**, **Skipped**, and **Queued for Deletion** (plus total reclaimable size), with direct actions to **Open Review Tray** (if queued > 0), **Restart Deck / Review Skipped**, or **Switch to Normal Mode / Close**.

### 5. On-Screen Delete Count Badge, Dedicated Review Activity & Final Confirmation
- **FR-19 (On-Screen Delete Count Badge):** Display a clearly visible on-screen **delete count badge** (trash icon + live numeric count of items marked for deletion, e.g., `3`) whenever `queuedCount > 0`. The badge MUST remain visible on screen while swiping (even when the full controls HUD auto-hides) so the user always knows how many items are queued for deletion. Tapping the badge opens the dedicated **Swipe Cleaner Review Activity** (`SwipeCleanerReviewActivity`).
- **FR-20 (Dedicated Review Activity — `SwipeCleanerReviewActivity`):** Implement the deletion review screen as a dedicated mobile-only Activity (`SwipeCleanerReviewActivity`, adhering to UFM Activity conventions: `attachBaseContext`, `EdgeToEdge.enable(this)`, and `UFMStandard` 56dp mobile glass toolbar):
  - **Header & Summary:** Displays the total queued item count and total reclaimable storage size, a **Grid / List View toggle** button in the toolbar, and a **Clear All** action.
  - **Grid & List View Modes:** Users MUST be able to switch the review list between **Grid view** and **List view** matching UFM's existing browser/gallery views (persisting the user's preferred view mode in `swipe_cleaner_prefs`).
  - **Thumbnails Always Shown:** Every queued item in both Grid and List views MUST display a thumbnail preview (Coil 3 image or video frame thumbnail, with a file-type fallback icon only if decoding fails), along with file name and size.
  - **Per-Item Removal (Rescue):** Each item MUST provide an immediate **Remove** button (e.g., `×` / remove icon) to take it out of the deletion list without deleting the file, updating the count and total reclaimable size immediately.
  - **Result Synchronization:** When the user navigates back from `SwipeCleanerReviewActivity` (whether after rescuing items or after confirming deletion), `ImageViewerActivity` / `SlideShowActivity` MUST synchronize its active deletion queue, deck state, and underlying `imageList` / `playlist`.
- **FR-21 (Final Confirmation & Normal UFM Deletion Rules):** Pressing the delete button in `SwipeCleanerReviewActivity` MUST prompt the user with an explicit **final confirmation dialog** (`UFMStandard` glass dialog) before deleting anything, following UFM's exact existing deletion rules (`FolderDeleteRulesManager` + `RecycleBinSettingsManager` + `ProtectedFilesManager`):
  - When Recycle Bin is enabled (or per-folder rule routes to Recycle Bin): clearly state items will be moved to the Recycle Bin (`"Move N items to Recycle Bin"`).
  - When Recycle Bin is disabled (or per-folder rule / network share requires permanent deletion): clearly warn the user that deletion is permanent (`"Permanently Delete N items"`), or show the exact breakdown when both apply.
- **FR-22 (Safe Batch Execution & List Synchronization):**
  - Execute confirmed deletions asynchronously on `Dispatchers.IO` with a progress indicator via `DeleteFlowDialogHelper` / `RecycleBinManager` (local, SAF, and network/cloud for Slideshow).
  - Ensure `IndexingRepository`, `RecentsRepository`, and `MediaStore.Files` (including for permanent local deletions) are all updated so Gallery and Recent Files never show stale deleted entries.
  - Synchronize `imageList` / `pagerAdapter` (Image Viewer) or `playlist` / `SlideShowAdapter` (Slideshow) upon returning from `SwipeCleanerReviewActivity`; finish the viewer/slideshow Activity cleanly if 0 items remain.
- **FR-23 (Pending Queue Exit Guard Dialog):** If the user attempts to exit `ImageViewerActivity` or `SlideShowActivity` (via system Back, toolbar Back button) or switch Swipe Cleaner Mode OFF while `queuedCount > 0`, display a `UFMStandard` glass dialog stating that there are still `N` items marked for deletion, offering clear actions:
  - **Review** — opens `SwipeCleanerReviewActivity` to review/delete the queued items.
  - **Discard** — discards the deletion queue without deleting any files and completes the exit / mode switch.
  - **Cancel** — dismisses the dialog and remains in Swipe Cleaner Mode.

### 6. Detailed How-To Guide (First-Run & On-Demand Replay)
- **FR-24 (Detailed How-To Guide Content):** Provide a comprehensive, mobile-only **Swipe Cleaner How-To Guide** (`UFMStandard` glass dialog with structured visual cards, and optional interactive walkthrough cue) that clearly covers:
  1. **Prominent Notice — Normal Functionality Disabled:** A clearly highlighted warning/info card stating that while Swipe Cleaner Mode is ON, **normal Image Viewer / Slideshow functionality is disabled** (no pinch-to-zoom, no normal horizontal photo browsing, no photo editing, no slideshow auto-advance), and explaining how to switch back to Normal Mode anytime via the top-right 3-dot menu.
  2. **Swipe Gestures & Controls:** Clear visual legend for **Swipe Right = Keep**, **Swipe Left = Queue for Deletion**, **Swipe Down = Skip to Next**, **Swipe Up = Go Back to Previous**, and **Tap = Show / Hide Controls** (controls auto-hide automatically and include File Info/Properties and a quick option to disable Swipe Cleaner Mode).
  3. **Undo & Review Tray Safety:** Explains that swiping left never deletes immediately—items wait safely in the **Review Tray** where you can **Undo**, remove individual items, and confirm before moving to Trash (or permanently deleting if Recycle Bin is off).
  4. **Independent Mode Memory:** Notes that Image Viewer and Slideshow each remember their own Swipe Cleaner Mode toggle independently.
- **FR-25 (First-Run Auto-Display & On-Demand Access):**
  - Automatically display the How-To Guide the **first time** a user enables Swipe Cleaner Mode (remembered in `"ufm_prefs"` via `swipe_cleaner_guide_seen` so it does not nag on subsequent opens).
  - Provide on-demand access at any time via BOTH:
    - A **`?` Help / Guide** button in the Swipe Cleaner top bar, AND
    - A **"Swipe Cleaner Guide"** item in the top-right 3-dot overflow menu (mobile-only).

### 7. Slideshow Video & Mixed-Media Handling
- **FR-26 (Video Card Rendering Without `SurfaceView` Artifacts):** Because `SlideShowActivity`'s normal video layout (`item_slideshow_video.xml`) uses `SurfaceView` (which cannot smoothly rotate/translate/fade during card drags), Swipe Cleaner Mode in `SlideShowActivity` MUST render video cards cleanly using a thumbnail/poster preview with a duration/video badge (and optional tap-to-play preview in a `TextureView` or paused frame during drag) so card animations remain 60fps with zero clipping or black-hole artifacts.
- **FR-27 (Async Sibling Discovery Reconciliation):** If `discoverSiblingImages()` (`ImageViewerActivity`) or `discoverSiblingMedia()` (`SlideShowActivity`) completes asynchronously while Swipe Cleaner Mode is already active, reconcile newly discovered items into the Swipe Cleaner deck cleanly without resetting the current card, undo stack, or Review Tray queue.

## Non-Functional Requirements
- **NFR-01 (Smooth 60fps Card Animations):** Card drag physics (translation, rotation proportional to horizontal offset, directional Keep/Delete/Skip stamp alpha, spring-back on cancel, fly-off on commit) MUST run smoothly with zero allocations during drag events and respect `ValueAnimator.areAnimatorsEnabled()` / system reduced-motion settings.
- **NFR-02 (Memory & Lifecycle Safety):** Card image decoding MUST use Coil 3 with bounded sizing; active coroutines and video previews MUST cancel/release cleanly on pause/destroy and handle `onConfigurationChanged` (rotation) without losing the current deck position, undo stack, or Review Tray queue.
- **NFR-03 (UI / Theme & Accessibility Compliance):** All Swipe Cleaner overlays, mode badges, Review Tray dialogs, and How-To Guide dialogs MUST conform to `UFMStandard` (`bg_dialog_glass`, `bg_reindex_option_card`, Material 3 Expressive buttons), support Light Mode, Dark Mode, all app themes, and Colorblind Palettes (never relying solely on red/green color—always pair with clear icons and text labels `"KEEP"`, `"DELETE"`, `"SKIP"`), and provide accessible tap buttons alongside swipe gestures.
- **NFR-04 (Localization):** Every user-facing string MUST live in `app/src/main/res/values/strings.xml` and pass `python -u translate_strings.py verify` with zero hardcoded English strings in Kotlin/XML.
- **NFR-05 (Backup & Restore):** Both independent mode toggles (Image Viewer & Slideshow) and the guide-seen flag MUST persist across app restarts and be included in `SettingsBackupManager` (mobile-only prefs block + `prefsMapping` + `strings.xml`, backward-compatible with no backup version bump).
- **NFR-06 (Privacy & Safety):** Never delete files without final confirmation in the Review Tray; strictly honor `ProtectedFilesManager` and read-only share boundaries (`DLNA`, external `content://`, cache files).

## Edge Cases & Error States
- **Single-item folder:** Deck has 1 item; swiping it transitions cleanly to the Deck Completion summary (and Review Tray if queued for deletion).
- **Protected file swiped left:** Card springs back to center, item is NOT added to Review Tray, and a clear toast/banner informs the user the file is protected.
- **External deletion while in Swipe Cleaner Mode:** If a queued file was already removed externally before final confirmation, handle gracefully in the batch summary without crashing and sync the list.
- **Empty folder after committing deletions:** If all items in the folder are deleted, show confirmation toast and finish `ImageViewerActivity` / `SlideShowActivity` cleanly.
- **Edit Mode active when toggling Swipe Cleaner ON:** Prompt to save or discard unsaved edits first; never corrupt edit state.
- **Rotation (`onConfigurationChanged`):** Preserve Swipe Cleaner active state, current card index, undo stack, and Review Tray contents across portrait/landscape rotation.
- **Ineligible read-only source when saved preference is ON:** Fall back to Normal Mode for that session without flipping the saved preference OFF, and display a brief explanatory message.
- **Android TV with restored mobile backup:** TV ignores mobile Swipe Cleaner preferences completely and stays in standard TV viewer/slideshow mode.

## Out of Scope
- Android TV support (strictly Mobile-only).
- Swipe Cleaner Mode inside File Browser lists, Recent Files, or non-media viewers (PDF/Text/Audio/Archive viewers).
- Automatic/immediate deletion on swipe without Review Tray confirmation.
- Editing photos (draw, text, crop, rotate) or playing timed auto-advancing slideshows while Swipe Cleaner Mode is active.
- Customizing swipe directions (Right = Keep, Left = Delete, Down = Skip to Next, Up = Go Back to Previous, Tap = Toggle Controls are fixed).

## Success Criteria
- [ ] **Mobile-only 3-dot toggle & independent memory:** Both `ImageViewerActivity` and `SlideShowActivity` expose a **Swipe Cleaner Mode** toggle in the top-right 3-dot menu on mobile (completely absent on Android TV), OFF by default, and remember their ON/OFF state independently across restarts and Settings Backup & Restore.
- [ ] **Visible mode indicator on open:** Opening `ImageViewerActivity` or `SlideShowActivity` on mobile immediately and visibly indicates whether the user is in **Swipe Cleaner Mode** or **Normal Mode**.
- [ ] **Normal functionality disabled in Swipe Cleaner Mode & auto-hide preserved:** When Swipe Cleaner Mode is ON, normal zoom/pan/paging/editing/auto-advance are disabled, normal tap toggles the Swipe Cleaner controls (including a direct Disable Swipe Cleaner control) with standard auto-hide (`ControlsTimeoutManager`), and disabling Swipe Cleaner Mode restores exact existing Normal Mode behavior.
- [ ] **Complete swipe-card workflow:** Swipe Right (Keep), Swipe Left (Queue for Deletion), Swipe Down (Skip to Next), Swipe Up (Go Back to Previous), Tap (Toggle Controls), accessible action buttons, multi-step Undo, Protected Files guard, and smooth video preview cards in Slideshow all work reliably without gesture conflicts or `SurfaceView` artifacts.
- [ ] **On-screen delete count badge & dedicated Review Activity:** An on-screen count badge shows how many items are marked for deletion and opens `SwipeCleanerReviewActivity`, which supports **Grid and List views** (persisted), always displays **thumbnails** for every queued item, allows removing individual items, prompts for **final confirmation**, follows UFM's normal deletion rules (Recycle Bin on/off, per-folder rules, Protected Files), updates MediaStore/Indexing/Recents, and keeps the viewer/slideshow list synchronized.
- [ ] **Exit guard when items are queued:** Exiting Image Viewer or Slideshow (or disabling Swipe Cleaner Mode) while items are still marked for deletion prompts the user with a dialog to **Review** or **Discard** (or Cancel).
- [ ] **Detailed How-To Guide:** Auto-shows once on first activation (remembered in `ufm_prefs`), is replayable anytime from the `?` button and 3-dot menu, and prominently explains both how Swipe Cleaner works and that normal Image Viewer / Slideshow functionality is disabled while it is active.
- [ ] **Quality & verification:** Pure-Kotlin unit tests cover the Swipe Cleaner state machine (keep, queue, skip, undo, rescue, deck completion, async reconciliation); all new strings pass `python -u translate_strings.py verify`; mobile debug & release builds compile cleanly.

---

## Technical Audit Findings & Exact Fix Blueprint (Per Track)
> Grouped into non-overlapping file-ownership tracks so `/plan`, `/tasks`, and `/implement` can execute tracks concurrently via parallel subagents without re-auditing.

### Setup & Foundation (Shared Preferences, Manifest, Backup Registration, Strings, Drawables)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/SwipeCleanerPreferences.kt` (new)
  - `app/src/main/AndroidManifest.xml`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
  - `app/src/main/res/values/strings.xml`
- **Audit findings & exact changes:**
  - `AndroidManifest.xml` — Register `za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerReviewActivity` (`exported="false"`, `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|uiMode|keyboard|keyboardHidden|navigation"`).
  - `SettingsBackupManager.kt:345-351` — Mobile-only `!DeviceUtils.isTvDevice(context)` backup block -> register `SwipeCleanerPreferences.PREFS_NAME` (`"swipe_cleaner_prefs"`) with `R.string.backup_pref_swipe_cleaner`.
  - `SettingsBackupManager.kt:742-806` — `prefsMapping` in `parseBackupContent()` -> add `SwipeCleanerPreferences.PREFS_NAME to R.string.backup_pref_swipe_cleaner`.
  - `SettingsBackupManager.kt:290,744` — `"ufm_prefs"` is already backed up automatically -> store `swipe_cleaner_guide_seen` in `"ufm_prefs"` (matching `TabGuidePreferences.kt:15`) and store independent booleans `image_viewer_swipe_cleaner_enabled` (default `false`), `slideshow_swipe_cleaner_enabled` (default `false`), and `review_view_mode` (Grid/List) in `"swipe_cleaner_prefs"`.
  - `app/src/main/res/values/strings.xml` — add all Swipe Cleaner strings (menu toggle, mode badges, guide sections & disabled-normal-mode warning, review activity labels, grid/list toggle, exit guard dialog, confirmations, backup label); finalize with `python -u translate_strings.py verify`.

### Track A — Shared Swipe Cleaner Core Engine, Card Deck View, Review Activity & How-To Guide
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/*` (new package, including `SwipeCleanerReviewActivity.kt` and `SwipeCleanerReviewAdapter.kt`)
  - `app/src/main/res/layout/view_swipe_cleaner_overlay.xml` (new)
  - `app/src/main/res/layout/activity_swipe_cleaner_review.xml` (new)
  - `app/src/main/res/layout/item_swipe_cleaner_review_list.xml` (new)
  - `app/src/main/res/layout/item_swipe_cleaner_review_grid.xml` (new)
  - `app/src/main/res/layout/dialog_swipe_cleaner_guide.xml` (new)
  - `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/swipecleaner/*` (new)
- **Audit findings & exact changes:**
  - Create a pure-Kotlin (zero `android.util.Log`) `SwipeCleanerStateMachine` + `SwipeCleanerItem` model supporting: `keepCurrent()`, `queueDeleteCurrent()`, `skipCurrent()`, `undo()`, `removeFromQueue(id)`, `clearQueue()`, `reconcileDiscoveredItems(items)`, `removeCommittedItems(ids)`, and deck completion / restart-skipped states — 100% plain-JUnit testable.
  - Create `SwipeCleanerCardView` / `SwipeCleanerOverlayController` handling touch drag physics (right = Keep, left = Delete, down = Skip, up = Go Back to Previous, single tap = toggle auto-hiding controls), directional colorblind-safe stamp overlays (icon + text `"KEEP"` / `"DELETE"` / `"SKIP"` / `"PREVIOUS"`), an always-visible on-screen **delete count badge** when `queuedCount > 0`, auto-hiding controls HUD (with direct Disable Swipe Cleaner button, File Info/Properties button, and bottom action buttons: Previous/Undo, Delete, Skip, Keep), and Coil 3 image/video-thumbnail loading.
  - Create dedicated **`SwipeCleanerReviewActivity`** (`attachBaseContext`, `EdgeToEdge.enable(this)`, `UFMStandard` 56dp mobile glass toolbar with Grid/List view toggle, `RecyclerView` with `android:scrollbars="vertical"` and `android:fadeScrollbars="true"`, `SwipeCleanerReviewAdapter` supporting both List and Grid layouts with Coil 3 thumbnails always shown for every item, per-item Remove/Rescue button, Clear All, and final confirmation dialog following `FolderDeleteRulesManager` + `RecycleBinSettingsManager` + `ProtectedFilesManager`). Returns remaining queued IDs and committed deleted IDs via Activity Result (with an in-memory transfer cache for large queues to avoid `TransactionTooLargeException`).
  - Create `SwipeCleanerGuideDialog` (`UFMStandard` `bg_dialog_glass` + `bg_reindex_option_card` sections modeled on `dialog_scanner_guide.xml`) prominently highlighting that normal Image Viewer / Slideshow functionality is disabled when Swipe Cleaner Mode is enabled, detailing all gestures, Undo, the on-screen badge & Review Activity, and independent mode memory.
  - **MediaStore cleanup note** (`RecycleBinManager.kt:169` vs `DeleteFlowDialogHelper.kt:482`): `RecycleBinManager.moveToTrashWithId` already removes from `MediaStore.Files`, `IndexingRepository`, and `RecentsRepository`, whereas permanent local deletion in `DeleteFlowDialogHelper` only updates `IndexingRepository`. Ensure permanent local deletion commits in `SwipeCleanerReviewActivity` also remove deleted paths from `MediaStore.Files` and `RecentsRepository`.

### Track B — Image Viewer Integration (Mobile Only)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt`
  - `app/src/main/res/layout/activity_image_viewer.xml`
  - `app/src/main/res/layout/popup_viewer_options_menu.xml`
- **Audit findings & exact changes:**
  - `popup_viewer_options_menu.xml:1-122` — Shared overflow popup -> add `#dividerSwipeCleaner`, `#menuItemSwipeCleanerToggle` (with ON/OFF status text/switch indicator), and `#menuItemSwipeCleanerGuide`, all defaulting to `android:visibility="gone"` so other viewers and TV are unaffected.
  - `activity_image_viewer.xml` — Add a mobile mode indicator pill/badge inside `#toolbar` (visible for both Normal Mode and Swipe Cleaner Mode) and an overlay container (`FrameLayout` `#swipeCleanerContainer`, `visibility="gone"`) above `#viewPager` so Swipe Cleaner gestures never conflict with `ViewPager2` or `ImageZoomGestureController`.
  - `ImageViewerActivity.kt:113,456` — On mobile (`!isTv`), check source eligibility (`!isNetwork && !(initialContentUri != null && !SafTreeManager.isSaf(this, file))`), read `SwipeCleanerPreferences.isImageViewerEnabled(this)`, show the visible mode indicator on open, and enter Swipe Cleaner Mode immediately if enabled and eligible.
  - `ImageViewerActivity.kt:433-438,545-568` — While Swipe Cleaner Mode is active: disable `viewPager.isUserInputEnabled = false`, hide `#layoutPhotoActions`, block/guard `editState.isEditMode`, and keep `toggleControls()` / `showControls()` / `hideControls()` / `resetHideTimer()` active so tapping toggles the Swipe Cleaner controls (including the Disable Mode button) and auto-hides them using `ControlsTimeoutManager.loadDurationMs(this)`. Disabling Swipe Cleaner Mode restores standard Normal Mode behavior identically.
  - `ImageViewerActivity.kt:285-315` (`handleBackRequest`) — Intercept Back press when Swipe Cleaner Mode is active and queued items > 0 to show the pending-queue guard dialog.
  - `ImageViewerActivity.kt:828-868` (`discoverSiblingImages`) — Reconcile newly discovered sibling files into `SwipeCleanerOverlayController` if Swipe Cleaner Mode is active.
  - `ImageViewerActivity.kt:1131-1193` (`showOverflowMenu`) — Show `#menuItemSwipeCleanerToggle` and `#menuItemSwipeCleanerGuide` when `!isTv && isSwipeCleanerEligible`, toggling `SwipeCleanerPreferences.setImageViewerEnabled(this, !enabled)`.
  - `ImageViewerActivity.kt:1195-1205` — After Review Tray batch deletion commits via `DeleteFlowDialogHelper.deleteLocalItemsWithRules`, remove deleted items from `imageList`, notify `pagerAdapter`, and finish if empty.

### Track C — Slideshow Integration (Mobile Only)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`
  - `app/src/main/res/layout/activity_slideshow.xml`
  - `app/src/main/res/layout/popup_slideshow_options_menu.xml`
- **Audit findings & exact changes:**
  - `popup_slideshow_options_menu.xml:1-162` — Add `#dividerSwipeCleaner`, `#menuItemSwipeCleanerToggle`, and `#menuItemSwipeCleanerGuide` (default `visibility="gone"`, shown only when `!isTv && isSwipeCleanerEligible`).
  - `activity_slideshow.xml` — Add a mobile mode indicator pill/badge inside `#toolbar` and an overlay container (`FrameLayout` `#swipeCleanerContainer`, `visibility="gone"`) above `#viewPager`.
  - `SlideShowActivity.kt:322-443` — On mobile (`!isTv`), check eligibility (all local/SAF + writable network shares; exclude `ShareType.DLNA`), read `SwipeCleanerPreferences.isSlideshowEnabled(this)`, show visible mode indicator on open, and enter Swipe Cleaner Mode immediately if enabled and eligible.
  - `SlideShowActivity.kt:141-185,1577-1616,2116-2120` — While Swipe Cleaner Mode is active: pause `isSlideshowPlaying` (`handler.removeCallbacks(slideshowRunnable)`), pause/release active `SurfaceView` ExoPlayer playback (rendering video cards via Coil video frame thumbnail + duration badge to avoid `SurfaceView` drag clipping), disable `viewPager.isUserInputEnabled = false`, hide `#layoutPhotoActions` and `#controlsLayout`, and keep `toggleControls()` / `showControls()` / `hideControls()` / `resetHideTimer()` active for the Swipe Cleaner HUD (including the Disable Mode button and Info/Properties button) using `ControlsTimeoutManager.loadDurationMs(this)`. Disabling Swipe Cleaner Mode restores standard Normal Mode behavior identically.
  - `SlideShowActivity.kt:492-516` (`onBackPressedDispatcher`) — Intercept Back press when Swipe Cleaner Mode is active with queued deletions to show the pending-queue guard dialog.
  - `SlideShowActivity.kt:2351-2404` (`discoverSiblingMedia`) — Reconcile newly discovered sibling media into `SwipeCleanerOverlayController` when Swipe Cleaner Mode is active.
  - `SlideShowActivity.kt:1618-1790` — Commit Review Tray deletions via `DeleteFlowDialogHelper.deleteLocalItemsWithRules` (local/SAF) or `DeleteFlowDialogHelper.deleteNetworkItemsWithRules` (network/cloud), respecting `ProtectedFilesManager` and `FolderDeleteRulesManager`, then remove committed items from `playlist`/`sizesMap` and sync `SlideShowAdapter`.
