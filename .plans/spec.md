# Specification: Custom Canvas Home Screen (Launcher-Style Bento Dashboard)

## Overview
Add an optional, launcher-style **"Custom Canvas"** view mode to Ultimate File Manager Pro's Main Menu on mobile devices. Users can arrange resizable frosted-glass bento cards, pin files and folders with rich previews or photo covers, display image/Polaroid tiles and storage breakdown bars, place any existing UFM Pro Main Menu tile, customize wallpapers and glass styling, and share layout presets offline as portable files — while reusing UFM Pro's existing bottom dock with matching theme styling.

This mode is inspired by a private community suggestion emphasizing **polish over feature bloat**: the first impression must feel crisp, fast, cohesive, and immediately intuitive across phones, tablets, foldables, and large-screen desktop Android ("GoogleBook").

## Platform & Flavour Scope
- **Platforms:** Mobile only (Android phones, tablets, foldables, and large-screen / desktop Android). **Android TV is explicitly excluded** and continues using its existing Main Menu and D-pad interface unchanged.
- **Store Flavours:** All store flavours — Google Play, Amazon, and FOSS (F-Droid). Must work 100% locally and offline with no proprietary cloud dependencies.
- **Licensing / Monetization:** Included in the existing UFM Pro experience with no separate paywall or add-on purchase.
- **Browser Modes (if applicable):** N/A (applies to the Main Menu / Home screen only; browsing remains in existing Standalone, Tabbed, and Twin Window flows).

## User Stories
- As a **power user**, I want to opt into a Custom Canvas home screen mode alongside Modern Categorized, Classic List, and Classic Grid so that I can build a personalized dashboard without losing existing layouts.
- As a **creative or photo-heavy user**, I want to pin important folders as photo-cover tiles, pin key documents with visual previews, and add Polaroid-style image tiles so that my workspace feels personal and visual.
- As a **productivity user**, I want to place any existing UFM Pro Main Menu tile (Storage, SD Card, Network Shares, Cloud, Vault, FTP, Favorites, Tools, etc.) onto a single resizable bento grid alongside storage analyzer bars.
- As a **tablet / foldable / desktop Android user**, I want my Custom Canvas layout to adapt cleanly to wider screens without awkwardly stretched cards.
- As a **customization enthusiast**, I want to apply custom wallpapers (built-in, gallery image, or solid/gradient) with blur/dim controls and adjust frosted-glass styling globally or per card.
- As a **community member**, I want to export my layout as a shareable preset file and import presets created by others—with a preview, undo option, and safe handling of missing paths or private data.
- As an **existing user**, I want my Custom Canvas setup to be preserved in UFM Pro's Settings Backup & Restore and to reuse the existing bottom dock with matching theme styling.

## Functional Requirements

### Mode & Navigation
- **FR-01 (Opt-in View Mode):** Add **Custom Canvas** as a 4th Main Menu view mode option in the existing Main Menu View Mode selector (alongside Modern Categorized, Classic List, and Classic Grid). Switching modes must never destroy the user's Custom Canvas layout or their other view mode preferences.
- **FR-02 (Single Scrolling Page):** Present the Custom Canvas as a single vertically scrolling bento page.
- **FR-03 (Existing Dock Reuse):** Reuse UFM Pro's existing bottom dock on the Custom Canvas screen, visually styled with the active theme / frosted-glass appearance so it integrates seamlessly with the wallpaper and cards.
- **FR-04 (View Mode vs. Edit Mode):**
  - **View Mode (default):** Clean dashboard with no drag/resize handles or gridlines. Single tap opens the target file, folder, image, or UFM Pro feature/tile immediately.
  - **Edit Mode:** Entered via a dedicated Customize/Edit action in the header or long-press on an empty canvas area. Displays a subtle snap grid, card drag handles, resize grips on the selected card, remove action, Undo/Redo controls, Done button, and a compact bottom editor bar (`+ Card`, `Wallpaper`, `Style`, `Presets`).

### Bento Grid & Adaptive Sizing
- **FR-05 (Snap-Grid Placement):** Cards snap cleanly to a column-based grid (e.g., 4 columns on portrait phones) and support reordering via drag-and-drop with clear visual drop feedback.
- **FR-06 (Resizable Cards):** Each card supports discrete grid sizes (e.g., `1×1`, `2×1`, `1×2`, `2×2`, `4×1`, `4×2`) subject to sensible minimum and maximum bounds per card type so content never clips or becomes unreadable.
- **FR-07 (Adaptive Large-Screen Reflow):** A single saved layout automatically reflows from 4 columns on portrait phones to 6–8 columns on tablets, foldables, and large-screen / desktop Android windows without distorting card proportions or text legibility.

### v1 Card Types
- **FR-08 (Pinned Folder Card):** Link any accessible local or SAF folder. Display as either a frosted-glass icon card or a custom/folder-cover photo tile with a readable bottom gradient scrim, folder name, and optional item count / total size.
- **FR-09 (Pinned File Card):** Link any accessible file. Display as an icon card or a live visual thumbnail preview (for PDFs, images, and supported documents) with file name and pinned indicator.
- **FR-10 (Image Tile / Polaroid Frame):** Display a chosen image as a clean photo tile or a Polaroid-style framed card with optional subtle tilt, custom caption, and tap action (open image in viewer or open a linked folder).
- **FR-11 (Storage Analyzer Bar Card):** Display capacity and used/free breakdown for Internal Storage, SD Card, or another selectable storage volume, with a segmented horizontal category bar and concise legend.
- **FR-12 (All Existing Main Menu Tiles):** Allow users to add, move, resize, and remove **any** existing UFM Pro Main Menu tile on the canvas (including local storage, external/SD storage, categories, network shares, cloud accounts, Vault, FTP/file server, favorites, and tools/features) as `1×1` quick shortcuts or larger cards.
- **FR-13 (Sensible Default Starter Layout):** When a user enables Custom Canvas for the first time, populate a clean, immediately useful starter layout using their available storage and core UFM Pro tiles—never a blank empty screen.

### Wallpaper & Styling Customization
- **FR-14 (Wallpaper Sources):** Support five wallpaper sources behind the canvas:
  1. Curated built-in wallpapers (bundled offline)
  2. User-selected image from device gallery/storage
  3. Solid color or gradient
  4. Active UFM Pro theme background (default)
  5. Device system wallpaper (when permitted by the OS/device)
- **FR-15 (Wallpaper Controls):** Provide sliders for **Blur** and **Dim / Scrim opacity** so users can keep card text legible over any wallpaper.
- **FR-16 (Global Glass & Card Style Controls):** Allow users to adjust global card **transparency/opacity**, **blur/frosted effect** (with graceful fallback on older devices), **corner radius**, **border visibility/intensity**, and **accent/text contrast mode**.
- **FR-17 (Per-Card Style Overrides):** Allow users to optionally override style settings (background image/tint, opacity, border, or frame style such as Glass vs. Photo vs. Polaroid) on individual cards, with a one-tap "Reset to Global Style" option.
- **FR-18 (Theme & Accessibility Integration):** Follow UFM Pro's existing 15 themes, AMOLED dark mode, font scaling, and Colorblind Palette by default, with explicit Custom Canvas user overrides taking precedence over default theme styling.

### Shareable Layout Presets & Backup
- **FR-19 (Preset Export):** Allow users to export their Custom Canvas as a single portable preset file containing the grid layout, card types and sizes, global and per-card styling, wallpaper settings (with an explicit user toggle for whether to bundle the wallpaper image), and non-sensitive tile placeholders.
- **FR-20 (Privacy & Redaction on Export):** Never include sensitive or private data in an exported preset file—specifically exclude Vault paths/names, network/cloud server credentials or host details, hidden/private filenames, and local file contents.
- **FR-21 (Preset Import & Preview):** Before applying an imported preset, show a visual preview summary of what will change (cards, style, wallpaper, and any privacy/missing-item notices). Applying a preset must support **Undo / Restore previous layout** so users can revert immediately if they dislike it.
- **FR-22 (Missing Path Handling):** When an imported preset (or a device restore) references a folder, file, or image that does not exist or lacks permission on the user's device, render a clean **"Tap to link"** placeholder card in that exact grid slot rather than failing, dropping the card, or leaving an awkward gap.
- **FR-23 (Undo / Redo in Edit Mode):** Provide Undo and Redo actions during Edit Mode covering card add, remove, move, resize, and style edits.
- **FR-24 (Settings Backup & Restore):** Include the Custom Canvas layout, card definitions, styling preferences, and wallpaper reference in UFM Pro's existing Settings Backup & Restore flow.

## Non-Functional Requirements
- **NFR-01 (Smooth Performance):** Maintain smooth 60fps+ scrolling and responsive drag/resize gestures on mid-range mobile devices. Thumbnail previews and wallpaper blur must be cached and computed off the main UI thread.
- **NFR-02 (Offline & Zero Tracking):** All customization, styling, rendering, and preset export/import must work completely offline with zero network calls or analytics/tracking dependencies (strictly FOSS / F-Droid compliant).
- **NFR-03 (Storage Efficiency & Resilience):** Downscale/compress user wallpaper and cover images appropriately so canvas memory usage stays low and app startup remains fast. Avoid holding hard crashes or ANRs if an underlying image or pinned file is moved or deleted.
- **NFR-04 (Accessibility & Readability):** Maintain strong text/icon contrast against frosted-glass cards and wallpapers; respect system font size preferences and screen reader content descriptions for every card, handle, and toolbar control.
- **NFR-05 (Import Safety):** Validate and bound imported preset files (file type, structure, max file/image size, safe card counts and dimensions) before parsing or applying so malformed or oversized presets cannot crash or exhaust memory.
- **NFR-06 (Localization):** All new user-facing labels, card type names, editor controls, and placeholder prompts must use translatable string resources with no hardcoded English strings.

## Edge Cases & Error States
- **Deleted, moved, or unmounted pinned file/folder:** The card gracefully switches to an unavailable / **"Tap to link"** placeholder showing its original label and lets the user relink or remove it without crashing.
- **Revoked SAF or storage permission:** Prompt the user clearly to re-grant access or relink the folder/file when tapped.
- **Revoked wallpaper or system wallpaper permission:** Automatically fall back to the active UFM Pro theme background and show a non-blocking notice so the canvas remains readable.
- **Extremely bright or noisy wallpaper with low opacity:** Ensure dim/scrim defaults keep white/dark text legible; warn or gently guide users if contrast becomes unreadable.
- **Unsupported/corrupted preset file on import:** Reject safely with a clear error message and leave the user's current layout untouched.
- **Exported preset opened on a device with fewer/different storage volumes (e.g., no SD card, no cloud accounts):** Show clean placeholder/unlinked states for unavailable tiles without crashing or breaking grid order.
- **Orientation change / foldable unfold / window resize:** Preserve logical card order and relative sizes while cleanly reflowing the grid without overlapping cards.
- **Device without real-time blur support (older Android versions):** Seamlessly fall back to a high-quality translucent frosted tint + border so visuals remain crisp and readable.
- **Switching back from Custom Canvas to Modern Categorized / Classic List / Classic Grid:** Restore the previous mode immediately while retaining Custom Canvas state in case the user switches back later.
- **Exiting Edit Mode with unsaved or accidental changes:** Rely on instant Undo/Redo and clear `Done` confirmation (and consider prompting or preserving Undo so users never accidentally wipe their work).

## Out of Scope (v1)
- **Android TV support** (including D-pad canvas editing, TV widgets, or TV preset sharing).
- **Decorative stickers** (built-in sticker packs, custom PNG/WebP stickers, overlapping edge positioning, rotation, z-order). Deferred for a potential v2 if Custom Canvas gains traction.
- **Quote / Daily Note cards** (deferred to keep v1 focused on files, folders, storage, and existing UFM Pro tiles).
- **Live Audio Player / Current Jams card** (deferred for a potential v2).
- **Clock & Date / Device Status card** (deferred for a potential v2).
- **Multiple horizontally swipeable canvas pages** (v1 is a single vertically scrolling bento page).
- **Online community preset gallery / marketplace / cloud sync.**
- **Animated or video wallpapers.**
- **Hosting third-party Android OS home screen widgets (AppWidgets).**
- **Replacing the Android system launcher itself.**
- **Building a separate/duplicate bottom dock** (v1 reuses UFM Pro's existing dock with theme styling applied).

## Success Criteria
- [ ] Users on Mobile (phone, tablet, foldable, large-screen Android) can opt into **Custom Canvas** as a 4th Main Menu view mode and switch back to any existing mode without data loss.
- [ ] Android TV behavior and layout remain completely unchanged.
- [ ] Users can add, drag-reorder, resize (within card bounds), and remove all 5 v1 card types: Pinned Folder, Pinned File, Image/Polaroid Tile, Storage Analyzer Bar, and any existing UFM Pro Main Menu tile.
- [ ] UFM Pro's existing bottom dock renders cleanly inside Custom Canvas with matching frosted-glass / theme styling.
- [ ] Wallpaper selection (built-in, gallery, solid/gradient, theme default, system wallpaper when permitted), blur/dim sliders, global glass style controls, and per-card style overrides all apply immediately and persist across app restarts.
- [ ] Layout presets export offline without leaking any Vault, credential, or private file information, and import with a pre-apply preview, Undo/restore previous layout, and **"Tap to link"** placeholders for missing paths.
- [ ] Edit Mode supports Undo/Redo for add, remove, move, resize, and style changes.
- [ ] Custom Canvas settings and layout are included in UFM Pro's existing Settings Backup & Restore.
- [ ] Feature works identically across Google Play, Amazon, and FOSS (F-Droid) builds with zero network dependencies.
- [ ] Scrolling and Edit Mode interactions remain smooth with no crashes when pinned files, folders, or wallpapers are moved, deleted, or revoked.
- [ ] Draft visual mockups reviewed and aligned with v1 scope prior to implementation.
