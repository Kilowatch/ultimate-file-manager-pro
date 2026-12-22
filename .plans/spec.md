# Specification: Enhanced Tile Customization (Title, Subtitle & Corner Radius)

## Overview
Extend the Tile Color / Tile Customization screen so users can independently toggle visibility and optionally customize the text of both the tile **title** and **subtitle**, and adjust separate **corner radius** values for both the outer tile card and the inner icon container. When the title and/or subtitle is disabled, the tile layout must reclaim the unused space and reflow cleanly rather than leaving blank gaps.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to Main Menu / Storage Browser tiles in both Grid and List views, including the customization preview)

## User Stories
- As a user, I want to independently show or hide a tile's title and subtitle so I can build a cleaner, more compact or icon-only home screen.
- As a user, I want to enter custom text for a tile's title and/or subtitle independently so I can rename tiles to match my workflow.
- As a user, I want to adjust the corner radius of the outer tile card and the inner icon background separately so I can tune tiles from sharp squares to soft pills/circles.
- As a user, I want disabled title/subtitle space to actually collapse and re-balance the remaining content in both Grid and List views so there is no wasted whitespace.
- As a user, I want to see every change reflected immediately in the live preview before saving, and to reset or copy those customizations to other tiles.

## Functional Requirements
- FR-01: **Title Visibility Toggle** — Users can independently enable or disable the display of a tile's title. Enabled by default for all tiles.
- FR-02: **Custom Title Text** — When the title is enabled, users can optionally enter a custom title override for that tile. Leaving the custom title empty falls back to the tile's default title.
- FR-03: **Subtitle Visibility Toggle** — Users can independently enable or disable the display of a tile's subtitle. Enabled by default for tiles that have a subtitle.
- FR-04: **Custom Subtitle Text** — When the subtitle is enabled, users can optionally enter a custom subtitle override for that tile. Leaving the custom subtitle empty falls back to the tile's default subtitle.
- FR-05: **Independent Tile Card Corner Radius** — Users can adjust the corner radius of the outer tile card (via a slider with a clear numeric value readout and a reset-to-default option), supporting a range from sharp corners (0dp) up to heavily rounded / pill shapes.
- FR-06: **Independent Inner Icon Background Corner Radius** — Users can adjust the corner radius of the inner icon container separately from the outer tile card (via a slider with a clear numeric value readout and a reset-to-default option), supporting a range from sharp corners (0dp) up to circular.
- FR-07: **Space Optimization & Reflow (Not Just Hidden Text)** — When the title and/or subtitle is disabled (or results in no displayed text), the space previously occupied by those elements must be completely collapsed rather than left blank:
  - **Title & subtitle both hidden:** Tile collapses vertically around the icon container, centering the icon symmetrically with balanced padding in both Grid and List views.
  - **Only title visible:** Subtitle space collapses completely; icon and title are centered/balanced cleanly with no trailing gap.
  - **Only subtitle visible:** Title space collapses completely; icon and subtitle are centered/balanced cleanly with no gap between them.
  - **Both visible:** Standard balanced layout.
  - This reflow applies to the live preview and to actual rendered tiles in **both Grid view and List view**.
- FR-08: **Live Preview** — The Tile Color / Customization preview (both Grid and List preview modes) updates immediately as the user toggles title/subtitle, types custom text, or adjusts either corner radius slider.
- FR-09: **Persistence & Reset** — All new settings (title visibility, custom title, subtitle visibility, custom subtitle, tile card corner radius, icon background corner radius) persist per tile across app restarts. Resetting a tile restores default visibility, clears custom text, and restores default corner radii. If all properties on a tile return to defaults, no redundant override entry is kept.
- FR-10: **Copy To / Sharing / Backup Compatibility** — Copying a tile's customization to other tiles, exporting/importing tile color codes, and backing up/restoring settings must include the new customization settings while remaining backward-compatible with older saved data and share codes that do not contain them.
- FR-11: **Mobile & Android TV Parity** — All controls (title toggle + text input, subtitle toggle + text input, tile corner radius slider, icon background corner radius slider) are available and usable on both Mobile and Android TV (D-pad friendly, step-adjustable sliders).
- FR-12: **Android TV Focus, Selected/Checked & Unfocused Readability** — Every new interactive control on Android TV (toggles, sliders, text inputs, reset/action buttons, section headers) must follow the standard:
  - **Focused state:** Standard yellow focus highlight (respecting the active Colorblind Palette and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked state (unfocused):** Clearly visible accent-tinted surface + 2dp bright accent border with crisp white text (respecting Colorblind Palette) so active toggles/selections are distinguishable even when unfocused.
  - **Unfocused state:** Clearly readable frosted glass surface/outline with bright white text and icons — never dark/grey low-contrast text on transparent dark glass.
- FR-13: **Accessibility & Localization** — All new UI labels, section headers, hints, and content descriptions must use translatable string resources (no hardcoded English text). Controls must have clear labels/content descriptions for screen readers.
- FR-14: **Outer Ring Consistency** — When a tile has a custom outer ring color enabled, the ring outline follows the configured outer tile card corner radius seamlessly.

## Non-Functional Requirements
- NFR-01: **Backward Compatibility** — Existing tiles and saved preferences without the new fields continue to render identically to today (default title/subtitle visible, no custom text, default corner radii).
- NFR-02: **Performance** — Adjusting sliders or typing text must update the live preview smoothly with no visible lag or jank on both Mobile and low-end Android TV devices.
- NFR-03: **Visual Consistency** — All new sections, toggles, sliders, and inputs follow the existing Tile Color sheet/screen expandable-section styling and UFMStandard visual conventions (frosted glass, scrollbars, clean spacing).
- NFR-04: **Clean Text Handling** — Custom title/subtitle text trims leading/trailing whitespace safely, respects reasonable length limits with single-line/ellipsize behavior matching existing tiles, and never breaks tile alignment.

## Edge Cases & Error States
- Tile with no default subtitle (e.g., Recycle Bin in Grid view): subtitle toggle and custom subtitle still work — enabling subtitle with custom text displays it, and leaving it empty/disabled collapses the subtitle space cleanly.
- User enables custom title or subtitle, types only spaces: treated as empty (falls back to default text rather than rendering an invisible blank row).
- User disables title or subtitle *after* entering custom text: custom text is preserved (so re-enabling restores it) while its space is completely collapsed while disabled.
- Both title and subtitle disabled with a large tile corner radius: the tile must not clip the icon container or collapse smaller than the icon + padding.
- Icon background corner radius set to maximum (circular) on a square icon container: renders as a crisp circle with no distortion.
- Switching between Grid and List views after customizing a tile: both views immediately reflect the updated visibility, text, and corner radii with optimized spacing.
- Screen rotation or reopening the customization sheet: all current values (toggles, custom text, slider positions) restore accurately.
- Old exported share codes or backups missing the new fields: import cleanly using default values without errors.

## Out of Scope
- Global default corner radius or global hide-all-titles toggle across every tile at once (per-tile customization + existing Copy To covers bulk application).
- Changing font family, font size, font weight, or text alignment for tile titles/subtitles.
- Multi-line wrapped titles/subtitles beyond existing tile line constraints.
- Customizing tiles outside the Main Menu / Storage Browser tile customization system (e.g., file/folder grid items inside a directory browser).
- Changing the existing color picker, outer ring, icon background color, or icon picker behaviors.

## Success Criteria
- [ ] On Mobile, users can independently toggle title and subtitle visibility, enter optional custom text for each, and adjust separate corner radius sliders for the outer tile card and inner icon background.
- [ ] On Android TV, users have full D-pad access to the same controls with compliant Focused (yellow + dark text), Selected/Checked (accent-tinted + 2dp border + white text), and Unfocused (frosted glass + bright white text) states, respecting Colorblind Palette.
- [ ] Disabling title, subtitle, or both visibly collapses the unused space and re-centers/balances the remaining content in the live preview AND on actual tiles in both Grid and List views.
- [ ] Custom title/subtitle text overrides default text when enabled and non-empty; blank/whitespace falls back to default; disabling preserves custom text without occupying space.
- [ ] Outer tile corner radius and inner icon background corner radius adjust independently, and any outer ring outline follows the tile card corner radius cleanly.
- [ ] Customizations persist across restarts, reset cleanly to defaults, work with Copy To, export/import share codes, and settings backup/restore without breaking older data.
- [ ] All new strings are localized resources (no hardcoded English text), and scrollable containers remain cleanly scrollable.
