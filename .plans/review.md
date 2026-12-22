# Code Review: Enhanced Tile Customization (Title, Subtitle & Corner Radius)

## Summary
The implementation follows the approved specification, plan, and clarifications closely across both Mobile and Android TV. `TileAppearanceHelper` cleanly centralizes text resolution, independent corner radius application, and Grid/List space-optimizing reflow with zero `android.util.Log` calls in pure logic. All `TileColorConfig` fields and `TileColorCodec` (`UFMP-` v1 + `UFMP2-` v2) paths preserve backward compatibility, and Copy To correctly merges style-only without overwriting target tiles' custom text. A small set of lifecycle, validation, and duplication issues were found and are ready to fix before adding unit tests (`T016`).

## Findings

### 🔴 Critical
- None found.

### 🟠 Major
- **[TileColorBottomSheet.kt:56-85]** In-progress edits (visibility toggles, custom title/subtitle, corner radii, and colors) are loaded only from `arguments` and never saved/restored via `onSaveInstanceState`. Rotating the device before pressing **Done** silently discards user changes. — *Suggested fix: Override `onSaveInstanceState` to persist all selected state fields and restore them from `savedInstanceState` when non-null in `onViewCreated`.*
- **[TileAppearanceHelper.kt:99-111]** Redundant `if (!isTv && !hasCustomIconBg) ... else if (!isTv && hasCustomIconBg)` stroke branch in `applyRadii()`, and **[TileColorTvActivity.kt:393-400]** `applyIconToContainer()` sets `iconContainer.background` immediately before `TileAppearanceHelper.applyRadii()` overwrites it on every preview update, causing unnecessary drawable allocations. — *Suggested fix: Simplify the stroke branch to `if (!isTv)` and remove the redundant `iconContainer.background` assignment from `TileColorTvActivity.applyIconToContainer()`.*

### 🟡 Minor
- **[StorageItem.kt:187-201]** `TileColorConfig.fromJson()` does not clamp/sanitize `tileRadius`, `iconRadius`, `customTitle`, or `customSubtitle` loaded from imported `UFMP2-` share codes or edited backup JSON. — *Suggested fix: Clamp `tileCornerRadiusDp` to `RADIUS_UNSET..TILE_RADIUS_MAX_DP`, `iconCornerRadiusDp` to `RADIUS_UNSET..ICON_RADIUS_MAX_DP` (treating any value `< -1` as `RADIUS_UNSET`), and trim/limit custom title/subtitle lengths via `TileAppearanceHelper.MAX_CUSTOM_TITLE_LENGTH` / `MAX_CUSTOM_SUBTITLE_LENGTH`.*
- **[TileColorBottomSheet.kt:517,526 & TileColorTvActivity.kt:361,375]** Magic fallback numbers (`20`, `12`, `16`) for unset corner radius sliders/steppers are duplicated inline. — *Suggested fix: Extract `DEFAULT_TILE_RADIUS_DP = 20` and `DEFAULT_ICON_RADIUS_DP_MOBILE = 12` / `DEFAULT_ICON_RADIUS_DP_TV = 16` into `TileAppearanceHelper`.*
- **[TileColorTvActivity.kt:393,397]** `isActivated = showTitle/showSubtitle` is redundant because `selector_tv_button.xml` checks `state_checked` and `state_selected`, not `state_activated`. — *Suggested fix: Keep `isSelected` only.*

### 🔵 Suggestions
- **[TileColorTvActivity.kt:412-430]** Pressing the IME **Done** action on the TV on-screen keyboard inside `dialog_tile_custom_text_tv.xml` does not submit/save the custom text. — *Rationale: Adding `setOnEditorActionListener` for `EditorInfo.IME_ACTION_DONE` makes TV text entry faster and more intuitive.*
- **[TileColorTvActivity.kt:391-405]** Set dynamic `contentDescription` on `btnTvToggleTitle` / `btnTvToggleSubtitle` / `btnTvEditTitle` / `btnTvEditSubtitle` reflecting current enabled/custom state for better TalkBack/accessibility support on TV.

## Checklist Coverage
- **Kotlin Correctness:** Clean (no unnecessary `!!`, proper `data class`, pure helpers free of `Log`). Minor sanitization finding in `fromJson()`.
- **Coroutines & Flow:** N/A (no coroutines introduced).
- **XML Views, Layouts & UFMStandard:** Clean (`bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window, stacked embedded buttons, `TextInputLayout` OutlinedBox, `scrollbars="vertical"` + `fadeScrollbars="true"`, `selector_tv_button` / `selector_tv_button_yellow` 3-state compliant).
- **Android Lifecycle & Architecture:** 1 Major finding (`onSaveInstanceState` in `TileColorBottomSheet`). No Fragment Activity casts, no memory leaks.
- **Performance:** 1 Major finding (redundant `iconContainer.background` allocation in `TileColorTvActivity`).
- **UFM Conventions, Flavours & R8:** Clean (no flavour overrides in `foss`/`tv`, no new Gradle dependencies, no R8 rules added, all strings in `strings.xml`, backup uses existing `tile_colors_prefs`).
- **Tests:** Unit tests pending in `T016`.

## Verdict
Needs minor/major fixes before `T016` — all findings above are pre-approved by the user and will be applied now.
