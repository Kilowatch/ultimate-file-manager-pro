# Implementation Plan: Android TV Media Player Control Focus Labels

## Goals
Implement all functional and non-functional requirements from `.plans/spec.md`:
- Reuse the existing frosted-glass floating focus hint pill (`TvHeaderFocusHintHelper` + `layout_tv_header_focus_hint.xml`) on **all** Android TV UFM Media Player icon-only controls (bottom transport bar, dynamically populated customizable controls strip, left side dock including Lyrics and SVG animation controls, top bar `btnBack`, playlist drawer `btnPlaylistClose`, and track sheet `btnTrackSheetSubtitleStyle`).
- Position pills smartly: **above** bottom controls, **to the right** of left side dock controls, and **below** top/header buttons, clamped safely inside screen bounds with zero layout shift.
- Display **dynamic localized labels** for Play/Pause (*Play* / *Pause*) and Skip Back / Skip Forward (including the user's configured skip duration), updating Play/Pause immediately if toggled while focused. Repeat and Shuffle use static short action names (*Repeat*, *Shuffle*).
- Add a **TV-only toggle** at the bottom of **Player Controls & Gestures** in **Media & Player Settings** (`activity_media_player_settings_tv.xml` + `MediaPlayerSettingsActivity.kt`) using a new `ic_control_focus_labels.xml` icon registered across the Icon Customization system, backed by `PlayerPreferencesManager` (enabled by default, persisted in `ufm_player_prefs` which is automatically included in `SettingsBackupManager`), taking effect immediately upon returning to the player.
- Preserve existing Android TV D-pad focus, selected/checked, and unfocused readability standards (respecting the active Colorblind Palette).

## Architecture Overview
Rather than duplicating popup window logic, extend the existing `TvHeaderFocusHintHelper` (`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/TvHeaderFocusHintHelper.kt`) with backward-compatible optional parameters:
1. **`HintPlacement` enum**: `BELOW` (default, unchanged browsing toolbar behavior), `ABOVE`, and `RIGHT`.
2. **Dynamic placement provider (`placementProvider: (View) -> HintPlacement`)**: Required because `UFMPlayerActivity.applyConfiguredButtonVisibility()` dynamically reparents buttons (e.g., `btnQuickMenu`, `btnSubtitles`, `btnAudioTrack`, `btnRepeat`, `btnShuffle`, `btnSettings`, `btnAspectMode`, `btnLyrics`) between `sideControlsLayout` and `customizableControlsStrip`. Checking `view.parent` at focus time ensures the pill always anchors on the correct side.
3. **Enabled predicate (`isEnabledProvider: () -> Boolean = { true }`)**: Checked on every `showFor(...)` call so disabling the toggle in Media & Player Settings immediately suppresses pills without detaching listeners.
4. **Idempotent listener registration**: Track each attached `View` via a `WeakHashMap<View, HintConfig>` so calling `attach(...)` again when `applyConfiguredButtonVisibility()` rebuilds `customizableControlsStrip` updates the config in place instead of stacking nested `OnFocusChangeListener` wrappers.
5. **Live refresh API (`refreshCurrent()`)**: Re-evaluates `labelProvider` and `isEnabledProvider` for `currentAnchor` (if still focused and shown), updating the pill text and repositioning in place when Play/Pause, Repeat, or Shuffle changes state while focused.
6. **Clean dismissal hooks**: Call `tvFocusHintHelper?.dismiss()` from `hideControls()`, `showTrackSheet()`, `dismissTrackSheet()`, playlist drawer open/close, `onPause()`, `onStop()`, `onDestroy()`, and when `isTvPlayerFocusHintsEnabled()` becomes `false` in `onResume()`.

```mermaid
flowchart LR
    Prefs["PlayerPreferencesManager\n(KEY_TV_PLAYER_FOCUS_HINTS = true)"]
    Settings["MediaPlayerSettingsActivity\n(TV cardTvPlayerFocusHints)"]
    Player["UFMPlayerActivity\n(isTv == true)"]
    Helper["TvHeaderFocusHintHelper\n(BELOW / ABOVE / RIGHT)"]
    Pill["layout_tv_header_focus_hint.xml\n(PopupWindow)"]

    Settings -->|"reads / writes"| Prefs
    Player -->|"isEnabledProvider"| Prefs
    Player -->|"attachAll / refreshCurrent / dismiss"| Helper
    Helper -->|"measures & clamps"| Pill
```

### Flavour & Registration Check
- **Resource flavours:** Only `app/src/main/res/` is modified; no `foss`/`tv` flavour overrides exist for `layout_tv_header_focus_hint.xml`, `activity_media_player_settings_tv.xml`, or `activity_ufm_player_tv.xml` (verify during `/implement` with a quick glob before editing `strings.xml`).
- **Settings Backup:** `SettingsBackupManager.kt` already backs up and restores the entire `ufm_player_prefs` SharedPreferences file (line 285, 406, 681, 832). Adding `KEY_TV_PLAYER_FOCUS_HINTS` inside `PlayerPreferencesManager` automatically participates in backup and restore with no changes to `SettingsBackupManager.kt`.
- **Icons:** Create new vector drawable `app/src/main/res/drawable/ic_control_focus_labels.xml` and register it per UFM's Icon Registration Checklist (`IconCustomizationManager.kt`, `IconCustomizationActivity.kt`, `IconPackExportActivity.kt`, `MediaPlayerSettingsActivity.kt`, and `strings.xml`).
- **Activities:** No new Activity is created; we modify existing `MediaPlayerSettingsActivity` (TV layout only per spec FR-10) and `UFMPlayerActivity`.

## Files to Create
### `app/src/main/res/drawable/ic_control_focus_labels.xml` — New vector icon for Control Focus Labels
- **What:** 24dp crisp Material-style vector icon representing a focus pill / label tag matching existing `ic_*.xml` monochrome icons (`tint`-ready).
- **Key details:** Registered in `IconCustomizationManager.ALL_BUILTIN_ICONS`, `IconCustomizationActivity` (Settings category), `IconPackExportActivity` (Settings category), `MediaPlayerSettingsActivity.applySettingsCardIcons()`, and `strings.xml` (`icon_settings_tv_player_focus_hints`).

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/TvHeaderFocusHintHelper.kt`
- **What:** Add `HintPlacement`, dynamic placement provider, `isEnabledProvider`, idempotent attachment, `refreshCurrent()`, and screen-clamped `ABOVE` / `RIGHT` / `BELOW` positioning.
- **Key details:**
  - Add `enum class HintPlacement { BELOW, ABOVE, RIGHT }`.
  - Add constructor parameter `private val isEnabledProvider: () -> Boolean = { true }` (default keeps all existing browsing toolbar call sites unchanged).
  - Add internal `private data class HintConfig(val labelProvider: () -> CharSequence?, val placementProvider: (View) -> HintPlacement)` and `private val attachedConfigs = WeakHashMap<View, HintConfig>()`.
  - Update `attach(anchorView: View, placementProvider: (View) -> HintPlacement = { HintPlacement.BELOW }, labelProvider: () -> CharSequence?)`:
    - If `anchorView` is already in `attachedConfigs`, simply replace its `HintConfig` and return (prevents chaining `OnFocusChangeListener` wrappers across strip rebuilds).
    - Otherwise wrap the existing `OnFocusChangeListener`, store the config in `attachedConfigs`, and invoke `showFor(v, config)` when `hasFocus && isEnabledProvider()`.
  - Add `fun refreshCurrent()`: if `currentAnchor` is non-null, attached, and focused:
    - If `!isEnabledProvider()`, call `dismiss()`.
    - Otherwise re-read `attachedConfigs[anchor]` and call `showFor(anchor, config)`.
  - Update `showFor(anchor: View, label: String, placement: HintPlacement)`:
    - Bail out early if `!isEnabledProvider()`, `!anchor.isAttachedToWindow`, `anchor.windowToken == null`, `anchor.visibility != View.VISIBLE`, or host Activity is finishing/destroyed.
    - Compute `(xOff, yOff)` relative to `anchor` using `getLocationOnScreen`, `tv.measuredWidth`, `tv.measuredHeight`, `screenWidth`, `screenHeight`, and `12dp` edge margin:
      - `BELOW`: centered horizontally under `anchor`, `yOff = +6dp` (exact existing behavior).
      - `ABOVE`: centered horizontally above `anchor`, `yOff = -(anchor.height + tv.measuredHeight + 6dp)`.
      - `RIGHT`: vertically centered to the right of `anchor`, `xOff = anchor.width + 8dp`, `yOff = -(anchor.height + tv.measuredHeight) / 2`.
    - Clamp target screen X to `[marginPx, (screenWidth - popupWidth - marginPx).coerceAtLeast(marginPx)]` and Y to `[marginPx, (screenHeight - tv.measuredHeight - marginPx).coerceAtLeast(marginPx)]`.
    - Keep `isFocusable = false`, `isTouchable = false`, `isOutsideTouchable = false`, and `setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))`.
    - Call `pw.update(...)` if already showing to prevent flicker during rapid transitions, or `pw.showAsDropDown(anchor, xOff, yOff)` otherwise (guarding `BadTokenException` / `IllegalArgumentException`).
  - Keep `dismiss()` safe and idempotent.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt`
- **What:** Add the persisted preference for TV player floating focus hint pills (default `true`).
- **Key details:**
  - Add constant `private const val KEY_TV_PLAYER_FOCUS_HINTS = "tv_player_focus_hints_enabled"` next to `KEY_PLAYER_BUTTON_TOASTS` (line 51).
  - Add methods:
    ```kotlin
    fun isTvFocusHintsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TV_PLAYER_FOCUS_HINTS, true)
    }

    fun setTvFocusHintsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TV_PLAYER_FOCUS_HINTS, enabled)
            .apply()
    }
    ```

### `app/src/main/res/layout/activity_media_player_settings_tv.xml`
- **What:** Add a TV-only toggle row (`cardTvPlayerFocusHints`) at the **bottom** of `cardGroupPlayerControls` (after `cardCustomizePlayerControls`, line 1089).
- **Key details:**
  - Add a `1dp` divider (`@color/tv_glass_border`) above the row, matching the existing dividers in `cardGroupPlayerControls`.
  - Mirror the exact structure and styling of `cardPlayerButtonToasts` (lines 377–427):
    - Row `LinearLayout` with `android:id="@+id/cardTvPlayerFocusHints"`, `android:clickable="true"`, `android:focusable="true"`, `android:focusableInTouchMode="false"`, `android:background="@android:color/transparent"`.
    - Icon `ImageView` (`36dp x 36dp`, `@drawable/ic_control_focus_labels`, `app:tint="@color/tv_icon_tint"`).
    - Title `TextView` (`@string/settings_tv_player_focus_hints_title`, `22sp`, `@color/tv_text_primary`).
    - Subtitle `TextView` (`android:id="@+id/txtTvPlayerFocusHintsSubtitle"`, `@string/settings_tv_player_focus_hints_subtitle_on`, `14sp`, `@color/tv_text_secondary`).
    - `SwitchMaterial` (`android:id="@+id/switchTvPlayerFocusHints"`, `android:checked="true"`, `android:clickable="false"`, `android:focusable="false"`).
  - Automatically gets standard TV yellow focus highlight + leading-edge focus marker via `MediaPlayerSettingsActivity.setupTvFocusForGroups()`.
  - Mobile layout `activity_media_player_settings.xml` is **not** modified (TV-only per FR-10).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt`
- **What:** Wire up `cardTvPlayerFocusHints`, `switchTvPlayerFocusHints`, and `txtTvPlayerFocusHintsSubtitle`.
- **Key details:**
  - Add nullable fields `switchTvPlayerFocusHints: SwitchMaterial?` and `txtTvPlayerFocusHintsSubtitle: TextView?` near line 70.
  - In `setupPlayerControlsSection()` (after `cardPlayerButtonToasts` at line 236): bind `findViewById<View>(R.id.cardTvPlayerFocusHints)?.let { ... }` to initialize checked state from `PlayerPreferencesManager.isTvFocusHintsEnabled(this)`, update subtitle, and toggle on click.
  - In `refreshAllStates()` (near line 432): sync switch and subtitle from `PlayerPreferencesManager.isTvFocusHintsEnabled(this)`.
  - Add `toggleTvPlayerFocusHints()` and `updateTvPlayerFocusHintsSubtitle(enabled: Boolean)` matching `togglePlayerButtonToasts()` / `updatePlayerButtonToastsSubtitle()`.
  - In `applySettingsCardIcons()` (near line 750): add `CardIcon(R.id.cardTvPlayerFocusHints, "settings_tv_player_focus_hints", R.drawable.ic_control_focus_labels)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationManager.kt`, `IconCustomizationActivity.kt`, `IconPackExportActivity.kt`
- **What:** Register `ic_control_focus_labels` / `"settings_tv_player_focus_hints"` in the icon customization system (UFM Icon Registration Checklist).
- **Key details:**
  - `IconCustomizationManager.kt`: Add `R.drawable.ic_control_focus_labels` to `ALL_BUILTIN_ICONS`.
  - `IconCustomizationActivity.kt`: Add `IconItemData("settings_tv_player_focus_hints", getString(R.string.icon_settings_tv_player_focus_hints), R.drawable.ic_control_focus_labels, ...)` in the Settings category.
  - `IconPackExportActivity.kt`: Add `"settings_tv_player_focus_hints"` to the Settings category icon ID list.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt`
- **What:** Create, attach, refresh, and dismiss `TvHeaderFocusHintHelper` for all Android TV icon-only controls.
- **Key details:**
  - Add field `private var tvFocusHintHelper: TvHeaderFocusHintHelper? = null`.
  - Add helper `private fun setupTvFocusHints()` (called only when `isTv == true`, right after views and dual-engine views are bound):
    - Instantiate `TvHeaderFocusHintHelper(this) { PlayerPreferencesManager.isTvFocusHintsEnabled(this) }`.
    - Placement resolver `placementFor(view: View)`:
      - `view.id == R.id.btnBack || view.id == R.id.btnPlaylistClose || view.id == R.id.btnTrackSheetSubtitleStyle` → `HintPlacement.BELOW`
      - `view.parent === sideControlsLayout` → `HintPlacement.RIGHT`
      - Otherwise (bottom transport bar & `customizableControlsStrip`) → `HintPlacement.ABOVE`
    - Dynamic label resolvers:
      - `btnPlayPause`: `if (isActivelyPlaying()) getString(R.string.player_toast_pause) else getString(R.string.player_toast_play)`
      - `btnSkipBack`: formatted with configured skip interval when enabled, e.g., `getString(R.string.player_skip_back_duration_label, PlayerPreferencesManager.formatSkipLabel(this))` (falls back to `R.string.player_skip_back_content_desc`).
      - `btnSkipForward`: `getString(R.string.player_skip_forward_duration_label, PlayerPreferencesManager.formatSkipLabel(this))` (falls back to `R.string.player_skip_forward_content_desc`).
      - `btnPrev`: `getString(R.string.player_toast_previous)`
      - `btnNext`: `getString(R.string.player_toast_next)`
      - `btnPlaylist`: `getString(R.string.tv_player_button_playlist)`
      - `btnBack`: `getString(R.string.back)`
      - `btnPlaylistClose`: `getString(R.string.close)` (or `R.string.cancel` matching layout `contentDescription`)
      - `btnTrackSheetSubtitleStyle`: `getString(R.string.subtitle_style_dialog_title)`
      - `btnRepeat`: static short name `getString(R.string.repeat)`.
      - `btnShuffle`: static short name `getString(R.string.icon_media_shuffle)`.
      - `btnQuickMenu`, `btnSubtitles`, `btnLyrics`, `btnAudioTrack`, `btnSettings`, `btnAspectMode`, SVG animation buttons (`btnSvgModeToggle`, `btnSvgSpeed`, `btnSvgRestart`, `btnSvgPrevPanel`, `btnSvgNextPanel`), and any extra buttons in `customizableControlsStrip`: reuse `view.contentDescription` (populated from localized `strings.xml` / `PlayerActionCatalog.titleFor(...)`).
  - In `applyConfiguredButtonVisibility()` (lines 5150–5185): when `isTv`, call `attachTvFocusHintFor(btn)` for each visible button placed in `customizableControlsStrip` (idempotent because of `attachedConfigs`).
  - In `updatePlayPauseIcon()` (line 2756): call `tvFocusHintHelper?.refreshCurrent()` when `isTv` so Play ↔ Pause flips immediately while focused.
  - In `onResume()` (line 1652): if `isTv`, if `!PlayerPreferencesManager.isTvFocusHintsEnabled(this)` call `tvFocusHintHelper?.dismiss()` else `tvFocusHintHelper?.refreshCurrent()`.
  - In `hideControls()` (line 2615), `showTrackSheet()` (line 3201, before focus moves to track sheet), `dismissTrackSheet()` (line 3642), playlist drawer open/close, `onPause()` (line 1717), `onStop()` (line 1736), and `onDestroy()` (line 1741): call `tvFocusHintHelper?.dismiss()`.
  - In `showTrackSheet()`, guard side dock pill placement so opening the track sheet dismisses any lingering side-dock pill immediately and only re-shows if the user focuses `btnTrackSheetSubtitleStyle` (anchored `BELOW`).

### `app/src/main/res/values/strings.xml`
- **What:** Add localized strings for the TV settings toggle and dynamic skip duration labels (and no modification to existing keys, so no stale-translation deletions required).
- **Key details:**
  - `settings_tv_player_focus_hints_title`: `"Control Focus Labels"`
  - `settings_tv_player_focus_hints_subtitle_on`: `"Show floating text label when focusing player buttons"`
  - `settings_tv_player_focus_hints_subtitle_off`: `"Hide floating text labels on player buttons"`
  - `player_skip_back_duration_label`: `"Skip back %1$s"`
  - `player_skip_forward_duration_label`: `"Skip forward %1$s"`
  - `icon_settings_tv_player_focus_hints`: `"Control Focus Labels"`

## Data Model
- **SharedPreferences file:** `ufm_player_prefs` (existing file in `PlayerPreferencesManager.kt`).
- **New key:** `tv_player_focus_hints_enabled` (`Boolean`, default `true`).
- **Backup/Restore:** Automatically covered by existing `ufm_player_prefs` backup entry in `SettingsBackupManager.kt`.

## Dependencies
None — uses only existing Android SDK `PopupWindow`, `LayoutInflater`, `WeakHashMap`, and project helpers (`TvHeaderFocusHintHelper`, `PlayerPreferencesManager`).

## Test Plan
- **Unit tests:**
  - Verify `PlayerPreferencesManager.isTvFocusHintsEnabled` defaults to `true` and persists `false`/`true` across reads (if Robolectric/plain-JUnit harness supports it; otherwise verify via existing build/test task).
  - Verify `compileDebugKotlin` / `assembleStandardDebug` succeeds cleanly with zero warnings introduced in modified files.
- **Manual Android TV Verification (per spec Success Criteria):**
  1. Launch UFM Media Player on Android TV (video, audio with lyrics, and animated SVG).
  2. Confirm every icon-only button across the bottom transport bar, customizable controls strip, left side dock, top bar `Back`, playlist drawer `Close`, and track sheet `Subtitle Style` shows the frosted-glass focus hint pill on D-pad focus.
  3. Confirm placement: above bottom controls, to the right of left side dock controls, below top/header controls; verify no clipping at screen edges.
  4. Verify dynamic labels: Play/Pause toggles between *Play* and *Pause* while focused; Skip Back/Forward show the configured interval (e.g., `10s`, `30s`); Repeat/Shuffle reflect state.
  5. Navigate rapidly across controls and confirm no flicker, duplicate pills, or layout shift.
  6. Confirm pills dismiss immediately when controls auto-hide, focus moves to seek bar or playlist, track sheet opens, or player exits.
  7. Open **Media & Player Settings** on TV, confirm **Control Focus Labels** is **enabled** by default, displays yellow focus highlight when focused and readable white text when unfocused, respects Colorblind Palette, and toggling it off/on takes effect immediately on returning to the player without restarting playback.
  8. Confirm the toggle does **not** appear in Mobile **Media & Player Settings**.

## Risks & Mitigations
- **Duplicate `OnFocusChangeListener` wrappers after strip rebuilds:** Mitigated by tracking attached views in `WeakHashMap<View, HintConfig>` inside `TvHeaderFocusHintHelper` so re-attaching updates the config instead of wrapping again.
- **Side-dock buttons reparented into `customizableControlsStrip`:** Mitigated by resolving `HintPlacement` dynamically from `view.parent` at focus/show time rather than statically at attach time.
- **Orphaned `PopupWindow` over video on auto-hide / Activity finish:** Mitigated by calling `dismiss()` in `hideControls()`, `onPause()`, `onStop()`, `onDestroy()`, and guarding `showFor()` with `isAttachedToWindow`, `windowToken != null`, and `!isFinishing && !isDestroyed`.
- **Track sheet visual overlap with side-dock pill:** Mitigated by dismissing the pill when opening the track sheet and placing `btnTrackSheetSubtitleStyle`'s hint `BELOW`.
- **Existing browsing toolbar regression:** Mitigated by keeping all new parameters on `TvHeaderFocusHintHelper` optional with defaults matching the exact existing `BELOW` behavior.
