# Implementation Plan: Bottom Floating Bar & Edit Mode Action Bar Improvements

_Based on `.plans/spec.md` and `.plans/clarifications.md` (GitHub Issue #72)_

## Goals
Deliver all requirements from `.plans/spec.md` and `.plans/clarifications.md` cleanly from a reverted baseline:
1. **Zero-change upgrade parity**: `Show Add (+) Button = ON`, `Bar Effects & Animations = OFF`, `Auto-hide on Scroll = OFF`.
2. **Settings UI**: Three mobile-only toggle rows under **Settings → Quick Access** (`Show Add (+)` visible only in `Bottom Floating Bar` mode; `Bar Effects & Animations` and `Auto-hide on Scroll` visible in all Quick Access modes), persisted in `floating_bar_prefs` (already in Settings Backup & Restore).
3. **Hide `+` Button**: Cleanly omit the trailing `+ Add` tile when OFF; hide the entire dock and reset bottom scroll clearance when 0 items are docked and `+` is OFF.
4. **True Liquid-Glass Effects, Live GPU Backdrop Blur & Interactive Lens (Both Bars)**:
   - Hardware-accelerated live backdrop blur on API 31+ using Android's `RenderNode` + `RenderEffect.createBlurEffect` (100% GPU, zero software `Canvas(Bitmap)` crashes on hardware bitmaps, zero external dependencies).
   - Rich multi-layer frosted glass fallback on API 26–30.
   - Sleek floating pill/capsule geometry (wrap-content centered horizontally on the main menu dock up to screen width, with generous inner padding so outer tiles never clip), subtle top-edge specular sheen, crisp glass rim, and clean non-bleeding shadow.
   - Interactive **Liquid-Glass Lens** overlay that appears on touch, expands slightly, glides smoothly with spring physics across items as the user drags, applies an AGSL magnification/refraction `RuntimeShader` on API 33+ (or frosted glass pill highlight on API 26–32), and activates the item under the finger on release (while yielding cleanly to horizontal scrolling when the dock overflows).
   - Smooth entrance/exit animations and `DiffUtil` dock item transitions; when system "Remove animations" is ON, static glass & blur remain visible and only motion is skipped.
5. **Auto-Hide on Scroll (Both Bars)**: Smooth scroll-down hide / scroll-up reveal with touch-blocking while hidden, guaranteed reappearance (top of list, resume, rotation, selection change, non-scrollable list, or toggle OFF), zero list jumps, and zero FAB jumping in file browsers.

---

## Architecture Overview

```
┌──────────────────────────────────────────────────────────────────────┐
│                     Shared Reusable Glass Engine                     │
│                                                                      │
│  1. LiquidGlassBarView (FrameLayout)                                 │
│     • API 31+: Hardware RenderNode + RenderEffect.createBlurEffect   │
│       captures parent/backdrop ViewGroup via RecordingCanvas         │
│       (hardware-bitmap safe, recursion-guarded, OnPreDrawListener).  │
│     • API 26-30: Multi-layer translucent frosted fill fallback.      │
│     • Draws clipped pill: [Blurred Backdrop] -> [Glass Tint] ->      │
│       [Top Specular Gradient] -> [Crisp 1dp Glass Rim].              │
│     • Zero shadow bleed-through (opaque blurred backdrop fills pill).│
│                                                                      │
│  2. LiquidGlassLensOverlay (View / Touch Delegate)                   │
│     • Touch-driven floating lens pill that tracks finger across      │
│       child items (both RecyclerView tiles and LinearLayout buttons).│
│     • Spring-smoothed position & width expansion on press/drag.      │
│     • API 33+: AGSL RuntimeShader (magnification + edge refraction + │
│       specular rim) applied to a RenderNode snapshot of bar content. │
│     • API 26-32: Frosted translucent lens pill with bright glass rim.│
│     • Yields to horizontal RecyclerView scroll when dock overflows.  │
│                                                                      │
│  3. AutoHideScrollController                                         │
│     • Shared RecyclerView.OnScrollListener + OnLayoutChangeListener. │
│     • Dead-zone threshold (~10dp), smooth translationY slide,        │
│       touch-interception disabled when hidden, never leaves bar      │
│       stranded (top, resume, non-scrollable, selection change).      │
└──────────────────────────────────────────────────────────────────────┘
            ▲                                      ▲
            │                                      │
  ┌─────────┴──────────────┐          ┌────────────┴───────────────────┐
  │ StorageBrowserActivity │          │ FloatingQuickActionBar (shared)│
  │ (Main Menu Dock)       │          │ • FileBrowserActivity          │
  │ • Wrap-content pill    │          │ • FileBrowserFragment (Tab/TW) │
  │ • Optional '+' tile    │          │ • NetworkBrowserActivity       │
  │ • DiffUtil updates     │          │ • NetworkBrowserFragment       │
  │ • Custom tile colors   │          │ • FlatViewActivity             │
  └────────────────────────┘          │ • RecentFilesActivity          │
                                      │ • SearchActivity               │
                                      └────────────────────────────────┘
```

### Key Architectural Decisions
- **Step 0 — Clean Revert**: Before creating/modifying any files, revert the previous broken edits in the 9 modified feature files (`git checkout -- ...` and delete the old `PressFeedback.kt`) so we implement cleanly from the original baseline.
- **Why `RenderNode` + `RenderEffect` instead of `Canvas(Bitmap)` or a third-party library**:
  - `RenderNode.beginRecording()` uses a hardware `RecordingCanvas`, completely eliminating the `IllegalStateException: Software rendering doesn't support hardware bitmaps` crash that broke the previous attempt.
  - Zero CPU pixel readback, zero bitmap allocations per frame, 60–120fps GPU blur on API 31+.
  - Zero new Gradle dependencies — 100% FOSS/F-Droid reproducible-build safe, zero R8 keep rules, zero policy/license document churn.
- **Why `LiquidGlassBarView` wraps both bars**:
  - `FloatingQuickActionBar` is already a single custom view shared by all 7 file-list hosts (Standalone, Tabbed, Twin Window, Flat View, Recent Files, Search). Replacing/wrapping its inner pill with `LiquidGlassBarView` automatically enables real backdrop blur (capturing its parent pane root `ViewGroup`, completely isolated per pane in Twin Window!) and the interactive liquid-glass lens across every screen with zero Activity casts in Fragments.
- **Respecting System "Remove animations" (FR-13)**:
  - Split preference queries into two helpers in `QuickAccessManager`:
    - `isEffectsEnabled(context)`: controls static glass styling, pill shape, and live backdrop blur (always shown when toggle is ON, even if system animations are off).
    - `areAnimationsActive(context)`: `isEffectsEnabled(context) && ANIMATOR_DURATION_SCALE != 0f` — controls motion animations (entrance/exit, spring glide, press scale).

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/LiquidGlassBarView.kt` — Hardware-accelerated frosted glass & live backdrop blur container
- **What:** Custom `FrameLayout` that renders either (a) the exact original flat `MaterialCardView`-equivalent look when `glassEnabled == false`, or (b) a true frosted pill with live GPU `RenderNode` + `RenderEffect` backdrop blur (API 31+) or rich multi-layer frosted glass (API 26–30), top specular light sheen, crisp glass rim, and clean non-bleeding shadow when `glassEnabled == true`.
- **Key details:**
  - `var glassEnabled: Boolean` — toggles glass mode cleanly.
  - `var cornerRadiusPx: Float` / `var pillMode: Boolean` — when `pillMode == true`, automatically sets `cornerRadius = height / 2f` on every size change via `onSizeChanged`.
  - `fun setGlassColors(tintColor: Int, strokeColor: Int, isLightTheme: Boolean)` — supports Light, Dark, AMOLED, and custom per-tile colors with balanced translucency (`0x78` over live blur on API 31+, `0xCC` on API 26–30).
  - `fun setBackdropSource(root: ViewGroup?)` — defaults to `parent as? ViewGroup`; attaches a lightweight `ViewTreeObserver.OnPreDrawListener` only when `glassEnabled && isShown && Build.VERSION.SDK_INT >= 31` to record the backdrop into a `RenderNode` with recursion guard (`isCapturingBackdrop`).
  - Clips children and backdrop cleanly via `OutlineProvider` (`clipToOutline = true`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/LiquidGlassLensOverlay.kt` — Interactive liquid-glass lens pill (Issue #72 reference video)
- **What:** Lightweight overlay `View` + touch-tracking helper placed inside `LiquidGlassBarView` (above the items container) that renders the floating liquid-glass bubble on touch/drag.
- **Key details:**
  - Tracks `ACTION_DOWN`, `ACTION_MOVE`, `ACTION_UP`, `ACTION_CANCEL` across child views (both `RecyclerView` tiles in the dock and `LinearLayout` action buttons in `FloatingQuickActionBar`).
  - Smoothly interpolates lens X position, width, and scale (expands ~1.08x on press, glides smoothly across items during drag, settles and fades out on release, activating the hovered item on `ACTION_UP` or canceling if finger drags outside).
  - **Scroll cooperation**: If the inner container is a scrollable `RecyclerView` that can scroll horizontally (`canScrollHorizontally(-1) || canScrollHorizontally(1)`), a horizontal drag beyond `touchSlop` cleanly yields to `RecyclerView` scrolling and fades out the lens instead of fighting the scroll.
  - **API 33+ AGSL refraction**: Uses `android.graphics.RuntimeShader` + `RenderNode` capture of the items container inside the lens bounds to apply subtle convex lens magnification, edge refraction, and specular rim highlight matching `issue72_example.mp4`.
  - **API 26–32 fallback**: Draws a sleek translucent glass bubble with top specular gradient and crisp bright rim border (same fluid gliding and spring physics).
  - Respects `animationsEnabled` (when system "Remove animations" is ON, snaps immediately without spring/scale motion).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/AutoHideScrollController.kt` — Shared auto-hide on scroll controller
- **What:** Reusable controller attaching to any `RecyclerView` and target bar `View` to handle scroll-down hide / scroll-up reveal cleanly for both the Main Menu dock and the Edit Mode Action Bar.
- **Key details:**
  - Constructor: `(barView: View, isFeatureEnabled: () -> Boolean, areAnimationsActive: () -> Boolean, isBarActive: () -> Boolean)`.
  - `fun attach(recyclerView: RecyclerView)` / `fun detach()` — registers `OnScrollListener` and `OnLayoutChangeListener`.
  - Dead-zone accumulation threshold (`10dp`), resets on direction reversal.
  - Hides by translating `barView.translationY = barView.height + bottomMargin + 24dp` and `alpha = 0f` (never changing `View.VISIBLE` so `ConstraintLayout` anchors like `fabTools` / `fabPaste` NEVER jump!).
  - **Touch-blocking while hidden**: Sets `barView.isEnabled = false` and blocks touch dispatch on `LiquidGlassBarView` when `isHidden == true` so ghost taps are impossible.
  - `fun reveal(animate: Boolean = true)` — called automatically on scroll up, reaching top (`!canScrollVertically(-1)`), non-scrollable layout change (`!canScrollVertically(1) && !canScrollVertically(-1)`), `onResume`, selection state change, or feature toggled OFF.
  - `fun reset()` — cancels animations and restores `translationY = 0f, alpha = 1f, hidden = false` (used on exit Edit Mode or dock disabled).

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/QuickAccessManager.kt` — Preferences
- **What:** Add the 3 new boolean preferences in `floating_bar_prefs` (already backed up by `SettingsBackupManager.kt` L312 & L650):
  - `KEY_SHOW_ADD = "pref_floating_bar_show_add"` (default **`true`**)
  - `KEY_EFFECTS = "pref_floating_bar_effects"` (default **`false`**)
  - `KEY_AUTO_HIDE = "pref_floating_bar_auto_hide"` (default **`false`**)
- **Key details:** Add `isShowAddButton`/`setShowAddButton`, `isEffectsEnabled`/`setEffectsEnabled`, `isAutoHideOnScroll`/`setAutoHideOnScroll`, and `areAnimationsActive(context)` (`isEffectsEnabled(context)` && `ANIMATOR_DURATION_SCALE != 0f`).

### `app/src/main/res/values/strings.xml` — New translatable strings
- **What:** Add 6 new string resources (no existing keys modified, preserving all translations):
  - `quick_access_show_add_title` / `quick_access_show_add_desc`
  - `quick_access_effects_title` / `quick_access_effects_desc` (explicitly mentions both Bottom Floating Bar and Edit Mode Action Bar)
  - `quick_access_auto_hide_title` / `quick_access_auto_hide_desc` (explicitly mentions both Bottom Floating Bar and Edit Mode Action Bar)

### `app/src/main/res/layout/activity_settings.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` — Mobile Settings UI
- **What:** Add 3 `UFMStandard` switch rows under `cardGroupQuickAccess` (reusing existing icons `ic_add`, `ic_palette`, `ic_arrow_down`, no new icon registration needed).
- **Key details:**
  - In `SettingsActivity.updateQuickAccessSettingsUi()` (~L2455, mobile only):
    - `cardQuickAccessShowAdd` + divider: `VISIBLE` only when `mode == MODE_BOTTOM_BAR`.
    - `cardQuickAccessEffects` + divider: `VISIBLE` in **all** Quick Access modes (`MODE_DISABLED`, `MODE_BOTTOM_BAR`, `MODE_EDGE_MENU`).
    - `cardQuickAccessAutoHide` + divider: `VISIBLE` in **all** Quick Access modes.
  - Direct `R.id.*` references only (no `getIdentifier`).

### `app/src/main/res/layout/activity_storage_browser.xml` — Main menu dock layout
- **What:** Replace `cardFloatingBar` (`MaterialCardView`) with `LiquidGlassBarView` (keeping the exact `android:id="@+id/cardFloatingBar"` and constraints) containing `recyclerFloatingBar` and `LiquidGlassLensOverlay`.
- **Key details:** Supports switching seamlessly between full-width `match_parent` (Effects OFF, 20dp corners, 8dp horizontal padding) and centered wrap-content pill (`WRAP_CONTENT` + `layout_constrainedWidth="true"`, 16dp side margins, pill radius, 18dp horizontal padding when Effects ON so outer tiles never clip).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FloatingBarAdapter.kt` — Optional `+` tile & `DiffUtil`
- **What:** Add `showAddButton: Boolean = true` and `animationsEnabled: Boolean = false`.
- **Key details:**
  - `getItemCount()` = `items.size + if (showAddButton) 1 else 0`.
  - When `animationsEnabled == true`, use `DiffUtil.calculateDiff` for smooth add/remove/reorder animations without flashing the whole bar.
  - Clean `getItemAt(position)` helper so `LiquidGlassLensOverlay` can activate the hovered item on release.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` — Dock wiring, styling, lens & auto-hide
- **What:** Wire `LiquidGlassBarView`, `LiquidGlassLensOverlay`, and `AutoHideScrollController` on `recyclerStorage` (~L2390–2550 and `onResume` ~L1505).
- **Key details:**
  - When `dockedItems.isEmpty() && !showAdd`, hide dock completely and clear scroll clearance.
  - Dynamically apply flat original styling when `effects == false` vs. centered frosted glass pill + live blur + lens when `effects == true`.
  - Entrance animation (slide-up + fade + subtle scale) when `areAnimationsActive(this)`.
  - `AutoHideScrollController` attached to `recyclerStorage`; calls `reveal(animate = false)` in `onResume` and `reset()` when dock is disabled.

### `app/src/main/res/layout/layout_floating_quick_bar.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt` — Edit Mode Action Bar
- **What:** Replace inner `MaterialCardView` with `LiquidGlassBarView` + `LiquidGlassLensOverlay` inside `layout_floating_quick_bar.xml`, and integrate `AutoHideScrollController` inside `FloatingQuickActionBar.kt`.
- **Key details:**
  - Reads `QuickAccessManager.isEffectsEnabled(context)`, `areAnimationsActive(context)`, and `isAutoHideOnScroll(context)` directly inside the View (zero Activity casts in Fragments!).
  - When Effects ON: translucent frosted pill + live `RenderNode` backdrop blur of parent pane root (API 31+, automatically isolated per pane in Twin Window!) + specular top highlight + crisp glass rim + interactive `LiquidGlassLensOverlay` across action buttons + upgraded spring entrance/exit animation.
  - When Effects OFF: exact original `@color/quick_bar_bg`, `@color/quick_bar_stroke`, `10dp` elevation, and original slide/fade animations.
  - `fun attachToScrollable(recyclerView: RecyclerView)` — wires `AutoHideScrollController`; `bindSelection()` and `showAnimated()` always reveal; `hideAnimated()` resets auto-hide state; never toggles `View.VISIBLE` during scroll auto-hide so `fabTools`/`fabPaste` never jump.

### Edit Mode Scroll-Hook Wiring (1 line per host, zero Activity casts)
- `FileBrowserActivity.kt` — `floatingQuickBar?.attachToScrollable(recyclerFiles)`
- `FileBrowserFragment.kt` — `floatingQuickBar?.attachToScrollable(recyclerFiles)` (covers Tabbed & Twin Window Local/SAF)
- `NetworkBrowserActivity.kt` — `floatingQuickBar?.attachToScrollable(recyclerView)`
- `NetworkBrowserFragment.kt` — `floatingQuickBar?.attachToScrollable(recyclerView)` (covers Tabbed & Twin Window Network/Cloud)
- `FlatViewActivity.kt` — `floatingQuickBar?.attachToScrollable(recyclerView)`
- `RecentFilesActivity.kt` — `floatingQuickBar?.attachToScrollable(recyclerView)`
- `SearchActivity.kt` — `floatingQuickBar?.attachToScrollable(recyclerView)`

### `CHANGELOG.md`
- **What:** Single batched `### Added` entry under the current top version header (`2.3.0`) at the end of `/implement` (no version bump).

---

## Data Model
All persistence uses existing SharedPreferences file `floating_bar_prefs` via `QuickAccessManager`:

| Key | Type | Default | Backed Up? |
|-----|------|---------|------------|
| `pref_floating_bar_show_add` | `Boolean` | `true` | Yes (`SettingsBackupManager` L312) |
| `pref_floating_bar_effects` | `Boolean` | `false` | Yes (`SettingsBackupManager` L312) |
| `pref_floating_bar_auto_hide` | `Boolean` | `false` | Yes (`SettingsBackupManager` L312) |

---

## Dependencies
- **No new third-party dependencies required.**
  - Uses Android platform `RenderNode` (API 29+) + `RenderEffect.createBlurEffect` (API 31+) for hardware-accelerated GPU backdrop blur.
  - Uses Android platform `RuntimeShader` + `RenderEffect.createRuntimeShaderEffect` (API 33+) for the AGSL liquid-glass lens refraction effect.
  - Uses existing AndroidX libraries (`RecyclerView`, `DiffUtil`, `ColorUtils`, `FastOutSlowInInterpolator`).
  - Fully compatible with Google Play, Amazon, and FOSS (F-Droid) reproducible builds with zero R8 keep rules.

---

## Test Plan
1. **Build verification**:
   - `.\gradlew.bat :app:compileMobileFossDebugKotlin`
   - `.\gradlew.bat :app:compileTvFossDebugKotlin`
   - `.\gradlew.bat :app:assembleMobileFossDebug`
   - `.\gradlew.bat :app:testMobileFossDebugUnitTest` (plus new unit tests for `QuickAccessManager` defaults/accessors and `AutoHideScrollController` threshold/state logic).
2. **On-device manual verification** (API 33+ device for full blur + AGSL lens, and API 26–30 emulator/device for frosted fallback):
   - **Upgrade parity**: Fresh/untouched settings show zero change on both bars.
   - **Settings visibility**: Verify `Show Add (+)` hides in Disabled/Edge Menu and shows in Bottom Floating Bar; `Bar Effects & Animations` and `Auto-hide on Scroll` show in all 3 modes; none appear on TV.
   - **Hide `+`**: Toggle OFF removes `+`; with 0 docked items, whole dock hides.
   - **Glass + Live Blur + Lens (Main Menu Dock)**: Toggle Effects ON → centered floating pill, outer tiles unclipped, live scrolling blur of hardware thumbnails behind bar with zero crashes, touch & drag liquid-glass lens glides and refracts smoothly across items, horizontal scroll works when >5 items docked; test Light, Dark, AMOLED, and custom tile colors.
   - **Glass + Live Blur + Lens (Edit Mode Bar)**: Select files in Standalone, Tabbed, Twin Window (Local & Network), Flat View, Recent Files, Search → frosted glass pill with live blur behind it + interactive liquid-glass lens across action buttons.
   - **Auto-Hide on Scroll**: Toggle ON → scroll down hides both bars (no ghost taps, FABs don't jump), scroll up / top / resume / rotation / selection change / short list reveals them.
   - **System "Remove animations" ON**: Static glass & live blur stay visible; motion animations are skipped.
   - **Backup & Restore**: Export and re-import settings → all 3 toggles persist.

---

## Risks & Mitigations
- **Risk:** `RenderNode` backdrop capture infinite recursion when `parent.draw(recordingCanvas)` visits `LiquidGlassBarView` itself → **Mitigation:** Strict `isCapturingBackdrop` boolean guard on `LiquidGlassBarView.draw()` that skips drawing self while recording the backdrop.
- **Risk:** `OnPreDrawListener` causing unnecessary redraws when the screen is idle → **Mitigation:** Only attach `OnPreDrawListener` when `glassEnabled && isShown && !isAutoHidden && Build.VERSION.SDK_INT >= 31`, and only re-record the backdrop node when the backdrop is dirty or scrolled.
- **Risk:** Liquid-glass drag gesture conflicting with horizontal scrolling when the main menu dock has many tiles → **Mitigation:** Check `recyclerView.canScrollHorizontally(-1) || canScrollHorizontally(1)`; if scrollable and horizontal delta exceeds `touchSlop`, cancel the lens and let `RecyclerView` scroll smoothly; when all tiles fit without scrolling (the common 2–5 tile case), full drag-to-scrub lens gliding works seamlessly.
- **Risk:** AGSL `RuntimeShader` syntax or GPU driver quirk on specific API 33+ devices → **Mitigation:** Wrap `RuntimeShader` creation in `try/catch` and gracefully fall back to the non-shader frosted lens pill if shader compilation ever fails.
- **Risk:** Edit Mode auto-hide causing `fabTools` / `fabPaste` to jump → **Mitigation:** Never change `FloatingQuickActionBar.visibility` during scroll auto-hide; use `translationY` + `alpha` + touch-blocking only.
