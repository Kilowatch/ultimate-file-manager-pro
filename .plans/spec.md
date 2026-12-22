# Specification: Expanded Modern Theme Collection (15 Total Themes)

## Overview
Expand the app's Appearance / Theme picker from 4 themes (Light, Dark, AMOLED Black, System Default) to a total of **15 curated, professional, and modern themes** (4 existing + 11 new), and keep **Settings → Appearance** and the **Onboarding Wizard** in full sync with all 15 themes. The lineup focuses on calm, high-legibility dark and OLED themes paired with refined daylight light themes — all free for every user on both Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Mobile only (Android TV unchanged)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All (applies app-wide across Onboarding Wizard, Main Menu, Settings → Appearance, Standalone Browser, Tabbed Browser, Twin Window, dialogs, and sheets)

## Theme Lineup (15 Total)
Distribution: **1 System Default**, **4 Light**, **10 Dark / OLED**.

### Existing Themes (4)
1. **System Default** *(System)* — Automatically follows the device's light or dark appearance setting.
2. **Light** *(Light)* — Clean, classic daylight appearance.
3. **Dark** *(Dark)* — Balanced classic dark appearance.
4. **AMOLED Black** *(OLED)* — Pure black canvas for maximum contrast and OLED power savings.

### New Dark & OLED Themes (8)
5. **Midnight Ocean** *(Dark)* — Deep navy canvas with crisp cerulean-cyan accents; calm, executive aesthetic.
6. **Nordic Slate** *(Dark)* — Cool Arctic blue-grey surfaces with muted frost-blue accents; low eye strain for long sessions.
7. **Emerald Pine** *(Dark)* — Deep forest charcoal with refined jade-emerald accents; sharp and grounded.
8. **Obsidian Gold** *(OLED)* — Pitch-black/obsidian surfaces with understated champagne-gold accents; refined luxury look.
9. **Royal Indigo** *(Dark)* — Rich twilight indigo-charcoal with soft periwinkle-violet accents; modern workspace feel.
10. **Crimson Ember** *(Dark)* — Warm carbon charcoal with muted crimson-terracotta accents; bold yet balanced.
11. **Cyber Mint** *(OLED)* — Pitch-black/graphite surfaces with crisp teal-mint accents; sleek high-contrast aesthetic.
12. **Mocha Dusk** *(Dark)* — Warm espresso-charcoal with soft amber-copper accents; cozy, low-glare reading feel.

### New Light Themes (3)
13. **Soft Sand** *(Light)* — Warm alabaster/linen surfaces with muted bronze-taupe accents; paper-like daytime theme.
14. **Arctic Frost** *(Light)* — Crisp ice-white surfaces with cool steel-blue accents; airy, minimalist workspace.
15. **Sage Botanical** *(Light)* — Clean off-white surfaces with calm eucalyptus-sage accents; organic and soothing.

## User Stories
- As a user, I want to choose from 15 distinct, professional themes so I can personalize the app's look to match my taste, lighting environment, or screen type (LCD vs OLED).
- As a user, I want each theme option to display a clear color preview swatch, name, and concise description so I can tell themes apart at a glance before selecting one.
- As a user, I want all themes to be free and available immediately without a paywall or subscription.
- As a new user going through the Onboarding Wizard, I want to pick from all 15 themes during initial setup so the app looks the way I prefer right from the first launch.
- As a user checking Settings → Appearance, I want to see the exact name of my currently active theme (and any theme preview/summary indicator) accurately reflected for all 15 themes.
- As an Android TV user, I want to browse and select any of the 15 themes comfortably using a D-pad remote (in both the Theme picker and the Onboarding Wizard), with unmistakable focus, selected, and unfocused states.
- As a user with visual accessibility needs, I want Colorblind Mode to always take precedence over any theme's accent palette so accessibility is never compromised.
- As an Android 12+ Mobile user, I want Material You dynamic colors to keep working seamlessly when toggled on, overriding the theme's accent palette while preserving the theme's light/dark/OLED mood.

## Functional Requirements
- FR-01: **15 Available Themes** — The theme picker displays all 15 themes listed above (4 existing + 11 new), organized cleanly into readable groups (e.g., Default / System, Light, Dark, OLED / AMOLED) with scrollable layout so every option is comfortably reachable on small phones, tablets, and TVs.
- FR-02: **All Themes Free** — All 15 themes are unlocked and free for every user across all store flavours (no Pro/Premium badge or purchase gate).
- FR-03: **Visual Preview Swatches** — Every theme card displays a distinct preview swatch reflecting that theme's actual background, elevated surface, and accent colors so users can visually compare themes before tapping.
- FR-04: **Consistent App-Wide Application** — Selecting a theme updates the app's overall canvas/background, elevated surfaces/cards, toolbars/headers, dialogs, primary/accent controls (buttons, switches, sliders, highlights, active indicators), and readable primary/secondary text colors consistently across all screens.
- FR-05: **Immediate Switch & Persistence** — Selecting a theme applies it immediately across open screens without requiring a manual restart, and persists across app restarts and device reboots.
- FR-06: **System Default & Existing Themes Preserved** — The 4 existing themes (System Default, Light, Dark, AMOLED Black) remain available with their existing identifiers and default behavior unchanged for current users.
- FR-07: **Material You Interaction (Android 12+ Mobile)** — When Material You dynamic colors are enabled on Android 12+ Mobile, dynamic wallpaper colors continue to override the active theme's accent colors, while the theme's light/dark/OLED base style remains respected. Turning Material You off restores the selected theme's own curated accent palette.
- FR-08: **Colorblind Mode Precedence** — When Colorblind Mode is enabled, the active Colorblind Palette and focus settings always take top priority over any theme's accent and semantic colors across both Mobile and Android TV.
- FR-09: **Android TV Parity & Controls** — All 15 themes are selectable on Android TV in a comfortably scrollable, D-pad-navigable layout.
- FR-10: **Android TV Focus, Selected/Checked & Unfocused Readability** — Every theme card and interactive control on Android TV must follow the standard:
  - **Focused state:** Standard yellow focus highlight (respecting the active Colorblind Palette and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked state (unfocused):** Clearly visible accent-tinted surface + 2dp bright accent border with crisp white text and clearly marked selection indicator (respecting Colorblind Palette) so the currently active theme is unmistakable even when D-pad focus moves elsewhere.
  - **Unfocused state:** Clearly readable frosted glass surface/outline with bright white primary text and readable secondary text — never dark/grey low-contrast text on transparent dark glass.
- FR-11: **Settings Backup & Restore Compatibility** — The user's selected theme persists through Settings Backup and Restore. Restoring an older backup that contains only one of the original 4 theme values continues to work seamlessly.
- FR-12: **Localization & Accessibility** — All theme names, category headers, and descriptions use translatable string resources (no hardcoded English text). Every theme card and preview swatch exposes an accessible label/state indicating its name and whether it is currently selected.
- FR-13: **Settings → Appearance Synchronization** — The Appearance section in Settings accurately displays the currently active theme's localized name (and description/subtitle or badge, where applicable) for all 15 themes — never showing a stale or generic fallback label for any of the 11 new themes.
- FR-14: **Onboarding Wizard Theme Selection** — The theme selection step in the Onboarding Wizard presents all 15 themes (grouped cleanly and scrollable) with preview swatches, localized names, and immediate live preview/application on both Mobile and Android TV. On Android TV, onboarding theme options follow the exact same Focused (yellow + dark text), Selected/Checked (accent-tinted + 2dp border + white text), and Unfocused (frosted glass + bright white text) standards defined in FR-10, respecting Colorblind Mode.

## Non-Functional Requirements
- NFR-01: **Readability & Contrast** — Every theme maintains clear, comfortable legibility between primary text, secondary text, icons, and backgrounds across both light and dark surfaces, avoiding garish or neon-on-neon combinations.
- NFR-02: **Smooth Performance** — Browsing the 15-theme picker and switching themes feels responsive with no visible lag or flicker on both Mobile and low-end Android TV devices.
- NFR-03: **Visual Consistency** — The updated theme picker adheres to the app's unified frosted glass card, header, scrollbar, and spacing standards on both Mobile and Android TV.
- NFR-04: **Backward Compatibility** — Existing users upgrading the app keep their previously selected theme with no unexpected visual resets or broken preferences.
- NFR-05: **OLED Power Efficiency** — OLED/AMOLED themes (AMOLED Black, Obsidian Gold, Cyber Mint) use true black (`#000000`) primary backgrounds so OLED pixels turn completely off.

## Edge Cases & Error States
- User downgrades or restores a backup containing an unrecognized/unknown theme value: safely falls back to the default theme without crashing or rendering unreadable colors.
- Rapidly switching between several themes in a row: the app cleanly applies the final selection with no stuck intermediate colors or blank screens.
- Rotating the device or navigating back while on the Theme picker: scroll position/selected state remains accurate and highlighted.
- Switching from a dark/OLED theme to a light theme (or vice versa) with system status/navigation bars: system bar icon tinting updates appropriately so clock, battery, and gesture indicators remain readable.
- Android TV user scrolls down to the last themes in the list: the selected card and focused card remain fully visible above any bottom edge padding or overscan safe area.
- Colorblind Mode is enabled *after* selecting one of the new themed accents: Colorblind Palette overrides the accent immediately without losing the user's chosen theme (disabling Colorblind Mode later restores the theme's accents).
- User completes the Onboarding Wizard after choosing one of the 11 new themes: the selected theme carries directly into the main app and is displayed accurately in Settings → Appearance.
- Screen readers / TalkBack: each theme card clearly announces its name, short description, and selected state.

## Out of Scope
- **Android TV** — This feature is Mobile-only; Android TV keeps its existing 4-theme setup and skipped onboarding Appearance step untouched.
- A user-editable custom theme creator / arbitrary hex color palette editor.
- Scheduled automatic theme switching by time of day (beyond System Default following the OS).
- Changing icon packs, tile corner radii, or per-tile color customization behavior.
- Adding Pro/Premium paywalls or trial gates to any theme.
- Removing or renaming any of the 4 existing themes.

## Success Criteria
- [ ] Exactly 15 themes are displayed and selectable in the Theme picker: 1 System Default, 4 Light, and 10 Dark/OLED themes.
- [ ] All 15 themes are free on Google Play, Amazon, and FOSS / F-Droid builds.
- [ ] Each theme displays a distinct preview swatch matching its actual background, surface, and accent palette, plus a localized name and concise description.
- [ ] Selecting any theme updates the app consistently across screens (backgrounds, surfaces, toolbars, dialogs, accents, text, and system bars) and persists across restarts.
- [ ] OLED themes (AMOLED Black, Obsidian Gold, Cyber Mint) render true black primary backgrounds.
- [ ] Existing users keep their previously selected theme after updating, and old backups restore cleanly.
- [ ] Colorblind Mode always takes top priority over theme accents, and Material You (Android 12+ Mobile) overrides accent colors when enabled.
- [ ] On Android TV, all 15 themes are reachable via D-pad scrolling with compliant Focused (yellow + dark text), Selected/Checked (accent-tinted + 2dp border + white text), and Unfocused (frosted glass + bright white text) states, respecting Colorblind Palette.
- [ ] **Settings → Appearance** displays the exact localized name/summary for whichever of the 15 themes is currently active.
- [ ] The **Onboarding Wizard** lets users browse and select any of the 15 themes on both Mobile and Android TV (with preview swatches and compliant TV focus/selected/unfocused states), carrying the chosen theme into the app.
- [ ] All new strings are localized resources (no hardcoded English text).
