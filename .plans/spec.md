# Specification: Bottom Floating Bar & Edit Mode Action Bar Improvements

## Overview
Based on GitHub Issue #72 (*"[Feature] Bottom Navigation Bar improvements"*), this feature upgrades both mobile floating bottom bars in Ultimate File Manager Pro: the main menu **Bottom Floating Bar** (Quick Access dock) and the file-selection **Edit Mode Action Bar**. Users gain three opt-in controls: hiding the trailing `+` button on the main menu dock, enabling modern frosted glass effects with live backdrop blur and fluid animations on both bars, and enabling scroll-aware auto-hide on both bars. All new visual and behavioral changes are disabled by default so upgrading users see zero unexpected changes until they opt in.

## Platform & Flavour Scope
- **Platforms:** Mobile only (phones, tablets, foldables). Android TV is explicitly excluded and remains unchanged.
- **Store Flavours:** All mobile store flavours — Google Play, Amazon, and FOSS (F-Droid).
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window (for both Local/SAF and Network/Cloud storage), plus Flat View, Recent Files, and Search wherever the Edit Mode Action Bar is displayed.

## User Stories
- As an upgrading user, I want my Bottom Floating Bar and Edit Mode Action Bar to look and behave identically to before after updating, so nothing changes unless I explicitly opt in.
- As a minimalist user who has finished setting up my main menu shortcuts, I want to hide the trailing `+` button on the Bottom Floating Bar so the dock looks clean and uncluttered while still letting me manage shortcuts in Settings.
- As a mobile user who wants a modern interface, I want to enable a sleek frosted-glass look with real live backdrop blur, subtle highlights, and smooth animations on both the Bottom Floating Bar and the Edit Mode Action Bar.
- As a user browsing long lists of storages or files, I want both the Bottom Floating Bar and the Edit Mode Action Bar to auto-hide while scrolling down and smoothly reappear when scrolling up or reaching the top, so I get maximum screen space without the bars ever getting stuck hidden.
- As a user who uses Edge Swipe Menu or turns Quick Access off, I still want to configure Bar Effects & Animations and Auto-hide on Scroll for my Edit Mode Action Bar without being forced to switch to Bottom Floating Bar mode.

## Functional Requirements

### Settings & Defaults (Zero-Change Upgrade Parity)
- **FR-01**: Provide three independent mobile settings under **Settings → Quick Access**:
  1. **Show Add (+) Button** — **ON** by default.
  2. **Bar Effects & Animations** — **OFF** by default.
  3. **Auto-hide on Scroll** — **OFF** by default.
- **FR-02**: With default settings, neither the Bottom Floating Bar nor the Edit Mode Action Bar changes appearance, corner shape, shadow, or scroll behavior compared to the existing app.
- **FR-03**: Settings visibility rules under **Settings → Quick Access** (updated immediately when the user changes Quick Access Style):
  - **Show Add (+) Button**: Visible **only** when Quick Access Style is set to **Bottom Floating Bar**; hidden when set to **Disabled** or **Edge Swipe Menu**.
  - **Bar Effects & Animations**: Visible in **all** Quick Access modes (Disabled, Bottom Floating Bar, Edge Swipe Menu), with a clear description noting it applies to both the Bottom Floating Bar and the Edit Mode Action Bar.
  - **Auto-hide on Scroll**: Visible in **all** Quick Access modes (Disabled, Bottom Floating Bar, Edge Swipe Menu), with a clear description noting it applies to both the Bottom Floating Bar and the Edit Mode Action Bar.
- **FR-04**: All three settings must persist across app restarts and be included in Settings Backup & Restore.
- **FR-05**: None of the three settings appear on Android TV.

### Hide "+" Button (Main Menu Bottom Floating Bar)
- **FR-06**: When **Show Add (+) Button** is **ON**, the trailing `+ Add` tile appears at the end of the Bottom Floating Bar as today.
- **FR-07**: When **Show Add (+) Button** is **OFF**, the trailing `+ Add` tile is omitted completely with no trailing blank gap.
- **FR-08**: When **Show Add (+) Button** is **OFF** and zero shortcuts are docked, the entire Bottom Floating Bar is hidden and main-menu bottom scroll clearance returns to normal so an empty bar is never shown.
- **FR-09**: Users remain able to add, remove, and reorder docked shortcuts from **Settings → Quick Access → Manage Floating Bar** even when the `+` button is hidden.

### Modern Glass Effects, Real Backdrop Blur & Animations (Both Bars)
- **FR-10 (Frosted Glass Pill & Live Backdrop Blur)**: When **Bar Effects & Animations** is **ON**, **both** the main menu Bottom Floating Bar and the Edit Mode Action Bar display a clearly distinguishable modern liquid-glass style modeled after the Issue #72 reference video:
  - Translucent frosted glass capsule surface with a subtle top-edge specular light sheen, soft glossy rim bevel, and clean outer shadow that never bleeds dark grey through the translucent interior.
  - Real, live backdrop blur of the content scrolling behind each bar on supported modern Android versions (Android 12+), with a rich translucent frosted fallback on older supported Android versions (Android 8.0–11).
  - Full readability and visual balance across Light, Dark, and AMOLED themes, as well as user-configured custom tile colors on the main menu.
- **FR-11 (Capsule Shape & Tile Clearance)**: When **Bar Effects & Animations** is **ON**, the main menu Bottom Floating Bar uses a sleek floating pill/capsule shape with sufficient inner horizontal padding so the first and last docked tiles are never clipped by the rounded ends.
- **FR-12 (Interactive Liquid-Glass Lens & Fluid Animations)**: When **Bar Effects & Animations** is **ON**, both bars include smooth, modern liquid-glass interactions and animations:
  - **Interactive Glass Lens / Indicator Pill**: Pressing or sliding across items on the bar displays a glowing, translucent liquid-glass lens pill with a crisp bright glass border that expands slightly on touch, glides smoothly across items with fluid spring motion, and applies a liquid-glass magnification/refraction lens effect (on supported Android 13+ devices, with a smooth frosted-pill highlight fallback on Android 8–12) over the icon and label beneath it before settling cleanly on release.
  - **Entrance & exit animations**: Smooth slide-up, fade-in, and subtle scale entrance when shown, and clean slide-down/fade exit when dismissed.
  - **Tactile press feedback**: Subtle scale/spring response on tap without interfering with horizontal scrolling or tap recognition.
  - **Animated dock updates**: Smooth animated transitions when docked items are added, removed, or reordered on the main menu bar.
- **FR-13**: When Android's system "Remove animations" accessibility setting is enabled while **Bar Effects & Animations** is **ON**, the static frosted glass look and live blur remain visible, and only motion animations are skipped (instant show/hide/press).
- **FR-14**: When **Bar Effects & Animations** is **OFF**, both bars display their exact original flat styling, corner shape, shadow, and behavior.

### Auto-Hide on Scroll (Both Bars)
- **FR-15**: When **Auto-hide on Scroll** is **ON**:
  - **Main Menu Bottom Floating Bar**: Scrolling the main storage list downward past a small dead-zone threshold smoothly slides the bar off the bottom of the screen; scrolling upward past the threshold or reaching the top smoothly slides it back in.
  - **Edit Mode Action Bar**: While in selection mode in any supported browser or file list screen, scrolling the file list downward past a small dead-zone threshold smoothly slides the Edit Mode Action Bar off the bottom of the screen; scrolling upward past the threshold or reaching the top smoothly slides it back in.
- **FR-16**: Auto-hide works regardless of whether **Bar Effects & Animations** is ON or OFF (using smooth slide transitions when animations are active, or crisp/instant hide-and-show when system animations are disabled).
- **FR-17**: While auto-hidden, neither bar may intercept touches or trigger accidental taps.
- **FR-18**: Neither bar may ever get stranded hidden. Each bar must automatically reappear when:
  - The user scrolls back up or reaches the top of the list.
  - The screen resumes or orientation/configuration changes.
  - The list shrinks so it is no longer scrollable.
  - Selection state changes (for the Edit Mode Action Bar, e.g., selecting or deselecting another item).
  - The user turns **Auto-hide on Scroll** OFF.
- **FR-19**: Hiding or revealing either bar must never cause the underlying list to jump, shift, or clip the bottom-most items.

## Non-Functional Requirements
- **NFR-01 (Smoothness & Performance)**: Live backdrop blur and scroll-driven auto-hide must maintain smooth, responsive scrolling without noticeable lag, stuttering, or frame drops on mid-range devices.
- **NFR-02 (Platform Compatibility)**: Must work reliably across all supported Android versions (Android 8.0 through current Android releases) with zero crashes, including on devices using hardware-accelerated images and thumbnails.
- **NFR-03 (Accessibility)**: Respect system "Remove animations" for motion while preserving visual clarity and contrast in Light, Dark, and AMOLED themes.
- **NFR-04 (Localization Integrity)**: Only add new translatable strings; do not alter existing English strings or break existing translations.
- **NFR-05 (Cross-Container Consistency)**: The Edit Mode Action Bar behavior (glass styling, blur, animations, and auto-hide) must work identically across Standalone, Tabbed, and Twin Window modes for both Local/SAF and Network/Cloud storage.
- **NFR-06 (Dependencies)**: External open-source Android libraries (FOSS/F-Droid compatible) are permitted if required to deliver genuine, high-performance live backdrop blur and liquid-glass effects reliably.

## Edge Cases & Error States
- **Empty dock with `+` hidden**: When the user removes the last docked shortcut while **Show Add (+) Button** is OFF, the Bottom Floating Bar hides completely rather than showing an empty pill.
- **Short / non-scrollable lists**: When all items fit on screen without scrolling, auto-hide does not trigger; if a list shrinks while a bar is hidden, the bar immediately reappears.
- **Rapid scroll reversals**: Quickly flicking down then up does not leave either bar stuck half-translated, invisible, or desynced from its touchable state.
- **Hardware-accelerated thumbnails & custom icons**: Scrolling image thumbnails, custom tile icons, or animated views behind either blurred bar must never crash or blank out the blur.
- **Twin Window mode**: Auto-hide and blur in one pane must not interfere with or hide the Edit Mode Action Bar in the other pane.
- **Exiting selection mode while Edit Mode bar is auto-hidden**: Exiting Edit Mode cleanly resets the Edit Mode Action Bar state so the next selection always shows it visibly at the bottom.
- **Picker modes & Android TV**: File/folder picker flows and Android TV screens never show the main menu Bottom Floating Bar or the new mobile settings.

## Out of Scope
- Any visual or behavioral changes on Android TV.
- Changes to the Edge Swipe Menu drawer appearance or behavior.
- Adding, removing, or reconfiguring which action buttons appear on the Edit Mode Action Bar (already managed by Toolbar Icons settings).
- Re-implementing the entire main menu or file browser screens in a different UI framework.

## Success Criteria
- [ ] Upgrading users with untouched settings see zero visual or behavioral changes on both bars (Show `+` ON, Effects OFF, Auto-hide OFF).
- [ ] Under Settings → Quick Access on Mobile, **Show Add (+) Button** is visible only in Bottom Floating Bar mode, while **Bar Effects & Animations** and **Auto-hide on Scroll** are visible in all Quick Access modes; none appear on Android TV.
- [ ] All three settings persist across restarts and Settings Backup & Restore.
- [ ] Turning **Show Add (+) Button** OFF removes the `+` tile cleanly; with 0 docked items, the bar hides completely.
- [ ] Turning **Bar Effects & Animations** ON produces a clearly visible frosted glass pill with specular highlight, crisp border, and real live backdrop blur on Android 12+ (and rich frosted glass on Android 8–11) on **both** the Bottom Floating Bar and the Edit Mode Action Bar across Light, Dark, AMOLED, and custom tile colors, with no clipped outer tiles and no muddy shadow bleed.
- [ ] Turning **Bar Effects & Animations** ON enables the interactive liquid-glass lens indicator (with smooth gliding/spring motion and magnification/refraction on Android 13+, frosted pill highlight fallback on Android 8–12), smooth entrance/exit, tactile press feedback, and animated dock updates; when system "Remove animations" is ON, static glass & blur remain visible while motion is skipped.
- [ ] Turning **Auto-hide on Scroll** ON hides and reveals **both** the Bottom Floating Bar and the Edit Mode Action Bar smoothly on scroll across all supported screens (Standalone, Tabbed, Twin Window, Flat View, Recent Files, Search), with zero ghost taps, zero list jumps, and never getting stranded hidden.
- [ ] Android TV, Picker modes, and Edge Swipe Menu remain completely unaffected.
