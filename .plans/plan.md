# Implementation Plan: Custom Canvas Home Screen (Launcher-Style Bento Dashboard)

## Goals
Implement an optional, mobile-only **Custom Canvas** 4th Main Menu view mode (`MainMenuViewModeManager.ViewMode.CUSTOM_CANVAS`) delivering every requirement in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Single vertically scrolling bento grid with 4 columns on portrait phones auto-reflowing to 6–8 columns on tablets, foldables, and desktop Android ("GoogleBook").
- Discrete resizable card sizes (`1×1`, `2×1`, `1×2`, `2×2`, `4×1`, `4×2`) with per-type min/max bounds.
- All 5 v1 card types: **Pinned Folder**, **Pinned File** (icon or live preview thumbnail), **Image Tile / Polaroid Frame**, **Storage Analyzer Bar**, and **all existing UFM Pro Main Menu tiles**.
- Reuses UFM Pro's existing bottom dock (`LiquidGlassBarView` + `FloatingBarAdapter` + `QuickAccessManager`) styled to match Custom Canvas.
- Wallpaper customization (built-in curated, gallery image, solid/gradient, theme default, and system wallpaper when permitted) with blur & dim sliders, global glass style controls, and optional per-card style overrides.
- Follow existing 15 themes, AMOLED mode, font scaling, and `ColorblindPalette` by default, with user overrides taking precedence.
- Edit Mode with snap grid, drag-to-reorder, corner resize grips, remove badge, Undo/Redo, and 4-item toolbar (`+ Card`, `Wallpaper`, `Style`, `Presets`).
- Offline portable `.ufmcanvas` preset export/import (strict privacy redaction, validation, pre-import preview, Undo/restore previous layout, **"Tap to link"** placeholders for missing paths).
- Full integration into `SettingsBackupManager.kt` (mobile-only guard + base64 wallpaper/cover files).
- **Android TV untouched**, all 3 store flavours (`google`, `amazon`, `foss`) identical and 100% offline, **zero new third-party dependencies**.

---

## Architecture Overview

```mermaid
flowchart TD
    SBA["StorageBrowserActivity (mobile)"] -->|"viewMode == CUSTOM_CANVAS"| CC["CustomCanvasController"]
    SBA -->|"LIST / GRID / MODERN_CATEGORIZED"| SA["StorageAdapter (existing)"]
    SBA -->|"shared dock"| FB["LiquidGlassBarView / FloatingBarAdapter (reused)"]

    CC --> CV["CustomCanvasView (single scrolling bento canvas + snap grid overlay)"]
    CC --> ED["Edit Mode Bar + UndoRedoStack"]
    CC --> BG["CustomCanvasWallpaperLayer (BlurView / scrim / 5 sources)"]
    CC --> ST["CustomCanvasRepository (SharedPrefs JSON + filesDir/canvas_assets/)"]
    CC --> PR["CanvasPresetCodec (.ufmcanvas export/import + redaction + validator)"]

    CV -->|"resolve existing tiles"| BAT["StorageBrowserActivity.buildAllKnownTiles()"]
    CV -->|"dispatch tile click"| TH["StorageBrowserActivity.onStorageTileClicked()"]
    CV -->|"storage bars"| SAE["StorageAnalyzerEngine (StatFs + Room/walk)"]
    CV -->|"PDF/image/video previews"| PT["PdfThumbnailHelper + MediaThumbnailLoader (Coil 3)"]

    SBM["SettingsBackupManager (V3 backup)"] --> ST
```

### Key Architectural Decisions
1. **Dedicated `canvas/` package** (`za.kilowatch.ultimatefilemanager.canvas`) keeping pure data models, grid packing/reflow math, `UndoRedoStack`, and preset redaction/validation **free of `android.util.Log`** so they run in plain-JUnit unit tests.
2. **Embedded View Mode (no Activity bounce):** `CustomCanvasController` attaches inside `activity_storage_browser.xml`'s existing `BlurTarget` (`@+id/blurTargetStorage`) alongside `recyclerStorage`, swapping visibility cleanly when `mode == ViewMode.CUSTOM_CANVAS`. This lets the existing bottom dock (`cardFloatingBar`) live-blur the scrolling bento canvas **with zero duplication** and instant switching back to `LIST` / `GRID` / `MODERN_CATEGORIZED`.
3. **Adaptive Auto-Reflow Engine (`CanvasGridLayoutEngine`):** Every card stores logical placement (`orderIndex`, `col`, `row`, `spanX`, `spanY`) authored against the canonical 4-column phone grid. On wider screens (`widthDp >= 600` → 6 cols; `widthDp >= 900` → 8 cols), the engine deterministically packs cards into `activeCols` using `spanX.coerceAtMost(activeCols)` while preserving logical order and aspect ratio — zero card overlap, zero stretched cards, and no separate layouts to maintain.
4. **Offline Image Downscaling & Caching:** Gallery wallpapers and custom folder/Polaroid cover images are copied into `context.filesDir/canvas_assets/` and downscaled/compressed off the main thread (max 1920px longest edge for wallpapers, 1024px for card covers, WebP/JPEG). Memory cache leverages **Coil 3** (already bundled).
5. **Reusable Preset Redaction & Validation (`CanvasPresetCodec`):** Models `TileColorCodec` and `ThemePackManager`'s strict bounds checks. Any exported preset strips `filesDir/vault`, `saf://`, all virtual network/cloud schemes (`smb`, `ftp`, `sftp`, `nfs`, `tv`, `gdrive`, `onedrive`, `dropbox`, `s3`, `idrive-e2`, `webdav`, `rclone`), `UfmFileCrypto.isEncryptedFileName(...)`, and `NetworkShare`/`OnlineStorage` credentials. Import validates JSON structure, max file size (10 MB with wallpaper, 512 KB without), max card count (80), valid enum values, valid spans, and safe canonical paths before touching user state.
6. **Zero New Dependencies:** Reuses `BlurView` 4.0.0 (`LiquidGlassBarView`), Coil 3 (`3.4.0`), `org.json` / `Gson 2.11.0`, `kotlinx-coroutines` (`1.7.3`), `PdfRenderer`, `StatFs`, and Android `WallpaperManager`.

---

## Files to Create

All new Kotlin files live in `app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/` (plus one extracted PDF helper in `viewer/`):

### 1. Data Model & Pure Logic (Plain-JUnit Testable, No `android.util.Log`)
- **`canvas/CanvasModels.kt`** — Immutable data classes & enums:
  - `CanvasCardType`: `PINNED_FOLDER`, `PINNED_FILE`, `IMAGE_TILE`, `STORAGE_BAR`, `MAIN_MENU_TILE`
  - `CanvasCardSize`: `S1x1`, `S2x1`, `S1x2`, `S2x2`, `S4x1`, `S4x2` (with per-type allowed size sets and `minSpanX`/`minSpanY`)
  - `CanvasFrameStyle`: `GLASS`, `PHOTO_COVER`, `POLAROID`
  - `WallpaperSource`: `THEME_DEFAULT`, `BUILTIN`, `GALLERY_IMAGE`, `SOLID_OR_GRADIENT`, `SYSTEM_WALLPAPER`
  - `CanvasStyleConfig`: global glass opacity, blur intensity, corner radius dp, border visibility/opacity, contrast mode (`AUTO`, `LIGHT_TEXT`, `DARK_TEXT`), accent override (nullable → follows `ThemeHelper`/`ColorblindPalette`)
  - `CardStyleOverride`: nullable per-card overrides for `frameStyle`, `tintColor`, `opacity`, `borderVisible`, `cornerRadiusDp`, `polaroidTiltDeg`, `coverAssetName`
  - `CanvasCard`: `id`, `type`, `label`, `subtitle`, `tileId` (for `MAIN_MENU_TILE`), `targetPath` / `targetUri` (for pinned folder/file/image), `storageId` / `storageMountPath` (for `STORAGE_BAR`), `orderIndex`, `spanX`, `spanY`, `isPlaceholder`, `override: CardStyleOverride?`
  - `CanvasWallpaperConfig`: `source`, `builtinId`, `assetFileName`, `solidColor`, `gradientStart`, `gradientEnd`, `blurPercent`, `dimPercent`
  - `CanvasState`: `schemaVersion`, `cards: List<CanvasCard>`, `style: CanvasStyleConfig`, `wallpaper: CanvasWallpaperConfig`
- **`canvas/CanvasGridLayoutEngine.kt`** — Pure bento bin-packing & reflow engine:
  - `computeColumnCount(widthDp: Int): Int` (`<600` → 4, `600..899` → 6, `>=900` → 8)
  - `pack(cards: List<CanvasCard>, columns: Int): List<PlacedCard>` — deterministic top-left first-fit placement producing `(card, col, row, spanX, spanY)` with zero overlaps
  - `reorderCards(cards: List<CanvasCard>, fromId: String, targetCol: Int, targetRow: Int, columns: Int): List<CanvasCard>`
  - `resizeCard(cards: List<CanvasCard>, cardId: String, newSize: CanvasCardSize): List<CanvasCard>` (clamps to card type bounds)
- **`canvas/CanvasUndoRedoStack.kt`** — Pure bounded immutable state stack (max 30 snapshots) with `push()`, `undo()`, `redo()`, `canUndo`, `canRedo`, `clear()`.
- **`canvas/CanvasPresetCodec.kt`** — Pure JSON serialization, redaction, and validation for `.ufmcanvas` files:
  - `encode(state: CanvasState, includeWallpaper: Boolean, wallpaperBase64: String?): String`
  - `redactSensitiveData(cards: List<CanvasCard>): RedactionResult` — strips Vault paths (`vault/`), `.ufmenc` names, `saf://`, virtual network/cloud schemes, and marks private tiles as redacted placeholders
  - `decodeAndValidate(json: String): PresetDecodeResult` — validates schema version, max card count (`<= 80`), span bounds, safe filenames (no `..`, `/`, `\`), and base64 wallpaper size (`<= 8 MB` decoded)
  - `buildImportPreview(decoded: PresetDecodeResult, existingKnownTileIds: Set<String>, pathExists: (String) -> Boolean): PresetPreviewSummary`
- **`canvas/CanvasDefaults.kt`** — Generates the sensible starter layout (FR-13) using the device's available `buildAllKnownTiles(context)` (Internal Storage analyzer bar, core storage tiles, Downloads, Cloud/Network, Vault/FTP shortcuts — never a blank screen).

### 2. Persistence, Assets & Helpers
- **`canvas/CustomCanvasRepository.kt`** — Manages `SharedPreferences("custom_canvas_prefs")` (JSON serialized via `org.json` / `Gson`), in-memory cache, `filesDir/canvas_assets/` image store (with atomic write + safe cleanup), downscaling helper (`saveAssetFromUri(context, uri, maxEdgePx)`), and previous-layout snapshot for post-import Undo.
- **`canvas/BuiltinWallpapers.kt`** — Defines 4–6 curated offline vector/gradient drawable wallpapers (light/dark/aurora/slate/mountain-mist) bundled in `res/drawable/` with zero large binary bloat.
- **`viewer/PdfThumbnailHelper.kt`** — Extracted small reusable helper from `PdfViewerActivity.kt` (page-0 `PdfRenderer` bitmap extraction off main thread, cached in an `LruCache`, closes `PdfRenderer`/`ParcelFileDescriptor` cleanly).

### 3. UI Components & Bottom Sheets (Follow `UFMStandard`: Glass Dialogs/Sheets, Zero `simple_spinner_*`)
- **`canvas/CustomCanvasView.kt`** — Custom `FrameLayout` / `ViewGroup` inside a `NestedScrollView` that lays out `CanvasCard` views according to `CanvasGridLayoutEngine.pack(...)`:
  - Renders faint dotted snap-grid overlay in Edit Mode
  - Supports touch drag-to-reorder with live ghost preview & slot shifting
  - Supports corner drag-to-resize handles snapping to valid `CanvasCardSize` options, showing the `W×H` pill badge and `×` remove badge on the selected card
  - Clean `View Mode` with zero handles/overlays
- **`canvas/CustomCanvasCardBinder.kt`** — Binds each `CanvasCardType` view:
  - `PINNED_FOLDER`: glass icon card or photo-cover tile with gradient scrim, folder name, optional cached item count/size
  - `PINNED_FILE`: file icon or live thumbnail (`PdfThumbnailHelper` for PDF, `MediaThumbnailLoader`/Coil 3 for images/videos/audio)
  - `IMAGE_TILE`: clean photo tile or Polaroid frame (white inner frame, optional subtle tilt `-4°..+4°`, caption)
  - `STORAGE_BAR`: instant `StatFs` capacity/used/free bar; shows segmented category breakdown (using `ColorblindPalette.analyzer*` colors) **only** when the Room storage index (`StorageAnalyzerEngine.getCategories`) already exists for that volume (no background filesystem walk on Home screen)
  - `MAIN_MENU_TILE`: resolves via `buildAllKnownTiles(context)` + existing `TileColorManager` / `TileIconManager`
  - **Placeholder state (`"Tap to link"`):** clean dashed glass border card for missing/unlinked/revoked paths
- **`canvas/CustomCanvasWallpaperLayer.kt`** — Renders the 5 wallpaper sources (`THEME_DEFAULT`, `BUILTIN`, `GALLERY_IMAGE`, `SOLID_OR_GRADIENT`, `SYSTEM_WALLPAPER` via `WallpaperManager` inside safe try/catch with fallback) + blur (`RenderEffect` on API 31+ / downscaled stack blur fallback on API 26–30) + dim scrim.
- **`canvas/CustomCanvasController.kt`** — Orchestrates View Mode ↔ Edit Mode, Undo/Redo bar, toolbar actions (`+ Card`, `Wallpaper`, `Style`, `Presets`), card click routing (`StorageBrowserActivity.onStorageTileClicked` or file viewer launch), SAF relink picker, and docking style coordination with `cardFloatingBar`.
- **Bottom Sheets (matching `UFMStandard` glass sheets):**
  - `canvas/CanvasAddCardSheet.kt` — Pick card type (`Pinned Folder`, `Pinned File`, `Image / Polaroid`, `Storage Bar`, or searchable list of **all** existing Main Menu tiles).
  - `canvas/CanvasWallpaperSheet.kt` — Pick any of the 5 wallpaper sources + live Blur & Dim sliders.
  - `canvas/CanvasStyleSheet.kt` — Global glass opacity, blur, corner radius, border toggle/intensity, text contrast mode — plus per-card override mode with **"Reset to Global Style"**.
  - `canvas/CanvasPresetsSheet.kt` — Export `.ufmcanvas` (toggle: include wallpaper image; shows privacy redaction summary), Import `.ufmcanvas` (plaintext JSON) via `ACTION_OPEN_DOCUMENT` with **pre-import preview summary** (cards, wallpaper, missing/placeholder count, privacy notice) + Apply & Undo snackbar, plus **Reset to Default Layout**. (No multi-slot local preset library in v1.)

### 4. Layouts & Drawables (`app/src/main/res/`)
- `layout/view_custom_canvas.xml` — Root wallpaper layer + `NestedScrollView` + `CustomCanvasView` + subtle edit toolbar (`+ Card`, `Wallpaper`, `Style`, `Presets`) + edit top bar (`Customize Canvas`, Undo, Redo, `Done`).
- `layout/item_canvas_card_folder.xml`, `item_canvas_card_file.xml`, `item_canvas_card_image.xml`, `item_canvas_card_storage.xml`, `item_canvas_card_shortcut.xml`, `item_canvas_card_placeholder.xml`
- `layout/sheet_canvas_add_card.xml`, `sheet_canvas_wallpaper.xml`, `sheet_canvas_style.xml`, `sheet_canvas_presets.xml`
- Curated offline wallpaper drawables (`res/drawable/bg_canvas_wp_*.xml` — lightweight gradients/aurora/slate).
- Drawables: `bg_canvas_polaroid.xml`, `bg_canvas_placeholder_dashed.xml`, `bg_canvas_selected_outline.xml`, `bg_canvas_edit_bar.xml`.
- Icons (registered per `CLAUDE.md` icon checklist where applicable): `ic_canvas_edit.xml`, `ic_canvas_wallpaper.xml`, `ic_canvas_style.xml`, `ic_canvas_presets.xml`, `ic_canvas_pin.xml`, `ic_canvas_view_mode.xml`.

### 5. Unit Tests
- `app/src/test/java/za/kilowatch/ultimatefilemanager/canvas/CanvasGridLayoutEngineTest.kt`
- `app/src/test/java/za/kilowatch/ultimatefilemanager/canvas/CanvasPresetCodecTest.kt`
- `app/src/test/java/za/kilowatch/ultimatefilemanager/canvas/CanvasUndoRedoStackTest.kt`

---

## Files to Modify

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/MainMenuViewModeManager.kt`
- Add `CUSTOM_CANVAS` to `enum class ViewMode` (line 24–28). **Append at end** so existing ordinals (`LIST=0`, `GRID=1`, `MODERN_CATEGORIZED=2`) remain 100% backward-compatible!
- In `loadViewMode(context)` (lines 42–58): if `isTv && mode == ViewMode.CUSTOM_CANVAS`, coerce to `ViewMode.LIST` so TV can never enter Custom Canvas even after restoring a mobile backup.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MainMenuViewModeActivity.kt` & `res/layout/activity_main_menu_view_mode.xml`
- Add nullable `cardCustomCanvas: View?` and `checkContainerCustomCanvas: View?` (matching existing `cardModern` mobile-only pattern at lines 30, 51).
- Update `updateViewModeSelection(mode)` (lines 176–190) and `updateColumnsVisibility(mode)` (lines 223–241) to handle `CUSTOM_CANVAS` (hide column/list-size/reset-categories sections when selected).
- Add the **Custom Canvas** option card to `activity_main_menu_view_mode.xml` (mobile only). **Do NOT modify `activity_main_menu_view_mode_tv.xml`.**

### 3. `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` & `res/layout/activity_storage_browser.xml`
- Add a `<ViewStub>` (or lazily inflated container) `@+id/containerCustomCanvas` inside `BlurTarget` (`@+id/blurTargetStorage`, lines 409–428) so non-canvas users pay zero inflation/memory cost!
- Update `applyViewMode(animate)` (lines 6754–6854) exhaustive `when (mode)` to handle `ViewMode.CUSTOM_CANVAS` on `!isTv`: hide `recyclerStorage` & `layoutEmptyStorage`, inflate/bind `CustomCanvasController`, refresh floating dock style with glass/wallpaper match, and bypass `shouldHideDocked` (lines 6206–6214) so users have full manual control over what appears on the canvas.
- Update `updateToggleVisuals()` (lines 6856–6891) so when `CUSTOM_CANVAS` is active, hide the Grid/List toggle and legacy tile-color toolbar icons (`btnManageTiles`, `btnColorTile`, `btnImportColorCode`) and show **Edit (pencil)** + **Share Layout** icons instead.
- Wire card long-press in View Mode to enter Edit Mode with that card immediately selected.
- Reuse `onStorageTileClicked(item)` (line 2930+) for all `MAIN_MENU_TILE` taps and `applyFloatingBarStyle(...)` (lines 2568–2612) to theme the existing `cardFloatingBar` dock to match Custom Canvas's frosted-glass appearance.
- Handle `onBackPressed` / `OnBackPressedCallback`: if Custom Canvas is in Edit Mode, exit Edit Mode first rather than closing the app.

### 4. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
- Register `"custom_canvas_prefs"` in `getAvailableBackupItems(context)` inside the existing `!DeviceUtils.isTvDevice(context)` mobile-only block (lines 311–316).
- Register `"custom_canvas_prefs" to R.string.canvas_backup_label` in `parseBackupContent()` `prefsMapping` (lines 655–716).
- Follow the existing `icon_files` / shaders base64 pattern in `performExport()` (lines 554–618) and `performRestore()` (lines 1023–1094) to back up and restore `filesDir/canvas_assets/` with canonical path traversal checks and size caps.

### 5. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PdfViewerActivity.kt`
- Delegate page-0 thumbnail rendering to the extracted `PdfThumbnailHelper` (tiny non-behavioral refactor so Pinned File PDF preview cards share the same rendering logic).

### 6. `app/src/main/res/values/strings.xml`
- Add translatable string resources for Custom Canvas mode name, card types, editor actions, wallpaper sources, style controls, preset export/import/preview/redaction notices, `"Tap to link"` placeholder, and backup label. *(No changes to existing English strings unless required; if any existing string is edited, remove that key from all `values-*/strings.xml` per repo rule.)*

### 7. Icon Registration (for newly added `ic_canvas_*.xml` drawables)
- Register in `IconCustomizationManager.kt`, `IconCustomizationActivity.kt`, `IconPackExportActivity.kt`, and `strings.xml` per `CLAUDE.md` (skipping `SettingsActivity` / `ToolbarIconsActivity` / `ToolbarIconsPreferenceManager` for canvas-internal utility icons).

### 8. `CHANGELOG.md`
- Add a single batched entry under the current top version header (no version bump) at the end of `/implement`.

---

## Data Model

```json
{
  "schemaVersion": 1,
  "wallpaper": {
    "source": "BUILTIN",
    "builtinId": "alpine_mist",
    "assetFileName": null,
    "solidColor": null,
    "gradientStart": null,
    "gradientEnd": null,
    "blurPercent": 25,
    "dimPercent": 35
  },
  "style": {
    "glassOpacityPercent": 72,
    "blurPercent": 45,
    "cornerRadiusDp": 20,
    "borderVisible": true,
    "borderOpacityPercent": 22,
    "contrastMode": "AUTO",
    "accentColorHex": null
  },
  "cards": [
    {
      "id": "card_storage_internal",
      "type": "STORAGE_BAR",
      "label": "Internal Storage",
      "storageId": "primary",
      "storageMountPath": "/storage/emulated/0",
      "orderIndex": 0,
      "spanX": 4,
      "spanY": 1,
      "isPlaceholder": false,
      "override": null
    }
  ]
}
```

- **Preset file extension:** `.ufmcanvas` (JSON envelope with `magic: "UFM_CANVAS_V1"`, `schemaVersion: 1`, `canvas: {...}`, optional `wallpaperBase64`, `redactedCount: Int`).
- **Privacy Guarantee:** `redactedCount` tells the importing user how many private items (Vault, credentials, `.ufmenc`, network/cloud secrets) were automatically omitted on export.

---

## Dependencies
- **No new third-party dependencies.** Reuses:
  - `eightbitlab.com.blurview` (`4.0.0`) via `LiquidGlassBarView`
  - Coil 3 (`3.4.0`) for image/cover loading & caching
  - `Gson` (`2.11.0`) / `org.json` for JSON persistence & preset codec
  - `kotlinx-coroutines` (`1.7.3`) for background thumbnail/storage/wallpaper work
  - Android SDK `PdfRenderer`, `StatFs`, `WallpaperManager`, `ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT`
- **R8 impact:** Zero new ProGuard/R8 keep rules required (if using `Gson`, keep models with `@SerializedName` or serialize manually via `org.json` — **manual `org.json` serialization is preferred** because it matches `MainMenuViewModeManager` / `SettingsBackupManager` and requires zero R8 keep rules!).

---

## Test Plan

### Automated Unit Tests (Plain JUnit)
Run: `./gradlew testMobileGoogleDebugUnitTest`
- **`CanvasGridLayoutEngineTest`**:
  - Verify `computeColumnCount` returns `4` (phone), `6` (tablet), `8` (desktop/wide).
  - Verify zero overlaps across mixed `1×1`, `2×1`, `1×2`, `2×2`, `4×1`, `4×2` cards at 4, 6, and 8 columns.
  - Verify `resizeCard` clamps to per-type min/max bounds.
  - Verify `reorderCards` preserves all card IDs with no duplicates or loss.
- **`CanvasPresetCodecTest`**:
  - Verify round-trip `encode` → `decodeAndValidate`.
  - Verify redaction strips `filesDir/vault`, `saf://`, `smb://`, `ftp://`, `gdrive://`, `s3://`, `webdav://`, `rclone://`, and `.ufmenc` paths.
  - Verify malformed JSON, excessive card counts (`> 80`), path traversal (`../`), invalid spans, and oversized wallpaper base64 are rejected safely.
  - Verify `buildImportPreview` flags missing paths as `"Tap to link"` placeholders.
- **`CanvasUndoRedoStackTest`**:
  - Verify push, undo, redo, branch truncation on push after undo, and max capacity bound.

### Build Verification
- `./gradlew assembleMobileGoogleDebug assembleMobileAmazonDebug assembleMobileFossDebug assembleTvGoogleDebug`
  - Confirms all 3 mobile store flavours compile cleanly and TV build is unaffected.

### Manual Device Verification
1. Switch Main Menu View Mode between Modern Categorized, Classic List, Classic Grid, and **Custom Canvas** — verify layout persists and switching back loses zero data.
2. Test starter layout on first launch of Custom Canvas (no blank screen).
3. Add, drag-reorder, resize (`1×1`–`4×2`), and remove each of the 5 v1 card types (Pinned Folder, Pinned File PDF/image, Image/Polaroid tile, Storage Bar, and existing Main Menu tiles like Cloud, Network, Vault, FTP, SD Card).
4. Verify existing bottom dock renders inside Custom Canvas with matching frosted-glass style and live scroll blur.
5. Test all 5 wallpaper sources (built-in, gallery, solid/gradient, theme default, system wallpaper) + blur/dim sliders + global glass style + per-card override + "Reset to Global Style".
6. Test Undo/Redo in Edit Mode and Back button exiting Edit Mode cleanly.
7. Export `.ufmcanvas` preset (with and without wallpaper), confirm no Vault/network credentials appear in JSON, import onto a clean state, verify preview summary + Undo restore + `"Tap to link"` placeholders for missing paths.
8. Verify Settings Backup & Restore preserves Custom Canvas layout & wallpaper.
9. Test portrait phone (4-col) and rotated/tablet/foldable wide screen (6–8 col) reflow.
10. Verify Android TV launches normally with unchanged Main Menu even if a mobile backup containing `CUSTOM_CANVAS` is restored.

---

## Risks & Mitigations
| Risk | Mitigation |
| --- | --- |
| **Memory spike / jank from full-res wallpapers or PDF previews** | Downscale wallpapers (max 1920px) and covers (max 1024px) to `filesDir/canvas_assets/` off main thread; cache thumbnails in `LruCache`/Coil 3; lazy-inflate Custom Canvas via `ViewStub` so non-users pay zero overhead. |
| **Real-time blur lag on older Android 8–10 devices** | Reuse `BlurView`/`LiquidGlassBarView` (which uses API-appropriate backends and falls back gracefully to translucent tinted fill + crisp border when blur is disabled or unsupported). |
| **Privacy leak in shared `.ufmcanvas` presets** | Explicit redaction pass strips `vault/`, `.ufmenc`, `saf://`, and all virtual network/cloud schemes + credentials; show redaction count on export and preview on import. |
| **Malformed/malicious imported preset crashing the app** | Strict bounds validation (file size, card count `<= 80`, safe asset names, canonical path check, valid enum/span ranges) before replacing state; always keep Undo snapshot. |
| **Unreadable text over bright/busy wallpapers** | Default conservative dim scrim (35%) and frosted glass opacity (72%) + `AUTO` contrast mode + user Blur/Dim sliders. |
| **Existing `ViewMode` ordinals broken by new enum value** | Append `CUSTOM_CANVAS` at the **end** of `MainMenuViewModeManager.ViewMode`; guard `isTv` in `loadViewMode()`. |
| **R8 shrinking breaking JSON serialization** | Use explicit manual `org.json` `toJson()`/`fromJson()` in `CanvasModels` / `CanvasPresetCodec` — zero reflection, zero new R8 keep rules. |
| **StorageAnalyzerEngine walk slowing canvas bind** | Never walk the filesystem on the Home screen; show instant `StatFs` used/free bar, and overlay Room-indexed category segments only when an index already exists. |
