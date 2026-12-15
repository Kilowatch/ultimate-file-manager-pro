# Specification: Duplicate Finder & Storage Analyzer Enhancements (Issue #81)

## Overview
Enhance the Duplicate Finder (both the Storage Analyzer Duplicates tab and the Folder Duplicate Finder) and the Storage Analyzer with four power-user capabilities: inline file inspection and direct actions (including full file paths and opening files), selectable duplicate detection methods, an inline minimum file size filter with custom unit support, and a manual re-index trigger in the Storage Analyzer. These improvements give users full transparency, control over accuracy vs. speed, and on-demand index freshness on both Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to Storage Analyzer and Folder Duplicate Finder screens; "Open containing folder" navigates into the standard file browser)

## User Stories
- As a user cleaning up duplicate files, I want to view a file's full path and metadata, open it directly, reveal its folder, or delete it individually so that I can verify which copy to keep before bulk-deleting.
- As a user with different duplicate-cleaning needs, I want to choose between fast metadata matching (Size + Name), exact byte-for-byte matching (Content Checksum/Hash), and visual similarity (Perceptual Similarity) so that I can trade off speed vs. accuracy or catch re-encoded/resized photos.
- As a user looking to reclaim meaningful storage space, I want an inline minimum file size filter directly on the duplicate-cleaning screen (with presets and a custom MB/GB/TB threshold) so that I can immediately hide tiny files without digging through Settings.
- As a user whose storage contents changed outside the app, I want a manual refresh/reindex button in the Storage Analyzer so that I can force an up-to-date scan on demand.

## Functional Requirements

### 1. File Details & Actions in Duplicate Cleaner
Applies to both the **Storage Analyzer Duplicates tab** and the **Folder Duplicate Finder**:
- **FR-01:** Each file entry in a duplicate group must support an inspection/action trigger (e.g., tapping the file row or a dedicated info/action button on Mobile, and D-pad selection/action on Android TV) that opens a File Details & Actions view/dialog without losing the user's current duplicate selection state.
- **FR-02:** The File Details view must display:
  - File name
  - Complete, untruncated file path (selectable/copyable or scrollable for long paths)
  - Exact file size (formatted and/or exact bytes)
  - Last modified date/time
  - Detection match context when applicable (e.g., content checksum/hash value or perceptual similarity percentage/score)
- **FR-03:** The File Details & Actions view must provide the following actions:
  - **Open File:** Launch/open the file directly using the app's standard file-opening flow.
  - **Open Containing Folder:** Navigate to the parent directory in the file browser (highlighting or locating the file if supported).
  - **Delete File:** Delete that single file (with confirmation), removing it from the duplicate group (and dissolving the group if fewer than 2 files remain) and updating reclaimed/total space counters.
- **FR-04:** Viewing details or opening a file must preserve existing checkbox selections across all other duplicate groups.

### 2. Selectable Duplicate Detection Methods
Applies to both the **Storage Analyzer Duplicates tab** and the **Folder Duplicate Finder**:
- **FR-05:** Users must be able to select the duplicate detection method directly from the duplicate-cleaning screen before or between scans:
  - **Size + Name (Fast):** Groups files that share the exact same file size and file name.
  - **Content Checksum / Hash (Exact):** Groups files with identical byte-for-byte content regardless of file name (using size pre-filtering for performance).
  - **Perceptual Similarity (Images):** Groups visually similar image files (e.g., resized, recompressed, or slightly edited photos) based on perceptual image hashing/similarity.
- **FR-06:** The currently active detection method must be clearly visible on the duplicate-cleaning screen.
- **FR-07:** Changing the detection method must re-evaluate/rescan duplicates using the newly selected method and display clear progress feedback (especially for slower Hash and Perceptual Similarity scans) with the ability to cancel an in-progress scan.
- **FR-08:** For Perceptual Similarity, non-image files are excluded from perceptual matching, and each matched group/item should indicate that it was matched by visual similarity (and optionally similarity level).

### 3. Inline Minimum File Size Filter
Applies to both the **Storage Analyzer Duplicates tab** and the **Folder Duplicate Finder**:
- **FR-09:** Provide an inline minimum file size filter control directly on the duplicate-cleaning screen (not buried in Settings).
- **FR-10:** Preset filter options must include:
  - **All** (no minimum size)
  - **>= 100 KB**
  - **>= 1 MB**
  - **>= 5 MB**
  - **>= 10 MB**
  - **>= 50 MB**
  - **Custom...**
- **FR-11:** Selecting **Custom...** must open a compact dialog allowing the user to enter a numeric threshold and choose a unit from **MB**, **GB**, or **TB**.
- **FR-12:** Applying a size filter must immediately filter the displayed duplicate groups so only groups whose files meet or exceed the minimum size threshold are shown, updating group counts and reclaimable size totals accordingly.
- **FR-13:** Changing the size filter must preserve or cleanly reconcile selections (hidden/filtered-out files must not be silently deleted if the user triggers bulk delete on visible items).

### 4. Manual Re-indexing in Storage Analyzer
- **FR-14:** Add a visible **Refresh / Re-index** button in the Storage Analyzer header/toolbar on both Mobile and Android TV.
- **FR-15:** Triggering manual re-indexing must start a fresh storage index/analysis scan (bypassing stale cached results), show clear scanning/re-indexing progress, and refresh all Storage Analyzer tabs (Overview, Large Files, Duplicates, Incomplete, Junk & Old, Suggestions) upon completion.
- **FR-16:** While a re-index is already in progress, the re-index button must either be disabled/show active progress or offer a clear state so duplicate concurrent scans are prevented.

### 5. Android TV Focus, Selection & Readability Compliance
- **FR-17:** All new controls on Android TV (re-index header button, detection method selector/chips, inline size filter chips/dropdown, custom size dialog inputs/unit selector/buttons, and file details & actions dialog controls) must strictly follow the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus background highlight (respecting active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Active detection method or active size filter chip/button must visibly show its selected state even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV button and control must remain clearly readable with a visible frosted glass surface/outline and bright white text/icons — never static dark/grey text on near-transparent dark glass.
- **FR-18:** Full D-pad navigation must work smoothly across the new inline controls, duplicate list items, and dialogs without focus traps or unreachable buttons.

## Non-Functional Requirements
- **NFR-01 (Performance):** Content Checksum/Hash and Perceptual Similarity scans must run asynchronously off the main thread, use size/type pre-filtering where applicable to avoid unnecessary I/O, and remain responsive and cancellable on large storage volumes.
- **NFR-02 (Safety):** Single-file deletion from File Details & Actions must require confirmation (or follow existing delete confirmation rules) and only delete the specific targeted file. Bulk deletion must never delete files hidden by the active inline size filter.
- **NFR-03 (Consistency):** UI controls, dialogs, and headers on both Mobile and Android TV must adhere to `UFMStandard` (glassmorphic dialogs, embedded stacked buttons, custom dropdowns, and TV focus/selection selectors).
- **NFR-04 (Localization):** All new user-facing labels, method names, filter presets, units, and action strings must use translatable string resources (no hardcoded English strings).
- **NFR-05 (Store Flavour Compatibility):** All detection methods (including Perceptual Similarity and Checksum/Hash) must work offline using on-device processing with no proprietary Google Play Services dependencies, ensuring full compatibility across Google Play, Amazon, and FOSS (F-Droid) builds.

## Edge Cases & Error States
- **File Deleted Externally:** If a user taps a duplicate file whose underlying file no longer exists on disk, display a clear error/notice and remove or refresh the stale entry.
- **Unreadable / Permission-Denied File:** If a file cannot be hashed, perceptually analyzed, or opened due to storage permissions or I/O error, skip it gracefully during scan (without crashing) or show an informative error toast/message when opening.
- **Empty Results After Filtering or Method Change:** When an inline size filter or detection method yields zero duplicate groups, display a clear empty state explaining why (e.g., no duplicates match the current filter/method) with an easy way to reset the filter or switch methods.
- **Custom Size Input Validation:** Reject empty, zero, negative, or overflow values in the Custom size dialog with inline validation feedback.
- **Very Long File Paths:** Paths exceeding container width must wrap cleanly or scroll/be copyable in the File Details dialog without clipping off-screen.
- **Concurrent Operations:** Prevent starting a manual re-index while another index/duplicate scan is actively mutating the same state, or cleanly cancel/queue as appropriate.
- **Mixed Image Formats for Perceptual Similarity:** Unsupported or corrupted image files encountered during perceptual scanning must be skipped safely without aborting the scan of remaining images.

## Out of Scope
- Cloud/network remote duplicate scanning (this spec covers local/SAF storage handled by Storage Analyzer and Folder Duplicate Finder).
- Automatic scheduled background re-indexing settings changes (only manual re-indexing trigger in Storage Analyzer is in scope).
- Perceptual similarity for video or audio files (Perceptual Similarity in this release is scoped to images).
- Automated batch "smart delete" rules beyond existing retention strategies.

## Success Criteria
- [ ] Users can open a File Details & Actions view for any duplicate file in both Storage Analyzer Duplicates tab and Folder Duplicate Finder, see its full untruncated path and metadata, open the file, open its containing folder, or delete that single file.
- [ ] Users can switch between **Size + Name**, **Content Checksum / Hash**, and **Perceptual Similarity (Images)** on both duplicate-cleaning screens and see accurate, cancellable scan results.
- [ ] Users can filter duplicates inline by minimum size (**All**, **>= 100 KB**, **>= 1 MB**, **>= 5 MB**, **>= 10 MB**, **>= 50 MB**, and **Custom** with **MB / GB / TB** unit selection) on both duplicate-cleaning screens, and bulk delete only affects visible/filtered items.
- [ ] Users can tap a manual **Refresh / Re-index** button in Storage Analyzer to trigger a fresh re-index and see all analyzer tabs update upon completion.
- [ ] All new Mobile and Android TV UI elements comply with `UFMStandard` and the Android TV Focused, Selected/Checked, and Unfocused readability standards, with full D-pad navigation verified.
- [ ] All builds (Google Play, Amazon, FOSS) work offline without proprietary dependencies, and all new strings use localization resources.
