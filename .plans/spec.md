# Specification: Per-Folder Deletion Rules

## Overview
Users can configure individual folders to override the global Recycle Bin behavior — choosing whether items deleted inside a specific folder are **moved to the Recycle Bin** or **permanently deleted immediately**. Rules automatically inherit down to subfolders using closest-ancestor precedence, are configured from Edit/Selection Mode via a new **Delete Rules** tool (prompting each selected folder individually when multiple folders are selected), and can be reviewed, edited, or cleared from a centralized management screen in Settings.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All — Standalone, Tabbed, and Twin Window (for both Local/External/SAF and Network/Cloud browsers)

## User Stories
- As a power user with global Recycle Bin enabled, I want to set temporary or download folders to **Permanently Delete** so that deleting large throwaway files frees space immediately without cluttering my Recycle Bin.
- As a power user with global Recycle Bin disabled, I want to set specific important folders (such as Documents or Photos) to **Move to Recycle Bin** so that accidental deletions in critical folders are still recoverable.
- As a user organizing multiple folders, I want to select several folders in Edit Mode, tap **Delete Rules**, and be prompted for each selected folder one by one so that I can assign different deletion behaviors to each folder in a single workflow.
- As a user managing my storage settings, I want a dedicated screen in Settings (similar to Favorites / Per-Folder Sort management) where I can review all folders with custom deletion rules, change a folder's rule, remove individual rules, or clear all rules.
- As a user deleting files, I want the delete confirmation dialog to clearly tell me whether my files will be moved to the Recycle Bin or permanently deleted so I never suffer an unexpected permanent deletion.

## Functional Requirements
- **FR-01 (Three-State Folder Rule Model):** Each folder supports three deletion rule states:
  - **Inherit (Default):** No explicit override on this folder; inherits from the closest ancestor rule or the global Recycle Bin setting.
  - **Move to Recycle Bin:** Deleted items inside this folder are moved to the Recycle Bin.
  - **Permanently Delete:** Deleted items inside this folder are permanently deleted immediately without moving to the Recycle Bin.
- **FR-02 (Closest-Ancestor Inheritance):** When determining the deletion behavior for an item, the system resolves rules starting from the item's containing folder and walking up through parent folders within the same storage/share. The closest ancestor with an explicit rule takes precedence. If no ancestor has an explicit rule, the global Recycle Bin setting applies.
- **FR-03 (Independent of Global Recycle Bin OFF):** Explicit per-folder rules apply even when the global Recycle Bin toggle is turned OFF. Files moved to the Recycle Bin via a per-folder "Move to Recycle Bin" rule remain viewable, restorable, and subject to Recycle Bin cleanup rules in the Recycle Bin screen.
- **FR-04 (Full Storage Coverage):** Per-folder deletion rules work across all storage types that support Recycle Bin: internal storage, SD card / USB / SAF storage, network shares (SMB, FTP, SFTP, etc.), and cloud storage.
- **FR-05 (Edit Mode "Delete Rules" Tool & Visibility Rules):** When the user is in Edit/Selection Mode and selects **only folders** (one or more folders, with no files or other item types selected), a **Delete Rules** action is available in the selection Tools menu and Floating Quick Action bar across all browser modes (Standalone, Tabbed, Twin Window) and both Local/SAF and Network/Cloud browsers.
  - **Strict Folder-Only Visibility:** If anything other than folders is selected (e.g., files only, or a mixed selection of files and folders), the **Delete Rules** option must be completely hidden.
  - **Long-Press / Toolbar Icon Show/Hide Rules:** The **Delete Rules** icon must obey the user's Toolbar / Quick Action show/hide icon customization rules (just like the other long-press/selection icons). It is enabled by default in the Tools menu and available to add to the Floating Quick Action Bar (without changing the 5 default Quick Bar slots). If hidden by the user in Toolbar Icons settings, it remains hidden even when only folders are selected.
  - **Icon Customization:** Uses a dedicated new vector icon registered across the full Icon Customization system (customizable and exportable in icon packs).
  - **Edit Mode Behavior:** After completing the Delete Rules prompt(s), Edit Mode automatically exits (clearing selection); if cancelled, Edit Mode remains active with the selection intact.
- **FR-06 (Single-Folder Rule Prompt):** When one folder is selected and the user activates **Delete Rules**, a dialog displays the folder's name, path/storage location, and current effective rule (indicating whether it is inherited or explicitly set), and allows selecting **Move to Recycle Bin**, **Permanently Delete**, or **Use Default (Inherit)**.
- **FR-07 (Multi-Folder Individual Prompting):** When multiple folders are selected and the user activates **Delete Rules**, the user is prompted for **each selected folder individually** in sequence (displaying progress such as "1 of N", the folder name/path, and its current rule). For each folder, the user can choose a rule, **Skip** that folder, or **Cancel** the remaining prompts (choices already confirmed for earlier folders remain saved).
- **FR-08 (Centralized Settings Review & Management):** Accessible both as a Settings card directly below **Recycle Bin** (with a subtitle showing the count of configured rules) and via a shortcut inside the **Recycle Bin** screen, a **Folder Delete Rules** screen (consistent with existing Favorites / Per-Folder Sort management screens) displays all folders that have explicit deletion rules, showing each folder's name, path/storage context, and active rule badge (*Recycle Bin* or *Permanently Delete*). From this screen, users can:
  - Tap a folder entry to change its rule or revert it to Default (Inherit).
  - Remove an individual folder rule.
  - Clear all folder rules (with a confirmation dialog).
  - See an empty state explaining how to set rules via Edit Mode when no rules are configured.
- **FR-09 (Consistent Enforcement Across Deletion Entry Points):** All deletion flows that currently honor the global Recycle Bin setting — including Standalone, Tabbed, and Twin Window browsers, Flat View, Search results, Media/Slideshow viewers, and utility deletion tools (Storage Analyzer, Duplicate Finder, Large Files Finder, Empty Folder Cleaner) — evaluate and apply the effective per-folder rule for each item being deleted.
- **FR-10 (Clear Delete Confirmation Dialog):** Whenever the user initiates deletion, the confirmation dialog reflects the effective resolved behavior (clearly distinguishing *Move to Recycle Bin* from *Permanently delete — cannot be undone*).
- **FR-11 (Mixed-Rule Multi-Item Deletion):** When deleting multiple items spanning different folders with conflicting effective rules (e.g., from Search results or Flat View), the confirmation dialog explicitly informs the user of the split (e.g., how many items will move to Recycle Bin and how many will be permanently deleted) before proceeding, and executes each item according to its own resolved rule.
- **FR-12 (Settings Backup & Restore):** All configured per-folder deletion rules and the optional folder-vs-contents delete prompt preference are included in Settings Backup and Restore.
- **FR-13 (Android TV & D-Pad Support):** Both the Edit Mode **Delete Rules** prompt(s), the optional folder-vs-contents delete prompt, and the Settings **Folder Delete Rules** management screen support full Android TV layout, D-pad navigation, and focus highlighting.
- **FR-14 (Optional "Delete Folder vs. Contents Only" Prompt):** A toggle setting in Settings (under Recycle Bin / Deletion), **disabled by default**, lets users enable a choice prompt when deleting folders:
  - When **enabled** and the user initiates **Delete** with **only folders** selected (1 or more folders, no regular files), the confirmation prompt lets the user choose between:
    - **Delete folder(s) & contents:** Deletes the selected folder(s) using the parent folder's resolved deletion rule and removes any stored Delete Rules on the deleted folder(s) and their subfolders.
    - **Delete contents only (keep folder):** Deletes all files and subfolders *inside* each selected folder using **that folder's own** resolved deletion rule (and removes any rules on deleted subfolders), while keeping the selected folder(s) themselves and their own Delete Rules intact.
  - When **disabled** (default), folder deletion proceeds directly with the standard confirmation without showing the contents-only option.
  - Applies across Standalone, Tabbed, and Twin Window browsers for both Local/SAF and Network/Cloud storage.
- **FR-15 (Automatic Rule Lifecycle Sync):** When a folder with an attached Delete Rule (or an ancestor of folders with Delete Rules) is deleted inside UFM (whether permanently deleted or moved to Recycle Bin), its rule and any descendant subfolder rules are automatically removed so the Settings **Folder Delete Rules** list immediately reflects only available folders. When a folder is renamed or moved inside UFM, its rule and any descendant rules are automatically updated to the new path.

## Non-Functional Requirements
- **NFR-01 (Performance):** Rule resolution must be fast enough to introduce no perceptible lag when opening delete dialogs or deleting large batches of files.
- **NFR-02 (Fail-Safe Defaults):** If a stored rule cannot be read or is malformed, deletion must safely fall back to the global Recycle Bin setting rather than silently forcing permanent deletion.
- **NFR-03 (Accessibility & Clarity):** Rule badges and confirmation prompts must clearly communicate *Recycle Bin* vs. *Permanent Delete* using explicit text and icons (never relying on color alone) to remain clear for colorblind and screen-reader users.
- **NFR-04 (Localization):** All new user-facing labels, dialog messages, badges, and empty-state descriptions must use standard string resources.

## Edge Cases & Error States
- **Nested Conflicting Rules:** If `/A` is set to *Permanently Delete*, `/A/B` is set to *Move to Recycle Bin*, and `/A/B/C` has no explicit rule, deleting a file inside `/A/B/C` resolves to *Move to Recycle Bin* (closest ancestor `/A/B` wins).
- **Deleting a Folder That Has a Rule:** Deleting items *inside* Folder X (including via "Delete contents only") uses Folder X's own rule and keeps Folder X's rule intact. Deleting Folder X *itself* uses Folder X's parent folder's resolved rule and automatically removes Folder X's rule (and any descendant folder rules) from Settings so unavailable folders do not linger in the list.
- **Deleting Contents of an Already-Empty Folder:** If the user chooses "Delete contents only" on an empty folder, the folder remains intact and the operation completes gracefully with clear feedback.
- **Mixed Selection (Files + Folders) in Edit Mode:** The **Delete Rules** tool is hidden/unavailable when any non-folder file is included in the selection.
- **Cancelling Mid-Way Through Multi-Folder Prompts:** If the user selects 4 folders, configures folders 1 and 2, and taps Cancel on folder 3, the rules for folders 1 and 2 remain saved while folders 3 and 4 remain unchanged.
- **Folder Renamed, Moved, or Deleted Externally:** Stale rules pointing to paths that no longer exist do not cause errors during browsing or deletion, remain visible in the Settings management screen so the user can remove them, and do not affect unrelated folders.
- **Disconnected Network/Cloud Share:** Rules configured for a network or cloud folder persist when offline and can still be viewed or removed in Settings without errors.
- **Inside the Recycle Bin Folder Itself:** Items inside the Recycle Bin (`.UFM_Recyclebin`) continue to use the Recycle Bin's own Restore and Permanent Delete actions and are not intercepted by per-folder deletion rules.
- **Same Path Prefix Collision:** A rule on `/Download` must never accidentally match a sibling folder named `/Downloads` (matching must respect folder path boundaries).
- **Root of Storage / Share:** Setting a rule on a root folder (e.g., internal storage root or a network share root) applies to all subfolders inside that storage/share unless overridden deeper.

## Out of Scope
- Per-folder custom Recycle Bin auto-delete retention periods (retention duration remains a single global Recycle Bin setting).
- Rules based on file type, extension, or file size (rules are strictly per-folder).
- Changing or saving per-folder rules directly inside the delete confirmation dialog.
- Automatic cross-device cloud sync of deletion rules outside of manual Settings Backup/Restore.

## Success Criteria
- [ ] The **Delete Rules** tool is visible **only** when 1 or more folders (and nothing else) are selected, is hidden for files or mixed selections, and respects the user's long-press / toolbar icon show/hide settings.
- [ ] A user can select a single folder in Edit Mode (Local, SAF, Network, or Cloud) across Standalone, Tabbed, and Twin Window modes, tap **Delete Rules**, and set it to *Move to Recycle Bin*, *Permanently Delete*, or *Inherit*.
- [ ] Selecting multiple folders in Edit Mode and tapping **Delete Rules** prompts the user individually for each folder with progress indication, Skip, and Cancel support.
- [ ] Deleting files in a folder with *Permanently Delete* deletes them immediately without moving to Trash, even when global Recycle Bin is ON.
- [ ] Deleting files in a folder with *Move to Recycle Bin* moves them to Trash and makes them restorable, even when global Recycle Bin is OFF.
- [ ] Subfolders inherit their closest ancestor's rule, and deeper overrides take precedence without prefix-collision bugs (`/Download` vs. `/Downloads`).
- [ ] Deleting a mixed selection across folders with different rules clearly warns the user of both counts and applies each item's respective rule accurately.
- [ ] The Settings **Folder Delete Rules** screen (accessible from Settings below Recycle Bin and from the Recycle Bin screen) lists all configured rules, lets the user edit, remove, or clear all rules, automatically drops rules for deleted folders, and works on both Mobile and Android TV.
- [ ] When the optional **Delete Folder vs. Contents Only** setting is enabled (off by default) and only folders are selected, deleting prompts the user to choose between deleting the folder(s) or deleting only their contents (applying each folder's own delete rule to its contents while preserving the folder and its rule).
- [ ] Per-folder deletion rules and the folder-vs-contents prompt setting survive Settings Backup and Restore.
