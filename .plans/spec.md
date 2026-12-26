# Specification: Tools Hub & Tool Suite Fixes

## Overview
Address five usability, navigation, and UI compliance issues in the recently added Tools Hub and its integrated file-processing tools. Specifically: relocate the Tools tile to the Utilities section of the Main Menu, replace all system SAF/media pickers with UFM's internal file picker (supporting local and network/cloud storage), fix Android TV D-pad focus navigation back to the Tools Hub category filter bar, add an inline output save-location selector to all file-producing tools, and bring all action buttons across the Tools screens into full compliance with UFMStandard on both Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to Main Menu, Tools Hub, individual Tool screens, and internal UFM File/Folder Picker flows)

## User Stories
- As a UFM user, I want the **Tools** tile to appear under **Utilities** instead of **Storage** on the Main Menu so that storage sections only contain actual drives and shares while utilities are grouped together.
- As a UFM user on Mobile or Android TV, I want every tool inside the Tools Hub to open UFM's internal file picker (supporting local drives, SD/USB, network shares, and online cloud storage) rather than the Android system SAF or media picker so that I have a consistent experience and full access to all my UFM storage locations, including on TV devices where system pickers are broken or unavailable.
- As an Android TV user browsing the Tools Hub, I want to be able to move D-pad focus back up from the tools grid to the category filter buttons ("All", "PDF Tools", "Image Tools", "Video Tools", "Audio Tools", "Utilities") and search bar at any time so that I never get trapped in the grid.
- As a UFM user running any tool that outputs a file, I want to see and choose the destination save folder directly on the tool's screen (supporting both local storage and network/cloud shares) so that my output files are saved exactly where I want them.
- As a UFM user on Mobile and Android TV, I want "Add Files", "Select File", and all primary/secondary action buttons across all Tools screens to follow UFMStandard styling and TV focus/readability rules so the interface looks polished, cohesive, and clearly readable in every state.

## Functional Requirements

### 1. Main Menu Placement (Tools Tile)
- **FR-01:** Move the **Tools** tile from the **Storage** section to the **Utilities** section on the Main Menu on both Mobile and Android TV.
- **FR-02:** Ensure the Tools tile remains properly categorized as a utility/feature tile across Main Menu ordering, custom tile groups, and picker modes (i.e., suppressed when the Main Menu is opened in file-picker or folder-picker mode so only actual storage volumes are shown).

### 2. Internal UFM File Picker Across All Tools
- **FR-03:** Replace every Android system file picker, SAF document picker, and system media picker invocation across all Tools Hub tools with UFM's internal file picker flow.
- **FR-04:** Support both single-file and multi-file selection modes matching each tool's input requirements (e.g., single file for PDF Split/Lock/OCR/Video Trim/Audio Cut; multiple files for PDF Merge/Images to PDF/Photo Collage/Video Join/Audio Join).
- **FR-05:** Filter or validate selectable files according to each tool's allowed file extensions (e.g., PDFs, images, videos, audio, Word/Markdown documents) and provide clear feedback if an incompatible file is chosen.
- **FR-06:** Allow users to pick input files from both local storage (internal storage, SD card, USB drives) and network/cloud shares accessible through UFM. When a remote file is selected, stage it locally before processing and clean up temporary staged files afterward.
- **FR-07:** When the internal file picker is launched from a tool, the initial storage view must present only storage drives, network shares, and cloud volumes (no feature tiles).
- **FR-08:** Preserve existing preselected-file launch behavior (e.g., when opening a tool from a file browser selection, the preselected compatible files remain loaded, and the user can still add or change files via the internal UFM file picker).

### 3. Android TV Focus Navigation in Tools Hub
- **FR-09:** On Android TV, pressing D-pad Up from the top row of the Tools Hub grid (including when a section header is above the top row) must reliably move focus back to the category filter bar ("All", "PDF Tools", "Image Tools", "Video Tools", "Audio Tools", "Utilities").
- **FR-10:** From the category filter bar, pressing D-pad Left/Right must navigate cleanly across all category buttons, pressing D-pad Up must reach the Search bar (and from there the Back button), and pressing D-pad Down must move into the first focusable tool card in the grid.
- **FR-11:** After switching categories or clearing a search query on Android TV, D-pad focus must remain valid and must not become lost or trapped.

### 4. Output Save Location Selector
- **FR-12:** Every tool that produces one or more output files must display an inline **Save Location** selector directly on the tool screen before execution, showing the currently selected destination path (human-readable local path or network/cloud share path).
- **FR-13:** By default, the Save Location must initialize to:
  1. The user's last explicitly chosen save folder for tools, if still accessible, OR
  2. The source file's parent folder when a local input file is loaded (or a sensible default user-accessible folder such as Documents/Downloads when no local source folder exists).
- **FR-14:** Tapping/activating the Save Location selector must open UFM's internal folder picker (showing only storage drives, network shares, and cloud volumes — no feature tiles) allowing the user to browse and confirm either a local folder or a network/cloud share folder.
- **FR-15:** Once confirmed, the chosen save location must be displayed on the tool screen, remembered as the user's preferred last-chosen save folder, and used as the output destination when the tool executes.
- **FR-16:** If the chosen save location is on a network/cloud share, the tool must write output to a local staging location and upload/copy the completed output file(s) to the selected remote destination, reporting progress and any transfer failure clearly.
- **FR-17:** Tools that do not produce saved files (e.g., read-only QR scanner or copy-only text OCR when no file is exported, or standalone utilities like Storage Analyzer / Vault / Document Scanner which manage their own flows) do not require a redundant save-location picker unless they export an output file.

### 5. UFMStandard Button Styling & TV Readability Audit
- **FR-18:** Update the "Add Files" button across all tool screens (Mobile and Android TV) so that it no longer appears plain/unstyled and strictly adheres to UFMStandard button styling (rounded primary/tonal glass styling with clear icon/label hierarchy on Mobile; 3-state TV button styling on Android TV).
- **FR-19:** Audit and update all primary, secondary, file-selection ("Add Files", "Select File", "Change File", "Save Location"), and action/run buttons across all Tools Hub and individual Tool screens on both Mobile and Android TV to strictly conform to UFMStandard.
- **FR-20:** On Android TV, every focusable button, chip/category toggle, card, and interactive control across the Tools Hub and all Tool screens must comply with the 3-state Android TV Focus & Readability Standard:
  - **Focused state:** Standard yellow focus fill (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked state (unfocused):** Accent-tinted surface with a visible 2dp bright accent border and crisp white text/icons (respecting Colorblind Palette) so the active category or mode is always distinguishable from the current D-pad focus.
  - **Unfocused state:** Visible frosted glass surface with a clear border and crisp bright white text and icons — never plain/borderless controls or low-contrast dark/grey text on dark glass.

## Non-Functional Requirements
- **NFR-01 (Responsiveness & Background Safety):** Staging remote input files and uploading output files to network/cloud shares must run asynchronously without blocking the UI thread, with progress indication and graceful cancellation.
- **NFR-02 (Accessibility & Colorblind Compliance):** All TV focus highlights, active-selection indicators, and mobile buttons must respect the app's active theme and Colorblind Palette settings.
- **NFR-03 (Consistency):** File-picker and folder-picker flows must behave consistently with existing UFM picker flows (e.g., Auto Backup / Document Scanner folder picker) and suppress all feature tiles in picker mode.
- **NFR-04 (Cleanliness):** Temporary files staged from or for network/cloud transfers must be cleaned up after completion, cancellation, or error to avoid leaving orphaned cache files.
- **NFR-05 (Localization):** Any new user-facing labels (e.g., Save Location selector labels, picker prompts, error messages) must use string resources; if any existing English string is modified, obsolete translations for that key must be removed from non-English string files per project rules.

## Edge Cases & Error States
- **Cancelled picker:** If the user backs out of the internal file picker or save-location folder picker without selecting anything, the tool screen must retain its previous file selection and save location unchanged.
- **Last-remembered save folder unavailable:** If the remembered save folder was deleted, unmounted (e.g., removed SD card/USB), or belongs to a disconnected/deleted network share, fall back gracefully to the source file's folder (or default local folder) and inform the user if they attempt to save to an unreachable destination.
- **Read-only / unwritable destination:** If the selected save folder is not writable or lacks storage space, display a clear error message and allow the user to pick another folder without losing their configured tool options.
- **Network/cloud transfer failure:** If staging a remote input file or uploading an output file to a network/cloud share fails (e.g., offline, auth expired, timeout), surface a clear, actionable error message and preserve the user's current tool state so they can retry or choose a local destination.
- **Empty category or search results on TV:** When a search returns no results on Android TV, D-pad focus must still be able to reach the "Clear Search" button, category bar, search field, and Back button without getting stuck.
- **Single-row or scrolled grid on TV:** Moving D-pad Up from the top visible row when scrolled down in the Tools Hub grid must scroll the grid up first, and once at the top of the grid, seamlessly transfer focus to the category filter bar.
- **Unsupported file type:** Selecting a file whose extension is not supported by the active tool must either be prevented/filtered in the picker or rejected with a clear message explaining the expected file types.
- **Duplicate filename in save location:** Saving to a folder that already contains a file with the same output name must safely auto-generate a non-colliding filename (e.g., numeric suffix) rather than silently overwriting existing user data.

## Out of Scope
- Adding new tools or new processing capabilities to the Tools Hub beyond the existing catalog.
- Redesigning the underlying processing engines (PDF, Image, Video, Audio, OCR) except where needed to accept staged input paths and write to the selected output destination.
- Changing the behavior of existing standalone utilities (Document Scanner, Storage Analyzer, Vault) that already manage their own independent flows.
- Other Main Menu reorganization or additional Tools fixes not listed in this specification (those will be handled in subsequent passes).

## Success Criteria
- [ ] **Main Menu:** The **Tools** tile appears under **Utilities** (not **Storage**) on both Mobile and Android TV, works inside custom tile groups, and is hidden when the Main Menu opens in any file-picker or folder-picker mode.
- [ ] **Internal File Picker:** Every tool in the Tools Hub that accepts user-selected files uses UFM's internal file picker (zero system SAF/media picker prompts remain), supports both local storage and network/cloud shares, and enforces single/multi-file and file-type rules.
- [ ] **TV Category Focus:** On Android TV, a user can navigate down from the Tools Hub category bar into the tools grid, scroll through tools, and navigate back up via D-pad to refocus "All", "PDF Tools", "Image Tools", "Video Tools", "Audio Tools", "Utilities", and the Search bar reliably every time.
- [ ] **Save Location Selector:** Every file-producing tool displays an inline Save Location selector (defaulting to the remembered folder or source file's folder), opens UFM's internal folder picker for local and network/cloud destinations, remembers the chosen location, and writes outputs to the selected destination.
- [ ] **UFMStandard Buttons & TV Readability:** "Add Files", "Select File", and all primary/secondary action buttons across all Tools screens follow UFMStandard on Mobile and satisfy Focused (yellow fill + dark text, Colorblind Palette aware), Selected/Checked (accent surface + 2dp accent border + white text), and Unfocused (frosted glass + visible border + crisp white text) readability standards on Android TV.
