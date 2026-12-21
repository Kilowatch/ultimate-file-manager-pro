# Clarifications: Media Gallery (Two-Tab Items & Albums View)

## Status
Answers received — `spec.md` and `plan.md` updated to match. Ready for `/tasks`.

## Questions and Answers

### Architecture and Entry Points
**Q1.** StorageBrowserActivity (Main Menu) does not currently have Images, Videos, or Audio tiles — only StorageAnalyzerActivity launches category mode today. How should we handle Main Menu tiles?
**A:** Create a dedicated new Activity for this feature, add a Main Menu tile for it, and place it under the **Organize** section.

**Q2.** For the Main Menu under the Organize section, should we add 3 separate tiles or 1 single tile?
**A:** **1 single tile** under **Organize** (e.g., **Media Gallery**) with a category switcher inside for **Images**, **Videos**, and **Audio**.

**Q3.** Should `StorageAnalyzerActivity` also launch the new dedicated `MediaGalleryActivity` for Images, Videos, and Audio?
**A:** **No** — keep `StorageAnalyzerActivity` launching `FileBrowserActivity` as before.

### Data, Sorting and View Toggle
**Q4.** What default sort order should the **Albums** tab use?
**A:** Most recently updated first (`latestModified DESC`, tie-broken by folder name A–Z).

**Q5.** How should the header view-toggle button behave in the two-tab view?
**A:** Direct 1-tap toggle between **List** and **Grid** (matches the InShot reference screenshot).

### Interaction and Navigation
**Q6.** Should Mobile support horizontal swipe gestures between the **Items** and **Albums** tabs?
**A:** **Yes** — enable horizontal swipe between **Items** and **Albums** on Mobile (tap/D-pad tab switching on Android TV).

### Storage Scope and Edit Mode (Added Post-Clarification)
**Q7.** Should **Media Gallery** work without indexing, allow selecting local storages, and support SAF/Network?
**A:** Works **without indexing** (automatic filesystem walk fallback). Add a **local storage selector** (Internal Storage, SD card, USB drives). SAF and Network/Cloud remain out of scope for this version.

**Q8.** Should **Edit Mode** work inside **Media Gallery**?
**A:** **Yes** — all of **Edit Mode** (selection header with count & Select All, Tools FAB, Floating Quick Action Bar, and normal local file operations: Copy, Move, Paste, Delete, Rename, Batch Rename, Share, Compress, Vault, Favorite, Media Tools, Properties) must work just like normal local browsing.

## Spec / Plan Impact
The answers above invalidate the original plan's reuse of `FileBrowserActivity` / `FileBrowserFragment` / `TabbedBrowserActivity`:
1. **`spec.md` updated:**
   - Entry point is a single **Media Gallery** tile under the **Organize** section of the Main Menu (not Storage Analyzer or Tabbed/Twin Window browser mode).
   - Inside **Media Gallery**, users switch between **Images**, **Videos**, and **Audio** categories; each shows the two tabs (**Items** and **Albums**).
   - `StorageAnalyzerActivity`, `FileBrowserActivity`, `FileBrowserFragment`, `TabbedBrowserActivity`, and Twin Window remain untouched.
   - Added requirements for direct 1-tap List ↔ Grid toggle, `latestModified DESC` default album sort, and mobile horizontal swipe between tabs.
2. **`plan.md` updated:**
   - Replaced `FileBrowserActivity` / `FileBrowserFragment` / `TabbedBrowserActivity` modifications with a single new `MediaGalleryActivity` (one class, two layouts: `activity_media_gallery.xml` and `activity_media_gallery_tv.xml`, with `attachBaseContext` and `EdgeToEdge.enable`).
   - Added full **Main Menu Tile Registration Checklist** for `media_gallery_tile` under `MainMenuViewModeManager.CATEGORY_ORGANIZE`.
   - Uses `ViewPager2` on mobile for smooth horizontal swipe between **Items** and **Albums**, and clean non-swiping D-pad focus navigation on Android TV.

## Confirmed — Ready for /tasks
All questions are answered and both [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [plan.md](file:///F:/Share/UFM/.plans/plan.md) are aligned. Ready to run `/tasks`.
