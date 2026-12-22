# Implementation Plan: Enhanced Tile Customization (Title, Subtitle & Corner Radius)

## Goals
Implement all requirements from [spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Independent **show/hide toggles** and **optional custom text overrides** for both tile **title** and **subtitle** (FR-01 to FR-04).
- Separate **corner radius** controls for the **outer tile card** and **inner icon container**, with outer ring outlines following the tile card radius (FR-05, FR-06, FR-14).
- True **space optimization & reflow** when title, subtitle, or both are disabled — collapsing unused space and re-centering/balancing content in both **Grid** and **List** views and in the **live preview** (FR-07, FR-08).
- Full persistence, reset, Copy To, share code export/import, and backup **backward compatibility** (FR-09, FR-10, NFR-01).
- Full **Mobile & Android TV parity**, following `UFMStandard` and Android TV Focused / Selected / Unfocused readability + Colorblind Palette compliance (FR-11 to FR-13, NFR-03).

---

## Architecture Overview

1. **Single Data Model Extension (`TileColorConfig`)**
   All new fields live directly inside `TileColorConfig` with backward-compatible defaults (`showTitle = true`, `showSubtitle = true`, `customTitle = ""`, `customSubtitle = ""`, `tileCornerRadiusDp = -1`, `iconCornerRadiusDp = -1`). Because `TileColorManager`, `StorageBrowserActivity`, `TileCopyBottomSheet`, `TileCopyTvActivity`, and `SettingsBackupManager` (`tile_colors_prefs`) already serialize/deserialize `TileColorConfig`, no new SharedPreferences files or backup version bumps are required.

2. **Shared Tile Appearance Helper (`TileAppearanceHelper`)**
   A single stateless utility resolves effective title/subtitle text, applies outer card and inner icon container corner radii (without disturbing `MaterialCardView` stroke/ring behavior), and collapses/reflows spacing for Grid and List layouts. Reused by `StorageAdapter` (actual tiles + custom-tile children), `TileColorBottomSheet` (mobile preview), and `TileColorTvActivity` (TV preview) so preview and home screen tiles behave identically.

3. **Backward-Compatible Share Codes (`TileColorCodec`)**
   - Keep `UFMP-{16}-{16}-{16}` (v1) decode and encode intact for color-only configs.
   - Add `UFMP2-<base64url>.<hmac16>` (v2) when any new title/subtitle/radius field is non-default. `decode()` accepts both v1 and v2 seamlessly.

4. **Platform-Tailored Controls**
   - **Mobile (`TileColorBottomSheet`):** Two collapsible glass card sections matching existing color sections — **Title & Subtitle** (switches + OutlinedBox text inputs) and **Corner Radius** (Material `Slider`s with live dp readout and reset buttons).
   - **Android TV (`TileColorTvActivity`):** D-pad–first controls integrated into the left-panel `RecyclerView` — **Title & Subtitle** (toggle buttons with compliant Focused/Checked/Unfocused states + buttons launching a UFMStandard glass dialog for text entry) and **Corner Radius** (`-` / `+` D-pad steppers with live dp readout and reset).

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileAppearanceHelper.kt`
- **What:** Stateless helper for resolving tile title/subtitle, applying outer/inner corner radii, and collapsing unused text space in Grid and List tile layouts.
- **Key details:**
  - `const val RADIUS_UNSET = -1`
  - `resolveTitle(config: TileColorConfig, defaultTitle: String): String?`
    - Returns `null` if `!config.showTitle`; else `config.customTitle.trim().ifEmpty { defaultTitle.trim() }.ifEmpty { null }`.
  - `resolveSubtitle(config: TileColorConfig, defaultSubtitle: String): String?`
    - Returns `null` if `!config.showSubtitle`; else `config.customSubtitle.trim().ifEmpty { defaultSubtitle.trim() }.ifEmpty { null }`.
  - `applyRadii(context, card, iconContainer, config, isTv, defaultCardRadiusPx, defaultIconBgRes)`
    - Sets `card.radius = if (config.tileCornerRadiusDp >= 0) config.tileCornerRadiusDp * density else defaultCardRadiusPx`. (`MaterialCardView` ring stroke follows `card.radius` automatically.)
    - For `iconContainer`: if `config.iconCornerRadiusDp >= 0`, applies a `GradientDrawable` with `RECTANGLE` shape, `cornerRadius = iconCornerRadiusDp * density`, fill color = `config.iconBgColor` (if non-transparent) or default glass fill (`R.color.tv_glass_white_10` on TV, `R.color.mobile_glass_card` / frosted tint on Mobile), and 1dp `mobile_glass_stroke` on mobile when using default fill. Otherwise preserves existing icon background behavior.
  - `applyGridReflow(label: TextView, capacity: TextView, config: TileColorConfig, defaultTitle: String, defaultSubtitle: String, titleTopMarginDp: Int, subtitleTopMarginDp: Int)`
    - Sets text and `VISIBLE` / `GONE` based on `resolveTitle` / `resolveSubtitle`.
    - Adjusts `marginTop` so that when title is hidden and subtitle is visible, subtitle gets `titleTopMarginDp` directly under the icon; when both are hidden, both collapse to `GONE` with `0dp` margin so the card wraps symmetrically around the icon.
  - `applyListReflow(iconContainer: View?, textColumn: View?, label: TextView, capacity: TextView, hasProgressOrTrailing: Boolean, config: TileColorConfig, defaultTitle: String, defaultSubtitle: String, subtitleTopMarginDp: Int, isTv: Boolean)`
    - Sets text and `VISIBLE` / `GONE`.
    - When `label` is `GONE` and `capacity` is `VISIBLE`, sets `capacity.marginTop = 0`.
    - When both `label` and `capacity` are `GONE` and `!hasProgressOrTrailing`, collapses `textColumn` (`View.GONE` on Mobile `LinearLayout`) and centers `iconContainer` horizontally (gravity `CENTER_HORIZONTAL` on Mobile parent `LinearLayout`, or horizontal `start+end` constraints on TV `ConstraintLayout`). Otherwise restores normal start-aligned layout.
  - Zero `android.util.Log` calls so pure text-resolution functions remain plain-JUnit testable.

### `app/src/main/res/layout/dialog_tile_custom_text_tv.xml`
- **What:** UFMStandard glass dialog layout for entering custom tile title or subtitle on Android TV.
- **Key details:**
  - Root: `@drawable/bg_dialog_glass`, width `650dp` (set in dialog window), vertical padding.
  - Title (`20sp`, `sans-serif-black`, `@color/tv_text_primary`).
  - `TextInputLayout` (OutlinedBox, `boxBackgroundColor="@android:color/transparent"`, `hintTextColor="@color/tv_text_hint"`) + `TextInputEditText` (single-line, `imeOptions="actionDone"`, clear maxLength).
  - Embedded stacked buttons: primary Save (`@drawable/selector_tv_button_yellow`, `app:backgroundTint="@null"`, `@color/tv_button_text_selector`), secondary Cancel (`@drawable/selector_tv_button`, `app:backgroundTint="@null"`, `@color/tv_button_text_selector`), optional Clear/Default button.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt`
- **What:** Extend `TileColorConfig` (lines 151–179) with 6 new fields + `isDefault` property + backward-compatible JSON serialization.
- **Key details:**
  - New fields with defaults:
    - `val showTitle: Boolean = true`
    - `val showSubtitle: Boolean = true`
    - `val customTitle: String = ""`
    - `val customSubtitle: String = ""`
    - `val tileCornerRadiusDp: Int = TileAppearanceHelper.RADIUS_UNSET`
    - `val iconCornerRadiusDp: Int = TileAppearanceHelper.RADIUS_UNSET`
  - Add `val isDefault: Boolean` checking all 5 colors are `Color.TRANSPARENT`, `showTitle && showSubtitle`, `customTitle.isBlank() && customSubtitle.isBlank()`, and both radii `== RADIUS_UNSET`.
  - In `fromJson(json)`: use `optBoolean("showTitle", true)`, `optBoolean("showSubtitle", true)`, `optString("customTitle", "")`, `optString("customSubtitle", "")`, `optInt("tileRadius", -1)`, `optInt("iconRadius", -1)`.
  - In `toJson()`: write the new keys only when non-default (keeps JSON compact and clean for older versions).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorManager.kt`
- **What:** Replace the 5-color default check in `saveTileColor()` (lines 45–49) with `if (config.isDefault)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorCodec.kt`
- **What:** Add backward-compatible `UFMP2-` encoding/decoding for extended `TileColorConfig`.
- **Key details:**
  - `encode(config)`: if only colors are customized (all new fields default), keep emitting existing v1 `UFMP-{16}-{16}-{16}` format. Otherwise emit `UFMP2-<base64url(jsonBytes)>.<hmacHex16>` using the same `SIGNING_KEY` and `HmacSHA256`.
  - `decode(code)`: if prefix is `UFMP-`, run existing v1 decoder; if prefix is `UFMP2-`, verify constant-time HMAC, decode Base64url JSON, and parse via `TileColorConfig.fromJson(...)`.
  - `isValid(code)`: accept both valid `UFMP-` and `UFMP2-` formats.

### `app/src/main/res/layout/item_storage_grid.xml`
- **What:** Ensure Grid layout collapses cleanly around `iconContainer` when title and/or subtitle are `GONE`.
- **Key details:** Keep `padding="16dp"` on the inner `ConstraintLayout` (`wrap_content`). No trailing empty space below `iconContainer` when both text views are `GONE`. Add `app:layout_goneMarginTop="12dp"` on `txtStorageCapacity` if needed for when label is `GONE`.

### `app/src/main/res/layout/item_storage_card.xml`
- **What:** Add `android:id="@+id/listRowContainer"` on the horizontal `LinearLayout` (line 30) and `android:id="@+id/textColumn"` on the vertical text column `LinearLayout` (line 55) so `TileAppearanceHelper.applyListReflow()` can collapse the column and center `iconContainer` cleanly when both title and subtitle are hidden.

### `app/src/main/res/layout/item_storage_grid_tv.xml`
- **What:** Add `app:layout_goneMarginTop="16dp"` on `txtStorageCapacity` and verify `ConstraintLayout` packed vertical chain (`iconContainer` → `txtStorageLabel` → `txtStorageCapacity`) centers `iconContainer` cleanly when both text views are `GONE`.

### `app/src/main/res/layout/item_storage_card_tv.xml`
- **What:** Ensure `iconContainer` and text chain support clean horizontal centering when both `txtStorageLabel` and `txtStorageCapacity` (and progress) are `GONE`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt`
- **What:** Integrate `TileAppearanceHelper` into tile binding and `applyCustomColors()` (lines 1660–1684, 1931–2012, and custom-tile child binding ~972–1025).
- **Key details:**
  - Cache default card corner radius (`defaultCardRadiusPx`) on first bind per ViewHolder (so recycled views always reset cleanly to their layout default when `tileCornerRadiusDp == RADIUS_UNSET`!).
  - Call `TileAppearanceHelper.applyRadii(...)` inside `applyCustomColors()`.
  - Call `TileAppearanceHelper.applyGridReflow(...)` or `applyListReflow(...)` during bind using the tile's `TileColorConfig` (with the already-computed `item.label` and `formatTileSubtitle(context, item)` as defaults).
  - Also apply `applyRadii` / text resolution on nested custom-tile child cards if they use `tileColors[childItem.id]`.

### `app/src/main/res/layout/bottom_sheet_tile_color.xml`
- **What:**
  1. Add `android:id="@+id/previewListRow"` and `android:id="@+id/previewListTextColumn"` on the List preview card's inner containers (lines 164, 186) to mirror `item_storage_card.xml`.
  2. Add two new collapsible card sections matching the existing expandable section style:
     - **Title & Subtitle** (`titleSubtitleSectionHeader`, `titleSubtitleCollapsibleBody`, `titleSubtitleExpandIcon`):
       - Title visibility `MaterialSwitch` (`switchShowTitle`) + `TextInputLayout` (`tilCustomTitle`, OutlinedBox) / `TextInputEditText` (`etCustomTitle`, single-line, maxLength 60).
       - Subtitle visibility `MaterialSwitch` (`switchShowSubtitle`) + `TextInputLayout` (`tilCustomSubtitle`, OutlinedBox) / `TextInputEditText` (`etCustomSubtitle`, single-line, maxLength 80).
     - **Corner Radius** (`cornerRadiusSectionHeader`, `cornerRadiusCollapsibleBody`, `cornerRadiusExpandIcon`):
       - Tile Card Radius row: label + value readout (`txtTileRadiusValue`) + reset button (`btnResetTileRadius`) + Material `Slider` (`sliderTileRadius`, `valueFrom="0"`, `valueTo="40"`, `stepSize="1"`).
       - Icon Background Radius row: label + value readout (`txtIconRadiusValue`) + reset button (`btnResetIconRadius`) + Material `Slider` (`sliderIconRadius`, `valueFrom="0"`, `valueTo="55"`, `stepSize="1"`).
  3. Add `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` on the root `NestedScrollView` (line 2) per `UFMStandard`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorBottomSheet.kt`
- **What:** Wire up new state, arguments, controls, Reset, Done, Export, Copy To, and live preview.
- **Key details:**
  - Add state fields: `showTitle`, `showSubtitle`, `customTitle`, `customSubtitle`, `tileCornerRadiusDp`, `iconCornerRadiusDp`.
  - Pass/restore them via `ARG_*` Bundle args in `newInstance(...)` and `onViewCreated(...)` (handles rotation cleanly).
  - Bind switches, `TextWatcher`s, sliders, and reset buttons; disabling a switch sets `tilCustom*.isEnabled = false` and `alpha = 0.5f` while preserving the text value in the field.
  - Update `updatePreviewTile(view)` to call `TileAppearanceHelper.applyRadii(...)`, `applyGridReflow(...)`, and `applyListReflow(...)` so both Grid and List previews reflow live.
  - Update `btnReset` to reset all 6 new fields + UI controls (switches checked, text cleared, sliders reset to default readout) alongside colors and icon.
  - Include all 6 new fields in `buildConfig()` used by `btnDone`, `btnExport`, and `btnCopyTo`.

### `app/src/main/res/layout/activity_tile_color_tv.xml`
- **What:**
  1. Add `android:id="@+id/tvPreviewListTextColumn"` on the List preview text column (line 202) and `app:layout_goneMarginTop="8dp"` on `tvPreviewCapacity` (line 156) for clean preview reflow.
  2. Keep left-panel `recyclerColorSections` as the single scrollable D-pad list; add `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` per `UFMStandard`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorTvActivity.kt`
- **What:** Add two new view types inside the left-panel `RecyclerView` adapter (or append after the 5 color sections) for **Title & Subtitle** and **Corner Radius**, plus a helper `showCustomTextDialog(isTitle: Boolean)`.
- **Key details:**
  - **Title & Subtitle card:**
    - Two toggle buttons (`Show Title`, `Show Subtitle`) using `@drawable/selector_tv_button` with `isSelected`/`isChecked` reflecting state → Focused: yellow + dark text (Colorblind Palette aware); Selected (unfocused): accent surface + 2dp accent border + white text; Unfocused: frosted glass + white text.
    - Two edit buttons (`Edit Title`, `Edit Subtitle`) showing current custom text preview (or "Default"), opening `dialog_tile_custom_text_tv.xml`.
  - **Corner Radius card:**
    - Two D-pad stepper rows (`Tile Card Radius`, `Icon Background Radius`) with `-` / `+` buttons (`step = 2dp`, range `0..40dp` and `0..55dp`), live dp readout (`Default` or `XXdp`), and `Reset` button. All buttons use `@drawable/selector_tv_button` + `@color/tv_button_text_selector`.
  - Add 6 new `RESULT_*` intent extras in `TileColorTvActivity` companion object (`RESULT_SHOW_TITLE`, `RESULT_SHOW_SUBTITLE`, `RESULT_CUSTOM_TITLE`, `RESULT_CUSTOM_SUBTITLE`, `RESULT_TILE_RADIUS`, `RESULT_ICON_RADIUS`) and populate them in `buildResultIntent()`.
  - Load initial values from `TvTileDataHolder.sourceConfig` in `onCreate()`.
  - Update `updatePreview()` to use `TileAppearanceHelper.applyRadii(...)`, `applyGridReflow(...)`, and `applyListReflow(...)`.
  - Update `btnTvColorReset` to reset the 6 new fields and refresh adapter + preview.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`
- **What:** Read the 6 new `RESULT_*` extras in the `tileColorTvLauncher` callback (lines 725–734) when constructing `TileColorConfig` to save via `TileColorManager.saveTileColor(...)`.

### `app/src/main/res/values/strings.xml`
- **What:** Add all translatable string resources (no hardcoded English in Kotlin/XML):
  - `tile_custom_title_subtitle_section` ("Title & Subtitle")
  - `tile_show_title` ("Show Title")
  - `tile_show_subtitle` ("Show Subtitle")
  - `tile_custom_title_label` ("Custom Title")
  - `tile_custom_title_hint` ("Leave blank for default")
  - `tile_custom_subtitle_label` ("Custom Subtitle")
  - `tile_custom_subtitle_hint` ("Leave blank for default")
  - `tile_edit_title` ("Edit Title")
  - `tile_edit_subtitle` ("Edit Subtitle")
  - `tile_corner_radius_section` ("Corner Radius")
  - `tile_card_corner_radius` ("Tile Card Radius")
  - `tile_icon_corner_radius` ("Icon Background Radius")
  - `tile_corner_radius_default` ("Default")
  - `tile_corner_radius_dp` ("%1$d dp")
  - `tile_custom_text_default` ("Using default")
  - `tile_custom_text_reset` ("Use Default")

---

## Data Model

| Field | Type | Default | JSON Key | Range / Behavior |
|---|---|---|---|---|
| `showTitle` | `Boolean` | `true` | `"showTitle"` | `false` hides title and collapses its space |
| `showSubtitle` | `Boolean` | `true` | `"showSubtitle"` | `false` hides subtitle and collapses its space |
| `customTitle` | `String` | `""` | `"customTitle"` | Trimmed; blank falls back to default tile label; preserved while `showTitle == false` |
| `customSubtitle` | `String` | `""` | `"customSubtitle"` | Trimmed; blank falls back to default subtitle; preserved while `showSubtitle == false` |
| `tileCornerRadiusDp` | `Int` | `-1` | `"tileRadius"` | `-1` = layout default; `0..40` dp applied to `MaterialCardView.radius` |
| `iconCornerRadiusDp` | `Int` | `-1` | `"iconRadius"` | `-1` = layout default; `0..55` dp applied to `iconContainer` drawable |

*No new SharedPreferences file, no Room DB migration, no backup version bump.*

---

## Dependencies
- **None** — uses existing AndroidX, Material Components (`Slider`, `MaterialSwitch`, `TextInputLayout`, `MaterialCardView`), and `javax.crypto.Mac` already in the project.

---

## Test Plan
- **Unit tests (plain JUnit):**
  - `TileAppearanceHelper.resolveTitle` / `resolveSubtitle` (enabled/disabled, blank/whitespace trimming, custom override, fallback).
  - `TileColorConfig.fromJson` / `toJson` / `isDefault` round-trip and backward compatibility with legacy JSON missing new keys.
  - `TileColorCodec.encode` / `decode` for v1 (colors only) and v2 (extended fields) + tampered HMAC rejection.
- **Manual / Device verification:**
  - **Mobile Grid & List:** Toggle title off, subtitle off, both off, both on — verify unused space collapses and remaining content centers/balances with no blank gap in both live preview and Main Menu tiles.
  - **Custom text:** Set custom title/subtitle, verify whitespace-only falls back to default, disable then re-enable and verify custom text is preserved.
  - **Corner radius:** Drag both sliders `0dp` → max — verify outer tile card and inner icon container adjust independently, outer ring follows tile card radius, and icon is never clipped.
  - **Android TV D-pad:** Verify Focused (yellow + dark text), Selected/Checked (accent + 2dp border + white text), and Unfocused (frosted glass + white text) states on all new toggles, edit buttons, stepper buttons, and `dialog_tile_custom_text_tv.xml` — including with Colorblind Palette enabled.
  - **Persistence & interoperability:** Restart app, use Copy To, export/import share code (v1 and v2), backup/restore settings, and Reset tile.
- **Final implementation step:** Run `python -u translate_strings.py verify` after adding new strings to `strings.xml`.

---

## Risks & Mitigations
- **RecyclerView recycling leaking state (wrong radius or collapsed text column on other tiles)** → Always reset `card.radius` to cached `defaultCardRadiusPx`, reset `textColumn.visibility = View.VISIBLE`, reset `iconContainer` layout/constraints, and reset margins on every `bind()`.
- **Outer ring stroke clipping or mismatched radius** → Applying radius via `MaterialCardView.radius` ensures Material's built-in stroke outline tracks the corner radius seamlessly.
- **Tile icon clipped at large tile corner radius** → Keep generous padding inside tile cards and clamp inner icon `GradientDrawable` radius naturally to container half-size when rendering circles.
- **TV `RecyclerView` focus jumps when updating stepper text** → Call targeted `notifyItemChanged` payload or update TextViews directly in place instead of `notifyDataSetChanged()` so D-pad focus stays locked on the `+`/`-` button.
- **Old share codes / backups failing** → `TileColorCodec.decode()` retains v1 `UFMP-` path verbatim, and `TileColorConfig.fromJson()` uses `opt*` defaults for all new keys.
