# Clarifications: Polish Language Localization

## Status
Answers received — ready for `/plan` and `/tasks`

## Questions and Answers

### Strings and Localisation

**Q1.** Should we also directly translate all 125 strings in `strings_policy.xml` (privacy policy & legal notices) into Polish?
**A:** Yes — directly translate all 125 policy/legal strings into `values-pl/strings_policy.xml`.

**Q2.** How should the app name and feature brand names be handled in Polish?
**A:** Keep the app name ("Ultimate File Manager" / "UFM") and technical protocols (SMB, SFTP, WebDAV, RClone, etc.) in English; translate UI feature names (Twin Window, Safe Vault, Web Share, Remote Manager, Quick Action Bar, etc.) into natural Polish.

### UI and Layout

**Q3.** Where should Polish appear in the language picker lists (Onboarding, Settings, Web Share, Desktop apps)?
**A:** Append Polish at the end of the language list (matching how recent languages like Swedish & Ukrainian were added).

### Desktop Companion Apps

**Q4.** What build scope should be used for the Windows and Linux desktop companion apps?
**A:** Update TypeScript source files and verify frontend/TypeScript build only (no full Tauri installer rebuild).

### Testing and Acceptance

**Q5.** What verification targets should be prioritized during `/test`?
**A:** Standard coverage: Mobile & Android TV Onboarding, Language Settings (including TV focus states), Settings summary, Standalone/Tabbed/Twin Window browsers, and Web Share UI.

### Flag Assets (User Reminder)

**Note:** Include the Polish flag asset in all required formats:
- Bundled SVG (`pl.svg`) for Android Onboarding, Android Language Settings, and Web Share / Remote Manager UI (matching existing bundled SVGs such as `ua.svg`).
- Base64-encoded PNG flag (`flagsBase64.pl`) for `UFM-Windows` and `UFM-Linux` desktop companion apps (matching the existing 40px-wide PNG flags in `translations.ts`).

## Spec / Plan Impact
- **spec.md:** No contradictions or breaking changes. Q1 confirms that privacy policy & legal notices (`strings_policy.xml`) are included under FR-06's 100% translatable Android string coverage; Q2–Q5 confirm concrete naming, ordering, desktop verification, and testing conventions without altering the approved requirements. No edits to `spec.md` are required.
- **plan.md:** Not yet generated for this feature — all five confirmed answers above will feed directly into `/plan` and `/tasks`.

## Confirmed — Ready for Next Phase
All clarification questions have been answered and recorded. Since `/plan` has not yet been run for Polish Language Localization, proceed by running `/plan` next, followed by `/tasks`.
