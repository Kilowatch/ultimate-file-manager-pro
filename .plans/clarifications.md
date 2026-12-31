# Clarifications: UI Theme Switcher (Default, Glassmorphism, Material Design)

## Status
Answers received — ready for /tasks

## Questions and Answers

### UI and Layout
**Q1.** How should Light/Dark mode behave when the Glassmorphism or Material Design preset is active?
**A:** Glassmorphism = dark aurora glass (fixed dark, `MODE_NIGHT_YES`); Material Design = follows system Light/Dark mode (`MODE_NIGHT_FOLLOW_SYSTEM`, DayNight).

### Business Logic and Edge Cases
**Q2.** How should Glassmorphism and Material Design interact with UFM's existing Custom Canvas wallpaper (if a user has one set)?
**A:** Glassmorphism lets Custom Canvas wallpaper show behind translucent glass (falling back to the built-in aurora backdrop when no Custom Canvas wallpaper is set); Material Design suppresses global wallpaper for clean opaque Material 3 surfaces.

**Q3.** If a user has Colorblind Mode enabled, should it remain active on top of Glassmorphism and Material Design?
**A:** Yes — keep Colorblind Palette active on top of all three UI styles for accessibility.

### Data and State
**Q4.** When importing a `.UFMTheme` pack on mobile that contains a saved UI Style, how should it be applied?
**A:** Apply automatically alongside icons on mobile (and show a note in the import summary); silently ignored on TV.

**Q5.** In Settings Backup & Restore, how should the UI Style preference be grouped?
**A:** Bundle inside existing `"General Theme, Font Size & Sort Preferences"` (`ufm_prefs`) — automatic backup/restore with zero extra UI clutter.

## Spec / Plan Impact
- **`spec.md`:** No breaking changes required; all answers refine requirements already captured in `FR-01`–`FR-08` and `NFR-04`–`NFR-05`.
- **`plan.md`:** Updated two concrete details to match confirmed answers:
  1. `ThemeHelper.applyThemeBackground()` in **Glassmorphism** mode now checks Custom Canvas wallpaper first (falling back to `R.drawable.bg_ui_style_glassmorphism` when no Custom Canvas wallpaper is active), while **Material Design** suppresses global wallpaper for clean opaque surfaces (Q2).
  2. `IconPackImportActivity.kt` displays a summary note when a `.UFMTheme` pack includes a UI style on mobile and applies it automatically alongside icons, while silently ignoring it on TV (Q4).

## Confirmed — Ready for /tasks
All 5 clarification questions are answered and `plan.md` has been aligned. Ready to proceed to `/tasks`.
