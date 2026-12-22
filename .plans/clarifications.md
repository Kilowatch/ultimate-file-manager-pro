# Clarifications: Expanded Modern Theme Collection (15 Total Themes)

## Status
Answers received — **scope updated to Mobile-only** (pending quick confirmation to sync `spec.md` & `plan.md` before `/tasks`).

## Questions and Answers

### Navigation and Entry Points
**Q1.** Android TV currently skips the Appearance step during first-run onboarding. Should we enable it on TV or keep it skipped?
**A:** **This is a Mobile-only feature — do NOT add or change this for Android TV.** Android TV remains completely untouched (existing TV appearance behavior and skipped onboarding Appearance step remain as-is).

### UI and Layout
**Q2.** In Settings → Appearance, how should the subtitle display when Material You is turned on?
**A:** Show `"<Theme Name> · Material You"` when Material You is enabled on Android 12+ Mobile.

### TV-Specific
**Q3.** How should the 15 theme cards be laid out on Android TV?
**A:** **Not for TV** — Mobile only. No changes to `activity_theme_tv.xml`, `activity_onboarding_appearance_tv.xml`, or TV theme picker behavior.

### Visual Styling
**Q4.** What root background style should the 8 new non-OLED themes use across screens?
**A:** Subtle vertical gradient matching each theme's palette (pure `#000000` solid black for the 3 OLED themes: AMOLED Black, Obsidian Gold, and Cyber Mint).

## Spec / Plan Impact
The answers to **Q1** and **Q3** meaningfully change the platform scope from **Both Mobile and Android TV** to **Mobile only**:
- **`spec.md` changes required:**
  - Change **Platform & Flavour Scope → Platforms** from `Both Mobile and Android TV` to `Mobile only (Android TV unchanged)`.
  - Remove Android TV requirements from FR-09, FR-10, FR-14, User Stories, Edge Cases, and Success Criteria; note Android TV is explicitly **Out of Scope**.
- **`plan.md` changes required:**
  - Remove `item_theme_option_tv.xml`, `activity_theme_tv.xml`, and `activity_onboarding_appearance_tv.xml` from files to create/modify.
  - Keep `ThemeActivity` and `OnboardingAppearanceActivity` TV code paths untouched (guard the 15-theme UI to `!isTv`).
  - Keep `ThemeHelper` applying `Theme_UltimateFileManager_Tv` on TV without applying the 11 new mobile theme overlays on TV (and safeguard TV by returning only the existing 4 modes if `isTv` is true).
  - Add subtle vertical gradient drawables (`bg_theme_root_*.xml`) for the 8 new non-OLED themes on Mobile (pure `#000000` solid black for the 3 OLED themes).
  - Confirm `SettingsActivity` displays `"<Theme Name> · Material You"` via `R.string.theme_summary_with_material_you` on Android 12+ Mobile when Material You is enabled.

## Confirmed — Ready to Sync Spec & Plan
Once the user confirms the Mobile-only scope updates to `spec.md` and `plan.md`, proceed to `/tasks`.
