# Specification: Dynamic Twin Window Resizing (Mobile & Tablets)

## Overview
Currently, Twin Window on mobile devices only supports three fixed split presets (near top/left, 50/50 center, and near bottom/right) triggered by swiping pane headers. This specification defines continuous, dynamic resizing of both pane height (horizontal split) and pane width (vertical split) via an interactive divider handle on mobile phones and tablets, as requested in [GitHub Issue #86](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/86).

## Platform & Flavour Scope
- **Platforms:** Mobile only (phones and tablets). Android TV is explicitly excluded.
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid).
- **Browser Modes:** Twin Window only.

## User Stories
- As a mobile phone user in horizontal split mode, I want to drag the divider between the top and bottom panes to any height so that I can allocate more screen space to whichever pane I am actively browsing.
- As a mobile or tablet user in vertical split mode, I want to drag the divider between the left and right panes to any width so that I can comfortably view longer filenames or deeper folder paths in one pane while keeping the other pane visible.
- As a Twin Window user, I want to double-tap the divider to quickly reset the split back to 50/50 without needing to manually align it.
- As a returning Twin Window user, I want the app to remember my preferred split ratio separately for horizontal and vertical layouts so I do not have to re-adjust it every time I open Twin Window.

## Functional Requirements
- **FR-01 — Continuous Drag Resizing (Horizontal Split):** When Twin Window is configured for horizontal split in Settings, users can drag the divider vertically to adjust pane heights continuously to any position within the allowed bounds.
- **FR-02 — Continuous Drag Resizing (Vertical Split):** When Twin Window is configured for vertical split in Settings, users can drag the divider horizontally to adjust pane widths continuously to any position within the allowed bounds.
- **FR-03 — Visible Drag Handle:** The divider between panes must display a clear, touch-friendly visual drag handle (pill/grip indicator) with an adequate touch target area so users can easily discover and grab it on both phones and tablets.
- **FR-04 — Double-Tap to Reset:** Double-tapping the divider/handle smoothly animates the split ratio back to 50/50 (`0.5`).
- **FR-05 — Clamped Minimum/Maximum Bounds:** Dragging must clamp the split ratio to a usable minimum on both sides (e.g., ~10% or minimum pane header height/width) so neither pane is completely hidden and both pane headers remain accessible for interaction and recovery.
- **FR-06 — Persistent Split Ratios per Orientation Mode:** The custom split ratio must be persisted across Twin Window sessions, stored separately for horizontal split mode and vertical split mode.
- **FR-07 — Backup & Restore Support:** Persisted split ratio preferences must be included in the app's Settings backup and restore flow.
- **FR-08 — Tablet & Multi-Size Support:** Dynamic height and width resizing must work seamlessly across phone and tablet screen sizes, including screen rotation and multi-window/foldable viewport changes.

## Non-Functional Requirements
- **NFR-01 — Responsiveness:** Dragging the divider must update pane dimensions in real time at smooth frame rates without layout stutter or touch-hijacking by child lists/scroll views.
- **NFR-02 — Touch Ergonomics:** The divider's interactive hit area must be large enough for comfortable finger dragging (at least 48dp touch target along the drag axis) while keeping the visual divider sleek.
- **NFR-03 — Accessibility:** The divider handle must include appropriate content descriptions for screen readers.

## Edge Cases & Error States
- **Soft Keyboard (IME) Open:** When the on-screen keyboard is visible in one pane, the existing keyboard-focus pane expansion/divider-hiding behavior must continue to work cleanly without corrupting the user's saved split ratio.
- **Configuration / Orientation Changes:** Rotating a phone or tablet, or resizing the app window on a tablet/foldable, must preserve the current split ratio and re-clamp it if necessary so neither pane becomes unusable.
- **In-App Media Player in Pane 1:** When a media file is opened inside Twin Window's embedded player pane, resizing must still behave predictably or safely without breaking player controls.
- **First Launch / Fresh Install:** With no saved split ratio, Twin Window defaults to a 50/50 split in both horizontal and vertical modes.

## Out of Scope
- Android TV Twin Window resizing (TV remains fixed/D-pad driven; this is a mobile-only feature).
- Changing the Settings UI for toggling between horizontal and vertical Twin Window layout.
- Collapsing a pane completely to 0% or 100%.

## Success Criteria
- [ ] In horizontal split mode on mobile and tablet, dragging the divider smoothly adjusts pane heights to any ratio within the usable bounds (~10%–90%).
- [ ] In vertical split mode on mobile and tablet, dragging the divider smoothly adjusts pane widths to any ratio within the usable bounds (~10%–90%).
- [ ] Double-tapping the divider animates the split back to 50/50.
- [ ] Custom split ratios persist across Twin Window relaunches independently for horizontal and vertical modes.
- [ ] Soft keyboard open/close, screen rotation, and tablet form factors work without layout glitches or lost split state.
- [ ] Android TV Twin Window behavior is completely unaffected.
