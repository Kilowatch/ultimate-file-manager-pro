# Task List: Enhanced Tile Customization (Title, Subtitle & Corner Radius)

## Setup
- [x] [T001] [P] Add all new translatable string resources to `app/src/main/res/values/strings.xml` — labels/hints for Title & Subtitle toggles/inputs, Corner Radius sliders, Default/dp readouts, and TV dialog strings (no existing English strings modified)

## Foundation
- [x] [T002] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileAppearanceHelper.kt` — stateless helper implementing `RADIUS_UNSET`, `resolveTitle()`, `resolveSubtitle()`, `applyRadii()` (always rounding default frosted/glass icon container when `iconCornerRadiusDp >= 0`), `applyGridReflow()`, and `applyListReflow()` (centering icon horizontally in List view when both title & subtitle are hidden and no progress/eject is shown), with zero `android.util.Log` calls
- [x] [T003] [P] Extend `TileColorConfig` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt` with `showTitle`, `showSubtitle`, `customTitle`, `customSubtitle`, `tileCornerRadiusDp`, `iconCornerRadiusDp`, `isDefault`, and backward-compatible `fromJson()` / `toJson()`
- [x] [T004] Update `TileColorManager.saveTileColor()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorManager.kt` to use `config.isDefault` instead of checking only the 5 colors
- [x] [T005] Extend `TileColorCodec.kt` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorCodec.kt` to emit `UFMP2-` (HMAC-SHA256 verified Base64url JSON) when any new field is non-default, keep emitting `UFMP-` v1 for color-only configs, and support decoding both `UFMP-` and `UFMP2-`

## Feature Implementation
- [x] [T006] Update `app/src/main/res/layout/item_storage_grid.xml` and `app/src/main/res/layout/item_storage_grid_tv.xml` — ensure `layout_goneMarginTop` and packed constraints collapse cleanly around `iconContainer` when title, subtitle, or both are `GONE`
- [x] [T007] Update `app/src/main/res/layout/item_storage_card.xml` and `app/src/main/res/layout/item_storage_card_tv.xml` — add `listRowContainer` / `textColumn` IDs on Mobile List and ensure clean horizontal centering when both text views and trailing progress/eject are `GONE`
- [x] [T008] [P] Integrate `TileAppearanceHelper` into `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt` — cache `defaultCardRadiusPx` per ViewHolder so recycled tiles always reset cleanly, apply radii in `applyCustomColors()`, apply Grid/List text reflow on bind, and apply styling to nested custom-tile child cards
- [x] [T009] Update `app/src/main/res/layout/bottom_sheet_tile_color.xml` — add `previewListRow` / `previewListTextColumn` IDs, fading vertical scrollbars on root `NestedScrollView`, and two new collapsible sections matching existing cards: **Title & Subtitle** (switches + OutlinedBox `TextInputLayout`s) and **Corner Radius** (`Slider`s `0–40dp` and `0–55dp` with numeric readout and reset buttons)
- [x] [T010] Wire new state, `ARG_*` Bundle persistence, switches/text watchers (preserve custom text while disabled), sliders/reset buttons, live Grid/List preview reflow, Reset, Done, Export, and Copy To in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorBottomSheet.kt`
- [x] [T011] Create `app/src/main/res/layout/dialog_tile_custom_text_tv.xml` — UFMStandard glass dialog (`bg_dialog_glass`, `TextInputLayout` OutlinedBox, stacked `selector_tv_button_yellow` / `selector_tv_button` embedded buttons, TV focus/readability compliant)
- [x] [T012] Update `app/src/main/res/layout/activity_tile_color_tv.xml` — add `tvPreviewListTextColumn` ID, `layout_goneMarginTop="8dp"` on `tvPreviewCapacity`, and fading vertical scrollbars on `recyclerColorSections`
- [x] [T013] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileColorTvActivity.kt` — add D-pad–friendly **Title & Subtitle** section (toggle buttons with Focused/Checked/Unfocused states + edit buttons opening `dialog_tile_custom_text_tv.xml`) and **Corner Radius** section (`-`/`+` `2dp` steppers for `0–40dp` and `0–55dp` with live readout & reset, updating text in place to preserve D-pad focus), wire live preview via `TileAppearanceHelper`, add 6 `RESULT_*` intent extras, and handle Reset/Export/Copy To
- [x] [T014] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` — read the 6 new `RESULT_*` extras from `tileColorTvLauncher`, and update Mobile **Copy To** (`onCopyTo` lambda) to merge style only (copy colors, `showTitle`, `showSubtitle`, `tileCornerRadiusDp`, `iconCornerRadiusDp` while preserving each target tile's own `customTitle` and `customSubtitle`)
- [x] [T015] Update TV **Copy To** save logic in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileCopyTvActivity.kt` to copy style only while preserving each target tile's own `customTitle` and `customSubtitle`

## Polish & Testing
- [x] [T016] Add plain-JUnit unit tests for `TileAppearanceHelper.resolveTitle`/`resolveSubtitle`, `TileColorConfig` JSON round-trip & legacy compatibility, and `TileColorCodec` v1/v2 round-trip & tampered HMAC rejection (and verify tests fail against a broken case)
- [x] [T017] Run unit tests (`./gradlew testMobileGoogleDebugUnitTest`) and verify builds separately: `./gradlew assembleMobileGoogleDebug` (TV build skipped per user request)
- [x] [T018] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump)
- [x] [T019] Run `python -u translate_strings.py verify` to sync translations
