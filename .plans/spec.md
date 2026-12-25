# Specification: Storage Analyzer Contrast Corrections & `.nomedia` Duplicate Exclusion (Issue #106)

## Overview
Fix text contrast defects in Storage Analyzer where selected filter chips and destructive/primary action buttons render dark text on colored backgrounds (such as blue selected chips and the red "Delete All Duplicates" button in Light theme), and exclude Android `.nomedia` marker files from duplicate file detection so users are not prompted to delete functional media-hiding markers.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Storage Analyzer standalone tool)

## User Stories
- As a Mobile user using Light theme (with or without a custom background wallpaper), I want selected filter chips and action buttons in Storage Analyzer to display crisp white text on colored backgrounds so that labels are immediately readable.
- As a user running Duplicate Detection in Storage Analyzer, I want `.nomedia` marker files to be automatically excluded from duplicate results so I do not accidentally delete them and expose hidden app caches, stickers, or private media to the system gallery.
- As an Android TV user navigating Storage Analyzer with a D-pad, I want every filter chip, tab, list item, and action button to have clear Focused, Selected/Checked, and Unfocused visual states so I can always tell what is selected and where focus is.

## Functional Requirements
- **FR-01 (Duplicates Filter Chips Contrast):** On the Storage Analyzer Duplicates tab, the selected **Detection** chip (e.g., `Size + Name`, `Content Hash`, `Similar Images`) and the selected **Min size** chip (e.g., `All`, `>= 100 KB`, `>= 1 MB`, `>= 5 MB`) MUST display high-contrast white text on their active colored background in both Light and Dark themes.
- **FR-02 (Delete All Duplicates Button Contrast):** The **Delete All Duplicates** action button MUST display white text alongside its white trash icon on its red destructive background in both Light and Dark themes.
- **FR-03 (Storage Analyzer-Wide Chip & Action Button Audit):** All filter chips, toggle chips, and primary/destructive action buttons across every Storage Analyzer tab (Overview, Large Files, Duplicates, Incomplete, Junk & Cache, and any other active tabs) MUST be audited and corrected so that:
  - Selected/active chips on colored backgrounds display readable white text (and icons, where present).
  - Unselected chips remain clearly readable against their surface in both Light and Dark themes.
  - Primary and destructive action buttons display readable high-contrast text matching their icon contrast in both Light and Dark themes.
- **FR-04 (Unconditional `.nomedia` Exclusion in Duplicate Detection):** Files named `.nomedia` (matched case-insensitively) MUST be unconditionally excluded from duplicate detection across all detection modes (`Size + Name`, `Content Hash`, `Similar Images`, etc.) and across all minimum size filters (including `All` / 0-byte or small files).
- **FR-05 (Duplicate Summary Accuracy):** Excluded `.nomedia` files MUST NOT be counted in the duplicate group count, copy count, reclaimable space ("saves X") totals, or "Select All Duplicates" / "Delete All Duplicates" operations.
- **FR-06 (Android TV Focus, Selected/Checked, and Unfocused Compliance):** On Android TV, all interactive controls in Storage Analyzer (filter chips, tabs, action buttons, and list items) MUST comply with the Android TV readability standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Active filter chips and selectable controls MUST remain visibly highlighted when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette) so the user can distinguish active selections from current D-pad focus.
  - **Unfocused State:** Unfocused buttons and controls MUST remain clearly readable with a visible frosted glass surface/outline and bright white text and icons (never static dark/black or low-contrast grey text on dark glass).

## Non-Functional Requirements
- **NFR-01 (Accessibility & Contrast):** All corrected text-on-background pairs across Light theme, Dark theme, custom wallpaper backgrounds, and Colorblind Palette modes MUST meet WCAG AA contrast (at least 4.5:1 for normal text and 3:1 for large/bold button text).
- **NFR-02 (No Scan Performance Regression):** Filtering out `.nomedia` files during duplicate scanning MUST introduce negligible overhead and MUST avoid reading/hashing `.nomedia` file contents unnecessarily.
- **NFR-03 (No Breaking Changes to Other Tools):** Excluding `.nomedia` from duplicate detection MUST NOT hide `.nomedia` files in normal file browsing (when "Show hidden files" is enabled) or alter other Storage Analyzer tabs unless they share duplicate-detection logic.

## Edge Cases & Error States
- **Case variations of `.nomedia`:** Files named `.NOMEDIA` or `.NoMedia` on case-insensitive or mixed-case storage volumes MUST also be excluded.
- **Zero-byte vs. non-empty `.nomedia` files:** Both 0-byte `.nomedia` files and non-empty `.nomedia` files (such as the 84-byte copies observed in Issue #106) MUST be excluded across all Min size filter settings.
- **Other dot-files:** Other hidden files (e.g., `.info`, `.gitignore`) are NOT `.nomedia` and continue to follow normal duplicate detection rules.
- **All duplicates were `.nomedia`:** If the only duplicate files on a volume were `.nomedia` files, the Duplicates tab MUST cleanly display the empty / no-duplicates state rather than showing an empty group or stale savings summary.
- **Dynamic Theme & Wallpaper Switching:** Switching between Light theme, Dark theme, custom wallpaper backgrounds, or Colorblind Palettes MUST preserve correct text contrast on all chips and action buttons without requiring an app restart.
- **Network / SAF / Secondary Storage Volumes:** `.nomedia` exclusion and UI contrast fixes MUST apply consistently regardless of which storage volume is selected in Storage Analyzer.

## Out of Scope
- Excluding other hidden or OS marker files (such as `.info`, `.noimage`, `.DS_Store`, `Thumbs.db`, `desktop.ini`).
- Adding a user-facing settings toggle to re-include `.nomedia` files in duplicate detection.
- Redesigning the overall layout or adding new tabs/filters to Storage Analyzer.
- Fixing theme contrast issues outside Storage Analyzer.

## Success Criteria
- [ ] On Mobile Light theme (including with a custom wallpaper), the selected **Detection** chip, selected **Min size** chip, and **Delete All Duplicates** button all display crisp white text.
- [ ] All filter chips and action buttons across all Storage Analyzer tabs have readable, high-contrast text in both Light and Dark themes on Mobile.
- [ ] On Android TV, all Storage Analyzer filter chips, buttons, and interactive items satisfy Focused (yellow fill + dark text, respecting Colorblind Palette), Selected/Checked unfocused (accent surface + 2dp border + white text), and Unfocused (frosted glass + bright white text) states.
- [ ] Scanning a storage volume containing multiple identical `.nomedia` files (both 0-byte and non-empty, any casing) produces zero `.nomedia` entries in duplicate results across all detection modes (`Size + Name`, `Content Hash`, `Similar Images`) and all Min size filters (`All`, etc.).
- [ ] Duplicate group counts, reclaimable space totals, and batch delete actions completely exclude `.nomedia` files.
- [ ] If `.nomedia` files were the only duplicates present, Storage Analyzer cleanly shows the empty/no-duplicates state.
- [ ] Behavior is verified across all store flavours (Google Play, Amazon, FOSS) on both Mobile and Android TV.
