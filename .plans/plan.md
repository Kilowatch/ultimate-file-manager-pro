# Implementation Plan: Fix Vertically Stretched Folder Tiles in Grid View

## Goals
Fix the vertically stretched folder/file cards reported on Samsung SM-T575 (SDK 33, FOSS `2.3.5-FOSS`, landscape tablet, 5-column Local Storage grid) so that:
- Grid tiles always size tightly to their content (1:1 square icon/thumbnail area + compact label area below it) with zero large empty gaps (**FR-01**, **FR-02**).
- Icons, corner badges (e.g., lightning bolt), and folder/file names align consistently at identical vertical offsets across every card in the same row regardless of name length or non-Latin text (**FR-03**, **NFR-03**).
- Fix applies uniformly across Standalone, Tabbed, and Twin Window modes for both Local/SAF and Network/Cloud grids, across all store flavours (Google, Amazon, FOSS), and across phone/tablet portrait and landscape orientations (**FR-04**, **FR-05**, **FR-07**).
- Existing selection borders, badges, text truncation/wrapping, and Android TV D-pad focus/selected/unfocused states are preserved with zero regressions (**FR-06**, **FR-08**).
- Scrolling remains smooth with no height jumping during recycling (**NFR-02**).

## Root Cause Analysis
1. **`ConstraintLayout` solver & vertical-bias drift in `item_file_grid.xml`:**
   - `layoutFileRow` (`app/src/main/res/layout/item_file_grid.xml:19-165`) is a `ConstraintLayout` with `layout_height="wrap_content"` nested inside a `MaterialCardView` (`layout_height="wrap_content"`).
   - `frameIcon` (`lines 25-32`) uses `0dp × 0dp` with `app:layout_constraintDimensionRatio="1:1"`.
   - `txtFileName` (`lines 124-141`) is constrained to **both** `app:layout_constraintTop_toBottomOf="@id/frameIcon"` **and** `app:layout_constraintBottom_toBottomOf="parent"`, which defaults to `verticalBias="0.5"`.
   - Five unconstrained `0dp × 0dp` `GONE` compatibility stub views (`lines 157-163`) sit inside the same `ConstraintLayout`.
   - Measurement of the user's screenshot (`1920×1200`) confirms that `frameIcon` renders as a 1:1 square (~349×341px ending at `y≈600`), while `cardFile` extends past the bottom of the 1200px viewport and `txtFileName` drifts vertically to inconsistent positions across the 5 sibling cards (`Alarms` at `y≈830`, `Android` at `y≈961`, `armbat` at `y≈882`, `Audiobooks` at `y≈829`, `Autodesk` at `y≈994`).
2. **Same `ConstraintLayout` ratio pattern in `item_file_grid_overlay.xml`:**
   - `app/src/main/res/layout/item_file_grid_overlay.xml:19-167` uses the same `ConstraintLayout` + `0dp × 0dp` `layout_constraintDimensionRatio="1:1"` + unconstrained `GONE` stub views.
3. **Missing defensive height & `minimumHeight` resets in grid branches:**
   - Both `FileAdapter.kt` (`lines 1340, 1349-1357, 1430-1435`) and `NetworkFileAdapter.kt` (`lines 936, 945-954, 1026-1031`) explicitly reset `itemView.minimumHeight = 0` and enforce `params.height = ViewGroup.LayoutParams.WRAP_CONTENT` in **list** mode (`!isGrid`).
   - Neither adapter enforces `itemView.minimumHeight = 0`, `layoutRow.minimumHeight = 0`, or `params.height = ViewGroup.LayoutParams.WRAP_CONTENT` in **grid** mode (`isGrid`). Both also mutate `card.layoutParams` margins in-place (`FileAdapter.kt:1476`, `NetworkFileAdapter.kt:1072`) without reassigning `card.layoutParams`.
4. **Flavour / qualifier resource audit:**
   - Checked `app/src/foss/res/layout`, `app/src/main/res/layout-land`, `app/src/main/res/layout-sw600dp`, and `app/src/main/res/layout-television`. No overrides exist for `item_file_grid.xml`, `item_file_grid_overlay.xml`, or any browser layout. All browsers (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`) share the same two item layouts and adapters.

## Architecture Overview
Eliminate `ConstraintLayout` from grid item cards entirely by using deterministic, single-pass Android view groups paired with a tiny `SquareFrameLayout` that enforces `height = width` directly in `onMeasure()`:
- **`item_file_grid.xml` (text below icon):**
  `MaterialCardView (wrap_content)` → `LinearLayout (vertical, wrap_content, id=layoutFileRow)` →
  1. `SquareFrameLayout (match_parent, wrap_content, id=frameIcon)` containing `imgFileIcon`, `imgClipboardBadge`, `layoutTopRightBadges`, `imgAppBadge`, `imgIndexedBadge`, and `checkSelect` (`layout_gravity="top|start"`).
  2. `TextView (match_parent, wrap_content, id=txtFileName)` directly below `frameIcon`.
  3. Hidden `GONE` compatibility stub views (`txtFileInfo`, `txtFileSize`, `progressDiskUsage`, `txtDiskUsage`, `circularDiskUsage`).
- **`item_file_grid_overlay.xml` (text overlaid at bottom):**
  `MaterialCardView (wrap_content)` → `SquareFrameLayout (match_parent, wrap_content, id=layoutFileRow)` →
  - `FrameLayout (match_parent, match_parent, id=frameIcon)` containing `imgFileIcon`, `imgClipboardBadge`, `layoutTopRightBadges`, `imgAppBadge`, `imgIndexedBadge`.
  - `TextView (match_parent, wrap_content, layout_gravity="bottom", id=txtFileName)`.
  - `AppCompatCheckBox (28dp, 28dp, layout_gravity="top|start", id=checkSelect)`.
  - Hidden `GONE` compatibility stub views.
- **Adapter hardening (`FileAdapter.kt` & `NetworkFileAdapter.kt`):**
  In the `isGrid` branch of `bind()`, explicitly reset `itemView.minimumHeight = 0`, `layoutRow.minimumHeight = 0`, enforce `lp.height = ViewGroup.LayoutParams.WRAP_CONTENT`, and reassign `card.layoutParams = lp` after updating margins.

This guarantees:
1. It is **mathematically impossible** for a grid card to stretch past `cardWidth + textHeight + padding`.
2. It is **mathematically impossible** for `txtFileName` to drift vertically or sit at different offsets across siblings in a row.
3. Grid scrolling is faster and lighter because every card skips `ConstraintLayout` solver passes.
4. Zero changes to `GridLayoutManager` span counts, themes, colors, or `ViewModeManager`.

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/SquareFrameLayout.kt` — Deterministic 1:1 square container
- **What:** A minimal `FrameLayout` subclass that forces `measuredHeight == measuredWidth` during `onMeasure()` without relying on `ConstraintLayout` dimension ratios.
- **Key details:**
  - Standard `@JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0) : FrameLayout(context, attrs, defStyleAttr)`.
  - Overrides `onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)` to pass `widthMeasureSpec` as both width and height when width mode is not `UNSPECIFIED`; if width mode is `UNSPECIFIED` and height is specified, falls back to `super.onMeasure(...)`.
  - No `android.util.Log` calls; zero external dependencies.

## Files to Modify

### `app/src/main/res/layout/item_file_grid.xml` — Compact deterministic grid card (text below icon)
- **What:** Replace the inner `ConstraintLayout` (`@+id/layoutFileRow`) with a vertical `LinearLayout` (`layout_width="match_parent"`, `layout_height="wrap_content"`).
- **Key details:**
  - Keep root `MaterialCardView` (`@+id/cardFile`, `layout_width="match_parent"`, `layout_height="wrap_content"`).
  - Convert `@+id/frameIcon` from `FrameLayout` (`0dp × 0dp` ratio) to `za.kilowatch.ultimatefilemanager.ui.SquareFrameLayout` (`layout_width="match_parent"`, `layout_height="wrap_content"`).
  - Move `@+id/checkSelect` inside `@+id/frameIcon` with `android:layout_gravity="top|start"` and `android:layout_margin="6dp"` (preserving exact visual position).
  - Place `@+id/txtFileName` directly after `@+id/frameIcon` as a `LinearLayout` child (`layout_width="match_parent"`, `layout_height="wrap_content"`, `android:minLines="2"`, `android:gravity="top|center_horizontal"`), removing all `app:layout_constraint*` attributes (especially `layout_constraintBottom_toBottomOf="parent"`). This reserves a fixed 2-line label height so sibling cards in a row share identical outer bottom edges while keeping 1-line and 2-line names top-aligned right below the icon (per `clarifications.md` Q1).
  - Keep all badge views (`imgClipboardBadge`, `layoutTopRightBadges`, `imgPinnedBadge`, `imgProtectedBadge`, `imgHiddenBadge`, `imgAppBadge`, `imgIndexedBadge`) and `GONE` compatibility stub views (`txtFileInfo`, `txtFileSize`, `progressDiskUsage`, `txtDiskUsage`, `circularDiskUsage`) with identical IDs so `FileViewHolder` finds every view safely.

### `app/src/main/res/layout/item_file_grid_overlay.xml` — Compact deterministic grid card (text overlaid)
- **What:** Replace the inner `ConstraintLayout` (`@+id/layoutFileRow`) with `za.kilowatch.ultimatefilemanager.ui.SquareFrameLayout` (`layout_width="match_parent"`, `layout_height="wrap_content"`).
- **Key details:**
  - Keep root `MaterialCardView` (`@+id/cardFile`, `layout_width="match_parent"`, `layout_height="wrap_content"`).
  - Make `@+id/frameIcon` a `FrameLayout` (`layout_width="match_parent"`, `layout_height="match_parent"`) inside `layoutFileRow`.
  - Anchor `@+id/txtFileName` with `android:layout_gravity="bottom"` and `@+id/checkSelect` with `android:layout_gravity="top|start"`.
  - Keep all badge IDs and `GONE` compatibility stub views with identical IDs.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt` — Defensive grid height reset
- **What:** Harden the `isGrid` branch in `FileViewHolder.bind()` (`lines 1455-1479`).
- **Key details:**
  - For both mobile and TV in grid mode (`else` branch of `if (!isGrid)`):
    - Reset `itemView.minimumHeight = 0` and `layoutRow.minimumHeight = 0`.
    - Ensure `itemView.layoutParams?.let { lp -> ... }` sets `lp.width = ViewGroup.LayoutParams.MATCH_PARENT`, `lp.height = ViewGroup.LayoutParams.WRAP_CONTENT`, updates margins on mobile (`!isTv`), and reassigns `itemView.layoutParams = lp` when changed (or when margins change) so `RecyclerView` always re-measures cleanly.
  - Keep all existing corner-radius, outline, text-size, selection-border, badge, and TV focus/colorblind logic intact.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt` — Synchronized defensive grid height reset
- **What:** Mirror the exact same defensive grid height reset in `NetworkFileAdapter.kt` (`lines 1051-1075`) so Network/Cloud grids (Standalone, Tabbed, Twin Window) have identical safety guarantees.
- **Key details:**
  - Reset `itemView.minimumHeight = 0` and `layoutRow?.minimumHeight = 0` in the `isGrid` branch.
  - Ensure `lp.width = ViewGroup.LayoutParams.MATCH_PARENT`, `lp.height = ViewGroup.LayoutParams.WRAP_CONTENT`, update margins on mobile (`!isTv`), and reassign `itemView.layoutParams = lp`.
  - Keep all existing corner-radius, outline, text-size, selection-border, badge, and TV focus/colorblind logic intact.

### `CHANGELOG.md` — Document bug fix
- **What:** Add a single `### Fixed` entry under the current top version header (no version bump, per repo rules).

## Data Model
No data model, SharedPreferences, Room database, or settings backup changes.

## Dependencies
No new third-party dependencies.

## Test Plan
- **Build Verification:** Run `.\gradlew.bat assembleGoogleMobileDebug` (and/or unit test task) to verify compilation across Java/Kotlin/XML resources.
- **Static Layout Audit:** Confirm both `item_file_grid.xml` and `item_file_grid_overlay.xml` contain zero `ConstraintLayout` references, zero `layout_constraintBottom_toBottomOf` attributes, and preserve every view ID referenced by `FileAdapter.kt`, `NetworkFileAdapter.kt`, and `ViewStyleDetailActivity.kt`.
- **Unit Tests:** Run existing grid/view-style unit tests (`GridTextPositionPreferenceManagerTest`) and consider adding a small pure layout-contract or `SquareFrameLayout` Robolectric check only if already supported in test deps (no new dependencies).
- **Manual Verification Checklist (for user / device test):**
  1. Open Local Storage in Grid Small / Medium / Large on a landscape tablet (e.g., Samsung SM-T575, 5 columns) — verify cards are compact, square icon + label directly below, and multiple rows fit on screen.
  2. Verify all folder names in the same row align at the exact same vertical offset regardless of name length or Cyrillic/non-Latin characters.
  3. Open a directory with only 1–5 folders — confirm cards do NOT stretch to fill empty viewport height.
  4. Toggle Grid Text Position (`Below` vs `Overlay`) in Settings — confirm both layouts render compactly with badges (`imgIndexedBadge`, `imgAppBadge`, `imgClipboardBadge`, `layoutTopRightBadges`) and selection checkbox positioned properly.
  5. Test Standalone, Tabbed, and Twin Window modes for both Local/SAF and Network/Cloud browsers.
  6. Rotate between portrait and landscape and switch between List ↔ Grid repeatedly — verify no stale heights or margins carry over.
  7. Verify Android TV grid view (if available) keeps standard yellow focus highlight with dark text/icons, visible selected/checked border when unfocused, and crisp white unfocused text/icons.

## Risks & Mitigations
- **Risk:** `FileViewHolder` or `NetworkFileViewHolder` calls `findViewById` on a removed/renamed stub view ID → **Mitigation:** Preserve every single view ID identically in both `item_file_grid.xml` and `item_file_grid_overlay.xml` and audit IDs against both adapters.
- **Risk:** `ViewStyleDetailActivity.kt` inflates `item_file_grid.xml` / `item_file_grid_overlay.xml` inside a horizontal `LinearLayout` for live preview (`lines 433-468`) → **Mitigation:** Both layouts keep `MaterialCardView` as root and `SquareFrameLayout` sizes height from width (`widthMeasureSpec`), which works identically in `LinearLayout` and `RecyclerView`.
- **Risk:** Reassigning `itemView.layoutParams = lp` on every bind during fast scroll could trigger extra layout passes → **Mitigation:** Only reassign `itemView.layoutParams` when `height`, `width`, or margins actually differ from the current `LayoutParams`.
- **Risk:** `checkSelect` z-order inside `SquareFrameLayout` (`frameIcon`) → **Mitigation:** Place `checkSelect` as the last child of `frameIcon` so it always draws above `imgFileIcon` and corner badges.
- **Risk:** Android TV grid cards could lose selection stroke or focus styling → **Mitigation:** Keep root `MaterialCardView` (`@+id/cardFile`) and `ColorblindPalette.applyGridSelectionBorder(...)` completely unchanged.
